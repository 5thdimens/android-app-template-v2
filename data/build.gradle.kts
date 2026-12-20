plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.serialization)
    // AGP 9.5 provides built-in Kotlin support; no kotlin-android plugin.
}

// Implements :domain repository ports. Orchestrates :core:files (private
// bytes) + :core:persistence (Room metadata) so rows and files stay
// consistent. Features never depend on this module.
android {
    namespace = "com.template.data"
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
    implementation(project(":core:persistence"))
    // Remote file transfer (:data/remote): Retrofit API interfaces + DTOs
    // over the :core:remote client. Features never see either module.
    implementation(project(":core:remote"))
    implementation(libs.squareup.retrofit)
    implementation(libs.squareup.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(project(":core:files"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.squareup.okhttp.mockwebserver)
    // On-device mock backend (RemoteFileRepositoryDeviceTest) — loopback
    // MockWebServer inside the instrumentation process; test-only.
}
