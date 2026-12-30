package com.hereliesaz.aive

import android.content.Context
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.mcp.GivenSecrets
import com.hereliesaz.geministrator.providers.cli.CliAgentHost
import com.hereliesaz.geministrator.providers.cli.CliAgentSpec
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliAgentStatus
import com.hereliesaz.geministrator.providers.cli.CliPhoneSignIn
import com.hereliesaz.geministrator.providers.cli.CliProbe
import com.hereliesaz.geministrator.providers.cli.CliRunBuild
import com.hereliesaz.geministrator.providers.cli.CliRunMode
import com.hereliesaz.geministrator.providers.cli.CliRunRequest
import com.hereliesaz.geministrator.providers.cli.CliRunLog
import com.hereliesaz.geministrator.providers.cli.CliRunResult
import com.hereliesaz.geministrator.providers.cli.CliRunResultParser
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.cli.CliRunStatus
import com.hereliesaz.geministrator.providers.cli.CliTestResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Which vendor CLIs the keeper turned on, on this phone. Plain switches; no key or token is ever stored here (a pasted sign-in is sealed in [AndroidCliSignInStore]).
 * "Passing keys" also lets the clone use the linked repository's token (one-shot, see [CliRunRequest.useRepositoryToken]).
 */
internal class AndroidCliAgentSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("cli-agents", Context.MODE_PRIVATE)
    fun enabled(id: String): Boolean = prefs.getBoolean("$id.enabled", false)
    fun setEnabled(id: String, value: Boolean) = prefs.edit().putBoolean("$id.enabled", value).apply()
    fun passKeys(id: String): Boolean = prefs.getBoolean("$id.pass-keys", false)
    fun setPassKeys(id: String, value: Boolean) = prefs.edit().putBoolean("$id.pass-keys", value).apply()
    fun allowProjectConfig(id: String): Boolean = prefs.getBoolean("$id.allow-project-config", false)
    fun setAllowProjectConfig(id: String, value: Boolean) = prefs.edit().putBoolean("$id.allow-project-config", value).apply()
}

/**
 * The phone's CLI agents as the Keeper's room sees them (docs/Local-CLI-Agents.md, "On a phone"): which are installed in the hidden
 * Linux runtime, which the keeper turned on, Install (the one `apt-get install` / `npm install -g` for that CLI, run only when pressed)
 * and Test. Everything it says is in plain words; there is no terminal.
 */
