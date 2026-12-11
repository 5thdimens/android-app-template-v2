plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    // AGP 9.5 provides built-in Kotlin support; no kotlin-android plugin.
}

// App-wide user notifications: toast (android.widget.Toast), snackbar and
// dialog queues behind one ViewModel-friendly port. Presentation
// infrastructure, like :core:camera's CameraPreview widget: features depend
// on this module (documented DAG exception, see root verifyModuleDag) so a
// ViewModel can raise a message without a Context or a screen-local host.
// Text is carried as UiText (resource id + args, or raw) — this module never
// owns feature copy. Rendering lives in :app's NotificationHost.
android {
    namespace = "com.template.core.notifications"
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
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:foundation"))
    implementation(platform(libs.androidx.compose.bom))
    // Compose runtime only (LocalNotificationCenter): no Material3 here —
    // actual snackbar/dialog rendering stays in :ui-kit via :app.
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
}
