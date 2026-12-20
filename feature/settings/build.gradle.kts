plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    // AGP 9.5 provides built-in Kotlin support; no kotlin-android plugin.
}

// Settings feature (blueprint §3.3): depends only on :domain + :ui-kit
// (+ :core:foundation primitives). No :data, no other features.
android {
    namespace = "com.template.feature.settings"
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
    buildFeatures {
        compose = true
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
    // App-wide notification queue for one-shot save errors (same documented
    // presentation-infra exception as :feature:fieldsync).
    implementation(project(":core:notifications"))

    // Compose UI types come transitively (api) from :ui-kit — the single
    // component funnel enforced by verifyUiKitOnly.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.koin.androidx.compose)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
    implementation(libs.androidx.compose.ui.tooling.preview)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
