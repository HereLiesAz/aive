import aive.build.NativeCore
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.kotlinSerialization)
}

/** Puts the Rust native core that :androidApp builds where the device test's APK takes its libraries from. */
abstract class StageAndroidNativeCore : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val from: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val into: DirectoryProperty

    @get:javax.inject.Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun stage() {
        files.sync { from(this@StageAndroidNativeCore.from); into(this@StageAndroidNativeCore.into) }
    }
}

val stageAndroidNativeCore = tasks.register<StageAndroidNativeCore>("stageAndroidNativeCore") {
    dependsOn(":androidApp:buildAndroidAiveFfiNative")
    from.from(project(":androidApp").layout.buildDirectory.dir("generated/aive-ffi/jniLibs"))
}

// The app packages the native core itself; this module's device test is an APK of its own (docs/NATIVE-LIBRARIES.md).
androidComponents {
    onVariants { variant ->
        variant.deviceTests.values.forEach { it.sources.jniLibs?.addGeneratedSourceDirectory(stageAndroidNativeCore, StageAndroidNativeCore::into) }
    }
}

kotlin {
    androidLibrary {
        namespace = "com.hereliesaz.geministrator.providers.llm"
        // Compose 1.13 libraries require API 37.1; the catalog holds the major and the minor level (same form as androidApp).
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
        // Host (JVM) unit tests run the common test tree on the Android target too, so CI
        // checks the providers against the Android build, not just desktop/web.
        withHostTest {}
        // On-device (instrumented) tests share the common test tree, so the opt-in live
        // acceptance test can run on an Android device or emulator.
        withDeviceTestBuilder {
            sourceSetTreeName = "test"
        }.configure {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        }
        // The device test is an APK, so it needs what androidApp's packaging leaves out: DJL's desktop natives, and the file of one name
        // that each of the four Endive jars has at its root, which fails the merge.
        packaging {
            resources.excludes += "native/lib/**"
            resources.excludes += "THIRD-PARTY.txt"
        }
    }

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(projects.shared)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.content.negotiation)
            implementation(libs.ktor.serialization.kotlinx.json)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            implementation(libs.multiplatform.settings.no.arg)
            implementation(libs.multiplatform.settings.test)
        }

        named("androidDeviceTest") {
            dependencies {
                implementation(libs.androidx.test.runner)
            }
        }

        // The host tests run the Rust native core on the JVM: the JNA jar carries libjnidispatch (the shared AAR has only Android ABIs)
        // and jna.library.path (set on the test task below) points at the libaive_ffi that :shared:buildAiveFfiHost stages (docs/NATIVE-LIBRARIES.md).
        named("androidHostTest") {
            dependencies {
                runtimeOnly(libs.jna)
            }
        }

        named("androidMain") {
            dependencies {
                implementation(libs.ktor.client.cio)
            }
        }

        named("desktopMain") {
            dependencies {
                implementation(libs.ktor.client.cio)
            }
        }
    }
}

// The opt-in live acceptance test reads its settings from the environment, which Gradle does not
// track. A live run must really run: never reuse an up-to-date or cached result for it.
val liveRuntimeVerification = providers.environmentVariable("AIVE_LIVE_RUNTIME_VERIFICATION").orElse("")
tasks.withType<AbstractTestTask>().configureEach {
    inputs.property("aiveLiveRuntimeVerification", liveRuntimeVerification)
    outputs.upToDateWhen { liveRuntimeVerification.get() != "1" }
    outputs.cacheIf { liveRuntimeVerification.get() != "1" }
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    if (name == "testAndroidHostTest") {
        dependsOn(":shared:buildAiveFfiHost")
        systemProperty("jna.library.path", project(":shared").layout.buildDirectory.dir("generated/aive-ffi/host/${NativeCore.jnaResourcePrefix()}").get().asFile.absolutePath)
    }
}
