import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// :app is the Composition Root (blueprint §1): the ONLY module that sees
// :domain ports AND their :core:* / :data implementations, and wires DI.

// Release signing credentials are read from env vars
// (TEMPLATE_KEYSTORE / TEMPLATE_KEYSTORE_PASSWORD / TEMPLATE_KEY_ALIAS /
// TEMPLATE_KEY_PASSWORD) or a gitignored root key.properties. Without them
// the release build stays unsigned (assembleRelease still succeeds; signing
// is required only for distribution). NEVER commit the keystore/properties.
val keystoreProperties = Properties().apply {
    val f = rootProject.file("key.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(property: String, env: String): String? =
    // A blank env var (direnv/shell profiles, CI staging of a missing
    // secret) must not shadow a valid key.properties value.
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: keystoreProperties.getProperty(property)?.takeIf { it.isNotBlank() }

// API root for :core:remote (BuildConfig.API_BASE_URL): TEMPLATE_API_BASE_URL
// env wins, then the `apiBaseUrl` Gradle property, then a deliberately
// non-resolving placeholder so a fresh fork compiles/runs offline-first.
fun apiBaseUrl(): String {
    val raw = System.getenv("TEMPLATE_API_BASE_URL")?.takeIf { it.isNotBlank() }
        ?: project.findProperty("apiBaseUrl")?.toString()
        ?: "https://example.invalid/api/"
    val trimmed = raw.trim().takeIf { it.isNotBlank() } ?: "https://example.invalid/api/"
    // RemoteConfig requires a trailing slash (Retrofit base-url contract).
    return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
}

/** Quotes an arbitrary value as a Java string literal for BuildConfig. */
fun buildConfigString(value: String): String = buildString {
    append('"')
    value.forEach { char ->
        when (char) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            else -> if (char < ' ') {
                append("\\u")
                append(char.code.toString(16).padStart(4, '0'))
            } else {
                append(char)
            }
        }
    }
    append('"')
}

android {
    namespace = "com.template.app"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.template.app"
        minSdk = 26
        targetSdk = 37
        // CI-derived versioning: run_number*100 + run_attempt stays
        // monotonic across re-runs of the same workflow (re-runs keep
        // run_number and bump run_attempt — run_number alone would
        // collide with an already-uploaded build). Forks restart the
        // counter; bump the base there. Local builds default to 1.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()?.let { run ->
            run * 100 + (System.getenv("GITHUB_RUN_ATTEMPT")?.toIntOrNull() ?: 1)
        } ?: 1
        versionName = System.getenv("TEMPLATE_VERSION_NAME") ?: "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "API_BASE_URL", buildConfigString(apiBaseUrl()))
    }

    signingConfigs {
        create("release") {
            val storeFilePath = signingValue("storeFile", "TEMPLATE_KEYSTORE")
            if (storeFilePath != null) {
                storeFile = file(storeFilePath)
                storePassword = signingValue("storePassword", "TEMPLATE_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "TEMPLATE_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "TEMPLATE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Without COMPLETE credentials the release build stays unsigned
            // (local smoke builds) instead of failing validateSigningRelease
            // mid-packaging on blank passwords. The release pipeline gates
            // on verifyReleaseSigning below, which requires all four.
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storeFile?.isFile == true &&
                !releaseSigning.storePassword.isNullOrBlank() &&
                !releaseSigning.keyAlias.isNullOrBlank() &&
                !releaseSigning.keyPassword.isNullOrBlank()
            ) {
                signingConfig = releaseSigning
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    lint { abortOnError = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Robolectric port (pass 28): host-side tests need merged resources.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

val releaseSigningConfig = android.signingConfigs.getByName("release")
val missingReleaseSigning = buildList {
    if (releaseSigningConfig.storeFile?.isFile != true) {
        add("readable storeFile / TEMPLATE_KEYSTORE")
    }
    if (releaseSigningConfig.storePassword.isNullOrBlank()) {
        add("storePassword / TEMPLATE_KEYSTORE_PASSWORD")
    }
    if (releaseSigningConfig.keyAlias.isNullOrBlank()) add("keyAlias / TEMPLATE_KEY_ALIAS")
    if (releaseSigningConfig.keyPassword.isNullOrBlank()) {
        add("keyPassword / TEMPLATE_KEY_PASSWORD")
    }
}

tasks.register("verifyReleaseSigning") {
    group = "verification"
    description = "Fails when release signing credentials or the release API URL are incomplete."
    notCompatibleWithConfigurationCache("Reads env/signing configuration captured from the build script at execution time.")
    doLast {
        check(missingReleaseSigning.isEmpty()) {
            "Release signing is not configured: ${missingReleaseSigning.joinToString()}. " +
                "Provide the TEMPLATE_* environment variables or a gitignored key.properties."
        }
        // A release build must never ship against the offline placeholder:
        // every remote call would fail at runtime on a non-resolving host.
        val url = apiBaseUrl()
        val urlLower = url.lowercase()
        check(urlLower.startsWith("https://") && !urlLower.contains(".invalid")) {
            "Release API URL is not a real https endpoint: $url. " +
                "Set TEMPLATE_API_BASE_URL (or -PapiBaseUrl=...) for release builds."
        }
    }
}

// When release credentials are configured (CI tag jobs, local key.properties),
// assembleRelease must pass the gate above — a signed build against the
// placeholder URL can never slip through. Credential-less local smoke builds
// stay unsigned and ungated (CI's verify job covers the pipeline path).
if (signingValue("storeFile", "TEMPLATE_KEYSTORE") != null) {
    // assembleRelease AND bundleRelease (the AAB Play requires):
    // gating only the APK would leave the store artifact ungated.
    tasks.matching { it.name == "assembleRelease" || it.name == "bundleRelease" }
        .configureEach {
            dependsOn("verifyReleaseSigning")
        }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Robolectric port (pass 28): sandbox heap for instrumented android-all.
tasks.withType<Test>().configureEach {
    maxHeapSize = "1536m"
}

dependencies {
    implementation(project(":core:foundation"))
    implementation(project(":domain"))
    implementation(project(":ui-kit"))
    implementation(project(":core:permissions"))
    implementation(project(":core:files"))
    implementation(project(":core:persistence"))
    implementation(project(":core:camera"))
    implementation(project(":core:notifications"))
    implementation(project(":core:clipboard"))
    implementation(project(":core:network"))
    implementation(project(":core:location"))
    implementation(project(":core:telemetry"))
    implementation(project(":core:remote"))
    implementation(project(":data"))
    implementation(project(":feature:media"))
    implementation(project(":feature:fieldsync"))
    implementation(project(":feature:settings"))

    // Compose UI types come transitively (api) from :ui-kit — the single
    // component funnel enforced by verifyUiKitOnly. No direct material3/ui here.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    // HTTP client types for DI bindings (:core:remote keeps them
    // `implementation`, so the composition root declares them itself).
    implementation(libs.squareup.retrofit)
    implementation(libs.squareup.okhttp)

    // DI (composition root only) + Navigation3 host
    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
