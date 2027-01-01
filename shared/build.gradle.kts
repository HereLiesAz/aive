@file:Suppress("UnusedImport")
import aive.build.NativeCore
import java.io.File
import java.net.URI
import java.time.Duration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.sqldelight)
}

val isMacHost = System.getProperty("os.name").lowercase().contains("mac")

val appVersionNameProvider = providers.gradleProperty("app.versionName").orElse("dev")

/** Writes AppVersion.kt (APP_VERSION_NAME) from app.versionName; the Keeper's room shows it. */
val generateAppVersion = tasks.register("generateAppVersion") {
    val outputDir = layout.buildDirectory.dir("generated/appVersion/kotlin")
    val versionName = appVersionNameProvider
    inputs.property("versionName", versionName)
    outputs.dir(outputDir)
    doLast {
        val dir = outputDir.get().asFile.resolve("com/hereliesaz/geministrator")
        dir.mkdirs()
        dir.resolve("AppVersion.kt").writeText(
            "package com.hereliesaz.geministrator\n\ninternal const val APP_VERSION_NAME: String = \"" + versionName.get() + "\"\n",
        )
    }
}

// aive-ffi (rust/crates/aive-ffi): the host library Kotlin loads on the desktop JVM through JNA. Staged as a classpath resource
// under JNA's own platform folder (linux-x86-64/libaive_ffi.so, ...), so desktop tests and the packaged app find it the same way.
// -Paive.native=auto|require|skip decides what a missing `cargo` does (buildSrc NativeCore.kt, docs/NATIVE-LIBRARIES.md).
val generatedAiveFfiHostDir = layout.buildDirectory.dir("generated/aive-ffi/host")
val aiveNativeMode = NativeCore.mode(providers.gradleProperty("aive.native").orNull, NativeCore.Mode.AUTO)
val buildAiveFfiHost = tasks.register<Exec>("buildAiveFfiHost") {
    group = "build"
    description = "Builds rust/crates/aive-ffi for this machine and stages it where JNA finds it."
    val rustDir = rootProject.layout.projectDirectory.dir("rust")
    val targetDir = System.getenv("CARGO_TARGET_DIR")?.let(::File) ?: rustDir.dir("target").asFile
    val library = NativeCore.hostLibraryName()
    val staged = generatedAiveFfiHostDir.map { it.file("${NativeCore.jnaResourcePrefix()}/$library") }
    inputs.file(rustDir.file("Cargo.toml"))
    inputs.file(rustDir.file("Cargo.lock"))
    inputs.dir(rustDir.dir("crates"))
    outputs.file(staged)
    workingDir(rustDir.asFile)
    commandLine("cargo", "build", "--release", "--locked", "-p", "aive-ffi")
    onlyIf {
        when {
            aiveNativeMode == NativeCore.Mode.SKIP -> {
                logger.warn("aive-ffi: -Paive.native=skip, the native core is NOT built; its Kotlin call sites will fail with 'Aive native core'.")
                false
            }
            NativeCore.onPath("cargo") -> true
            aiveNativeMode == NativeCore.Mode.REQUIRE -> throw GradleException(
                "aive-ffi: -Paive.native=require, but 'cargo' is not on PATH. Install Rust (https://rustup.rs) or use -Paive.native=auto.",
            )
            else -> {
                logger.warn("aive-ffi: 'cargo' is not on PATH, so the native core is NOT built and its Kotlin call sites will fail with 'Aive native core'. See docs/NATIVE-LIBRARIES.md.")
                false
            }
        }
    }
    doLast {
        val built = targetDir.resolve("release/$library")
        check(built.isFile) { "aive-ffi: cargo finished but ${built.absolutePath} does not exist." }
        val destination = staged.get().asFile
        destination.parentFile.mkdirs()
        built.copyTo(destination, overwrite = true)
    }
}

