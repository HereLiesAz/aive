import java.lang.module.ModuleFinder
import aive.build.BrandAssets
import org.gradle.api.tasks.Exec
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(projects.shared)
    implementation(projects.providers.llm)
    implementation(compose.desktop.currentOs)
    implementation(libs.ktor.client.cio)
    // Optional local workflow planner: ONNX inference, HF tokenizer, and the model archive format.
    if (System.getProperty("os.name").lowercase().contains("mac")) {
        implementation(libs.onnxruntime)
    } else {
        implementation(libs.onnxruntime.gpu)
    }
    // LiteRT-LM small-task runtime; the jar bundles natives for Windows x64, macOS arm64, Linux x64 and arm64.
    implementation(libs.litertlm.jvm)
    implementation(libs.djl.huggingface.tokenizers)
    implementation(libs.commons.compress)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.ktor.client.mock)
}

kotlin {
    jvmToolchain(21)
}

val brandSourceLogo = rootProject.layout.projectDirectory.file("branding/aive_logo.png")
val generatedDesktopBrandDir = layout.buildDirectory.dir("generated/brand/desktop")
val generateDesktopBrandAssets = tasks.register("generateDesktopBrandAssets") {
    inputs.files(brandSourceLogo)
    outputs.dir(generatedDesktopBrandDir)
    doLast {
        // Start clean so assets dropped from the pipeline never linger.
        generatedDesktopBrandDir.get().asFile.deleteRecursively()
        val outputDir = generatedDesktopBrandDir.get().asFile
        BrandAssets.generateDesktop(
            source = brandSourceLogo.asFile,
            outputDir = outputDir,
        )
    }
}

val bitcosManifest = rootProject.layout.projectDirectory.file("native/bitcos/Cargo.toml")
val bitcosSources = rootProject.layout.projectDirectory.dir("native/bitcos/src")
val bitcosNativeLibraryName = System.mapLibraryName("aive_bitcos")
val generatedDesktopBitcosNativeDir = layout.buildDirectory.dir("generated/bitcos/desktop")
val buildDesktopBitcosNative = tasks.register<Exec>("buildDesktopBitcosNative") {
    group = "build"
    description = "Builds and stages the Rust BITCOS runtime for the current desktop OS."
    inputs.file(bitcosManifest)
    inputs.file(bitcosManifest.asFile.resolveSibling("Cargo.lock"))
    inputs.dir(bitcosSources)
    outputs.file(generatedDesktopBitcosNativeDir.map { it.file("bitcos/$bitcosNativeLibraryName") })
    commandLine(
        "cargo",
        "build",
        "--release",
        "--locked",
        "--manifest-path", bitcosManifest.asFile.absolutePath,
    )
    // Where cargo writes: CARGO_TARGET_DIR (relative to the task's working directory) when set, else the crate's own target.
    val targetDir = System.getenv("CARGO_TARGET_DIR")?.let { workingDir.resolve(it) }
        ?: bitcosManifest.asFile.resolveSibling("target")
    doLast {
        val source = targetDir.resolve("release/$bitcosNativeLibraryName")
        check(source.isFile) { "Rust BITCOS library was not produced at ${source.absolutePath}" }
        val destination = generatedDesktopBitcosNativeDir.get().file("bitcos/$bitcosNativeLibraryName").asFile
        destination.parentFile.mkdirs()
        source.copyTo(destination, overwrite = true)
    }
}

sourceSets {
    main {
        resources.srcDir(generatedDesktopBrandDir)
        resources.srcDir(generatedDesktopBitcosNativeDir)
    }
}

tasks.processResources {
    dependsOn(generateDesktopBrandAssets, buildDesktopBitcosNative)
}

tasks.matching {
    it.name.startsWith("package") ||
        it.name == "createDistributable" ||
        it.name == "runDistributable"
}.configureEach {
    dependsOn(generateDesktopBrandAssets, buildDesktopBitcosNative)
}

val appVersionName = providers.gradleProperty("app.versionName").get()
val appVersionComponents = appVersionName.split('.')
require(appVersionComponents.size == 4 && appVersionComponents.all { it.toIntOrNull() != null }) {
    "app.versionName must use MAJOR.MINOR.PATCH.BUILD"
}
// Native package formats require a three-part numeric version. Encode the public major/minor
// release line plus CI's globally increasing build number so every installer version is monotonic
// even when multiple builds share one patch version. A constant native major of 1 also satisfies
// macOS without inventing a fake public 2.x version when The Aive reaches 1.x.
val publicMajor = appVersionComponents[0].toInt()
val publicMinor = appVersionComponents[1].toInt()
val buildNumber = appVersionComponents[3].toInt()
// The middle part is MAJOR * 200 + MINOR: monotonic and never shared by two release lines (0.101 -> 101, 1.0 -> 200). An installer
// field holds at most 255 (Windows MSI, macOS), so MAJOR 0 allows MINOR up to 199 and MAJOR 1 up to 55.
val nativeMiddle = publicMajor * 200 + publicMinor
require(publicMajor in 0..1 && publicMinor in 0..199 && nativeMiddle <= 255) {
    "Native package version encoding is MAJOR * 200 + MINOR and must be at most 255 (0.199 or 1.55 at most): $publicMajor.$publicMinor does not fit"
}
require(buildNumber in 0..65535) {
    "Native package build component must fit package-manager limits (0..65535)"
}
val nativePackageVersion = "1.$nativeMiddle.$buildNumber"

