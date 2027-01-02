import aive.build.BrandAssets
import aive.build.NativeCore
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import org.gradle.api.tasks.Exec

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

val brandSourceLogo = rootProject.layout.projectDirectory.file("branding/aive_logo.png")
/** Registers a `cargo ndk` build of the Rust crate in [crateDir] for the app's Android ABIs. */
fun registerAndroidRustLibrary(
    name: String,
    description: String,
    crateDir: String,
    outputDir: Provider<Directory>,
) = tasks.register<Exec>(name) {
    group = "build"
    this.description = description
    val crate = rootProject.layout.projectDirectory.dir(crateDir)
    inputs.file(crate.file("Cargo.toml"))
    inputs.file(crate.file("Cargo.lock"))
    inputs.dir(crate.dir("src"))
    outputs.dir(outputDir)
    workingDir(crate.asFile)

    doFirst {
        val output = outputDir.get().asFile
        output.deleteRecursively()
        output.mkdirs()
        // Google Play requires 16 KB ELF segment alignment for Android 15+ devices.
        environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
        commandLine(
            "cargo",
            "ndk",
            "-t", "arm64-v8a",
            "-t", "armeabi-v7a",
            "-t", "x86_64",
            "-o", output.absolutePath,
            "build",
            "--release",
            // Build exactly what Cargo.lock pins; fail rather than re-resolve dependencies.
            "--locked",
        )
    }
}

val generatedAndroidBitcosJniDir = layout.buildDirectory.dir("generated/bitcos/jniLibs")
val buildAndroidBitcosNative = registerAndroidRustLibrary(
    name = "buildAndroidBitcosNative",
    description = "Builds the Rust BITCOS decoder for Android ABIs.",
    crateDir = "native/bitcos",
    outputDir = generatedAndroidBitcosJniDir,
)

// aive-ffi (rust/crates/aive-ffi): the UniFFI boundary Kotlin calls into. 64-bit ABIs only (arm64-v8a for phones, x86_64 for
// emulators); there is no 32-bit build. The APK is useless without it, so a missing toolchain fails the build by default
// (-Paive.native=skip builds an APK without it, which then fails at run time with "Aive native core"). docs/NATIVE-LIBRARIES.md.
val generatedAndroidAiveFfiJniDir = layout.buildDirectory.dir("generated/aive-ffi/jniLibs")
val androidAiveNativeMode = NativeCore.mode(providers.gradleProperty("aive.native").orNull, NativeCore.Mode.REQUIRE)
val buildAndroidAiveFfiNative = tasks.register<Exec>("buildAndroidAiveFfiNative") {
    group = "build"
    description = "Builds rust/crates/aive-ffi with cargo-ndk for arm64-v8a and x86_64 into jniLibs."
    val rustDir = rootProject.layout.projectDirectory.dir("rust")
    val output = generatedAndroidAiveFfiJniDir
    inputs.file(rustDir.file("Cargo.toml"))
    inputs.file(rustDir.file("Cargo.lock"))
    inputs.dir(rustDir.dir("crates"))
    outputs.dir(output)
    workingDir(rustDir.asFile)
    onlyIf {
        when {
            androidAiveNativeMode == NativeCore.Mode.SKIP -> {
                logger.warn("aive-ffi: -Paive.native=skip, the Android native core is NOT built; the app will fail with 'Aive native core' where it needs it.")
                false
            }
            NativeCore.onPath("cargo") && NativeCore.onPath("cargo-ndk") -> true
            androidAiveNativeMode == NativeCore.Mode.REQUIRE -> throw GradleException(
                "aive-ffi: the Android build needs 'cargo' and 'cargo-ndk' on PATH (rustup target add aarch64-linux-android x86_64-linux-android; " +
                    "cargo install cargo-ndk). Use -Paive.native=skip only for a build that will not run the native core.",
            )
            else -> {
                logger.warn("aive-ffi: 'cargo' or 'cargo-ndk' is not on PATH, so the Android native core is NOT built. See docs/NATIVE-LIBRARIES.md.")
                false
            }
        }
    }
    doFirst {
        val dir = output.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        // Google Play requires 16 KB ELF segment alignment for Android 15+ devices.
        environment("RUSTFLAGS", "-C link-arg=-Wl,-z,max-page-size=16384")
        commandLine(
            "cargo", "ndk",
            "-t", "arm64-v8a",
            "-t", "x86_64",
            "-o", dir.absolutePath,
            "build", "--release", "--locked", "-p", "aive-ffi",
        )
    }
}

