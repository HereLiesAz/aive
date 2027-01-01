package com.hereliesaz.aive

import android.os.Build
import com.hereliesaz.geministrator.providers.cli.CliProbe
import com.hereliesaz.geministrator.providers.cli.CliRunResultParser
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.cli.ProotRuntimeLayout
import io.ktor.client.HttpClient
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import com.hereliesaz.geministrator.providers.cli.CliRunLog
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.SecureRandom
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.hereliesaz.geministrator.providers.cli.CliRuntimeGate
import kotlinx.coroutines.withContext

/**
 * What the hidden Linux runtime is doing, in terms the Keeper's room can say in plain words. Never shows a terminal.
 */
internal sealed interface CliRuntimeState {
    /** This build or this phone cannot have it; [reason] says why. */
    data class NotAvailable(val reason: String) : CliRuntimeState

    /** Nothing has been downloaded. It is prepared the first time the keeper presses Install or Test. */
    data object NotPrepared : CliRuntimeState

    /** Downloading, unpacking or installing the base packages. [percent] is known only while downloading. */
    data class Working(val stage: String, val percent: Int?) : CliRuntimeState

    data object Ready : CliRuntimeState

    /** [reason] is one line; [details] is the checks and the program's own text, shown behind a "details" control. */
    data class Failed(val reason: String, val details: String? = null) : CliRuntimeState
}

/** What a run in the runtime printed: standard output and error together, its tail only, and how it ended. */
internal data class RuntimeExecResult(val exitCode: Int, val output: String, val timedOut: Boolean, val startFailure: String?) {
    /**
     * Why a run left no result block: how it ended and the end of what it printed (proot's or bash's own complaint is there when the
     * program never ran). Without it "printed no result" says nothing about a phone that cannot be inspected.
     */
    fun diagnosis(): String {
        val tail = output.map { if (it.isISOControl()) ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim().takeLast(300)
        val ended = if (timedOut) "stopped at its time limit" else "exit $exitCode"
        return "($ended; it printed: ${tail.ifBlank { "nothing" }})"
    }
}

/** The pinned pieces the runtime downloads. One place to change when the bootstrap is bumped (the proot pieces are pinned in androidApp/build.gradle.kts). */
internal object AndroidCliRuntimePins {
    /** Termux's own bootstrap release, as used by the design reference (HG2Gui): a tag, a URL and a SHA-256 are facts. */
    const val BOOTSTRAP_TAG = "bootstrap-2026.08.16-r1+apt.android-7"
    const val BOOTSTRAP_URL =
        "https://github.com/termux/termux-packages/releases/download/bootstrap-2026.08.16-r1%2Bapt.android-7/bootstrap-aarch64.zip"
    const val BOOTSTRAP_SHA256 = "ed83429ff0835b97155c5f80f2c74abf892f691f9fb9259eaca52fe1fb88e8f0"
    const val BOOTSTRAP_BYTES = 32_649_082L
    const val ABI = "arm64-v8a"

