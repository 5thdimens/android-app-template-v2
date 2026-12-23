package com.template.core.remote.errors

import com.template.core.foundation.error.AppError
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class NetworkErrorMapperTest {

    private fun httpError(status: Int, endpoint: String? = null): AppError.Network =
        NetworkErrorMapper.fromHttpException(
            HttpException(Response.error<Any>(status, ByteArray(0).toOkHttpBody())),
            endpoint,
        )

    private fun ByteArray.toOkHttpBody() =
        toResponseBody("text/plain".toMediaType())

    @Test
    fun http5xx_isRetryable_http4xxIsNot() {
        assertTrue(httpError(500).isRetryable)
        assertTrue(httpError(502).isRetryable)
        assertTrue(httpError(503).isRetryable)
        assertTrue(httpError(429).isRetryable)
        assertTrue(httpError(408).isRetryable)
        assertFalse(httpError(404).isRetryable)
        assertFalse(httpError(401).isRetryable)
        assertFalse(httpError(400).isRetryable)
    }

    @Test
    fun httpError_carriesStatusAndFixedMessage() {
        val error = httpError(503)
        assertEquals("ERR_HTTP_503", error.code)
        assertEquals("HTTP 503", error.message)
        assertEquals(503, error.httpStatus)
    }

    @Test
    fun transportFailures_mapToStableCodes() {
        val timeout = NetworkErrorMapper.fromThrowable(SocketTimeoutException("slow"))
        assertEquals("ERR_NETWORK_TIMEOUT", timeout.code)
        assertTrue(timeout.isRetryable)

        val dns = NetworkErrorMapper.fromThrowable(UnknownHostException("api.internal"))
        assertEquals("ERR_NETWORK_DNS", dns.code)
        assertTrue(dns.isRetryable)

        val tls = NetworkErrorMapper.fromThrowable(SSLHandshakeException("bad cert for h"))
        assertEquals("ERR_NETWORK_TLS", tls.code)
        assertFalse(tls.isRetryable)
    }

    @Test
    fun ioMessage_neverLeaksRawText() {
        val error = NetworkErrorMapper.fromThrowable(
            IOException("failed at /data/user/0/com.template.app/files/x"),
        )
        assertEquals("ERR_NETWORK_IO", error.code)
        assertEquals("IOException", error.message)
        assertFalse(error.message.contains("/data/"))
    }

    @Test
    fun serializationAndBadRequest_areNotRetryable() {
        val ser = NetworkErrorMapper.fromThrowable(SerializationException("bad json at $"))
        assertEquals("ERR_NETWORK_SERIALIZATION", ser.code)
        assertFalse(ser.isRetryable)

        val bad = NetworkErrorMapper.fromThrowable(IllegalArgumentException("nope"))
        assertEquals("ERR_NETWORK_REQUEST", bad.code)
        assertFalse(bad.isRetryable)
    }

    @Test
    fun cancellation_propagatesNeverMaps() {
        try {
            NetworkErrorMapper.fromThrowable(CancellationException("stop"))
            fail("CancellationException must propagate")
        } catch (expected: CancellationException) {
            // expected
        }
    }

    @Test
    fun sanitizeEndpoint_stripsSchemeHostUserinfoQueryAndFragment() {
        assertEquals(
            "/api/files",
            NetworkErrorMapper.sanitizeEndpoint(
                "https://user:pw@api.example.com/api/files?sig=SECRET&x=1#frag",
            ),
        )
        assertEquals("/health", NetworkErrorMapper.sanitizeEndpoint("/health?debug=1"))
        assertEquals("files", NetworkErrorMapper.sanitizeEndpoint("files"))
    }

    @Test
    fun sanitizeEndpoint_emptyPathUrl_neverLeaksHostOrUserinfo() {
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https://user:pw@api.example.com"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https://user:pw@api.example.com?x=1"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https://user:pw@api.example.com#frag"))
        assertEquals(
            "/path",
            NetworkErrorMapper.sanitizeEndpoint("https://user:pw@api.example.com/path?x=1"),
        )
        // URI-invalid fallback (space in path) still strips authority.
        assertEquals(
            "/api path",
            NetworkErrorMapper.sanitizeEndpoint("https://user:pw@api.example.com/api path?x=1"),
        )
    }

    @Test
    fun sanitizeEndpoint_malformedProtocolRelativeUrl_stripsAuthority() {
        // URI-invalid (space in path) protocol-relative URL: the fallback
        // must not leak userinfo/host as if it were a path.
        assertEquals(
            "/api path",
            NetworkErrorMapper.sanitizeEndpoint("//user:pw@api.example.com/api path?x=1"),
        )
        assertNull(NetworkErrorMapper.sanitizeEndpoint("//user:pw@api.example.com"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("//user:pw@api.example.com bad"))
    }

    @Test
    fun sanitizeEndpoint_extraLeadingSlashes_neverTreatsAuthorityAsPath() {
        val valid = listOf(
            "https:///user:pw@api.example.com/api?x=1",
            "https:////user:pw@api.example.com/api?x=1",
            "///user:pw@api.example.com/api?x=1",
            "////user:pw@api.example.com/api?x=1",
        )
        for (raw in valid) {
            val parsed = raw.toHttpUrlOrNull() ?: "http:$raw".toHttpUrlOrNull()
            assertEquals("OkHttp oracle for $raw", "/api", parsed?.encodedPath)
            val sanitized = NetworkErrorMapper.sanitizeEndpoint(raw)
            assertEquals("OkHttp path for $raw", parsed?.encodedPath, sanitized)
            assertFalse(sanitized!!.contains("user:pw"))
            assertFalse(sanitized.contains("api.example.com"))
        }

        val malformed = listOf(
            "https:///user:pw@api.example.com/api path?x=1" to "/api path",
            "///user:pw@api.example.com/api path?x=1" to "/api path",
            "https:///user:pw@api.example.com:99999/api" to "/api",
            "///user:pw@api.example.com:99999/api" to "/api",
        )
        for ((raw, expected) in malformed) {
            val sanitized = NetworkErrorMapper.sanitizeEndpoint(raw)
            assertEquals("fallback path for $raw", expected, sanitized)
            assertFalse(sanitized!!.contains("user:pw"))
            assertFalse(sanitized.contains("api.example.com"))
        }
    }

    @Test
    fun sanitizeEndpoint_singleSlashSchemeAndBackslashRelative_neverLeakAuthority() {
        val cases = listOf(
            "https:/user:pw@api.example.com/api?x=1" to "/api",
            "https:/user:pw@api.example.com/api path?x=1" to "/api path",
            "https:/user:pw@api.example.com:99999/api" to "/api",
            "ftp:/user:pw@api.example.com/api?x=1" to "/api",
            "ftp:/user:pw@api.example.com:99999/api" to "/api",
            "ftp:/api.example.com/api?x=1" to "/api",
            "ftp:/api.example.com:abc/api" to "/api",
            "ws:/user:pw@api.example.com/api?x=1" to "/api",
            "/\\user:pw@api.example.com/api?x=1" to "/api",
            "\\/user:pw@api.example.com/api?x=1" to "/api",
            "\\\\user:pw@api.example.com/api?x=1" to "/api",
        )
        for ((raw, expected) in cases) {
            val sanitized = NetworkErrorMapper.sanitizeEndpoint(raw)
            assertEquals("sanitized path for $raw", expected, sanitized)
            assertFalse(sanitized!!.contains("user:pw"))
            assertFalse(sanitized.contains("api.example.com"))
        }
        assertEquals(
            "ordinary single-slash scheme paths must survive",
            "/path/to",
            NetworkErrorMapper.sanitizeEndpoint("custom:/path/to"),
        )
        assertEquals(
            "a colon inside an ordinary path segment is not a port",
            "/v1:beta/items",
            NetworkErrorMapper.sanitizeEndpoint("custom:/v1:beta/items"),
        )
        assertEquals(
            "a numeric-looking path segment is still a path",
            "/v1:2/items",
            NetworkErrorMapper.sanitizeEndpoint("custom:/v1:2/items"),
        )
    }

    @Test
    fun sanitizeEndpoint_backslashesInsideAuthority_neverLeakAuthorityRemainder() {
        val cases = listOf(
            "https://user\\:pw@api.example.com/api?x=1" to "/api",
            "https://user\\@api.example.com/api?x=1" to "/api",
            "https://user:pw\\@api.example.com/api?x=1" to "/api",
            "https://api\\example.com/api?x=1" to "/api",
            "https://user\\:pw@api.example.com/api path?x=1" to "/api path",
        )
        for ((index, pair) in cases.withIndex()) {
            val (raw, expected) = pair
            val sanitized = NetworkErrorMapper.sanitizeEndpoint(raw)
            assertEquals("sanitized path for case $index", expected, sanitized)
            assertFalse(sanitized!!.contains("user"))
            assertFalse(sanitized.contains("pw"))
            assertFalse(sanitized.contains("api.example.com"))
            assertFalse(sanitized.contains("example.com"))
        }
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https://user\\:pw@api.example.com"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https://api\\example.com"))
    }

    @Test
    fun sanitizeEndpoint_whitespaceBeforeAuthoritySlashes_neverLeaksAuthority() {
        val cases = listOf(
            "https: //user:pw@api.example.com/api?x=1" to "/api",
            "https:/ /user:pw@api.example.com/api?x=1" to "/api",
            "https:  / /user:pw@api.example.com/api path?x=1" to "/api path",
            "https:\t//user:pw@api.example.com/api?x=1" to "/api",
            "// /user:pw@api.example.com/api?x=1" to "/api",
            "//\t/user:pw@api.example.com/api?x=1" to "/api",
        )
        for ((raw, expected) in cases) {
            val sanitized = NetworkErrorMapper.sanitizeEndpoint(raw)
            assertEquals("sanitized path for $raw", expected, sanitized)
            assertFalse(sanitized!!.contains("user:pw"))
            assertFalse(sanitized.contains("api.example.com"))
        }
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https: //user:pw@api.example.com"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("// /user:pw@api.example.com"))
    }

    @Test
    fun sanitizeEndpoint_nonWhitespaceControlCharactersBeforeAuthority_neverLeakAuthority() {
        val cases = listOf(
            "https:\u0000//user:pw@api.example.com/api?x=1" to "/api",
            "https:\u0000/user:pw@api.example.com/api?x=1" to "/api",
            "https:\u0007//user:pw@api.example.com/api path?x=1" to "/api path",
            "https:\u007F//user:pw@api.example.com/api?x=1" to "/api",
            "//\u0000/user:pw@api.example.com/api?x=1" to "/api",
            "//\u0001//user:pw@api.example.com/api?x=1" to "/api",
        )
        for ((index, pair) in cases.withIndex()) {
            val (raw, expected) = pair
            val sanitized = NetworkErrorMapper.sanitizeEndpoint(raw)
            assertEquals("sanitized path for case $index", expected, sanitized)
            assertFalse(sanitized!!.contains("user:pw"))
            assertFalse(sanitized.contains("api.example.com"))
        }
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https:\u0000//user:pw@api.example.com"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("//\u0000/user:pw@api.example.com"))
    }

    @Test
    fun sanitizeEndpoint_blankIsNullAndLongPathsTruncate() {
        assertNull(NetworkErrorMapper.sanitizeEndpoint(null))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("  "))
        val long = "/" + "a".repeat(300)
        assertEquals(128, NetworkErrorMapper.sanitizeEndpoint(long)!!.length)
    }

    @Test
    fun sanitizeEndpoint_rejectsRawControlCharacters_neverAllowsLogForging() {
        assertNull(NetworkErrorMapper.sanitizeEndpoint("/files/ok\nforged line"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("/files/ok\rforged"))
        assertNull(NetworkErrorMapper.sanitizeEndpoint("https://user:pw@host/a\tb?x=1"))
        // Encoded newlines stay encoded (existing contract) and are safe.
        assertEquals(
            "/files/%0Aok",
            NetworkErrorMapper.sanitizeEndpoint("https://host/files/%0Aok"),
        )
    }

    @Test
    fun sanitizeEndpoint_encodedDelimitersStayEncodedNeverDecodeIntoStructure() {
        // Encoded '?' must not decode into a query delimiter (secret forging).
        assertEquals(
            "/files/%3Fsig%3DSECRET",
            NetworkErrorMapper.sanitizeEndpoint("https://api.example.com/files/%3Fsig%3DSECRET"),
        )
        // Encoded '#' must not decode into a fragment delimiter.
        assertEquals(
            "/a%23b",
            NetworkErrorMapper.sanitizeEndpoint("https://api.example.com/a%23b"),
        )
        // Encoded newline must not decode into a log-forging line break.
        val newline = NetworkErrorMapper.sanitizeEndpoint("https://api.example.com/a%0Ab%0AC-forged:x")
        assertEquals("/a%0Ab%0AC-forged:x", newline)
        assertFalse(newline!!.contains('\n'))
        assertFalse(newline.contains('\r'))
        // A real query/fragment is still stripped while encoded path
        // delimiters survive untouched.
        assertEquals(
            "/files/%3Fsig%3Dx",
            NetworkErrorMapper.sanitizeEndpoint("https://api.example.com/files/%3Fsig%3Dx?real=1#frag"),
        )
        // No decoded delimiter may appear in the result.
        val mixed = NetworkErrorMapper.sanitizeEndpoint("https://api.example.com/a%3Fb%23c%0Ad")
        assertEquals("/a%3Fb%23c%0Ad", mixed)
        assertFalse(mixed!!.contains('?'))
        assertFalse(mixed.contains('#'))
        assertFalse(mixed.contains('\n'))
    }

    @Test
    fun httpError_derivedEndpointKeepsEncodedDelimitersEncoded() {
        // Endpoint derived from the failing request's own (encoded) path must
        // not decode %3F/%0A into query structure or newlines either.
        val raw = okhttp3.Response.Builder()
            .request(okhttp3.Request.Builder().url("https://api.example.com/a%3Fb%0Ac").build())
            .protocol(okhttp3.Protocol.HTTP_1_1)
            .code(500)
            .message("server error")
            .body("down".toResponseBody("text/plain".toMediaType()))
            .build()

        val error = NetworkErrorMapper.fromHttpException(
            HttpException(
                Response.error<Any>("down".toResponseBody("text/plain".toMediaType()), raw),
            ),
        )

        assertEquals("/a%3Fb%0Ac", error.endpoint)
        assertFalse(error.endpoint!!.contains('?'))
        assertFalse(error.endpoint!!.contains('\n'))
    }

    @Test
    fun isRetryableStatus_matchesMapperTable() {
        assertTrue(NetworkErrorMapper.isRetryableStatus(500))
        assertTrue(NetworkErrorMapper.isRetryableStatus(599))
        assertFalse(NetworkErrorMapper.isRetryableStatus(600))
        assertFalse(NetworkErrorMapper.isRetryableStatus(200))
    }
}
