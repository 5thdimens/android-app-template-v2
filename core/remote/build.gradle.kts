plugins {
    alias(libs.plugins.android.library)
    // AGP 9.5 provides built-in Kotlin support; no kotlin-android plugin.
}

// HTTP client layer: Retrofit + OkHttp behind domain ports. Features and
// ViewModels never see this module — :data declares Retrofit API interfaces
// and repositories; this module owns the client, interceptors, error mapping
// and stream-transfer helpers. Connectivity *observation* stays in
// :core:network; this module is the first (and only) INTERNET holder.
android {
    namespace = "com.template.core.remote"
    compileSdk = 37
    compileSdkMinor = 1

    lint { abortOnError = true }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }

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
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.squareup.retrofit)
    implementation(libs.squareup.retrofit.serialization)
    implementation(libs.squareup.okhttp)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.squareup.okhttp.mockwebserver)
}
