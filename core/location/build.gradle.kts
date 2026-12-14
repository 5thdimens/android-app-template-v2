plugins {
    alias(libs.plugins.android.library)
    // AGP 9.5 provides built-in Kotlin support; no kotlin-android plugin.
}

// Implements :domain LocationPort against the platform LocationManager.
// Foreground only: no background-location permission, no foreground service,
// nothing persisted. Runtime permission *status* flows through
// :core:permissions; the system dialog stays feature-owned (like Camera).
android {
    namespace = "com.template.core.location"
    compileSdk = 37
    compileSdkMinor = 1

    lint { abortOnError = true }

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
