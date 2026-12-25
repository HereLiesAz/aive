pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

// Dependency security floors (Guava, Jackson, BouncyCastle, ...) for every project: one script.
apply(from = "gradle/security-floors.settings.gradle.kts")

dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            // A commit of the update-maven branch, not the branch: the bytes behind a version cannot be replaced.
            // Move it together with the AzNavRail artifact versions in androidApp/build.gradle.kts.
            forRepository { maven("https://raw.githubusercontent.com/HereLiesAz/AzNavRail/cf56794f9da9baaa474482d2d96db01487f50d09/") }
            filter {
                includeModule("com.github.HereLiesAz.AzNavRail", "aznavrail-updates-compat")
                includeModule("com.github.HereLiesAz.AzNavRail", "aznavrail-updates-play-compat")
            }
        }
        google()
        mavenCentral()
        // Scoped: JitPack only serves this account's own artifacts, so every other coordinate
        // is never requested from it (an unscoped JitPack made unrelated resolutions fail on its 504s).
        maven("https://jitpack.io") {
            content { includeGroupAndSubgroups("com.github.HereLiesAz") }
        }
    }
}

rootProject.name = "aive"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":shared")
include(":providers:llm")
include(":androidApp")
include(":desktopApp")

include(":computeRelay")
include(":mcpBridge")
include(":cliApp")
