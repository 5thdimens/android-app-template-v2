plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
    // AGP 9.5 provides built-in Kotlin support; no kotlin-android plugin.
}

// Storage primitives only (blueprint §3.5): Room DB + DataStore. Repository
// orchestration lives in :data; features never see this module.
android {
    namespace = "com.template.core.persistence"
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
    // (heap raised below via tasks.withType<Test>)
    // Robolectric spike (pass 28): host-side Room tests need merged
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

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Robolectric spike (pass 28): sandbox heap for instrumented android-all.
tasks.withType<Test>().configureEach {
    maxHeapSize = "1536m"
}

dependencies {
    implementation(project(":core:foundation"))
    implementation(project(":domain"))
    // api: downstream modules (Koin wiring in :app, :data) reference Room types.
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