kotlin {
    androidLibrary {
        namespace = "com.hereliesaz.geministrator.shared"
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
        androidResources {
            enable = true
        }
    }

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    sourceSets {
        // The Compose Resources plugin wires commonResClass/commonMainResourceCollectors into
        // commonMain automatically but not commonMainResourceAccessors, leaving every
        // Res.* reference unresolved. Wire it explicitly.
        getByName("commonMain").kotlin.srcDir(tasks.named("generateResourceAccessorsForCommonMain"))
        // The version the build was given (CI substitutes the BUILD part), so the Keeper's room can show it.
        getByName("commonMain").kotlin.srcDir(generateAppVersion)
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.animation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            // CI checks out the same release tag from the version catalog for composite builds.
            implementation(libs.conveyance.h2g2)
            // The bisociation engine (com.hereliesaz.otherwise), published on JitPack. The root module carries common metadata and redirects to
            // -jvm for the Android and desktop targets (no android variant). The engine needs nothing from -data (SWOW, CC BY-NC-ND 3.0,
            // non-commercial) and no class references it, so it is excluded: no word-association data ships in the app.
            // KotlinDependencyHandler has no (Provider, Action) overload, so the catalog entry is expanded to its coordinate string.
            implementation(libs.otherwise.get().let { "${it.module}:${it.versionConstraint.requiredVersion}" }) {
                exclude(group = "com.github.HereLiesAz.otherwise", module = "otherwise-data")
            }
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.multiplatform.settings.no.arg)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.websockets)
            implementation(libs.kmp.zip)
            implementation(libs.cryptography.core)
            implementation(libs.cryptography.provider.optimal)
            implementation(libs.sqldelight.runtime)
            implementation(libs.sqldelight.async.extensions)
        }

        // Both JVM targets use the same bounded archive reader; no platform-specific duplicate.
        getByName("androidMain").kotlin.srcDir("src/jvmArchiveMain/kotlin")
        getByName("desktopMain").kotlin.srcDir("src/jvmArchiveMain/kotlin")
        // The UniFFI bindings of rust/crates/aive-ffi and their call sites: both JVM targets (docs/NATIVE-LIBRARIES.md).
        getByName("androidMain").kotlin.srcDir("src/jvmNativeMain/kotlin")
        getByName("desktopMain").kotlin.srcDir("src/jvmNativeMain/kotlin")
        getByName("desktopMain").resources.srcDir(generatedAiveFfiHostDir)
        // The on-device ONNX models (sessions, vector model, adapters): both JVM targets.
        getByName("androidMain").kotlin.srcDir("src/jvmOrtMain/kotlin")
        getByName("desktopMain").kotlin.srcDir("src/jvmOrtMain/kotlin")
        // The MCP script sandbox (QuickJsScriptSandbox): both JVM targets.
        getByName("androidMain").kotlin.srcDir("src/jvmSandboxMain/kotlin")
        getByName("desktopMain").kotlin.srcDir("src/jvmSandboxMain/kotlin")
        getByName("androidMain").dependencies {
            implementation(libs.androidx.activity.compose)
            implementation(libs.onnxruntime.android)
            // JNA's Android AAR: the Java classes plus libjnidispatch.so for each ABI.
            implementation(libs.jna.get().let { "${it.module}:${it.versionConstraint.requiredVersion}@aar" })
            implementation(libs.cryptography.provider.jdk.bc)
            // Overrides the provider's vulnerable transitive bcprov 1.83.
            implementation(libs.bouncycastle.bcprov)
            implementation(libs.sqldelight.android.driver)
            // The MCP script sandbox (QuickJsScriptSandbox): QuickJS in WebAssembly on a pure-JVM runtime.
            implementation(libs.quickjs4j)
            // Local Git on Android: imported repositories are read and changed through JGit.
            // JGit pulls the JNA jar; the JNA AAR is already the Android copy (duplicate classes otherwise).
            implementation(libs.jgit.get().let { "${it.module}:${it.versionConstraint.requiredVersion}" }) {
                exclude(group = "net.java.dev.jna", module = "jna")
            }
        }

        getByName("desktopMain").dependencies {
            // Native GL3 inside the Compose desktop field, with platform-native jars.
            implementation(libs.jogamp.jogl)
            implementation(libs.jogamp.gluegen)
            implementation(libs.sqldelight.sqlite.driver)
            // The MCP script sandbox (QuickJsScriptSandbox): QuickJS in WebAssembly on a pure-JVM runtime.
            implementation(libs.quickjs4j)
            implementation(libs.jna)
            if (isMacHost) {
                implementation(libs.onnxruntime)
            } else {
                implementation(libs.onnxruntime.gpu)
            }
        }

        getByName("desktopTest").dependencies {
            // Native Skia for headless ImageComposeScene renders.
            implementation(compose.desktop.currentOs)
            // Semantics-tree assertions (HudSemanticsTest).
            @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
            implementation(compose.uiTest)
            // The opt-in live MCP test (McpLiveServerTest) speaks to a real server.
            implementation(libs.ktor.client.cio)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.multiplatform.settings.test)
            implementation(libs.ktor.client.mock)
        }
    }
}


