package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.control.ControlRedaction
import java.io.File
import java.io.PrintStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant

/**
 * A local crash log for the desktop app (docs/roadmap.md, Robustness): an uncaught failure on any thread is written, with its stack, to a file
 * on this computer before the process goes on or ends, so a crash leaves something to read. Nothing here sends it: the keeper can add its newest
 * crash to the report they share with the maintainer ([LocalCrashLogSetting]). The text is scrubbed of
 * the common shapes of keys, each entry is capped, and the file keeps its newest [MAX_BYTES] bytes.
 */
internal object DesktopCrashLog {
    const val MAX_BYTES: Long = 200_000
    const val MAX_ENTRY_CHARS: Int = 6_000

    /** `~/.aive/crash.log`. */
    fun defaultFile(): File = File(System.getProperty("user.home"), ".aive/crash.log")

    /**
     * Routes every uncaught failure through [record], then to whatever handler there was before. With none before, the stack goes to [console]:
     * setting a default handler stops the JVM printing it, so a crash would otherwise vanish from the terminal the app was started in.
     */
    fun install(file: File = defaultFile(), console: PrintStream = System.err) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            runCatching { record(file, thread.name, failure) }
            if (previous != null) {
                previous.uncaughtException(thread, failure)
            } else {
                console.print("Exception in thread \"${thread.name}\" ")
                failure.printStackTrace(console)
            }
        }
    }

    fun record(file: File, threadName: String, failure: Throwable, now: Instant = Instant.now()) {
        val trace = StringWriter().also { failure.printStackTrace(PrintWriter(it)) }.toString()
        val entry = "${now} thread=$threadName\n" + redactPaths(ControlRedaction.scrub(trace)).take(MAX_ENTRY_CHARS).trimEnd() + "\n\n"
        file.parentFile?.mkdirs()
        // Owner-only before anything is written: a stack can name the keeper's files. Best effort where there are no POSIX permissions.
        runCatching {
            file.createNewFile()
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
        }
        file.appendText(entry)
        if (file.length() > MAX_BYTES) {
            // Keep the newest half, from the start of an entry.
            val text = file.readText()
            val tail = text.takeLast((MAX_BYTES / 2).toInt())
            file.writeText(tail.substringAfter("\n\n", tail))
        }
    }

    /**
     * Replaces this user's home folder (and so their account name) in [text] with `~`, for both separators, so a copied log does not carry the
     * keeper's login name. [home] is the folder to hide; a blank or one-character value hides nothing.
     */
    fun redactPaths(text: String, home: String = System.getProperty("user.home").orEmpty()): String {
        val trimmed = home.trimEnd('/', '\\')
        if (trimmed.length < 2) return text
        return text.replace(trimmed, "~").replace(trimmed.replace('\\', '/'), "~")
    }

    /** The log as it stands, or null when none has been written. Read again on every call; the keeper chooses to look or copy. */
    fun read(file: File = defaultFile()): String? =
        runCatching { file.takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() } }.getOrNull()

    /** Deletes the log. True when nothing is left afterwards. */
    fun clear(file: File = defaultFile()): Boolean =
        runCatching { !file.exists() || file.delete() }.getOrDefault(false)
}
