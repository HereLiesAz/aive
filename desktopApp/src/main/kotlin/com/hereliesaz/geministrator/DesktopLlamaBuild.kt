package com.hereliesaz.geministrator

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One archive of llama.cpp's official release [TAG], pinned by the SHA-256 its release page gives. */
internal data class LlamaBuild(val file: String, val sha256: String, val megabytes: Int) {
    val url: String get() = "https://github.com/ggml-org/llama.cpp/releases/download/$TAG/$file"

    companion object {
        const val TAG = "b13368"

        /** The build that runs on the processor of a computer with this [os] and [architecture] (Java's names); null where the release has none. */
        fun of(os: String = System.getProperty("os.name", ""), architecture: String = System.getProperty("os.arch", "")): LlamaBuild? {
            val arm = architecture.lowercase() in setOf("aarch64", "arm64")
            if (!arm && architecture.lowercase() !in setOf("amd64", "x86_64")) return null
            return when {
                os.startsWith("Mac") ->
                    if (arm) LlamaBuild("llama-$TAG-bin-macos-arm64.tar.gz", "615d610946ca893197d29d6fe4fced29db4a65aafc06c6883617902cdf8b066c", 17) else null
                os.startsWith("Linux") ->
                    if (arm) {
                        LlamaBuild("llama-$TAG-bin-ubuntu-arm64.tar.gz", "d8d87879ea308f4f3e6bfcd2ed2b913e39da20d1da890958607be6aa51494580", 19)
                    } else {
                        LlamaBuild("llama-$TAG-bin-ubuntu-x64.tar.gz", "20bc773e5520fd593df1cd7f51d9845f4b7e565296fbda940db739727358ba83", 23)
                    }
                os.startsWith("Windows") ->
                    if (arm) {
                        LlamaBuild("llama-$TAG-bin-win-cpu-arm64.zip", "657c75770f99e64ad1be8714244af0889e68fa77cb12fc080867e497286c7598", 15)
                    } else {
                        LlamaBuild("llama-$TAG-bin-win-cpu-x64.zip", "6ddc1b22f4d41c191097cb1474e6ccc64d76f006c2b178cb04c61e64cddc103f", 26)
                    }
                else -> null
            }
        }
    }
}

/**
 * The llama.cpp the app fetches itself, for a computer that has none (docs/Local-GGUF.md): [build], kept unpacked under [directory] in a folder
 * named for its release. An archive whose SHA-256 is not the pinned one is refused, and a folder appears only once it is whole.
 */
internal class DesktopLlamaInstaller(
    private val downloader: DesktopResumableFileDownloader,
    private val directory: File = File(System.getProperty("user.home"), ".aive/llama.cpp"),
    val build: LlamaBuild? = LlamaBuild.of(),
) {
    private val home = File(directory, LlamaBuild.TAG)

    /** Its `llama-server`, or null when it is not installed. */
    fun server(): File? = serverIn(home)

    /** Downloads and unpacks [build], telling [say] what it is doing. */
    suspend fun install(say: (String) -> Unit): File = withContext(Dispatchers.IO) {
        server()?.let { return@withContext it }
        val build = checkNotNull(build) { DesktopLlamaRunner.NOT_INSTALLED }
        say("Downloading llama.cpp (${build.megabytes} MB)")
        val archive = downloader.downloadVerified(build.url, File(directory, build.file), build.sha256)
        say("Installing llama.cpp")
        val unpacked = Files.createTempDirectory(directory.toPath(), "unpacking").toFile()
        try {
            if (build.file.endsWith(".zip")) extractZipSafely(archive, unpacked) else extractTarGzSafely(archive, unpacked)
            if (serverIn(unpacked) == null) throw IOException("The llama.cpp download holds no llama-server.")
            home.deleteRecursively()
            try {
                Files.move(unpacked.toPath(), home.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(unpacked.toPath(), home.toPath())
            }
        } finally {
            unpacked.deleteRecursively()
        }
        // The archive has done its work, and so have the builds of earlier versions of the app.
        directory.listFiles().orEmpty().filter { it != home }.forEach(File::deleteRecursively)
        checkNotNull(server())
    }

    private fun serverIn(folder: File): File? =
        folder.walkTopDown().firstOrNull { it.isFile && it.name in setOf("llama-server", "llama-server.exe") }
}