// DJL's prebuilt tokenizer-native AAR is 4 KB-aligned; build the same JNI library from source.
val generatedAndroidDjlTokenizerJniDir = layout.buildDirectory.dir("generated/djl-tokenizer/jniLibs")
val buildAndroidDjlTokenizerNative = registerAndroidRustLibrary(
    name = "buildAndroidDjlTokenizerNative",
    description = "Builds DJL's HuggingFace tokenizer JNI library for Android ABIs.",
    crateDir = "native/djl-tokenizer",
    outputDir = generatedAndroidDjlTokenizerJniDir,
)

// The hidden Linux runtime that runs the vendors' CLIs on a phone (docs/Local-CLI-Agents.md, "On a phone") needs proot, which
// Android only lets an app execute from the APK's native libraries. They are Termux's own proot packages, fetched here, checked
// against the SHA-256 pins below (a mismatch fails the build), unpacked with the host's `ar` and `tar`, and put in jniLibs/arm64-v8a.
// Nothing is committed to the repository. If the host is offline or lacks `ar`/`tar`, the build fails on CI; elsewhere the task
// warns and the build has no runtime: the app then says "The Linux runtime is not available in this build". The loader's name is given to proot by PROOT_LOADER; libtalloc's
// NEEDED entry (`libtalloc.so.2`, which cannot be an APK library name) is rewritten in place to `libtalloc.so`.
// proot is GPL-2.0-or-later and libtalloc LGPL-3.0-or-later; see THIRD_PARTY_NOTICES.md.
val generatedAndroidProotJniDir = layout.buildDirectory.dir("generated/proot/jniLibs")
val fetchAndroidProotRuntime = tasks.register("fetchAndroidProotRuntime") {
    group = "build"
    description = "Fetches the pinned Termux proot packages into jniLibs/arm64-v8a."
    outputs.dir(generatedAndroidProotJniDir)
    // A build that could not fetch the runtime left nothing: that is never up to date.
    val prootBinary = generatedAndroidProotJniDir.map { it.file("arm64-v8a/libproot.so") }
    outputs.upToDateWhen { prootBinary.get().asFile.isFile }
    doLast {
        data class Pin(val url: String, val sha256: String, val files: Map<String, String>)
        val base = "https://packages.termux.dev/apt/termux-main/pool/main"
        val termux = "data/data/com.termux/files/usr"
        val pins = listOf(
            Pin(
                "$base/p/proot/proot_5.1.107.107_aarch64.deb", "5436ecca1fa271ec1dfb8e48dd5df9bd2a6eba4e29c7f5066a07bddc7906beb3",
                mapOf("$termux/bin/proot" to "libproot.so", "$termux/libexec/proot/loader" to "libproot-loader.so"),
            ),
            Pin(
                "$base/libt/libtalloc/libtalloc_2.6.0_aarch64.deb", "9e1a28ccd53d96cf3f45ee51275f006f642cada4ee551dc38a1a96d4978d753d",
                mapOf("$termux/lib/libtalloc.so.2.6.0" to "libtalloc.so"),
            ),
            Pin(
                "$base/liba/libandroid-shmem/libandroid-shmem_0.7_aarch64.deb", "0da3a24d558b93c92bcf8d611e0826a99ff96e396b148e6cdf33b47c47c57ff6",
                mapOf("$termux/lib/libandroid-shmem.so" to "libandroid-shmem.so"),
            ),
        )
        val out = generatedAndroidProotJniDir.get().asFile.resolve("arm64-v8a")
        out.deleteRecursively()
        val work = temporaryDir
        work.deleteRecursively()
        work.mkdirs()
        try {
            pins.forEachIndexed { index, pin ->
                val deb = work.resolve("pin$index.deb")
                URI(pin.url).toURL().openStream().use { input -> deb.outputStream().use { input.copyTo(it) } }
                val actual = MessageDigest.getInstance("SHA-256").digest(deb.readBytes()).joinToString("") { "%02x".format(it) }
                if (actual != pin.sha256) throw GradleException("${pin.url} has SHA-256 $actual, not the pinned ${pin.sha256}")
                val unpacked = work.resolve("unpacked$index")
                unpacked.mkdirs()
                val process = ProcessBuilder("sh", "-c", "ar p \"\$0\" data.tar.xz | tar -xJ -C \"\$1\"", deb.absolutePath, unpacked.absolutePath)
                    .redirectErrorStream(true).start()
                val log = process.inputStream.bufferedReader().readText()
                if (process.waitFor() != 0) throw IOException("ar/tar failed: $log")
                out.mkdirs()
                pin.files.forEach { (from, to) ->
                    var bytes = unpacked.resolve(from).readBytes()
                    if (to == "libproot.so") {
                        // The NEEDED entry for talloc, in the same number of bytes: "libtalloc.so.2\0" becomes "libtalloc.so\0\0\0".
                        val needle = "libtalloc.so.2\u0000".toByteArray(Charsets.ISO_8859_1)
                        val patched = "libtalloc.so\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
                        var at = -1
                        for (i in 0..bytes.size - needle.size) {
                            if (needle.indices.all { bytes[i + it] == needle[it] }) { at = i; break }
                        }
                        if (at < 0) throw GradleException("libproot.so no longer names libtalloc.so.2; update the patch in fetchAndroidProotRuntime")
                        bytes = bytes.copyOf().also { patched.copyInto(it, at) }
                    }
                    out.resolve(to).writeBytes(bytes)
                    out.resolve(to).setExecutable(true)
                }
            }
        } catch (gone: java.io.FileNotFoundException) {
            // Termux's repository keeps only the newest version of each package, so a pin rots: proot 5.1.107.102 vanished and every build
            // since shipped without the runtime, with only a warning nobody read ("The Linux runtime is not available in this build").
            // A package that is gone is a build failure; being offline is one only on CI, whose APKs are shipped.
            out.deleteRecursively()
            throw GradleException("A pinned Termux package is gone from packages.termux.dev (${gone.message}); update the pins in fetchAndroidProotRuntime, THIRD_PARTY_NOTICES.md and AndroidCliRuntimePins to the current versions.")
        } catch (failure: IOException) {
            out.deleteRecursively()
            if (System.getenv("CI") != null) throw GradleException("The Linux runtime for CLI agents could not be fetched: ${failure.message}", failure)
            logger.warn("The Linux runtime for CLI agents is not in this build: ${failure.message}")
        }
    }
}