    /** Bounds on what the unpacking will write, against an archive that is not what it claims to be. */
    const val MAX_UNPACKED_BYTES = 600L * 1024 * 1024
    const val MAX_ENTRIES = 20_000
    const val MIN_FREE_BYTES = 1_500L * 1024 * 1024
}

/**
 * The hidden Linux runtime that runs the vendors' CLIs on a phone (docs/Local-CLI-Agents.md, "On a phone"). Nothing is shown to
 * the keeper but a status. It is Termux's own pinned bootstrap, downloaded on first use into the app's private files and
 * checked against a SHA-256, run under **proot**: proot (with its loader, talloc and shmem libraries, fetched and hash-checked at
 * build time by androidApp/build.gradle.kts) ships in the APK as native libraries, the only place Android lets an app execute a
 * program from, and it maps the private Termux prefix to the paths Termux's programs expect (`/data/data/com.termux/files/usr`), so
 * nothing needs relocating. The guest programs are loaded by proot's loader, not by `execve` on a file in writable storage.
 *
 * No Android permission beyond INTERNET; everything lives under [dataRoot] and [remove] deletes it. **Not run on a device by this
 * project**: the flags below are from Termux's own `termux-chroot` script, and a first run may need them adjusted.
 */
internal class AndroidCliRuntime(
    private val nativeLibraryDir: File,
    private val dataRoot: File,
    httpClient: HttpClient,
    private val scope: CoroutineScope,
    private val supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
    private val hostEnvironment: () -> Map<String, String> = { System.getenv() },
    /** Where a run's log is put for the keeper (name, text). */
    private val keepLog: (String, String) -> Unit = { _, _ -> },
) {
    private val downloader = AndroidResumableFileDownloader(httpClient)
    private val random = SecureRandom()
    private val mutableState = MutableStateFlow<CliRuntimeState>(CliRuntimeState.NotPrepared)
    val state: StateFlow<CliRuntimeState> get() = mutableState

    private val root = File(dataRoot, "root")
    private val staging = File(dataRoot, "root.staging")
    private val previous = File(dataRoot, "root.previous")
    private val prefix = File(root, CliRunScript.RUNTIME_PREFIX.removePrefix("/"))
    private val home = File(root, CliRunScript.RUNTIME_HOME.removePrefix("/"))
    /** The runtime's home folder as the app sees it, and where the app records the role kits it wrote there (outside the guest's reach by path). */
    val kitHome: File get() = home
    val kitManifest: File = File(dataRoot, "role-kits-manifest.json")
    private val archive = File(dataRoot, "download/bootstrap-aarch64.zip")
    private val prootTmp = File(dataRoot, "proot-tmp")
    private val readyMarker = File(dataRoot, "ready")
    private val readyContent = AndroidCliRuntimePins.BOOTSTRAP_SHA256 + ":" + CliRunScript.BASE_PACKAGES.joinToString(",") + ":upgraded"

    private val prepareLock = Any()
    private var prepareJob: Job? = null
    private val gate = CliRuntimeGate()

    init {
        mutableState.value = initialState()
    }

    private fun lib(name: String) = File(nativeLibraryDir, name)

    /** The preconditions of a runtime run that do not hold, read from the file system now (see [ProotRuntimeLayout.failedPreconditions]). */
    private fun failedPreconditions(): List<String> = ProotRuntimeLayout.failedPreconditions(
        ProotRuntimeLayout.Facts(
            abi = supportedAbis.firstOrNull(),
            prootPresent = lib("libproot.so").isFile, loaderPresent = lib("libproot-loader.so").isFile, tallocPresent = lib("libtalloc.so").isFile,
            rootPresent = root.isDirectory, bashPresent = File(prefix, "bin/bash").exists(), shPresent = File(prefix, "bin/sh").exists(),
        ),
        AndroidCliRuntimePins.ABI,
    )

    /** Why the runtime cannot exist here, or null. The proot libraries are put in the APK by the build; a build without them says so. */
    fun unavailableReason(): String? = when {
        AndroidCliRuntimePins.ABI !in supportedAbis -> "The Linux runtime needs a 64-bit ARM phone; this one is not."
        !lib("libproot.so").isFile || !lib("libproot-loader.so").isFile || !lib("libtalloc.so").isFile ->
            "The Linux runtime is not available in this build."
        else -> null
    }

    private fun initialState(): CliRuntimeState = unavailableReason()?.let { CliRuntimeState.NotAvailable(it) }
        ?: if (isPrepared()) CliRuntimeState.Ready else CliRuntimeState.NotPrepared

    fun isPrepared(): Boolean =
        runCatching { readyMarker.isFile && readyMarker.readText() == readyContent && File(prefix, "bin/bash").exists() }.getOrDefault(false)

    /**
     * Prepares the runtime if it is not: download, unpack, base packages. The work runs in the runtime's own scope, so leaving the
     * screen does not cancel it; only [remove] does. Returns the state it ended in.
     */
    suspend fun ensureReady(): CliRuntimeState {
        unavailableReason()?.let { return CliRuntimeState.NotAvailable(it).also { s -> mutableState.value = s } }
        if (isPrepared()) return CliRuntimeState.Ready.also { mutableState.value = it }
        val job = synchronized(prepareLock) {
            prepareJob?.takeIf { it.isActive } ?: scope.launch(Dispatchers.IO) { prepare() }.also { prepareJob = it }
        }
        job.join()
        return mutableState.value
    }

    private suspend fun prepare() {
        try {
            dataRoot.mkdirs()
            if (!File(prefix, "bin/bash").exists()) {
                if (dataRoot.usableSpace < AndroidCliRuntimePins.MIN_FREE_BYTES) {
                    throw IOException("There is not enough free storage: the Linux runtime needs about 1.5 GB.")
                }
                download()
                mutableState.value = CliRuntimeState.Working("Unpacking the Linux runtime", null)
                unpack()
            }
            mutableState.value = CliRuntimeState.Working("Setting up the Linux runtime (packages from Termux's repository)", null)
            secondStage()
            val nonce = newNonce()
            val script = CliRunScript.installScript(nonce, CliRunScript.BASE_PACKAGES, null, update = true)
                ?: throw IOException("The base package list is not valid.")
            val result = installScript(script, INSTALL_TIMEOUT_MILLIS)
            val outcome = CliRunResultParser.parseInstall(result.output, nonce)
            if (result.startFailure != null) throw IOException("Could not start the runtime: ${result.startFailure}")
            if (!outcome.ok) {
                if (outcome.summary == CliRunResultParser.NO_INSTALL_RESULT) {
                    throw IOException(ProotRuntimeLayout.noResultMessage("Installing the base packages", failedPreconditions(), result.diagnosis()))
                }
                throw IOException("Installing the base packages failed: ${outcome.summary}")
            }
            readyMarker.writeText(readyContent)
            mutableState.value = CliRuntimeState.Ready
        } catch (cancelled: CancellationException) {
            mutableState.value = initialState()
            throw cancelled
        } catch (failure: Exception) {
            val reason = ProotRuntimeLayout.split(failure.message ?: "Preparing the Linux runtime failed.")
            mutableState.value = CliRuntimeState.Failed(reason.headline + " Press Install to try again.", reason.details)
        }
    }

    private suspend fun download() {
        archive.parentFile?.mkdirs()
        val partial = File(archive.parentFile, archive.name + ".download")
        mutableState.value = CliRuntimeState.Working("Downloading the Linux runtime", 0)
        coroutineScope {
            val ticker = launch {
                while (isActive) {
                    val percent = (partial.length() * 100 / AndroidCliRuntimePins.BOOTSTRAP_BYTES).toInt().coerceIn(0, 99)
                    mutableState.value = CliRuntimeState.Working("Downloading the Linux runtime", percent)
                    delay(500)
                }
            }
            try {
                downloader.downloadVerified(
                    AndroidCliRuntimePins.BOOTSTRAP_URL, archive, AndroidCliRuntimePins.BOOTSTRAP_SHA256, AndroidCliRuntimePins.BOOTSTRAP_BYTES,
                )
            } finally {
                ticker.cancel()
            }
        }
    }

    /** Unpacks the verified bootstrap into `root.staging`, checks it, and renames it over `root`; a failure leaves what was there. */
    private fun unpack() {
        deleteTree(staging)
        val stagedPrefix = File(staging, CliRunScript.RUNTIME_PREFIX.removePrefix("/"))
        stagedPrefix.mkdirs()
        File(staging, CliRunScript.RUNTIME_HOME.removePrefix("/")).mkdirs()
        val base = stagedPrefix.toPath().toAbsolutePath().normalize()
        var symlinks = ""
        var entries = 0
        var written = 0L
        ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries += 1
                if (entries > AndroidCliRuntimePins.MAX_ENTRIES) throw IOException("The runtime archive has too many files.")
                if (entry.name == "SYMLINKS.txt") {
                    symlinks = zip.readBytes().decodeToString()
                } else {
                    val target = base.resolve(entry.name).normalize()
                    if (!target.startsWith(base)) throw IOException("The runtime archive names a path outside itself.")
                    if (entry.isDirectory) {
                        Files.createDirectories(target)
                    } else {
                        Files.createDirectories(target.parent)
                        written += writeEntry(zip, target.toFile())
                        if (written > AndroidCliRuntimePins.MAX_UNPACKED_BYTES) throw IOException("The runtime archive is larger than expected.")
                    }
                }
                zip.closeEntry()
            }
        }
        // Links last (as Termux does): each line is `target←./link`, the link relative to the prefix, the target as the guest sees it.
        symlinks.lineSequence().filter { it.contains('←') }.forEach { line ->
            val target = line.substringBefore('←')
            val link = base.resolve(line.substringAfter('←')).normalize()
            if (!link.startsWith(base) || target.isEmpty()) throw IOException("The runtime archive has a bad link.")
            Files.createDirectories(link.parent)
            if (!Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) Files.createSymbolicLink(link, java.nio.file.Paths.get(target))
        }
        if (!File(stagedPrefix, "bin/bash").exists() || !File(stagedPrefix, "var/lib/dpkg/status").isFile) {
            deleteTree(staging)
            throw IOException("The runtime archive did not unpack into a working prefix.")
        }
        File(stagedPrefix, "tmp").mkdirs()
        swapIntoPlace()
    }

    /** Writes one entry (never through a link), marking it executable when it starts with `#!` or the ELF magic. Returns the bytes written. */
    private fun writeEntry(input: java.io.InputStream, file: File): Long {
        var total = 0L
        FileOutputStream(file).use { out ->
            val buffer = ByteArray(64 * 1024)
            var first = true
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (first && n >= 2) {
                    val script = buffer[0] == '#'.code.toByte() && buffer[1] == '!'.code.toByte()
                    val elf = n >= 4 && buffer[0] == 0x7f.toByte() && buffer[1] == 'E'.code.toByte() && buffer[2] == 'L'.code.toByte() && buffer[3] == 'F'.code.toByte()
                    if (script || elf) file.setExecutable(true, true)
                }
                first = false
                out.write(buffer, 0, n)
                total += n
            }
        }
        return total
    }

    private fun swapIntoPlace() {
        deleteTree(previous)
        val hadRoot = root.exists()
        if (hadRoot) move(root, previous)
        try {
            move(staging, root)
        } catch (failure: Exception) {
            if (hadRoot) runCatching { move(previous, root) }
            throw failure
        }
        if (hadRoot) deleteTree(previous)
        readyMarker.delete()
    }

    private fun move(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (unsupported: AtomicMoveNotSupportedException) {
            throw IOException("Storage cannot rename a folder in one step.", unsupported)
        }
    }

    /** Termux's one-time package configuration after unpacking; a failure is logged in the state only if a later step needs it. */
    private suspend fun secondStage() {
        val stage = "${CliRunScript.RUNTIME_PREFIX}/etc/termux/termux-bootstrap/second-stage/termux-bootstrap-second-stage.sh"
        if (!File(root, stage.removePrefix("/")).isFile) return
        val result = execGuest(listOf("${CliRunScript.RUNTIME_PREFIX}/bin/bash", stage), SECOND_STAGE_TIMEOUT_MILLIS)
        if (result.startFailure != null) throw IOException("Could not start the runtime: ${result.startFailure}")
    }

    /** Which of [names] the runtime finds, or null when it is not ready. */
    suspend fun probe(names: List<String>): CliProbe? {
        if (mutableState.value != CliRuntimeState.Ready) return null
        val nonce = newNonce()
        val script = CliRunScript.probeScript(nonce, names) ?: return null
        val result = runScript(script, PROBE_TIMEOUT_MILLIS)
        return CliRunResultParser.parseProbe(result.output, nonce).takeIf { it.ready }
    }

    /**
     * Runs [script] with the runtime's bash. The script is a file under the guest's home for the length of the run (it holds the task's
     * prompt, as the run folder does) and is deleted afterwards. [extraEnvironment] is for the one-shot repository token: it is set
     * on this process only, never in an argument or on disk. One script at a time, so two runs never fight over the proot temp folder.
     */
    suspend fun runScript(script: String, timeoutMillis: Long, extraEnvironment: Map<String, String> = emptyMap(), onLine: ((String) -> Unit)? = null): RuntimeExecResult =
        gate.run { execScript(script, timeoutMillis, extraEnvironment, onLine) }

    /**
     * As [runScript], for one command the keeper allowed. It takes no run's place: the agent that asked for it may be
     * running in the runtime itself, and waiting for it.
     */
    suspend fun commandScript(script: String, timeoutMillis: Long): RuntimeExecResult = execScript(script, timeoutMillis, emptyMap(), null)

    /** As [runScript], for a script that installs: one install at a time. */
    suspend fun installScript(script: String, timeoutMillis: Long, onLine: ((String) -> Unit)? = null): RuntimeExecResult =
        gate.install { execScript(script, timeoutMillis, emptyMap(), onLine) }

    private suspend fun execScript(script: String, timeoutMillis: Long, extraEnvironment: Map<String, String>, onLine: ((String) -> Unit)?): RuntimeExecResult =
        run {
            val folder = File(home, ".aive-scripts")
            val file = File(folder, newNonce() + ".sh")
            try {
                withContext(Dispatchers.IO) {
                    folder.mkdirs()
                    file.writeText(script)
                    file.setReadable(true, true)
                }
                val guestPath = CliRunScript.RUNTIME_HOME + "/.aive-scripts/" + file.name
                execGuest(listOf("${CliRunScript.RUNTIME_PREFIX}/bin/bash", guestPath), timeoutMillis, extraEnvironment, onLine)
            } finally {
                withContext(kotlinx.coroutines.NonCancellable) { runCatching { file.delete() } }
            }
        }

    /** The proot command line: the same binds as Termux's `termux-chroot`, with this app's private tree as the root. */
    private fun prootCommand(guest: List<String>, binds: List<Pair<File, String>> = emptyList()): List<String> = buildList {
        add(lib("libproot.so").absolutePath)
        add("--kill-on-exit")
        add("-r"); add(root.absolutePath)
        listOf("/system", "/apex", "/vendor", "/dev", "/proc").filter { File(it).exists() }.forEach { add("-b"); add(it) }
        if (File("/linkerconfig/ld.config.txt").exists()) { add("-b"); add("/linkerconfig/ld.config.txt") }
        // Folders of the app's own that the guest is given a path to (a model's files): host folder, then where the guest sees it.
        binds.forEach { (host, guestPath) -> add("-b"); add(host.absolutePath + ":" + guestPath) }
        // The prefix's folders where programs expect them (/bin/sh above all), as termux-chroot does; apt and dpkg start hooks through /bin/sh.
        ProotRuntimeLayout.chrootBinds(prefix.absolutePath).forEach { (host, guestPath) ->
            File(root, guestPath.removePrefix("/")).mkdirs()
            if (File(host).exists()) { add("-b"); add("$host:$guestPath") }
        }
        add("-w"); add(CliRunScript.RUNTIME_HOME)
        addAll(guest)
    }

    /** A program left running in the guest (a model server): its output's tail, whether it is alive, and a way to stop it. */
    internal class GuestService(private val process: Process) {
        private val tail = StringBuffer()

        init {
            // Drained on a thread of its own so a chatty server never blocks on a full pipe; only the last part is kept.
            Thread({
                runCatching {
                    process.inputStream.bufferedReader().use { reader ->
                        val buffer = CharArray(4096)
                        while (true) {
                            val n = reader.read(buffer)
                            if (n < 0) break
                            tail.append(buffer, 0, n)
                            if (tail.length > TAIL_CHARS * 2) tail.delete(0, tail.length - TAIL_CHARS)
                        }
                    }
                }
            }, "guest-service-output").apply { isDaemon = true; start() }
        }

        val alive: Boolean get() = process.isAlive

        /** The last of what it printed. */
        fun output(): String = tail.toString().takeLast(TAIL_CHARS)

        fun stop() {
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
        }

        private companion object {
            const val TAIL_CHARS = 4_000
        }
    }

    /**
     * Starts [guest] in the runtime and leaves it running, with [binds] mapped into the guest and [extraEnvironment] set on it (a key goes here, never in an
     * argument). It has its own proot temp folder, so it never fights a script run for the one the scripts share. Null, with the reason in [failure], when it would not start.
     */
    suspend fun startService(
        guest: List<String>,
        binds: List<Pair<File, String>>,
        extraEnvironment: Map<String, String>,
        failure: (String) -> Unit,
    ): GuestService? {
        unavailableReason()?.let { failure(it); return null }
        val tmp = File(dataRoot, "proot-tmp-service").also { it.mkdirs() }
        // A mount point exists in the guest before something is mapped onto it.
        binds.forEach { (_, guestPath) -> File(root, guestPath.removePrefix("/")).mkdirs() }
        val builder = guestBuilder(guest, binds, tmp, extraEnvironment)
        return withContext(Dispatchers.IO) {
            try {
                GuestService(builder.start().also { it.outputStream.close() })
            } catch (problem: IOException) {
                failure(problem.message ?: "proot would not start")
                null
            }
        }
    }

    private fun guestBuilder(guest: List<String>, binds: List<Pair<File, String>>, tmp: File, extraEnvironment: Map<String, String>): ProcessBuilder {
        val builder = ProcessBuilder(prootCommand(guest, binds))
        builder.redirectErrorStream(true)
        val environment = builder.environment()
        environment.clear()
        val host = hostEnvironment()
        ANDROID_VARIABLES.forEach { name -> host[name]?.let { environment[name] = it } }
        environment["PROOT_LOADER"] = lib("libproot-loader.so").absolutePath
        environment["PROOT_TMP_DIR"] = tmp.absolutePath
        environment["PROOT_NO_SECCOMP"] = "1"
        environment["LD_LIBRARY_PATH"] = nativeLibraryDir.absolutePath
        environment["HOME"] = CliRunScript.RUNTIME_HOME
        environment["PREFIX"] = CliRunScript.RUNTIME_PREFIX
        environment["PATH"] = CliRunScript.RUNTIME_PATH
        environment["TMPDIR"] = CliRunScript.RUNTIME_PREFIX + "/tmp"
        environment["LANG"] = "en_US.UTF-8"
        environment["TERM"] = "dumb"
        environment.putAll(extraEnvironment)
        return builder
    }

    private suspend fun execGuest(guest: List<String>, timeoutMillis: Long, extraEnvironment: Map<String, String> = emptyMap(), onLine: ((String) -> Unit)? = null): RuntimeExecResult {
        unavailableReason()?.let { return RuntimeExecResult(-1, "", false, it) }
        // A temp folder for each proot, so runs side by side never touch one another's.
        val tmp = File(prootTmp, newNonce()).also { it.mkdirs() }
        val builder = guestBuilder(guest, emptyList(), tmp, extraEnvironment)
        return withContext(Dispatchers.IO) {
            val process = try {
                builder.start()
            } catch (failure: IOException) {
                return@withContext RuntimeExecResult(-1, "", false, failure.message ?: "proot would not start")
            }
            try {
                process.outputStream.close()
                val reader = async { readTail(process.inputStream, MAX_OUTPUT_BYTES, onLine) }
                val deadline = System.nanoTime() + timeoutMillis * 1_000_000
                var timedOut = false
                while (process.isAlive) {
                    ensureActive()
                    if (System.nanoTime() > deadline) {
                        timedOut = true
                        process.destroyForcibly()
                        break
                    }
                    delay(100)
                }
                val exit = if (timedOut) -1 else runCatching { process.waitFor() }.getOrDefault(-1)
                RuntimeExecResult(exit, reader.await(), timedOut, null)
            } finally {
                // Cancelled or finished: nothing of it is left running (proot's --kill-on-exit ends the guest with it).
                if (process.isAlive) process.destroyForcibly()
                runCatching { deleteTree(tmp) }
            }
        }
    }

    /** Reads [input] to its end keeping only the last [max] bytes. */
    private fun readTail(input: java.io.InputStream, max: Int, onLine: ((String) -> Unit)? = null): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        val lines = onLine?.let { LineSplitter(it) }
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            lines?.feed(buffer, n)
            out.write(buffer, 0, n)
            if (out.size() > max * 2) {
                val bytes = out.toByteArray()
                out.reset()
                out.write(bytes, bytes.size - max, max)
            }
        }
        lines?.finish()
        val bytes = out.toByteArray()
        return String(bytes, maxOf(0, bytes.size - max), minOf(bytes.size, max), Charsets.UTF_8)
    }

    /** Deletes a run's folder from the guest's home, for a run that was stopped before its own script could clean up. */
    /** What run [runId] printed, by stream name (the end of each), and removes it from the runtime. */
    fun takeRunLog(runId: String): List<Pair<String, String>> {
        val folder = File(home, ".aive-logs/" + CliRunScript.safeRunId(runId))
        val streams = listOf("clone" to "clone.out", "stdout" to "out", "stderr" to "err").map { (name, file) ->
            name to runCatching { tailOf(File(folder, file), CliRunLog.MAX_SECTION_CHARS + 1) }.getOrDefault("")
        }
        runCatching { deleteTree(folder) }
        return streams
    }

    private fun tailOf(file: File, max: Int): String {
        if (!file.isFile) return ""
        RandomAccessFile(file, "r").use { handle ->
            val size = minOf(handle.length(), max.toLong())
            handle.seek(handle.length() - size)
            val bytes = ByteArray(size.toInt())
            handle.readFully(bytes)
            return bytes.decodeToString()
        }
    }

    /** Saves a run's log where the keeper can pull it. */
    fun saveRunLog(name: String, text: String) = keepLog(name, text)

    fun removeRun(runId: String) {
        runCatching { deleteTree(File(home, ".aive-cli/" + CliRunScript.safeRunId(runId))) }
        runCatching { deleteTree(File(home, "$DOCS_FOLDER/" + CliRunScript.safeRunId(runId))) }
    }

    /**
     * Copies the app's documentation at [source] into the runtime's home for one run, where its CLI can read it, and returns the path
     * as the guest sees it; null when there is none or it could not be copied. A copy per run: a run can write to its own only.
     * [removeRun] deletes it. A link the guest left where the folder goes is removed, never written through.
     */
    suspend fun shareDocs(runId: String, source: String?): String? {
        val from = source?.let(::File)?.takeIf { it.isDirectory } ?: return null
        val name = CliRunScript.safeRunId(runId)
        return withContext(Dispatchers.IO) {
            runCatching {
                if (Files.isSymbolicLink(home.toPath())) return@runCatching null
                val parent = File(home, DOCS_FOLDER)
                if (Files.isSymbolicLink(parent.toPath())) Files.delete(parent.toPath())
                val target = File(parent, name)
                deleteTree(target)
                from.copyRecursively(target)
                "${CliRunScript.RUNTIME_HOME}/$DOCS_FOLDER/$name"
            }.getOrNull()
        }
    }

    /** Deletes everything the runtime holds and cancels a preparation in progress. */
    suspend fun remove() {
        synchronized(prepareLock) { prepareJob?.cancel() }
        prepareJob?.join()
        gate.alone {
            withContext(Dispatchers.IO) {
                listOf(root, staging, previous, File(dataRoot, "download"), prootTmp, File(dataRoot, "proot-tmp-service")).forEach { deleteTree(it) }
                kitManifest.delete()
                readyMarker.delete()
            }
        }
        mutableState.value = initialState()
    }

    /** Bytes the runtime holds on disk, for the status line; 0 when none. */
    fun sizeOnDisk(): Long = runCatching {
        var total = 0L
        listOf(root, File(dataRoot, "download")).forEach { folder ->
            if (folder.exists()) Files.walkFileTree(folder.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    total += attrs.size()
                    return FileVisitResult.CONTINUE
                }
            })
        }
        total
    }.getOrDefault(0L)

    fun newNonce(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    /** Deletes [folder] without following a link out of it (the guest's links point at paths of its own). */
    private fun deleteTree(folder: File) {
        if (!Files.exists(folder.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(folder.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    private companion object {
        const val DOCS_FOLDER = ".aive-docs"
        const val MAX_OUTPUT_BYTES = 150_000
        const val PROBE_TIMEOUT_MILLIS = 60_000L
        const val SECOND_STAGE_TIMEOUT_MILLIS = 5 * 60_000L
        const val INSTALL_TIMEOUT_MILLIS = 40 * 60_000L

        /** What the system linker inside the guest needs from the app's own environment; nothing else is passed on. */
        val ANDROID_VARIABLES = listOf(
            "ANDROID_ROOT", "ANDROID_DATA", "ANDROID_RUNTIME_ROOT", "ANDROID_TZDATA_ROOT", "ANDROID_I18N_ROOT", "ANDROID_ART_ROOT",
            "ANDROID_STORAGE", "EXTERNAL_STORAGE", "BOOTCLASSPATH",
        )
    }
}

/**
 * Cuts a stream of bytes into lines as they arrive (at a newline or a carriage return, so an installer's redrawn progress line counts each time),
 * and hands each non-blank one, held to [MAX_LINE] characters, to [onLine]. A line that has not ended when the stream does is handed over by [finish].
 */
internal class LineSplitter(private val onLine: (String) -> Unit) {
    private val line = ByteArrayOutputStream()

    fun feed(bytes: ByteArray, count: Int) {
        for (i in 0 until count) {
            val b = bytes[i]
            if (b == '\n'.code.toByte() || b == '\r'.code.toByte()) emit() else if (line.size() < MAX_LINE * 4) line.write(b.toInt())
        }
    }

    fun finish() = emit()

    private fun emit() {
        if (line.size() == 0) return
        val text = String(line.toByteArray(), Charsets.UTF_8).trim().take(MAX_LINE)
        line.reset()
        if (text.isNotEmpty()) onLine(text)
    }

    private companion object { const val MAX_LINE = 300 }
}
