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

// The bisociation engine (com.hereliesaz:otherwise) is built from source: the external/otherwise submodule,
// pinned by commit. Clone with --recurse-submodules, or run `git submodule update --init`.
// Engine code only: its -data package (SWOW, CC BY-NC-ND) is excluded in shared/build.gradle.kts.
includeBuild("external/otherwise/kotlin")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":shared")
include(":providers:llm")
include(":androidApp")
include(":desktopApp")
include(":webApp")

include(":computeRelay")
include(":mcpBridge")
include(":cliApp")
