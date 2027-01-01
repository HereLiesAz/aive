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
