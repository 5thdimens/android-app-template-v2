plugins {
    alias(libs.plugins.android.library)
    // AGP 9.5 provides built-in Kotlin support; no kotlin-android plugin.
}

// Implements :core:foundation ClipboardPort against the platform
// ClipboardManager. No Compose, no permissions (clipboard access needs
// none) — features/ViewModels depend on the foundation port only.
android {
    namespace = "com.template.core.clipboard"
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
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
}
