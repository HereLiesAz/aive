plugins {
    alias(libs.plugins.kotlinJvm)
    application
}

// A headless client of the existing control API and MCP tool descriptors, not a second engine.
dependencies {
    implementation(projects.mcpBridge)
    implementation(projects.shared)
    implementation(projects.providers.llm)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    // The memory layer persists its lineage and bank registry through this Settings contract; the headless engine backs it with a file.
    implementation(libs.multiplatform.settings.no.arg)
    implementation(libs.ktor.client.cio)
    testImplementation(kotlin("test"))
}

kotlin {
    jvmToolchain(21)
}

application {
    mainClass.set("com.hereliesaz.geministrator.cli.MainKt")
    applicationName = "aive"
}

// The distributions carry the licences and third-party notices at their root.
distributions.main {
    contents {
        from(rootProject.layout.projectDirectory) { include("LICENSE", "NOTICE", "LICENSING", "THIRD_PARTY_NOTICES.md") }
    }
}

// Compose publishes a small redirect stub under the same file name as the real jar (org.jetbrains.compose.runtime and androidx.compose.runtime
// both give runtime-desktop-<version>.jar, and so on for the other compose modules), which made installDist and the distributions fail on a
// duplicate entry. Of the runtime classpath files that share a name, only the largest (the real one) is distributed.
val lowerDuplicates: Provider<Set<String>> = provider {
    configurations.runtimeClasspath.get().files.groupBy { it.name }.values.filter { it.size > 1 }
        .flatMap { copies -> copies.sortedByDescending { it.length() }.drop(1) }.map { it.absolutePath }.toSet()
}
tasks.matching { it.name in setOf("installDist", "distZip", "distTar") }.configureEach {
    (this as org.gradle.api.tasks.AbstractCopyTask).exclude { it.file.absolutePath in lowerDuplicates.get() }
}

// The terminal programs with their own Java runtime, one archive per platform, so nothing has to be installed first: `aive` (the
// engine) and `aive-cli` (the Rust screen for it). scripts/install-cli.sh, scripts/install-cli.ps1 and cliApp/npm unpack it.
val hostWindows = System.getProperty("os.name").startsWith("Windows")
val hostPlatform = run {
    val os = if (hostWindows) "windows" else if (System.getProperty("os.name").startsWith("Mac")) "macos" else "linux"
    val arch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "aarch64" else "x86_64"
    "$os-$arch"
}
val runtimeJdk = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }
val standaloneRuntime = layout.buildDirectory.dir("standalone/runtime")

val jlinkRuntime by tasks.registering(Exec::class) {
    val jdk = runtimeJdk.map { it.metadata.installationPath.asFile }
    val out = standaloneRuntime
    inputs.property("jdk", runtimeJdk.map { it.metadata.javaRuntimeVersion })
    outputs.dir(out)
    doFirst {
        val home = jdk.get()
        out.get().asFile.deleteRecursively()
        // As the desktop installers do: every module but the developer tools, since a list of what to keep misses some.
        val developerTools = setOf(
            "jdk.compiler", "jdk.editpad", "jdk.hotspot.agent", "jdk.javadoc", "jdk.jconsole", "jdk.jdeps",
            "jdk.jdi", "jdk.jlink", "jdk.jpackage", "jdk.jshell", "jdk.jstatd",
        )
        // Each file is named for its module. ModuleFinder does not read .jmod files, so it would find none.
        val modules = home.resolve("jmods").list().orEmpty().filter { it.endsWith(".jmod") }.map { it.removeSuffix(".jmod") }
            .filter { it !in developerTools }.sorted()
        check(modules.isNotEmpty()) { "No jmods in $home: a full JDK is needed." }
        commandLine(
            home.resolve(if (hostWindows) "bin/jlink.exe" else "bin/jlink").path,
            "--add-modules", modules.joinToString(","),
            "--strip-debug", "--no-header-files", "--no-man-pages",
            "--output", out.get().asFile.path,
        )
    }
}

val rustTarget = rootProject.layout.projectDirectory.dir("rust/target")
val buildAiveCli by tasks.registering(Exec::class) {
    workingDir = rootProject.layout.projectDirectory.dir("rust").asFile
    environment("CARGO_TARGET_DIR", rustTarget.asFile.path)
    commandLine("cargo", "build", "--release", "--locked", "-p", "aive-cli")
}

