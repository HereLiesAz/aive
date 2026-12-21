package com.hereliesaz.geministrator

import java.io.File

/**
 * The ONNX Runtime library the app bundles (inside the `onnxruntime` jar), as a file the native core can load: Rust runs the Summary
 * Synthesizer on it (`SummaryEngine`), so it needs a path, which the jar's own loader does not give. The first call copies the library out of
 * the jar under `~/.aive/ort/<version>`; later calls reuse it.
 */
internal object DesktopOrtLibrary {
    /** The path of the library, extracted if it is not there. */
    fun path(home: File = File(System.getProperty("user.home"))): String {
        val platform = platform()
        val resource = "/ai/onnxruntime/native/${platform.directory}/${platform.fileName}"
        val bytes = DesktopOrtLibrary::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
            ?: error("The ONNX Runtime jar has no $resource")
        val target = File(home, ".aive/ort/${bytes.size}/${platform.fileName}")
        if (!target.isFile || target.length() != bytes.size.toLong()) {
            target.parentFile?.mkdirs()
            val staging = File(target.parentFile, target.name + ".part")
            staging.writeBytes(bytes)
            check(staging.renameTo(target) || run { staging.copyTo(target, overwrite = true); staging.delete(); true }) {
                "Could not place the ONNX Runtime library at ${target.path}"
            }
        }
        return target.absolutePath
    }

    internal class Platform(val directory: String, val fileName: String)

    /** The jar's layout: `ai/onnxruntime/native/<os>-<arch>/<library>`. */
    internal fun platform(osName: String = System.getProperty("os.name"), arch: String = System.getProperty("os.arch")): Platform {
        val os = osName.lowercase()
        val cpu = when (arch.lowercase()) {
            "aarch64", "arm64" -> "aarch64"
            "amd64", "x86_64", "x64" -> "x64"
            else -> error("No ONNX Runtime library for $arch")
        }
        return when {
            os.startsWith("win") -> Platform("win-$cpu", "onnxruntime.dll")
            os.startsWith("mac") || os.contains("darwin") -> Platform("osx-$cpu", "libonnxruntime.dylib")
            os.contains("linux") -> Platform("linux-$cpu", "libonnxruntime.so")
            else -> error("No ONNX Runtime library for $osName")
        }
    }
}
