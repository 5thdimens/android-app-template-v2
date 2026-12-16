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
    (System.getenv(env) ?: keystoreProperties.getProperty(property))?.takeIf { it.isNotBlank() }

// API root for :core:remote (BuildConfig.API_BASE_URL): TEMPLATE_API_BASE_URL
// env wins, then the `apiBaseUrl` Gradle property, then a deliberately
// non-resolving placeholder so a fresh fork compiles/runs offline-first.
fun apiBaseUrl(): String {
    val raw = System.getenv("TEMPLATE_API_BASE_URL")
        ?: project.findProperty("apiBaseUrl")?.toString()
        ?: "https://example.invalid/api/"
    return raw.trim().takeIf { it.isNotBlank() } ?: "https://example.invalid/api/"
}
android {
    namespace = "com.template.app"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        applicationId = "com.template.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "API_BASE_URL", "\"${apiBaseUrl()}\"")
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
            signingConfig = signingConfigs.getByName("release")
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
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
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
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
