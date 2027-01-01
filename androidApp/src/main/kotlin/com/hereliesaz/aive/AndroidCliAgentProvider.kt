package com.hereliesaz.aive

import com.hereliesaz.geministrator.AppDocs
import com.hereliesaz.geministrator.OneRunHomeKits
import com.hereliesaz.geministrator.commands.CommandMcpServer
import com.hereliesaz.geministrator.commands.commandCaller
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.GivenSecrets
import com.hereliesaz.geministrator.mcp.SecretHolder
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import com.hereliesaz.geministrator.providers.ProviderBilling
import com.hereliesaz.geministrator.providers.SourcePreferenceStore
import com.hereliesaz.geministrator.providers.cli.CliAgentSpec
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliCommandEndpoint
import com.hereliesaz.geministrator.providers.cli.CliPrompt
import com.hereliesaz.geministrator.providers.cli.CliRunMode
import com.hereliesaz.geministrator.providers.cli.CliRunPlace
import com.hereliesaz.geministrator.providers.cli.CliRunRequest
import com.hereliesaz.geministrator.providers.cli.CliRunScript
import com.hereliesaz.geministrator.providers.cli.CliRunStatus
import com.hereliesaz.geministrator.providers.cli.OneRunKit
import com.hereliesaz.geministrator.providers.cli.OneRunKits
import com.hereliesaz.geministrator.workflow.WorkKind
import com.hereliesaz.geministrator.workflow.approvedEnginePlan
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Drives one vendor LLM CLI headless **on the phone**, inside the app's hidden Linux runtime ([AndroidCliRuntime]), as an agent
 * provider (docs/Local-CLI-Agents.md, "On a phone"). It keeps every guard the desktop's provider has:
 * - off until the keeper turns it on, and **explicit only** (no Auto work reaches it);
 * - runs **only after a person approved a plan** (the engine's plan gate);
 * - works in a fresh clone on a new `aive/cli-...` branch, with a bare environment, a timeout, and no flag that skips the CLI's own
 *   checks ([CliRunScript] refuses a command line that has one);
 * - refuses a checkout that tracks the CLI's own project settings, or a symlink that leaves it, unless the keeper allowed project settings;
 * - commits to that branch inside the runtime; nothing is merged or pushed. What comes back is the **patch** (a `CodeChange` artifact),
 *   because the runtime's checkout is deleted when the run ends.
 * What differs from the desktop: the repository is cloned by the runtime's git from its address, not taken from a folder on the phone, and
 * the app holds no vendor token: a repository token is passed to the clone only when the keeper turned on "Passing keys" for this CLI.
 */
internal class AndroidCliAgentProvider(
    private val spec: CliAgentSpec,
    private val settings: AndroidCliAgentSettings,
    private val runtime: AndroidCliRuntime,
    private val host: AndroidCliAgents,
    /** The linked repository service's token for a source, or null: handed to the clone only when "Passing keys" is on. */
    private val repositoryToken: (RepositorySource) -> String? = { null },
    private val timeoutSeconds: Int = CliRunScript.DEFAULT_TIMEOUT_SECONDS,
    /** The keeper's secrets this CLI may be given when its task names one ([AgentSecrets]); null gives none. */
    private val secrets: AgentSecrets? = null,
    /** Where a kit chosen for one run is put while its steps run ([OneRunKits]); null uses none. */
    private val oneRunKits: OneRunHomeKits? = null,
    /** The app's command tool, for a CLI that can be given it ([CliAgentSpec.commandClient]); null where nobody can be asked. */
    private val commands: CommandMcpServer? = null,
) : AgentProvider {
    override val id: AgentProviderId = AgentProviderId(spec.id)
    override val workKind: WorkKind get() = WorkKind.CliAgent

    /** Mutating work on the keeper's phone is never routed here automatically, unless the keeper chose "use my subscriptions first". */
    override val explicitOnly: Boolean get() = !SourcePreferenceStore.current.subscriptionFirst

    /** A vendor CLI under the keeper's own login: covered by the subscription they already pay for. */
    override val billing: ProviderBilling get() = ProviderBilling.Subscription

    /** Runs as the keeper: a step in a repository is held at the plan gate, so nothing has to be switched on first. */
    override val requiresApprovedPlan: Boolean get() = true

    /** A step with no repository and nothing to write runs read-only in the runtime with no clone: nothing of the keeper's is exposed, so it needs no approval. */
    override suspend fun requiresApprovedPlanFor(request: AgentTaskRequest): Boolean = !isScratch(request)

    /** A step that allows no tools at all is kept to its word by running read-only with no repository; a step with a list of tools is not. */
    override suspend fun enforcesToolFilterFor(allowsNoTools: Boolean): Boolean = allowsNoTools && SourcePreferenceStore.current.subscriptionFirst

    private fun isScratch(request: AgentTaskRequest): Boolean =
        request.repository == null && AgentCapability.RepositoryWrite !in request.requiredCapabilities

    /** [lost] is a run this provider knows only from a saved workflow: its CLI process ended with whatever started it. */
    private class Session(val request: AgentTaskRequest, var job: Job? = null, val lost: Boolean = false)

    private val holder = SecretHolder(spec.id, spec.displayName, "a program on this phone")
    private val mutex = Mutex()
    private val sessions = mutableMapOf<ProviderRunId, Session>()

    /** Empty while it is off or not installed in the runtime. */
    override suspend fun capabilities(): AgentCapabilities =
        if (settings.enabled(spec.id) && host.locate(spec) != null) AgentCapabilities(spec.capabilities) else AgentCapabilities(emptySet())

    /** A repository the runtime can clone by address, or none (a question). A repository that exists only on this phone is not reachable. */
    override suspend fun supportsRepository(repository: RepositoryRef?): Boolean =
        repository == null || cloneAddress(repository) != null

    override suspend fun draftPlan(request: AgentTaskRequest): String = CliPrompt.describe(spec, request, CliRunPlace.Phone)

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        val runId = ProviderRunId("${id.value}/${request.taskRunId.value}/${UUID.randomUUID()}")
        mutex.withLock { sessions[runId] = Session(request) }
        return AgentRunHandle(runId, CliPrompt.leftOut(request, CliRunPlace.Phone))
    }

    override suspend fun reconnect(
        runId: ProviderRunId, request: AgentTaskRequest, planGenerated: Boolean, planApproved: Boolean, planPreview: String?,
    ): ProviderActionResult {
        // Running it again would be a second paid run nobody asked for, on work the first may have half done: it is reported as failed.
        mutex.withLock { sessions.putIfAbsent(runId, Session(request, lost = true)) }
        return ProviderActionResult.Accepted
    }

    override suspend fun sendMessage(runId: ProviderRunId, message: String): ProviderActionResult =
        ProviderActionResult.Rejected("${spec.displayName} runs headless; a follow-up needs a new task")

    override suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult = ProviderActionResult.Accepted

    override suspend fun cancel(runId: ProviderRunId): ProviderActionResult {
        val job = mutex.withLock { sessions[runId]?.job }
        job?.cancel(CancellationException("Cancelled"))
        return ProviderActionResult.Accepted
    }

    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = channelFlow {
        val session = mutex.withLock { sessions[runId] } ?: run {
            send(AgentEvent.Failed(runId, "${spec.displayName} has no session ${runId.value}"))
            return@channelFlow
        }
        session.job = coroutineContext[Job]
        val request = session.request
        suspend fun fail(reason: String) = send(AgentEvent.Failed(runId, clean(reason, MAX_REASON_CHARS)))

        try {
            if (session.lost) return@channelFlow fail("${spec.displayName} was interrupted when the app closed. It was not run again; retry the task to run it.")
            val plan = if (isScratch(request)) null else request.approvedEnginePlan()
                ?: return@channelFlow fail("${spec.displayName} runs on your phone, so it runs only after a person approves its plan.")
            if (!settings.enabled(spec.id)) return@channelFlow fail("${spec.displayName} is off. Turn it on in Evolve › Local agents.")
            if (host.locate(spec) == null) return@channelFlow fail("${spec.displayName} is not installed in the Linux runtime: open Evolve › Local agents and press Install.")

            val repository = request.repository
            val url = repository?.let { cloneAddress(it) }
            if (repository != null && url == null) {
                return@channelFlow fail("${spec.displayName} on a phone clones the repository from its address, and this one has none the runtime can reach (a repository that exists only on this phone is not available to it).")
            }
            val mode = if (AgentCapability.RepositoryWrite in request.requiredCapabilities && url != null) CliRunMode.EditFiles else CliRunMode.ReadOnly
            if (AgentCapability.RepositoryWrite in request.requiredCapabilities && url == null) {
                return@channelFlow fail("${spec.displayName} needs a linked GitHub or GitLab repository to edit.")
            }
            val nonce = runtime.newNonce()
            val branch = "aive/cli-${request.taskRunId.value.filter { it.isLetterOrDigit() || it == '-' }.take(40).ifBlank { "task" }}-${UUID.randomUUID().toString().take(8)}"
            val runFolderId = "run-${nonce.take(12)}"
            val passKeys = settings.passKeys(spec.id)
            val given = secrets?.forRun(holder, request) ?: GivenSecrets.None
            // Removed with the run's folder when the run ends.
            val docs = runtime.shareDocs(runFolderId, AppDocs.location)
            // The CLI's commands run in its own checkout, through the app.
            val caller = request.commandCaller()?.takeIf { spec.commandClient != null }
            val commandSession = caller?.let { commands?.open(it, CliRunScript.runFolder(runFolderId) + "/tree") }
            val prompt = CliPrompt.build(request, plan, CliRunPlace.Phone, given, docs, commands = commandSession != null)
            val signIn = host.signInEnvironment(spec)
            val cliRequest = CliRunRequest(
                spec = spec, mode = mode, repositoryUrl = url, baseRef = repository?.defaultBranch?.takeIf { it.isNotBlank() }, branch = branch,
                runId = runFolderId, prompt = prompt, nonce = nonce, passKeys = passKeys, allowProjectConfig = settings.allowProjectConfig(spec.id),
                signedIn = signIn.isNotEmpty(), secretNames = given.environment.keys, useRepositoryToken = passKeys && url != null, timeoutSeconds = timeoutSeconds,
                commitSubject = "${spec.displayName}: ${request.objective.trim().lines().first().take(60)}", docsPath = docs,
                commandTool = commandSession?.let { CliCommandEndpoint(it.url, it.token) },
            )
            send(AgentEvent.Progress(runId, "Running ${spec.displayName} in the phone's Linux runtime (${if (mode == CliRunMode.EditFiles) "may edit files" else if (repository == null) "read only, no repository" else "read only"})"))
            val started = System.currentTimeMillis()
            val token = if (passKeys && repository != null) repositoryToken(repository.source) else null
            val kit = oneRunKits?.let { home ->
                val runKey = request.orchestrationContext.workflowRunId?.value ?: request.taskRunId.value
                OneRunKits.take(runKey, spec.id, mode == CliRunMode.EditFiles, OneRunKit.Place.Home)?.let { (chosen, files) ->
                    runCatching { home.hold(chosen, spec.id, files) }.getOrNull()?.let { said -> chosen to said }
                }
            }
            val result = try {
                kit?.let { (chosen, said) -> send(AgentEvent.Progress(runId, "Added ${chosen.label} for this run: ${said.joinToString("; ")}")) }
                runCliRequest(runtime, cliRequest, token, signIn, given)
            } finally {
                // No command runs once the CLI has ended, whatever is still waiting for an answer.
                commandSession?.close()
                kit?.let { (chosen, _) -> oneRunKits?.release(chosen) }
            }
            // Said before the status is read: a run that failed was still paid for.
            result.usage?.let { send(AgentEvent.UsageReported(runId, it.inputTokens, it.outputTokens, it.costUsd, null, System.currentTimeMillis() - started)) }

            when (result.status) {
                CliRunStatus.Ok -> Unit
                CliRunStatus.Refused -> return@channelFlow fail(result.reason)
                CliRunStatus.Malformed -> return@channelFlow fail("${spec.displayName}: ${result.reason}")
                CliRunStatus.Failed -> return@channelFlow fail(
                    result.reason.ifBlank { "${spec.displayName} failed" } + (masked(result.answer.ifBlank { result.stderrTail }).takeIf { it.isNotBlank() }?.let { ": " + it.trim().takeLast(400) } ?: ""),
                )
            }
            if (result.answerIsError) return@channelFlow fail("${spec.displayName} failed: " + masked(result.answer).trim().takeLast(400))

            val written = result.patch.lineSequence().filter { it.startsWith("+") }.joinToString("\n")
            if (masked(written) != written) return@channelFlow fail("${spec.displayName} wrote one of your secrets into a file; the change was discarded.")
            if (result.patch.isNotBlank()) {
                send(
                    AgentEvent.ArtifactProduced(
                        runId,
                        ProviderArtifact(
                            kind = ArtifactKind.CodeChange, label = "Changes by ${spec.displayName}", textContent = clean(result.patch, MAX_PATCH_CHARS), mediaType = "text/x-diff",
                            metadata = mapOf(
                                "provider" to id.value, "branch" to result.branch, "headCommit" to result.commit, "mode" to "cli-phone-runtime",
                                "patchTruncated" to result.patchTruncated.toString(), "elapsedMillis" to (System.currentTimeMillis() - started).toString(),
                            ),
                        ),
                    ),
                )
            }
            val answer = clean(result.answer, MAX_ANSWER_CHARS)
            val kinds = (request.requiredArtifacts + ArtifactKind.CommandOutput).filter { it != ArtifactKind.CodeChange }.distinct()
            kinds.forEach { kind ->
                send(
                    AgentEvent.ArtifactProduced(
                        runId,
                        ProviderArtifact(kind = kind, label = "${spec.displayName}: ${kind.name}", textContent = answer.ifBlank { "(no message)" }, mediaType = "text/markdown", metadata = mapOf("provider" to id.value, "mode" to "cli-phone-runtime")),
                    ),
                )
            }
            send(AgentEvent.Completed(runId))
        } finally {
            mutex.withLock { sessions.remove(runId) }
        }
    }

    /** A secret this CLI was given is put back as its reference before anything is cut, so no part of one is left. */
    private suspend fun clean(text: String, max: Int): String = ControlRedaction.scrub(masked(text)).take(max)

    private suspend fun masked(text: String): String = secrets?.mask(text, holder.id) ?: text

    private companion object {
        const val MAX_PATCH_CHARS = 200_000
        const val MAX_ANSWER_CHARS = 20_000
        const val MAX_REASON_CHARS = 600
    }
}