sqldelight {
    databases {
        // Workflow state (projects, runs, events, artifacts, gates) on Android and desktop; see
        // docs/architecture/PERSISTENCE.md. Its own source directory keeps the two schemas apart.
        create("WorkflowDatabase") {
            packageName.set("com.hereliesaz.geministrator.persistence.db")
            srcDirs.setFrom("src/commonMain/sqldelight-workflow")
            generateAsync.set(true)
        }
    }
}

// The repository's documentation, as it stands when the app is built, copied into a generated compose-resources root under
// files/aive-docs/ with an index.txt of the names (resources cannot be listed at run time): the queen reads it while planning
// (retrieval/AiveDocsChunkSource.kt) and the app writes it to a folder agents may read (AppDocs). Agent instruction files
// (CLAUDE.md, AGENTS.md, SKILL.md, commands) and the working notes under tasks/ are not documentation and are left out.
// There is no checked-in copy. The directory is wired
// through compose.resources.customDirectory with the task as its provider, so every resource task depends on it by itself.
// The same task packs the licence files under files/legal/, so every app carries them (Licences.kt shows them).
val aiveDocsResourcesRoot = layout.buildDirectory.dir("generated/aiveDocs/composeResources")
val bundleAiveDocs = tasks.register("bundleAiveDocs") {
    val topDocs = listOf("README.md", "CHANGELOG.md", "THIRD_PARTY_NOTICES.md").map { rootProject.layout.projectDirectory.file(it).asFile }
    // Narrow patterns, so no build or dependency folder is walked.
    val docTrees = mapOf(
        "docs" to listOf("**/*.md"),
        "branding" to listOf("*.md"),
        "cliApp" to listOf("*.md", "npm/*.md"),
        "connector" to listOf("*.md"),
        "native" to listOf("*/*.md"),
        "plugins" to listOf("*.md", "*/*.md", "*/*/*.md"),
        "relay" to listOf("*.md"),
        "rust" to listOf("*.md", "crates/*/*.md"),
        "store-assets" to listOf("*/*.md"),
        "tools" to listOf("*/*.md", "*/*/*.md"),
    ).map { (folder, patterns) ->
        folder to rootProject.fileTree(folder) {
            include(patterns)
            exclude("**/SKILL.md", "**/commands/**", "hosts/**")
        }
    }
    // Blood's agent guide (github.com/anomalyco/blood, MIT), as its authors have it when the app is built. All of it or
    // none: a page that cannot be fetched, or an offline build, leaves the guide out with a warning and the build goes on.
    val bloodSource = "https://raw.githubusercontent.com/anomalyco/blood/dev"
    val bloodPages = listOf("errors", "language", "packages", "traps")
        .associate { "blood/references/$it.md" to "skills/blood/references/$it.md" } +
        mapOf("blood/GUIDE.md" to "skills/blood/SKILL.md", "blood/LICENSE.md" to "LICENSE")
    val offline = gradle.startParameter.isOffline
    val rootDir = aiveDocsResourcesRoot
    // customDirectory for commonMain replaces the default composeResources folder instead of adding to it, so this root
    // carries a copy of the checked-in resources too: without it no string or drawable is built (Unresolved reference 'Res.string...').
    val ownResources = layout.projectDirectory.dir("src/commonMain/composeResources").asFile
    inputs.dir(ownResources).withPropertyName("ownComposeResources").withPathSensitivity(PathSensitivity.RELATIVE)
    docTrees.forEach { (folder, tree) ->
        inputs.files(tree).withPropertyName("aiveDocs-$folder").withPathSensitivity(PathSensitivity.RELATIVE)
    }
    inputs.files(topDocs).withPropertyName("aiveTopDocs").withPathSensitivity(PathSensitivity.RELATIVE)
    val legal = listOf("LICENSE", "NOTICE", "LICENSING", "THIRD_PARTY_NOTICES.md").map { rootProject.layout.projectDirectory.file(it).asFile }
    inputs.files(legal).withPropertyName("legalFiles").withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(rootDir)
    // A build that had to leave Blood's guide out is not up to date: the next one tries again.
    val guide = rootDir.map { it.asFile.resolve("files/aive-docs/blood/GUIDE.md") }
    outputs.upToDateWhen { offline || guide.get().isFile }
    doLast {
        val root = rootDir.get().asFile
        root.deleteRecursively()
        root.mkdirs()
        if (ownResources.isDirectory) ownResources.copyRecursively(root, overwrite = true)
        val target = root.resolve("files/aive-docs")
        target.mkdirs()
        val pages = mutableListOf<Pair<String, File>>()
        topDocs.filter { it.isFile }.forEach { pages += it.name to it }
        docTrees.forEach { (folder, tree) ->
            tree.visit { if (!isDirectory) pages += "$folder/${relativePath.pathString}" to file }
        }
        val names = pages.sortedBy { it.first }.map { (path, source) ->
            val safe = path.replace(' ', '-')
            source.copyTo(target.resolve(safe), overwrite = true)
            safe
        }.toMutableList()
        val blood = runCatching {
            check(!offline) { "the build is offline" }
            bloodPages.mapValues { (_, from) ->
                val connection = URI("$bloodSource/$from").toURL().openConnection()
                connection.connectTimeout = 10_000
                connection.readTimeout = 30_000
                connection.getInputStream().use { it.readBytes() }
            }
        }.onFailure { logger.warn("Blood's guide is not in this build: ${it.message}") }.getOrDefault(emptyMap())
        blood.forEach { (path, bytes) ->
            target.resolve(path).apply { parentFile.mkdirs() }.writeBytes(bytes)
            names += path
        }
        target.resolve("index.txt").writeText(names.joinToString("\n") + "\n")
        // A missing licence file fails the build rather than shipping without it.
        legal.forEach { f -> f.copyTo(root.resolve("files/legal/${f.name}"), overwrite = true) }
    }
}

