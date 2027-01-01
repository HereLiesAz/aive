package com.hereliesaz.aive

import com.hereliesaz.geministrator.commands.COMMAND_TIMEOUT_MILLIS
import com.hereliesaz.geministrator.commands.CommandResult
import com.hereliesaz.geministrator.commands.CommandShell
import com.hereliesaz.geministrator.commands.MAX_COMMAND_OUTPUT_CHARS
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import java.security.MessageDigest

/** Where a phone's allowed commands run: the hidden Linux runtime. Only where the keeper has installed it. */
internal class AndroidCommandShell(private val runtime: AndroidCliRuntime) : CommandShell {
    override val name: String get() = "bash, on a Termux system"

    override val available: Boolean get() = runtime.state.value == CliRuntimeState.Ready

    // Blood is Termux's user repository's package: the Blood authors' own release does not run here.
    override val hint: String get() =
        "`apt-get` installs packages. For the Blood language: apt-get update && apt-get install -y tur-repo && apt-get update && apt-get install -y blood"

    override suspend fun scratchFolder(hiveKey: String): String =
        "${CliRunScript.RUNTIME_HOME}/.aive-commands/" +
            MessageDigest.getInstance("SHA-256").digest(hiveKey.encodeToByteArray()).take(8).joinToString("") { "%02x".format(it) }

    override suspend fun run(command: String, folder: String): CommandResult {
        if (!available) return CommandResult(-1, "", startFailure = "the Linux runtime is not installed")
        val seconds = (COMMAND_TIMEOUT_MILLIS / 1000).toInt()
        val ran = runtime.commandScript(CliRunScript.commandScript(folder, command, seconds), COMMAND_TIMEOUT_MILLIS + 30_000L)
        return CommandResult(
            exitCode = ran.exitCode,
            output = ran.output.takeLast(MAX_COMMAND_OUTPUT_CHARS),
            // `timeout` ends the command itself with 124, before the runtime's own limit.
            timedOut = ran.timedOut || ran.exitCode == 124,
            startFailure = ran.startFailure,
        )
    }
}