compose.desktop {
    application {
        mainClass = "com.hereliesaz.geministrator.DesktopLauncherKt"
        // The client ids account sign-in needs (gradle.properties); blank leaves a Source with its key only, and no Google sign-in.
        // Google issues a secret with a "Desktop app" client; it is given to the build and never written in the repository.
        listOf(
            "aive.huggingfaceOAuthClientId",
            "aive.pollinationsOAuthClientId",
            "aive.googleOAuthDesktopClientId",
            "aive.googleOAuthDesktopClientSecret",
        ).forEach { name ->
            providers.gradleProperty(name).orNull?.takeIf { it.isNotBlank() }?.let { jvmArgs += "-D$name=$it" }
        }

        nativeDistributions {
            targetFormats(TargetFormat.Deb, TargetFormat.Dmg, TargetFormat.Msi)
            packageName = "TheAive"
            packageVersion = nativePackageVersion
            description = "The Aive — agentic workflow orchestration"
            copyright = "© 2026 HereLiesAz"
            // Every module of the JDK but its developer tools, none of which the app runs. A list of what
            // to leave out: a hand-kept list of what to keep missed java.sql (DriverManager) and the
            // installed app could not start its JVM. jlink still adds whatever a kept module requires.
            val developerTools = setOf(
                "jdk.compiler", "jdk.editpad", "jdk.hotspot.agent", "jdk.javadoc", "jdk.jconsole", "jdk.jdeps",
                "jdk.jdi", "jdk.jlink", "jdk.jpackage", "jdk.jshell", "jdk.jstatd",
            )
            modules(
                *ModuleFinder.ofSystem().findAll().map { it.descriptor().name() }
                    .filter { it !in developerTools }.sorted().toTypedArray(),
            )

            linux {
                iconFile.set(generatedDesktopBrandDir.get().file("aive-icon-color.png").asFile)
            }
            macOS {
                iconFile.set(generatedDesktopBrandDir.get().file("aive-icon.icns").asFile)
            }
            windows {
                iconFile.set(generatedDesktopBrandDir.get().file("aive-icon.ico").asFile)
                menuGroup = "The Aive"
                upgradeUuid = "e1d4b3c2-5f6a-4b8e-9d7c-0a1b2c3d4e5f"
            }
        }
    }
}

// Windows installer. Compose's packageMsi cannot override jpackage's WiX template, and the stock template
// derives the ProductCode from vendor+name+version, so a rebuilt installer with the same version fails with
// "Another version of this product is already installed" (error 1638). This task runs jpackage itself on
// the built app image with packaging/windows/main.wxs (fresh ProductCode per build, same-version upgrade),
// and packageMsi is routed through it so `./gradlew packageMsi` and CI keep working unchanged.
val packageMsiReinstallable by tasks.registering(Exec::class) {
    group = "compose desktop"
    description = "Builds the Windows MSI so that installing over the same version replaces it."
    onlyIf { System.getProperty("os.name").startsWith("Windows") }
    dependsOn("createDistributable")

    val appImage = layout.buildDirectory.dir("compose/binaries/main/app/TheAive")
    val msiDir = layout.buildDirectory.dir("compose/binaries/main/msi")
    val template = layout.projectDirectory.dir("packaging/windows")
    val icon = generatedDesktopBrandDir.map { it.file("aive-icon.ico") }
    inputs.dir(template)

    doFirst { msiDir.get().asFile.mkdirs() }
    executable = File(System.getProperty("java.home"), "bin/jpackage.exe").path
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "--type", "msi",
                "--app-image", appImage.get().asFile.path,
                "--dest", msiDir.get().asFile.path,
                "--name", "TheAive",
                "--app-version", nativePackageVersion,
                "--description", "The Aive — agentic workflow orchestration",
                "--copyright", "© 2026 HereLiesAz",
                "--icon", icon.get().asFile.path,
                "--win-upgrade-uuid", "e1d4b3c2-5f6a-4b8e-9d7c-0a1b2c3d4e5f",
                "--resource-dir", template.asFile.path,
            )
        },
    )
}
tasks.matching { it.name == "packageMsi" }.configureEach {
    enabled = false
    dependsOn(packageMsiReinstallable)
}

// Name each test as it starts, so a run that hangs past the CI step limit says which test it was in; assertion messages in full.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    testLogging {
        events("started", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
