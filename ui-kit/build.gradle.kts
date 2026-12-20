plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

// Golden rule: :ui-kit depends on Compose/Material3 (+Coil) only — it does
// not even need :core:foundation (verified: zero imports). No domain
// entities, no data, no OS infra beyond Compose itself.
android {
    namespace = "com.template.uikit"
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
    buildFeatures {
        compose = true
    }
    // Robolectric spike (pass 28): host-side Compose tests need merged
    // resources; sandbox heap raised for the instrumented android-all.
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

// Robolectric spike (pass 28): sandbox heap for instrumented android-all.
tasks.withType<Test>().configureEach {
    maxHeapSize = "1536m"
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    // api (not implementation): :ui-kit is the single funnel for Compose in
    // the app — consumers get every wrapped type transitively through here
    // and must not declare compose/material3/icons dependencies themselves
    // (enforced by the root verifyUiKitOnly task).
    api(libs.androidx.compose.ui)
    api(libs.androidx.compose.ui.graphics)
    api(libs.androidx.compose.foundation)
    api(libs.androidx.compose.material3)
    api(libs.androidx.compose.material.icons.core)
    // Extended icons for the Breeze field glyphs (visibility, photo_camera,
    // upload_file, water_drop, …) — exposed only through the curated
    // `Icons` enum in theme/Icons.kt, never raw MaterialIcons in features.
    api(libs.androidx.compose.material.icons.extended)
    api(libs.coil3.compose)
    // Activity-result launchers for the design-system attachment fields
    // (ImageField/FileField own their picker/camera contracts here so
    // features never reach for platform contracts directly).
    api(libs.androidx.activity.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    // Full-screen screenshots (dialog windows live outside the compose
    // root capture); used by BreezeVisualParityTest only.
    androidTestImplementation(libs.androidx.test.uiautomator)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
