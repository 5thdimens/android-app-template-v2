package com.template.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.template.core.foundation.error.AppError
import com.template.core.foundation.result.Result
import com.template.core.remote.RemoteConfig
import com.template.core.remote.files.saveToTemp
import com.template.core.remote.http.RetrofitFactory
import com.template.core.remote.http.withoutAuthenticator
import com.template.domain.media.port.FileStorePort
import com.template.domain.network.model.NetworkState
import com.template.domain.network.model.NetworkTransport
import com.template.domain.network.port.NetworkPort
import com.template.domain.remote.port.NoOpAccessTokenPort
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import retrofit2.Response
import java.security.KeyFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * On-device verification of the PR's network fixes against real Android
 * TLS/OkHttp and the real private file store:
 * - configured certificate pins are actually enforced (wrong pin fails),
 * - the refresh client returns redirects as typed 3xx responses instead of
 *   replaying the refresh token to the target host,
 * - a dropped download stream maps to a retryable [AppError.Network], not a
 *   local file-store error.
 *
 * The local MockWebServer runs inside the emulator process with a test-only
 * self-signed certificate whose SAN covers localhost; only the test client
 * trusts that certificate (production trust stays untouched).
 */
@RunWith(AndroidJUnit4::class)
class NetworkFixesDeviceTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var server: MockWebServer
    private lateinit var sslContext: SSLContext
    private lateinit var trustManager: X509TrustManager
    private lateinit var certificate: X509Certificate

    private val baseUrl: String
        get() = "https://localhost:${server.port}/"

    @Before
    fun setUp() {
        val loaded = loadTestTls()
        sslContext = loaded.first
        trustManager = loaded.second
        certificate = loaded.third
        server = MockWebServer()
        server.useHttps(sslContext.socketFactory, false)
        server.start()
    }

    @After
    fun tearDown() {
        if (::server.isInitialized) server.shutdown()
    }

    @Test
    fun certificatePins_areEnforcedOverRealTls() {
        val pin = "sha256/" + Base64.getEncoder()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(certificate.publicKey.encoded))
        val pinned = trustedClient(
            RemoteConfig(
                baseUrl = baseUrl,
                certificatePins = listOf("localhost=$pin"),
            ),
        )

        server.enqueue(MockResponse().setResponseCode(200).setBody("pinned-ok"))
        pinned.newCall(Request.Builder().url(baseUrl + "ping").build()).execute().use { response ->
            assertEquals(200, response.code)
            assertEquals("pinned-ok", response.body!!.string())
        }

        val wrongPin = "sha256/" + Base64.getEncoder()
            .encodeToString(ByteArray(32) { 0x5A })
        val mismatched = trustedClient(
            RemoteConfig(
                baseUrl = baseUrl,
                certificatePins = listOf("localhost=$wrongPin"),
            ),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("must-not-be-served"))
        val failure = runCatching {
            mismatched.newCall(Request.Builder().url(baseUrl + "ping").build())
                .execute()
                .use { it.code }
        }.exceptionOrNull()

        assertNotNull("a mismatched pin must fail the TLS handshake", failure)
        val pinningFailure = generateSequence(failure) { it.cause }
            .any { it is SSLPeerUnverifiedException }
        assertTrue("expected an SSL peer/pinning failure, was $failure", pinningFailure)
    }

    @Test
    fun refreshClient_returnsRedirectInsteadOfFollowingIt() {
        val client = trustedClient(RemoteConfig(baseUrl = baseUrl)).withoutAuthenticator()
        server.enqueue(
            MockResponse()
                .setResponseCode(307)
                .addHeader("Location", "/elsewhere"),
        )

        val request = Request.Builder()
            .url(baseUrl + "auth/refresh")
            .post("refresh=secret".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            assertEquals(307, response.code)
        }
        assertEquals("redirect must not be followed/replayed", 1, server.requestCount)
    }

    @Test
    fun droppedDownloadStream_isRetryableNetworkError() {
        val client = trustedClient(RemoteConfig(baseUrl = baseUrl))
        val bytes = ByteArray(256 * 1024) { 0x2A }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(Buffer().write(bytes))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        val fileStore = GlobalContext.get().get<FileStorePort>()

        val result = client.newCall(Request.Builder().url(baseUrl + "download").build())
            .execute()
            .use { raw ->
                val body = raw.body
                assertNotNull("mock response must expose a body", body)
                runBlocking {
                    Response.success(body!!).saveToTemp(
                        fileStore = fileStore,
                        maxBytes = 2L * 1024 * 1024,
                        endpoint = "/download",
                    )
                }
            }

        assertTrue("expected Result.Failure, was $result", result is Result.Failure)
        val error = (result as Result.Failure).error
        assertTrue(
            "dropped download must be a retryable network error, was $error",
            error is AppError.Network && error.isRetryable,
        )
    }

    private fun trustedClient(config: RemoteConfig): OkHttpClient =
        RetrofitFactory.createOkHttpClient(
            config = config,
            networkPort = OnlineNetworkPort,
            tokenPort = NoOpAccessTokenPort,
        ).newBuilder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .build()

    private fun loadTestTls(): Triple<SSLContext, X509TrustManager, X509Certificate> {
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(CERT_PEM.byteInputStream()) as X509Certificate
        val keyBytes = Base64.getDecoder().decode(
            KEY_PEM.lineSequence()
                .filterNot { it.startsWith("-----") }
                .joinToString("")
                .trim(),
        )
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val password = "e2e-password".toCharArray()
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null)
            setKeyEntry("localhost", privateKey, password, arrayOf(cert))
        }
        val keyManagers = KeyManagerFactory.getInstance(
            KeyManagerFactory.getDefaultAlgorithm(),
        ).apply {
            init(keyStore, password)
        }
        val trustManagers = TrustManagerFactory.getInstance(
            TrustManagerFactory.getDefaultAlgorithm(),
        ).apply {
            init(keyStore)
        }
        val context = SSLContext.getInstance("TLS").apply {
            init(keyManagers.keyManagers, trustManagers.trustManagers, null)
        }
        return Triple(
            context,
            trustManagers.trustManagers.filterIsInstance<X509TrustManager>().single(),
            cert,
        )
    }

    private object OnlineNetworkPort : NetworkPort {
        private val online = NetworkState(
            isConnected = true,
            hasInternet = true,
            isMetered = false,
            transport = NetworkTransport.WIFI,
        )
        override val state: Flow<NetworkState> = flowOf(online)
        override suspend fun current(): NetworkState = online
        override fun openNetworkSettings() = Unit
    }

    private companion object {
        // Test-only self-signed keypair for localhost/127.0.0.1 (not a secret).
        val CERT_PEM = """
            -----BEGIN CERTIFICATE-----
            MIIDJTCCAg2gAwIBAgIUc2B60u2IRRaLnYjbvNnzNeH1xm8wDQYJKoZIhvcNAQEL
            BQAwFDESMBAGA1UEAwwJbG9jYWxob3N0MB4XDTI2MTIyNDE4NDAxMVoXDTM2MTIy
            MTE4NDAxMVowFDESMBAGA1UEAwwJbG9jYWxob3N0MIIBIjANBgkqhkiG9w0BAQEF
            AAOCAQ8AMIIBCgKCAQEAuA15+pDP1vc7nq6+XV4SsAU5kyQ5tSzITS+1JgKNMnoo
            bHMSQ460aE0bCUs62Xkwic/MULYeDPsGW5yvIjRFNDsIXGPHfxWhyR5eSv8ZG/f8
            JGpeFPmzDkNiYYYzQkNE/CRemGhSAzXIg/RZL9CV02rGknn/k5p/ivIZVzFAX1lE
            k/nMGvJY3zmOO57o1SVgmLy9bBTOLaVzFaKcRZo6e3cyKUa5yISEo+GLJ0/gPpiS
            Qs1rc2dkzBGDuM2oQwmce73/Gp4UEjsrXJEhWMsyxrl1wO4gCmxXlMToKf4vPdAh
            +keb4bfSkoWkHLY2VUIN9Y41FtoLciA3RCJSnLo3rQIDAQABo28wbTAdBgNVHQ4E
            FgQUisHfrzgH1koDPszr3rMvYNx8lW8wHwYDVR0jBBgwFoAUisHfrzgH1koDPszr
            3rMvYNx8lW8wDwYDVR0TAQH/BAUwAwEB/zAaBgNVHREEEzARgglsb2NhbGhvc3SH
            BH8AAAEwDQYJKoZIhvcNAQELBQADggEBAKfTBMsfj48CwjLsd9FF5+CY9giG8fHv
            ZRL/Q/2LK7k7aSw2xRMDdXLoerX2cGKswzWLBnN/sxeQxjEhME4ykifRywd62HWE
            tJUsddfeONQ26kWHBy7QchAxQhnX5AoqA0o3fH+RQ9nokpfAkMTU6scK1+Y/86MA
            M9L/4Ct3BMbnBcxIIAVzhonlblZgfzQ5i4VDt66aQ7zODBIboUE7+AZ00ye9znRP
            sz9LWMWGpkbBRTOG+9RHhV88FVnIeIu6wGlQBmFodhxvW8rAd/IEF7l4NLCyCMw5
            3hWMwqxClSKZvsMgAd2Fh8nTOCIV2UCSwHThy5uz0c/jC74ILog7YH4=
            -----END CERTIFICATE-----
        """.trimIndent()

        val KEY_PEM = """
            -----BEGIN PRIVATE KEY-----
            MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC4DXn6kM/W9zue
            rr5dXhKwBTmTJDm1LMhNL7UmAo0yeihscxJDjrRoTRsJSzrZeTCJz8xQth4M+wZb
            nK8iNEU0OwhcY8d/FaHJHl5K/xkb9/wkal4U+bMOQ2JhhjNCQ0T8JF6YaFIDNciD
            9Fkv0JXTasaSef+Tmn+K8hlXMUBfWUST+cwa8ljfOY47nujVJWCYvL1sFM4tpXMV
            opxFmjp7dzIpRrnIhISj4YsnT+A+mJJCzWtzZ2TMEYO4zahDCZx7vf8anhQSOytc
            kSFYyzLGuXXA7iAKbFeUxOgp/i890CH6R5vht9KShaQctjZVQg31jjUW2gtyIDdE
            IlKcujetAgMBAAECggEACS6W7sKps8I6xbRXB+ZpDUH9eNM+U8ULqxodses/qwyA
            FsT43MjyRB/QoPqRUYcjvkRRH5euURx22TwsWor8BtqJFL7flX35R8TNlHU8hfIt
            sI1j6yz321bOQipFRWGAwAl6dKUDrmhQ/BBFIMcJqnXxuR3/+5eiFEb2r6xj1z3R
            c54aP1UUSdA/ofMA3IeQiaTV5tx+ZjHLISgsks9NRBqYQCZX/XfezOJfcNt3AChw
            KKW6rW84pf8GDapz3NS820LoDrNTf4u/3zwuUTxRpZi6GJImKErk/ByHpa5+MfjR
            t5njQc4RoMQ5snvpEO1ZuOs6XVL2oAIv2NOYiXkmqwKBgQD7QIup2oa3vmhvb8rR
            bfEgy6NtyQYmncCQoJgBM6uTjrEqeSU8UZbKUI31mUkEGmLp0gGwe2eW1iA/5+gV
            dLDGLzitHWXT9wEoPzIjzou4Klun23gwtkvSgRD2OJUxDi/IM72pdf6MDrf7dfBr
            eNYj1W/NsT5eNObe7eAfPkB8SwKBgQC7h9jx3iEKLN9B7+nzqCjF6Wn+vPuHcc/f
            /qEAO/Mb82aYK6QLH3qlUkGCvrKA37PQDa1xMqdH0RbOPAyQeVhaRc47MhS53zrX
            OqahWVbcS8RciNo39LcRY5s4q4RUPWfrz2rpjtDFQWC1PcPAsd9Q81/hEfVpbx2P
            YWGwDjQw5wKBgQD64lPTsqrtFUuxYr7ya0bpCY7SlHX433Mmt8WxBYhhWo3cLIYa
            +hmJQfDO+lYnq7VzZ8laEY+51Wz0gzyDGDdgXkzIyF8izjWwm5IUoS1xI5LMRWF5
            ur5xn4Fxa8TF7DWYQtozOeiIsDXU+cqtdkbWF02B5mexqD+VAZDXgdDgiwKBgDPd
            HT2/LioPQOuOe4h8kFIz/LGL+JB8BH6xgDt9WP348f3Ry/ubiCLiveV38gw8UhGP
            RtGQrbzp8cG1z8/BD5NfzOqILj09pJtTyDPFboVcmwDwhFGHZ33yq0IgBWf615va
            8HmJmumC7EkTvOi1CMrtlC299r5jEazOxOKY+wwvAoGASuEHd9sJuM06mBqNKKCd
            gNXV0tBhe7oGShvLvuPyUFHGq7GK0ysDG3exec8zyiUl4d+KHq5mw5+kwwFBwP82
            ftcK8tRAwuiaJHYrKHd2GSNTMvXBVE6ApMiTAw1EuvdNAxyk5NjQzkkdFMbQ+OrD
            tXFoGDYJ9yRricbuRQ1wT9c=
            -----END PRIVATE KEY-----
        """.trimIndent()
    }
}
