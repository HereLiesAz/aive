package aive.build

import java.io.File

/**
 * Build-script helpers for the aive-ffi native library (rust/crates/aive-ffi, docs/NATIVE-LIBRARIES.md): what a missing
 * toolchain does (`-Paive.native=auto|require|skip`), the host library's file name, and the folder JNA loads it from.
 */
object NativeCore {
    enum class Mode { AUTO, REQUIRE, SKIP }

    /** Reads `-Paive.native`; an absent value is [default], an unknown one fails the build rather than guessing. */
    fun mode(value: String?, default: Mode): Mode {
        if (value.isNullOrBlank()) return default
        return Mode.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("-Paive.native must be auto, require or skip, not '$value'.")
    }

    private fun osName(): String = System.getProperty("os.name").lowercase()

    private fun isWindows() = osName().contains("win")

    private fun isMac() = osName().contains("mac") || osName().contains("darwin")

    /** The file `cargo build` writes for `aive-ffi` on this machine. */
    fun hostLibraryName(): String = when {
        isWindows() -> "aive_ffi.dll"
        isMac() -> "libaive_ffi.dylib"
        else -> "libaive_ffi.so"
    }

    /** JNA's own resource folder for this machine (`com.sun.jna.Platform.RESOURCE_PREFIX`), e.g. `linux-x86-64`. */
    fun jnaResourcePrefix(): String {
        val arch = when (System.getProperty("os.arch").lowercase()) {
            "aarch64", "arm64" -> "aarch64"
            "amd64", "x86_64", "x64" -> "x86-64"
            "x86", "i386", "i686" -> "x86"
            else -> System.getProperty("os.arch").lowercase()
        }
        val os = when {
            isWindows() -> "win32"
            isMac() -> "darwin"
            else -> "linux"
        }
        return "$os-$arch"
    }

    /** True when an executable called [name] is in a PATH folder. */
    fun onPath(name: String): Boolean {
        val extensions = if (isWindows()) {
            (System.getenv("PATHEXT") ?: ".EXE;.CMD;.BAT").split(';').filter { it.isNotBlank() } + ""
        } else {
            listOf("")
        }
        return (System.getenv("PATH") ?: "").split(File.pathSeparator)
            .filter { it.isNotBlank() }
            .any { dir -> extensions.any { ext -> File(dir, name + ext).let { it.isFile && it.canExecute() } } }
    }
}
