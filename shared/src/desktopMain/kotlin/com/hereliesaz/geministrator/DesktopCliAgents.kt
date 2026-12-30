package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.providers.cli.CliAgentHost
import com.hereliesaz.geministrator.providers.cli.CliAgentSpec
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliAgentStatus
import com.hereliesaz.geministrator.providers.cli.CliEvent
import com.hereliesaz.geministrator.providers.cli.CliModelLists
import com.hereliesaz.geministrator.providers.cli.CliOutputReader
import com.hereliesaz.geministrator.providers.cli.CliPromptChannel
import com.hereliesaz.geministrator.providers.cli.CliRunMode
import com.hereliesaz.geministrator.providers.cli.CliTestResult
import java.io.File
import java.nio.file.Files

/**
 * The desktop's CLI agents (docs/Local-CLI-Agents.md): which are installed, which the keeper turned on, and a
 * Test that runs the installed CLI read-only on a tiny prompt so a wrong flag for its version shows up
 * as a message instead of a failed task. Turning one on or off rebuilds the provider list through [onChanged].
 */
class DesktopCliAgents(
    private val settings: CliAgentSettings = CliAgentSettings(),
    private val runner: CliProcessRunner = ProcessCliRunner,
    private val locate: (CliAgentSpec) -> File? = { CliLocator.locate(it) },
    private val environment: () -> Map<String, String> = { System.getenv() },
    private val onChanged: () -> Unit = {},
) : CliAgentHost {
    private val versions = mutableMapOf<String, String?>()
    private val tests = mutableMapOf<String, CliTestResult>()
    private val installing = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Where each CLI is, without running it. A program's `--version` is asked only for a CLI the keeper turned on or tested:
     * merely listing the screen must not start programs the keeper never chose to run.
     */
    override suspend fun statuses(): List<CliAgentStatus> = CliAgentSpecs.all.map { spec ->
        val program = locate(spec)
        val enabled = settings.enabled(spec.id)
        val mayRun = enabled || tests.containsKey(spec.id)
        CliAgentStatus(
            spec = spec,
            path = program?.absolutePath,
            version = if (mayRun) program?.let { versions.getOrPut(it.absolutePath) { version(spec, it) } } else null,
            enabled = enabled,
            passKeys = settings.passKeys(spec.id),
            lastTest = tests[spec.id],
            allowProjectConfig = settings.allowProjectConfig(spec.id),
            canInstall = installCommand(spec) != null,
            busy = spec.id in installing,
        )
    }

    override fun setEnabled(id: String, enabled: Boolean) {
        settings.setEnabled(id, enabled)
        onChanged()
    }

    override fun setPassKeys(id: String, passKeys: Boolean) {
        settings.setPassKeys(id, passKeys)
        onChanged()
    }

    override fun setAllowProjectConfig(id: String, allow: Boolean) {
        settings.setAllowProjectConfig(id, allow)
        onChanged()
    }

    private val windows get() = System.getProperty("os.name").orEmpty().startsWith("Windows")

    /** `npm install -g <the spec's package>`, or else the vendor's own script; null where this computer has neither. */
    private fun installCommand(spec: CliAgentSpec): List<String>? =
        spec.npmPackage?.let { listOf(if (windows) "npm.cmd" else "npm", "install", "-g", it) } ?: spec.installScript?.command(windows)

    /** The one [installCommand], run in an empty folder; then the program is looked for again. */
    override suspend fun install(id: String): CliTestResult {
        val spec = CliAgentSpecs.byId(id) ?: return CliTestResult(false, "Unknown CLI.", now(), 0)
        val command = installCommand(spec)
            ?: return CliTestResult(false, "${spec.displayName} is installed from its vendor's own instructions, not from here.", now(), 0)
        val tool = command.first().removeSuffix(".cmd")
        if (!installing.add(id)) return CliTestResult(false, "${spec.displayName} is already installing.", now(), 0)
        val folder = Files.createTempDirectory("aive-cli-install-").toFile()
        val started = now()
        return try {
            val process = runner.run(command, folder, cliEnvironmentFor(spec, settings, environment()), null, INSTALL_TIMEOUT_MILLIS) { }
            val millis = now() - started
            when {
                process.startFailure != null -> CliTestResult(false, "Could not run $tool: ${process.startFailure}. Install ${if (tool == "npm") "Node.js" else tool}, or install ${spec.displayName} yourself.", now(), millis)
                process.timedOut -> CliTestResult(false, "Installing took longer than ${INSTALL_TIMEOUT_MILLIS / 1000} seconds.", now(), millis)
                process.exitCode != 0 -> CliTestResult(false, "$tool exit ${process.exitCode}: " + clean(process.stderrTail.ifBlank { "no output" }), now(), millis)
                locate(spec) == null -> CliTestResult(false, "$tool finished but ${spec.displayName} is not on this computer's path yet.", now(), millis)
                else -> CliTestResult(true, "Installed ${spec.displayName}.", now(), millis)
            }
        } catch (failure: kotlinx.coroutines.CancellationException) {
            throw failure
        } catch (failure: Exception) {
            CliTestResult(false, failure.message ?: "The install failed.", now(), now() - started)
        } finally {
            installing.remove(id)
            folder.deleteRecursively()
        }.also { tests[id] = it }
    }

    override suspend fun test(id: String): CliTestResult {
        val spec = CliAgentSpecs.byId(id) ?: return CliTestResult(false, "Unknown CLI.", now(), 0)
        val program = locate(spec) ?: return CliTestResult(false, "${spec.displayName} is not installed (looked for ${spec.binaries.joinToString()}).", now(), 0)
        val folder = Files.createTempDirectory("aive-cli-test-").toFile()
        val started = now()
        val result = try {
            val prompt = "Reply with the single word OK. Do not use any tools."
            val reader = CliOutputReader(spec.outputFormat)
            val command = try {
                CliLocator.commandFor(program, spec.arguments(CliRunMode.ReadOnly, folder.absolutePath, prompt))
            } catch (refused: IllegalArgumentException) {
                return CliTestResult(false, refused.message.orEmpty(), now(), 0).also { tests[id] = it }
            }
            val process = runner.run(
                command,
                folder, cliEnvironmentFor(spec, settings, environment()),
                if (spec.promptChannel == CliPromptChannel.Stdin) prompt else null, TEST_TIMEOUT_MILLIS,
            ) { line -> reader.read(line).filterIsInstance<CliEvent.Progress>() }
            val final = reader.finish(process.exitCode)
            val millis = now() - started
            when {
                process.startFailure != null -> CliTestResult(false, "Could not start it: ${process.startFailure}", now(), millis)
                process.timedOut -> CliTestResult(false, "It did not answer within ${TEST_TIMEOUT_MILLIS / 1000} seconds. Is it logged in?", now(), millis)
                process.exitCode != 0 || final.isError || final.text.isBlank() ->
                    CliTestResult(false, "Exit ${process.exitCode}: " + clean((final.text.ifBlank { process.stderrTail }).ifBlank { "no output" }), now(), millis)
                else -> CliTestResult(true, "Answered in ${millis / 1000.0} s: " + clean(final.text), now(), millis)
            }
        } catch (failure: kotlinx.coroutines.CancellationException) {
            throw failure
        } catch (failure: Exception) {
            CliTestResult(false, failure.message ?: "The test failed.", now(), now() - started)
        } finally {
            folder.deleteRecursively()
        }
        tests[id] = result
        return result
    }

    /** Runs the CLI's own list command. Only for a CLI the keeper turned on: listing must not start a program they never chose to run. */
    override suspend fun models(id: String): List<ListedModel> {
        val spec = CliAgentSpecs.byId(id) ?: return emptyList()
        val list = spec.models.list ?: return emptyList()
        if (!settings.enabled(id)) return emptyList()
        val program = checkNotNull(locate(spec)) { "${spec.displayName} is not installed." }
        val folder = Files.createTempDirectory("aive-cli-models-").toFile()
        try {
            val lines = mutableListOf<String>()
            val ran = runner.run(CliLocator.commandFor(program, list.arguments), folder, cliEnvironmentFor(spec, settings, environment()), null, MODELS_TIMEOUT_MILLIS) { lines += it }
            check(ran.startFailure == null) { "Could not start it: ${ran.startFailure}" }
            check(!ran.timedOut) { "It did not list its models within ${MODELS_TIMEOUT_MILLIS / 1000} seconds." }
            check(ran.exitCode == 0) { "Exit ${ran.exitCode}: " + clean(ran.stderrTail.ifBlank { "no output" }) }
            return CliModelLists.parse(list.format, lines.joinToString("\n"))
        } finally {
            folder.deleteRecursively()
        }
    }

    private suspend fun version(spec: CliAgentSpec, program: File): String? = runCatching {
        val dir = File(System.getProperty("java.io.tmpdir").orEmpty())
        val lines = mutableListOf<String>()
        runner.run(CliLocator.commandFor(program, spec.versionArgs), dir, cliEnvironmentFor(spec, settings, environment()), null, 15_000) { lines += it }
        lines.firstOrNull { it.isNotBlank() }?.trim()?.take(80)
    }.getOrNull()

    private fun clean(text: String) = ControlRedaction.scrub(text.trim().replace(Regex("\\s+"), " ")).take(240)

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val TEST_TIMEOUT_MILLIS = 90_000L
        const val INSTALL_TIMEOUT_MILLIS = 300_000L
        const val MODELS_TIMEOUT_MILLIS = 30_000L
    }
}
