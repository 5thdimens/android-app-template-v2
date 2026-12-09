plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Golden rule (blueprint §1): :domain depends ONLY on :core:foundation.
kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core:foundation"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