compose.resources {
    packageOfResClass = "com.hereliesaz.geministrator.resources"
    customDirectory(
        sourceSetName = "commonMain",
        directoryProvider = bundleAiveDocs.map { aiveDocsResourcesRoot.get() },
    )
}

// The compose-resource pipeline tasks must never be restored from build cache: stale entries
// cause "Unresolved reference" errors for drawables that exist on disk but were absent when
// the cached outputs were produced. All three pipeline stages are covered.
// whenTaskAdded fires synchronously for every added task (eager and lazy), ensuring the
// cacheIf { false } configuration is applied before any build-cache lookup occurs.
tasks.whenTaskAdded(object : Action<Task> {
    override fun execute(task: Task) {
        if (task.name.startsWith("copyNonXmlValueResources") ||
            task.name.startsWith("prepareComposeResourcesTask") ||
            task.name.startsWith("generateResourceAccessors")
        ) {
            task.outputs.cacheIf { false }
        }
    }
})

// Some desktop tests read files outside this module (the docs, packaged azphalt workflows, the Android resources, the MCP
// bridge's tool list, the tagger's golden rows, the Rust bank fixture), so an edit to one of them must re-run the tests
// instead of being served from the up-to-date check or the build cache.
tasks.matching { it.name == "desktopTest" }.configureEach {
    inputs.files(rootProject.fileTree("docs") { include("*.md", "azphalt-packages/**") })
        .withPropertyName("docsReadByTests")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(
        rootProject.fileTree("androidApp/src") { include("*/res/**") },
        rootProject.file("mcpBridge/src/main/kotlin/com/hereliesaz/geministrator/mcpbridge/Tools.kt"),
        rootProject.file("tools/memory_lexicon/pos_tagger_golden.tsv"),
        rootProject.file("rust/crates/aive-memory/tests/fixtures/rust-bank/memory.db"),
    )
        .withPropertyName("repositoryFilesReadByTests")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

// McpLiveServerTest reads its server from the environment, which Gradle does not track: a live run must really run.
val liveMcpServer = providers.environmentVariable("AIVE_LIVE_MCP_URL").orElse("")
    .zip(providers.environmentVariable("AIVE_LIVE_MCP_COMMAND").orElse("")) { url, command -> url + command }
tasks.matching { it.name == "desktopTest" }.configureEach {
    val test = this as? org.gradle.api.tasks.testing.Test ?: return@configureEach
    test.inputs.property("aiveLiveMcpServer", liveMcpServer)
    test.outputs.upToDateWhen { liveMcpServer.get().isEmpty() }
    test.outputs.cacheIf { liveMcpServer.get().isEmpty() }
}

// The app-integration adapter corpus (tools/app_integration_training) is written by
// AppIntegrationDatasetWriterTest only when -Daive.appIntegration.outDir=<dir> is given to Gradle; the
// property is passed to the test JVM and the task then always runs. Normal runs never set it.
tasks.matching { it.name == "desktopTest" }.configureEach {
    val test = this as? org.gradle.api.tasks.testing.Test ?: return@configureEach
    val keys = listOf("aive.appIntegration.outDir", "aive.appIntegration.commit")
    var requested = false
    keys.forEach { key ->
        System.getProperty(key)?.let {
            test.systemProperty(key, it)
            if (key.endsWith("outDir")) requested = true
        }
    }
    if (requested) {
        test.outputs.upToDateWhen { false }
        test.outputs.cacheIf { false }
    }
}

// Memory must not grow with the size of a bank (BoundedMemoryTest). It runs in its own JVM with a small fixed heap, so an
// out-of-memory error ends it and fails the task, and it is kept out of desktopTest (whose heap is large). desktopTest is
// finalized by it, so `./gradlew :shared:desktopTest` in CI runs both.
val boundedMemoryTestPattern = "*BoundedMemoryTest"
tasks.matching { it.name == "desktopTest" }.configureEach {
    (this as? org.gradle.api.tasks.testing.Test)?.filter?.excludeTestsMatching(boundedMemoryTestPattern)
}
val desktopBoundedMemoryTest = tasks.register<org.gradle.api.tasks.testing.Test>("desktopBoundedMemoryTest") {
    group = "verification"
    description = "Runs the bounded-heap memory tests in a JVM with a small fixed heap."
    val desktopTest = tasks.named<org.gradle.api.tasks.testing.Test>("desktopTest")
    testClassesDirs = files(desktopTest.map { it.testClassesDirs })
    classpath = files(desktopTest.map { it.classpath })
    filter {
        includeTestsMatching(boundedMemoryTestPattern)
        isFailOnNoMatchingTests = true
    }
    minHeapSize = "128m"
    maxHeapSize = "128m"
    // Serial GC and a fixed heap keep the result steady; the JVM exits on out-of-memory so a swallowed error cannot pass.
    jvmArgs("-XX:+UseSerialGC", "-XX:+ExitOnOutOfMemoryError")
    maxParallelForks = 1
    outputs.upToDateWhen { false }
    testLogging { showStandardStreams = true }
}
tasks.matching { it.name == "desktopTest" }.configureEach { finalizedBy(desktopBoundedMemoryTest) }

tasks.matching { it.name == "desktopProcessResources" || it.name == "desktopTest" || it.name == "desktopJar" }.configureEach {
    dependsOn(buildAiveFfiHost)
}

// What the calls into the native core cost on this JVM (NativeCoreBench.kt, NativeJsonBench.kt). Not part of any test run, and it must not start one: the classpath is
// the test compilation's, because a file taken from the `desktopTest` task makes Gradle run every test first.
tasks.register<JavaExec>("benchAiveFfi") {
    group = "verification"
    description = "Times the calls into the native core, and the JSON between them, on the desktop JVM."
    val tests = kotlin.targets.getByName("desktop").compilations.getByName("test")
    dependsOn(buildAiveFfiHost)
    classpath = files(tests.output.allOutputs, tests.runtimeDependencyFiles)
    mainClass.set("com.hereliesaz.geministrator.NativeCoreBenchKt")
}

// Name each test as it starts, so a run that hangs past the CI step limit says which test it was in; assertion messages in full.
// JUnit 4 has no per-test time limit for a whole suite, so the task has one: a hung test fails the run, and the log names it.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    timeout.set(Duration.ofMinutes(40))
    testLogging {
        events("started", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
