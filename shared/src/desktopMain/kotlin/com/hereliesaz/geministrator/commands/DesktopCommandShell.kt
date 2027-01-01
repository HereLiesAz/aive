package com.hereliesaz.geministrator.commands

import com.hereliesaz.geministrator.net.ChildProcessEnvironment
import com.hereliesaz.geministrator.runBoundedProcess
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * Where a computer's allowed commands run: `bash`, or PowerShell on Windows, as the person themself. Their own
 * environment is not passed on, so no key or token reaches a command that way. It is not a sandbox, and a program that
 * detaches itself can outlive the time limit.
 */
class DesktopCommandShell(
    private val windows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows"),
    private val scratchRoot: File = File(System.getProperty("java.io.tmpdir"), "aive-commands"),
    private val environment: () -> Map<String, String> = { ChildProcessEnvironment.allowed(System.getenv()) },
    private val timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
) : CommandShell {
    override val name: String get() = if (windows) "PowerShell, on Windows" else "bash"

    override suspend fun scratchFolder(hiveKey: String): String {
        val hive = MessageDigest.getInstance("SHA-256").digest(hiveKey.encodeToByteArray()).take(8).joinToString("") { "%02x".format(it) }
        return File(scratchRoot, hive).apply { mkdirs() }.absolutePath
    }

    /** PowerShell takes the command as UTF-16 in Base64, so nothing of it is read by a second parser on the way. */
    internal fun commandLine(command: String): List<String> = if (windows) {
        listOf("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", Base64.getEncoder().encodeToString(command.toByteArray(Charsets.UTF_16LE)))
    } else {
        listOf("bash", "-c", command)
    }

    override suspend fun run(command: String, folder: String): CommandResult {
        val result = runBoundedProcess(commandLine(command), File(folder), environment(), timeoutMillis, MAX_COMMAND_OUTPUT_CHARS)
        val errors = result.stderr.text
        val output = result.stdout.text + if (errors.isEmpty()) "" else (if (result.stdout.text.isEmpty()) "" else "\n") + errors
        return CommandResult(result.exitCode, output.takeLast(MAX_COMMAND_OUTPUT_CHARS), result.timedOut, result.startFailure)
    }
}
