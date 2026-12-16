pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Auto-provisions the JDK 17 toolchain pinned by the pure-JVM modules
    // (:core:foundation, :domain) on machines that only have a newer JDK.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "android-app-template-v2"

// Step 1 modules
include(":core:foundation")
include(":domain")
include(":ui-kit")
include(":app")

// Media vertical slice (permissions / files / persistence / camera / data / feature)
include(":core:permissions")
include(":core:files")
include(":core:persistence")
include(":core:camera")
include(":core:notifications")
include(":core:clipboard")
include(":core:network")
include(":core:location")
include(":core:telemetry")
include(":core:remote")
include(":data")
include(":feature:media")
include(":feature:fieldsync")
include(":feature:settings")