/** The address the runtime's git clones for [repository], or null when it has none that [CliRunScript] accepts. */
internal fun cloneAddress(repository: RepositoryRef): String? {
    val declared = repository.remoteUrl?.trim()?.takeIf { it.isNotEmpty() }
    val derived = when (repository.source) {
        RepositorySource.GitHub -> "https://github.com/${repository.owner}/${repository.name}.git"
        RepositorySource.GitLab -> "https://gitlab.com/${repository.owner}/${repository.name}.git"
        RepositorySource.Local -> null
    }
    val address = when {
        repository.source == RepositorySource.Local -> declared
        declared != null -> declared
        else -> derived
    }
    return address?.takeIf { CliRunScript.repositoryUrlProblem(it) == null }
}

/** The CLI providers that are on, each tied to the phone's runtime: ready to join the provider list. */
internal fun configuredAndroidCliProviders(
    settings: AndroidCliAgentSettings,
    runtime: AndroidCliRuntime,
    host: AndroidCliAgents,
    secrets: AgentSecrets? = null,
    oneRunKits: OneRunHomeKits? = null,
    commands: CommandMcpServer? = null,
    repositoryToken: (RepositorySource) -> String? = { null },
): List<AgentProvider> =
    CliAgentSpecs.all.filter { it.androidInstall != null && settings.enabled(it.id) }
        .map { spec -> AndroidCliAgentProvider(spec, settings, runtime, host, repositoryToken, secrets = secrets, oneRunKits = oneRunKits, commands = commands) }