internal class AndroidCliAgents(
    private val runtime: AndroidCliRuntime,
    private val settings: AndroidCliAgentSettings,
    private val scope: CoroutineScope,
    private val signIns: AndroidCliSignInStore,
    private val onChanged: () -> Unit = {},
) : CliAgentHost {
    private val tests = mutableMapOf<String, CliTestResult>()
    private val probeLock = Mutex()
    private var probe: CliProbe? = null
    /** The installs pressed and not finished, oldest first: the first holds the Linux runtime, the rest wait their turn (it runs one script at a time). */
    private val installQueue = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val installFailures = mutableMapOf<String, String>()

    private val probeNames: List<String> by lazy {
        CliAgentSpecs.all.filter { it.androidInstall != null }.flatMap { it.binaries }.distinct()
    }

    /** The CLI's program path inside the runtime, or null when it is not installed (or the runtime is not ready). Asks the runtime once, then remembers. */
    suspend fun locate(spec: CliAgentSpec): String? {
        val found = currentProbe()?.found ?: return null
        return spec.binaries.firstNotNullOfOrNull { found[it] }
    }

    private suspend fun currentProbe(): CliProbe? = probeLock.withLock {
        probe ?: runtime.probe(probeNames).also { probe = it }
    }

    private suspend fun forgetProbe() = probeLock.withLock { probe = null }

    override suspend fun statuses(): List<CliAgentStatus> {
        val state = runtime.state.value
        return CliAgentSpecs.all.map { spec ->
            val recipe = spec.androidInstall
            val path = if (recipe != null && state == CliRuntimeState.Ready) locate(spec) else null
            val queue = synchronized(installQueue) { installQueue.toList() }
            val working = spec.id in queue
            val ahead = queue.takeWhile { it != spec.id }.firstOrNull()?.let { CliAgentSpecs.byId(it)?.displayName ?: it }
            val note = when {
                recipe == null -> "${spec.displayName} has no known way to run on a phone yet: its maker installs it another way."
                state is CliRuntimeState.NotAvailable -> state.reason
                working && ahead != null -> "Waiting for $ahead to finish installing: the Linux runtime does one install at a time. ${spec.displayName} follows."
                working -> "Installing ${spec.displayName} in the Linux runtime. This can take several minutes."
                state is CliRuntimeState.Working -> state.stage + (state.percent?.let { " ($it%)" } ?: "") + "..."
                state is CliRuntimeState.Failed -> state.reason
                path == null && state == CliRuntimeState.NotPrepared ->
                    "The first time, it downloads a private Linux runtime for this app (about 30 MB, then packages: several hundred MB in all). " + recipe.note
                path == null -> (installFailures[spec.id]?.let { "The last install failed: $it " }.orEmpty()) + "Not installed yet. " + recipe.note
                else -> recipe.note
            }.trim().ifBlank { null }
            CliAgentStatus(
                spec = spec,
                path = path,
                version = null,
                enabled = settings.enabled(spec.id),
                passKeys = settings.passKeys(spec.id),
                lastTest = tests[spec.id],
                allowProjectConfig = settings.allowProjectConfig(spec.id),
                note = note,
                noteDetails = (state as? CliRuntimeState.Failed)?.details?.takeIf { recipe != null && !working },
                busy = working || state is CliRuntimeState.Working,
                canInstall = recipe != null && state !is CliRuntimeState.NotAvailable,
                signIn = CliPhoneSignIn.of(spec),
                signedIn = signIns.has(spec.id),
                offered = recipe != null,
            )
        }
    }

    /** The sign-in variable and its pasted value for [spec], or an empty map when it has none: set on that CLI's process alone. */
    fun signInEnvironment(spec: CliAgentSpec): Map<String, String> {
        val variable = CliPhoneSignIn.of(spec)?.variable ?: return emptyMap()
        val value = signIns.read(spec.id) ?: return emptyMap()
        return mapOf(variable to value)
    }

    override fun setSignIn(id: String, token: String?) {
        val spec = CliAgentSpecs.byId(id)
        if (spec == null || CliPhoneSignIn.of(spec) == null) return
        val clean = token?.let { CliPhoneSignIn.clean(it) }
        if (clean == null) signIns.clear(id) else signIns.write(id, clean)
        tests.remove(id)
        onChanged()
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

    override val removeRuntimeLabel: String?
        get() = if (runtime.state.value is CliRuntimeState.NotAvailable) null else "Remove the Linux runtime and free its storage"

    override suspend fun removeRuntime() {
        scope.async { runtime.remove(); forgetProbe() }.await()
        onChanged()
    }

    /** Prepares the runtime if needed, then runs the CLI's one install command. The work belongs to this host, so leaving the screen does not stop it. */
    override suspend fun install(id: String): CliTestResult = scope.async { installNow(id) }.await()

    private suspend fun installNow(id: String): CliTestResult {
        val spec = CliAgentSpecs.byId(id) ?: return CliTestResult(false, "Unknown CLI.", now(), 0)
        val recipe = spec.androidInstall
            ?: return CliTestResult(false, "${spec.displayName} has no known way to run on a phone yet.", now(), 0)
        val started = now()
        synchronized(installQueue) { if (id !in installQueue) installQueue += id }
        onChanged()
        // Everything the keeper might need to know is said in the chat log as it happens, not only on the card.
        val waitingFor = synchronized(installQueue) { installQueue.takeWhile { it != id }.firstOrNull() }?.let { CliAgentSpecs.byId(it)?.displayName ?: it }
        said(if (waitingFor == null) "Installing ${spec.displayName}…" else "${spec.displayName} is waiting for $waitingFor to finish installing: the Linux runtime does one install at a time.")
        // A long install is not silent: what the installer prints is said as it goes (see [progress]), and where it goes quiet a line a minute says it is still at it.
        val progress = InstallProgress(spec.displayName, ::said)
        val heartbeat = scope.launch {
            var minutes = 0
            while (true) { kotlinx.coroutines.delay(60_000); minutes++; if (progress.quietFor() >= 55_000) said("Still installing ${spec.displayName} (${minutes} min)…") }
        }
        val stages = scope.launch {
            var last = ""
            runtime.state.collect { st ->
                if (st is CliRuntimeState.Working) {
                    val line = "Linux runtime: " + st.stage + (st.percent?.let { " ${it / 10 * 10}%" } ?: "")
                    if (line != last) { last = line; said(line) }
                }
            }
        }
        return try {
            if (runtime.state.value != CliRuntimeState.Ready) said("Setting up the Linux runtime first (a download of about 33 MB, once).")
            val state = runtime.ensureReady()
            if (state != CliRuntimeState.Ready) {
                val why = (state as? CliRuntimeState.Failed)?.reason ?: (state as? CliRuntimeState.NotAvailable)?.reason ?: "The Linux runtime is not ready."
                said("The Linux runtime could not be set up: $why")
                return CliTestResult(false, why, now(), now() - started)
            }
            val nonce = runtime.newNonce()
            val script = CliRunScript.installScript(nonce, recipe.aptPackages, recipe.npmSpec, update = false)
                ?: return CliTestResult(false, "That install is not a plain package name.", now(), 0)
            val result = runtime.installScript(script, INSTALL_TIMEOUT_MILLIS, onLine = progress::line)
            progress.flush()
            val outcome = CliRunResultParser.parseInstall(result.output, nonce)
            forgetProbe()
            if (!outcome.ok || result.startFailure != null || result.timedOut) {
                // The end of what the install printed, so a failure is read in the chat and not guessed at.
                said("What the install printed last:\n" + result.output.trim().takeLast(INSTALL_OUTPUT_TAIL_CHARS).ifBlank { "(nothing)" })
            }
            when {
                result.startFailure != null -> CliTestResult(false, "Could not start the runtime: ${result.startFailure}", now(), now() - started)
                result.timedOut -> CliTestResult(false, "Installing took too long and was stopped.", now(), now() - started)
                !outcome.ok -> CliTestResult(
                    false,
                    clean(if (outcome.summary == CliRunResultParser.NO_INSTALL_RESULT) outcome.summary + " " + result.diagnosis() else outcome.summary),
                    now(), now() - started,
                )
                locate(spec) == null -> CliTestResult(false, "The install finished but ${spec.displayName}'s program is not in the runtime.", now(), now() - started)
                else -> CliTestResult(true, "Installed ${recipe.packageName}.", now(), now() - started)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            CliTestResult(false, failure.message ?: "The install failed.", now(), now() - started)
        } finally {
            heartbeat.cancel(); stages.cancel()
            synchronized(installQueue) { installQueue.remove(id) }
        }.also { result ->
            tests[id] = result
            said(if (result.ok) "${spec.displayName}: ${result.summary}" else "${spec.displayName} did not install: ${result.summary}")
            if (result.ok) installFailures.remove(id) else installFailures[id] = result.summary
            onChanged()
        }
    }

    /** Runs the installed CLI read-only on a tiny prompt with no repository; uses the keeper's own quota. */
    override suspend fun test(id: String): CliTestResult {
        val spec = CliAgentSpecs.byId(id) ?: return CliTestResult(false, "Unknown CLI.", now(), 0)
        if (spec.androidInstall == null) return CliTestResult(false, "${spec.displayName} has no known way to run on a phone yet.", now(), 0)
        val started = now()
        val result = try {
            val nonce = runtime.newNonce()
            val request = CliRunRequest(
                spec = spec, mode = CliRunMode.ReadOnly, repositoryUrl = null, baseRef = null, branch = "aive/cli-test-${nonce.take(8)}",
                runId = "test-${nonce.take(8)}", prompt = "Reply with the single word OK. Do not use any tools.", nonce = nonce,
                passKeys = settings.passKeys(id), signedIn = signInEnvironment(spec).isNotEmpty(), timeoutSeconds = TEST_TIMEOUT_SECONDS, commitSubject = "Test",
            )
            val ran = runCliRequest(runtime, request, repositoryToken = null, signIn = signInEnvironment(spec))
            val millis = now() - started
            when {
                ran.status == CliRunStatus.Ok && ran.answer.isNotBlank() -> CliTestResult(true, "Answered in ${millis / 1000.0} s: " + clean(ran.answer), now(), millis)
                else -> CliTestResult(false, clean(ran.reason.ifBlank { ran.answer.ifBlank { ran.stderrTail } }.ifBlank { "no output" }), now(), millis)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            CliTestResult(false, failure.message ?: "The test failed.", now(), now() - started)
        }
        tests[id] = result
        said(if (result.ok) "${spec.displayName} ${result.summary}" else "${spec.displayName} did not answer: ${result.summary}")
        return result
    }

    private fun clean(text: String) = ControlRedaction.scrub(text.trim().replace(Regex("\\s+"), " ")).take(240)

    private fun now() = System.currentTimeMillis()

    /** A line in the chat log (the journal the world mirrors into it); the journal scrubs and cuts it. */
    private fun said(text: String) = AppLog.record("Local agents", text)

    private companion object {
        const val INSTALL_OUTPUT_TAIL_CHARS = 1_500
        const val INSTALL_TIMEOUT_MILLIS = 40 * 60_000L
        const val TEST_TIMEOUT_SECONDS = 120
    }
}

/**
 * Builds and runs one [CliRunRequest] in [runtime] and reads the result; never throws except for cancellation. [repositoryToken] is
 * handed to the clone as the one-shot variable only when the request allows it and the address is https. [given] holds the values of
 * [CliRunRequest.secretNames]: variables of this process too, never in the script, and taken out of the log that is kept.
 */
internal suspend fun runCliRequest(runtime: AndroidCliRuntime, request: CliRunRequest, repositoryToken: String?, signIn: Map<String, String> = emptyMap(), given: GivenSecrets = GivenSecrets.None): CliRunResult {
    if (runtime.state.value != CliRuntimeState.Ready) {
        return failedResult("The Linux runtime is not ready: open Evolve › Local agents and press Install.")
    }
    val script = when (val built = CliRunScript.build(request)) {
        is CliRunBuild.Refused -> return failedResult(built.reason, refused = true)
        is CliRunBuild.Ready -> built.script
    }
    val token = repositoryToken?.takeIf { request.useRepositoryToken && it.isNotBlank() }
    val environment = (if (token != null) mapOf(CliRunScript.TOKEN_VARIABLE to token) else emptyMap()) +
        (if (request.signedIn) signIn else emptyMap()) + given.environment.mapKeys { (name, _) -> CliRunScript.SECRET_VARIABLE_PREFIX + name }
    var finished: RuntimeExecResult? = null
    val ran = try {
        runtime.runScript(script, (request.timeoutSeconds + 180) * 1000L, environment).also { finished = it }
    } finally {
        // Cancelled, timed out or done: what it printed is kept either way.
        val end = finished
        val outcome = when {
            end == null -> "cancelled or never started"
            end.startFailure != null -> "did not start: ${end.startFailure}"
            end.timedOut -> "timed out"
            else -> CliRunResultParser.parse(end.output, request.nonce, request.spec.outputFormat).let { "${it.status} (exit ${it.exitCode}) ${it.reason}" }
        }
        val header = listOf("agent: ${request.spec.displayName}", "run: ${request.runId}", "mode: ${request.mode}", "outcome: $outcome")
        val streams = runtime.takeRunLog(request.runId) + ("runtime" to end?.output.orEmpty())
        runtime.saveRunLog("${System.currentTimeMillis()}-${request.spec.id}-${request.runId}.log", given.mask(CliRunLog.compose(header, streams)))
        runtime.removeRun(request.runId)
    }
    if (ran.startFailure != null) return failedResult("Could not start the Linux runtime: ${ran.startFailure}")
    if (ran.timedOut) return failedResult("${request.spec.displayName} did not finish in time and was stopped.")
    return CliRunResultParser.parse(ran.output, request.nonce, request.spec.outputFormat)
}

private fun failedResult(reason: String, refused: Boolean = false) = CliRunResult(
    status = if (refused) CliRunStatus.Refused else CliRunStatus.Failed, exitCode = -1, reason = reason, branch = "", commit = "", answer = "",
    answerIsError = true, stderrTail = "", patch = "", patchTruncated = false,
)

/**
 * What an install prints, said in the chat as it goes without drowning it: the installer's chatter is thinned to one line in [EVERY_MILLIS],
 * the latest, and its errors are always said. The script's own markers (`AIVE-...`) are never said. [flush] says the last line held back.
 */
internal class InstallProgress(private val name: String, private val say: (String) -> Unit, private val clock: () -> Long = System::currentTimeMillis) {
    private var lastSaid = clock()
    private var held: String? = null

    /** How long since this install last said anything. */
    fun quietFor(): Long = clock() - lastSaid

    /** Once the script has printed its result, what follows is the end of the log again: said once already. */
    private var finished = false

    fun line(text: String) {
        if (text.startsWith("AIVE-INSTALL ")) finished = true
        if (finished || text.startsWith("AIVE-")) return
        if (ERROR.containsMatchIn(text)) { say("$name: $text"); lastSaid = clock(); held = null; return }
        held = text
        if (clock() - lastSaid >= EVERY_MILLIS) flush()
    }

    fun flush() {
        val text = held ?: return
        held = null
        lastSaid = clock()
        say("$name: $text")
    }

    private companion object {
        const val EVERY_MILLIS = 3_000L
        val ERROR = Regex("^(E:|Err:|W: Failed|npm ERR|dpkg: error)|\\bE404\\b|\\bENOTFOUND\\b|\\bETIMEDOUT\\b|\\bEAI_AGAIN\\b")
    }
}