val standaloneCli by tasks.registering(Tar::class) {
    group = "distribution"
    description = "aive and aive-cli with their own Java runtime, for this platform."
    dependsOn("installDist", jlinkRuntime, buildAiveCli)
    compression = Compression.GZIP
    archiveFileName.set("aive-cli-${providers.gradleProperty("app.versionName").get()}-$hostPlatform.tar.gz")
    destinationDirectory.set(layout.buildDirectory.dir("standalone"))
    // The runtime's programs and the launcher must stay executable.
    useFileSystemPermissions()
    into("aive-cli") {
        from(layout.buildDirectory.dir("install/aive")) { exclude("bin/**") }
        from(standaloneRuntime) { into("runtime") }
        into("bin") {
            from(layout.projectDirectory.dir("standalone/bin"))
            from(rustTarget.file("release/aive-cli" + if (hostWindows) ".exe" else ""))
        }
    }
}

// The same programs for Termux on an ARM64 Android phone. Termux runs on Android's C library, so no runtime made on a computer
// starts there: the jars run on Termux's own Java (termux/bin/aive), and the native code is built for Android, the Rust with the
// NDK (ANDROID_NDK_HOME) and JNA's own half out of its Android archive. scripts/install-cli.sh and cliApp/npm unpack it.
val termuxTriple = "aarch64-linux-android"

val buildTermuxNative by tasks.registering(Exec::class) {
    description = "aive-cli and aive-ffi for Android on ARM64, built on Linux with the NDK."
    workingDir = rootProject.layout.projectDirectory.dir("rust").asFile
    environment("CARGO_TARGET_DIR", rustTarget.asFile.path)
    val ndk = providers.environmentVariable("ANDROID_NDK_HOME")
    doFirst {
        val tools = File(ndk.orNull ?: error("ANDROID_NDK_HOME is not set."), "toolchains/llvm/prebuilt/linux-x86_64/bin")
        // 24 is the oldest Android Termux runs on. 16 KB pages: as the app's own libraries are linked.
        val clang = tools.resolve("aarch64-linux-android24-clang")
        check(clang.isFile) { "No NDK compiler at $clang." }
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", clang.path)
        environment("CC_aarch64_linux_android", clang.path)
        environment("AR_aarch64_linux_android", tools.resolve("llvm-ar").path)
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
    }
    commandLine("cargo", "build", "--release", "--locked", "--target", termuxTriple, "-p", "aive-cli", "-p", "aive-ffi")
}

// ONNX Runtime's jar carries every computer's native library and none that Android loads; only its classes are kept.
val termuxOrtJar by tasks.registering(Jar::class) {
    from(configurations.runtimeClasspath.map { files -> files.filter { it.name.startsWith("onnxruntime") }.map { zipTree(it) } }) {
        exclude("ai/onnxruntime/native/**")
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    archiveFileName.set("onnxruntime-classes.jar")
    destinationDirectory.set(layout.buildDirectory.dir("termux/lib"))
}

val jnaForAndroid = configurations.detachedConfiguration(dependencies.create("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar"))

val termuxCli by tasks.registering(Tar::class) {
    group = "distribution"
    description = "aive and aive-cli for Termux on an ARM64 Android phone."
    dependsOn("installDist", buildTermuxNative)
    compression = Compression.GZIP
    archiveFileName.set("aive-cli-${providers.gradleProperty("app.versionName").get()}-termux-aarch64.tar.gz")
    destinationDirectory.set(layout.buildDirectory.dir("termux"))
    useFileSystemPermissions()
    into("aive-cli") {
        from(layout.buildDirectory.dir("install/aive")) {
            // Left out besides: the jars that are nothing but a computer's native code.
            exclude("bin/**", "lib/onnxruntime*", "lib/*natives-*", "lib/skiko-awt-runtime*")
        }
        from(termuxOrtJar) { into("lib") }
        into("bin") {
            from(layout.projectDirectory.dir("termux/bin"))
            from(rustTarget.file("$termuxTriple/release/aive-cli"))
        }
        into("native") {
            from(rustTarget.file("$termuxTriple/release/libaive_ffi.so"))
            from(provider { zipTree(jnaForAndroid.singleFile) }) {
                include("jni/arm64-v8a/libjnidispatch.so")
                eachFile { path = "aive-cli/native/$name" }
                includeEmptyDirs = false
            }
        }
    }
}