// Keystore file for release signing: AIVE_KEYSTORE_PATH, else the central workflow's KEYSTORE_FILE,
// else app/keystore.jks at the repository root. Null (unsigned release) when none exists.
fun releaseKeystorePath(): String? {
    val candidates = listOf(
        System.getenv("AIVE_KEYSTORE_PATH"),
        System.getenv("KEYSTORE_FILE"),
        rootProject.file("app/keystore.jks").path,
    )
    // Resolve every candidate the way storeFile does (project-relative; absolute paths unchanged)
    // so the existence check and the signing config always look at the same file.
    return candidates
        .filter { !it.isNullOrBlank() }
        .map { file(it!!) }
        .firstOrNull { it.isFile }
        ?.path
}

android {
    namespace = "com.hereliesaz.aive"
    // Compose 1.13 libraries require API 37.1; the catalog holds the major and the minor level.
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    buildFeatures {
        // AGP 8+ defaults this off; the OAuth client ids below are generated string resources.
        resValues = true
    }

    defaultConfig {
        applicationId = "com.hereliesaz.aive"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // Public OAuth app identifiers, never user secrets. Builds without registered apps
        // retain manual-token login and do not advertise a broken sign-in button.
        resValue("string", "aive_huggingface_oauth_client_id", providers.gradleProperty("aive.huggingfaceOAuthClientId").orElse("").get())
        resValue("string", "aive_pollinations_oauth_client_id", providers.gradleProperty("aive.pollinationsOAuthClientId").orElse("").get())
        // Switches Google sign-in on. Google identifies the app by package name and signing certificate, not by sending this.
        resValue("string", "aive_google_oauth_android_client_id", providers.gradleProperty("aive.googleOAuthAndroidClientId").orElse("").get())
        versionCode = providers.gradleProperty("app.versionCode").get().toInt()
        versionName = providers.gradleProperty("app.versionName").get()
        // aive-ffi (the native core the app cannot run without) has no 32-bit build, and LiteRT-LM ships arm64-v8a and x86_64 only.
        // Packaging only those ABIs makes Play's device catalogue exclude 32-bit-only phones instead of installing an app that
        // fails with "Aive native core" at start. The 32-bit libraries are still built by the tasks above for the build checks.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }

    // AGP 9.4 no longer permits Provider instances through the legacy SourceSet API.
    // Resolve only deterministic build-directory paths here; task dependencies are declared below.
    sourceSets.getByName("main").apply {
        jniLibs.srcDir(generatedAndroidBitcosJniDir.get().asFile)
        jniLibs.srcDir(generatedAndroidAiveFfiJniDir.get().asFile)
        jniLibs.srcDir(generatedAndroidDjlTokenizerJniDir.get().asFile)
    }

    // The JVM unit tests run the Rust native core on the host: :shared:buildAiveFfiHost stages libaive_ffi under JNA's platform
    // folder and JNA extracts it from the test classpath (docs/NATIVE-LIBRARIES.md). The jniLibs above are for the device.

    // Release signing, for the GitHub APK and the Play bundle alike in the central HereLiesAz/workflows runs. The GitHub APK run
    // rebuilds the keystore with .github/actions/android-keystore, exports KEYSTORE_FILE and AIVE_KEYSTORE_TYPE; the Play run
    // writes app/keystore.jks and exports KEYSTORE_FILE. Both supply KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD. Without a
    // keystore (local builds, PRs) the release build stays unsigned instead of failing.
    signingConfigs {
        create("release") {
            val keyStorePath = releaseKeystorePath()
            if (keyStorePath != null) {
                storeFile = file(keyStorePath)
                storeType = System.getenv("AIVE_KEYSTORE_TYPE")?.takeUnless { it.isBlank() }
                    ?: if (keyStorePath.endsWith(".jks", ignoreCase = true)) "JKS" else "PKCS12"
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                // The android-keystore action rebuilds a PKCS12 keystore, and PKCS12 cannot hold a key
                // password different from the store password (keytool ignores -destkeypass), so for
                // that keystore the key is recovered with the store password.
                val rebuiltPkcs12 = System.getenv("AIVE_KEYSTORE_TYPE").equals("PKCS12", ignoreCase = true)
                keyPassword = if (rebuiltPkcs12) {
                    System.getenv("KEYSTORE_PASSWORD")
                } else {
                    System.getenv("KEY_PASSWORD").takeUnless { it.isNullOrBlank() }
                        ?: System.getenv("KEYSTORE_PASSWORD")
                }
            }
        }
    }

    buildTypes {
        release {
            if (releaseKeystorePath() != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            // R8 shrinking; the resulting mapping.txt is uploaded to Play with each bundle.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("play") {
            dimension = "distribution"
            // Google Play package identity. Package IDs are immutable once published.
            applicationId = "com.hereliesaz.aive"
        }
        create("github") {
            dimension = "distribution"
            // The GitHub-release flavor shares the product application ID with Play, so a device holds only one of them.
            applicationId = "com.hereliesaz.aive"
        }
    }

    // proot is packaged in the GitHub flavor only. The Play build has no Linux runtime (CLI_RUNTIME_AVAILABLE is false there): Google Play forbids
    // downloading executable code after install.
    sourceSets.getByName("github").apply {
        jniLibs.srcDir(generatedAndroidProotJniDir.get().asFile)
    }

    packaging {
        // DJL's tokenizer jar bundles desktop natives (~55 MB); Android loads libdjl_tokenizer.so.
        resources.excludes += "native/lib/**"
        // Each of the four Endive jars (the script sandbox's WebAssembly runtime) has a file of this
        // name at its root, which fails the merge. THIRD_PARTY_NOTICES.md carries the notice instead.
        resources.excludes += "THIRD-PARTY.txt"
        // The CLI runtime executes proot from the app's native library folder, so the libraries must be extracted there.
        jniLibs.useLegacyPackaging = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    // Robolectric reads the app's merged manifest, strings and drawables.
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

// BITCOS is the only Android native runtime.
tasks.matching { task ->
    task.name.startsWith("merge") && task.name.endsWith("JniLibFolders")
}.configureEach {
    dependsOn(buildAndroidBitcosNative, buildAndroidAiveFfiNative, buildAndroidDjlTokenizerNative)
    // Only the GitHub flavor packages proot (see the github source set above).
    if (name.contains("Github")) dependsOn(fetchAndroidProotRuntime)
}

dependencies {
    implementation(projects.shared)
    // JGit pulls the JNA jar; the JNA AAR is already the Android copy (duplicate classes otherwise).
    implementation(libs.jgit) { exclude(group = "net.java.dev.jna", module = "jna") }
    implementation(projects.providers.llm)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.fragment)
    implementation(libs.androidx.javascriptengine)
    implementation(libs.androidx.work.runtime)
    // Google sign-in (AuthorizationClient), for backups and sync in the user's Google Drive.
    implementation(libs.play.services.auth)
    implementation("androidx.core:core:1.20.0")
    implementation("com.github.HereLiesAz.AzNavRail:aznavrail-updates-compat:7052fedf07d3235b74c4848ab5284031393c6d5b")
    add("playImplementation", "com.github.HereLiesAz.AzNavRail:aznavrail-updates-play-compat:7052fedf07d3235b74c4848ab5284031393c6d5b")
    implementation(compose.material3)
    implementation(libs.ktor.client.cio)
    // The Store and model downloads use the platform TLS stack (OkHttp), not CIO's own.
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.guava)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.onnxruntime.android)
    // LiteRT-LM small-task runtime; in both flavors, like ONNX Runtime.
    implementation(libs.litertlm.android)
    implementation(libs.commons.compress)
    // DJL pulls the JNA jar too; the JNA AAR (shared) is the Android copy.
    implementation(libs.djl.huggingface.tokenizers) { exclude(group = "net.java.dev.jna", module = "jna") }
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.ktor.client.mock)
    // The unit tests hand an in-memory Settings to what would otherwise open the device's store.
    testImplementation(libs.multiplatform.settings)
    testImplementation(libs.multiplatform.settings.test)
    // The service tests run Android's own framework classes on the JVM.
    testImplementation(libs.robolectric)
}

// The host JNA jar carries libjnidispatch for the JVM; the JNA AAR only has the Android ABIs and wins when both are declared, so the
// jar is resolved on its own and put first on the unit-test classpath. JNA finds libaive_ffi through jna.library.path.
val hostJna = configurations.detachedConfiguration(dependencies.create("net.java.dev.jna:jna:${libs.versions.jna.get()}"))
val hostAiveFfiDir = project(":shared").layout.buildDirectory.dir("generated/aive-ffi/host/${NativeCore.jnaResourcePrefix()}")

// The unit tests need the host native core staged before their resources are collected.
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    if (name.endsWith("UnitTest")) {
        dependsOn(":shared:buildAiveFfiHost")
        // AGP assigns the test classpath after this block runs, so a plain assignment here is overwritten and the JNA AAR's jar (no
        // libjnidispatch for the host) wins. Prepending at execution time is what keeps the host jar first.
        doFirst { classpath = files(hostJna) + classpath }
        systemProperty("jna.library.path", hostAiveFfiDir.get().asFile.absolutePath)
    }
}
