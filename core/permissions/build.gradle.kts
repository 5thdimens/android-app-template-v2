plugins {
    alias(libs.plugins.android.library)
    // AGP 9.5 provides built-in Kotlin support; org.jetbrains.kotlin.android
    // must NOT be applied. Compose modules add libs.plugins.kotlin.compose.
}

// Implements :domain PermissionPort against Android runtime permissions.
// Emits status only — the system dialog is driven by feature UI launchers.
android {
    namespace = "com.template.core.permissions"
    compileSdk = 37
    compileSdkMinor = 1

    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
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
    androidTestImplementation(libs.androidx.espresso.core)
}
