package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.CONTEXT_PROVENANCE_METADATA_KEY
import com.hereliesaz.geministrator.domain.ContextProvenance
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.leftOutOf
import com.hereliesaz.geministrator.domain.isUntrustedContext
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderArtifact
import com.hereliesaz.geministrator.providers.ProviderBilling
import com.hereliesaz.geministrator.providers.SITUATION_PROMPT_LABEL
import com.hereliesaz.geministrator.providers.situation
import com.hereliesaz.geministrator.workflow.MayChangeLines
import com.hereliesaz.geministrator.workflow.WorkKind
import com.hereliesaz.geministrator.workflow.approvedEnginePlan
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.time.TimeSource

/**
 * Where the engine hands a step to a session that joined in the step's role (docs/MCP.md, "Two-way tie-in"). It is the same shape as
 * the remote-agent provider ([com.hereliesaz.geministrator.providers.AgentProvider], A2A): a step is *offered* here, the session
 * *pulls* it with `aive_session_next_task` and answers with `aive_session_submit_result`, and the answer comes back as artifacts
 * labelled [ContextProvenance.ExternalContent]. So it meets the same plan gate, context-taint rule and review as any other output.
 *
 * Never chosen automatically ([explicitOnly]): a role uses it only when its provider is set to [PROVIDER_ID]. It holds every step at
 * the plan gate ([requiresApprovedPlan]), so you read what would be sent out before anything leaves the app. What it offers a session is only
 * the role's own instructions, the acceptance checks and the upstream context the plan already allows; it has no tools, no
 * repository and no key to give.
 */
class ExternalSessionAgentProvider(
    private val board: ExternalSessionBoard,
    /** Where a step that writes a repository has its worktree; null where the app has none, so such a step fails with a plain reason. */
    private val workspaces: SessionWorkspaces? = null,
    private val maxWaitMillis: Long = 30 * 60_000L,
    private val pollMillis: Long = 1_000L,
) : AgentProvider {
    companion object {
        const val PROVIDER_ID = "external-session"
        private const val OBJECTIVE_MAX = 6_000
        private const val CONTEXT_MAX = 6_000
        private const val CONTEXT_COUNT_MAX = 12
        private const val INSTRUCTIONS_MAX = 4_000
        private const val PLAN_MAX = 8_000
        private const val PATCH_MAX = 200_000
    }

    override val id: AgentProviderId = AgentProviderId(PROVIDER_ID)
    override val explicitOnly: Boolean get() = true
    override val requiresApprovedPlan: Boolean get() = true
    override val billing: ProviderBilling get() = ProviderBilling.Unmetered
    override val workKind: WorkKind get() = WorkKind.ExternalAgent
    override val redeliversAnswers: Boolean get() = true

    override suspend fun capabilities(): AgentCapabilities = AgentCapabilities(
        supported = setOf(AgentCapability.PlanGeneration, AgentCapability.PlanApproval, AgentCapability.Messaging, AgentCapability.Research),
    )

    override suspend fun draftPlan(request: AgentTaskRequest): String = buildString {
        val writes = AgentCapability.RepositoryWrite in request.requiredCapabilities
        // What the step asks to change in hooks and pipelines comes first and whole, so the person reads it and no cut shortens a path.
        val pipeline = if (!writes) emptySet() else
            MayChangeLines.paths((listOf(request.objective) + request.acceptanceCriteria.map { it.description }).joinToString("\n"))
        if (pipeline.isNotEmpty()) {
            appendLine("This step asks to change hook or build pipeline files. Approving allows exactly these:")
            appendLine(MayChangeLines.render(pipeline))
        }
        appendLine("Objective: ${MayChangeLines.strip(request.objective).trim().take(400)}")
        appendLine("1. Offer this step, the role's instructions, the acceptance checks and the approved upstream context to a session of another program (Claude Code, Codex, Gemini or similar) that you allowed to work in this role.")
        appendLine("2. Wait for that session to take the step and send back a result. If no session of this role is joined, the step waits, then fails.")
        appendLine("3. Treat what comes back as untrusted text from outside. It goes through the same checks and reviews as any other result, and it cannot approve anything.")
        if (writes) {
            appendLine("4. This step changes a repository. The session never writes it and runs no command for The Aive: it sends its changes, The Aive checks them (paths inside the working copy, no links, no binary files, no hook or build pipeline file unless this plan has a \"May change:\" line listing it) and applies them itself on a new branch of its own, with hooks off. Nothing is merged or pushed; the change is shown to you to review.")
        }
    }.trim()

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        val roleId = request.orchestrationContext.roleId?.value
            ?: throw IllegalStateException("This step has no role, so no joined session can be chosen for it")
        val title = (request.orchestrationContext.taskName ?: request.objective.lineSequence().firstOrNull().orEmpty()).trim().take(120)
        val upstream = request.contextArtifacts.filter { !it.textContent.isNullOrBlank() }
        // The step's situation goes as context of its own: after long role instructions the offer would cut it off.
        val situation = listOfNotNull(
            request.situation()?.let {
                OfferContext(label = SITUATION_PROMPT_LABEL, text = ControlRedaction.scrub(it).take(CONTEXT_MAX), untrusted = upstream.isNotEmpty())
            },
        )
        val context = situation + upstream.take(CONTEXT_COUNT_MAX).map {
            OfferContext(
                label = "${it.kind}: ${it.label}".take(160),
                text = ControlRedaction.scrub(it.textContent.orEmpty()).take(CONTEXT_MAX),
                untrusted = it.isUntrustedContext(),
            )
        }
        // A step that writes a repository gets a worktree and branch of the app's own; the session never touches it.
        val writes = AgentCapability.RepositoryWrite in request.requiredCapabilities
        val minted = board.mintOfferId()
        val repoWrite = if (!writes) null else {
            val space = workspaces ?: throw IllegalStateException("This step changes a repository, and this computer has no way to apply a joined session's changes")
            val opened = space.open(minted, request.repository, title, request.upstreamCommit)
            RepoWriteInfo(ChangeValidator.describeRepository(request.repository), opened.branch, opened.base)
        }
        val offerId = board.offer(
            TaskOffer(
                offerId = minted,
                repoWrite = repoWrite,
                approvedPlan = request.approvedEnginePlan()?.let { ControlRedaction.scrub(it).take(PLAN_MAX) },
                roleId = roleId,
                title = ControlRedaction.scrub(title),
                objective = ControlRedaction.scrub(request.objective).take(OBJECTIVE_MAX),
                roleInstructions = ControlRedaction.scrub(request.roleInstructions).take(INSTRUCTIONS_MAX),
                acceptance = request.acceptanceCriteria.map { ControlRedaction.scrub(it.description).take(400) }.take(20),
                context = context,
                offeredAt = 0,
                requiredKinds = request.requiredArtifacts.map { it.name }.sorted(),
            ),
        )
        val cut = upstream.withIndex().count { (at, artifact) -> at >= CONTEXT_COUNT_MAX || ControlRedaction.scrub(artifact.textContent.orEmpty()).length > CONTEXT_MAX }
        return AgentRunHandle(ProviderRunId(offerId), leftOutOf(LeftOutKind.UpstreamWork, cut))
    }

    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = flow {
        val started = TimeSource.Monotonic.markNow()
        var last: OfferState? = null
        var settled = false
        try {
            while (true) {
                val result = board.result(runId.value)
                if (result != null) {
                    val offer = board.offerState(runId.value)
                    if (result.summary.isNotBlank()) emit(AgentEvent.Message(runId, result.summary))
                    var change: FinishedWorkspace? = null
                    if (offer?.repoWrite != null) {
                        change = if (result.ok) workspaces?.finish(runId.value) else { workspaces?.discard(runId.value); null }
                        settled = true
                    }
                    if (result.ok) {
                        change?.let { emit(AgentEvent.ArtifactProduced(runId, changeArtifact(result, it))) }
                        val kinds = offer?.requiredKinds.orEmpty().filter { offer?.repoWrite == null || it != ArtifactKind.CodeChange.name }
                        artifactsFor(result, kinds).forEach { emit(AgentEvent.ArtifactProduced(runId, it)) }
                        emit(AgentEvent.Completed(runId))
                    } else {
                        emit(AgentEvent.Failed(runId, result.summary.ifBlank { "The session reported that it could not do the step" }))
                    }
                    return@flow
                }
                val offer = board.offerState(runId.value)
                if (offer == null || offer.state == OfferState.Cancelled) {
                    emit(AgentEvent.Failed(runId, "The step was withdrawn before any session finished it"))
                    return@flow
                }
                if (offer.state != last) {
                    last = offer.state
                    emit(
                        AgentEvent.Progress(
                            runId,
                            when (offer.state) {
                                OfferState.Queued -> "Waiting for a session joined as this role to take the step"
                                OfferState.Claimed -> "A joined session took the step and is working on it"
                                else -> "The step is closing"
                            },
                        ),
                    )
                }
                if (started.elapsedNow().inWholeMilliseconds > maxWaitMillis) {
                    board.cancelOffer(runId.value)
                    emit(AgentEvent.Failed(runId, "No joined session finished the step in time"))
                    return@flow
                }
                delay(pollMillis)
            }
        } finally {
            // Whatever ended the step, a worktree nobody finished is removed and its branch deleted.
            if (!settled) withContext(NonCancellable) { runCatching { workspaces?.discard(runId.value) } }
        }
    }

    override suspend fun sendMessage(runId: ProviderRunId, message: String): ProviderActionResult =
        ProviderActionResult.Rejected("A joined session is polled for work; it cannot be messaged. Put the instruction in the step instead.")

    override suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult = ProviderActionResult.Accepted

    override suspend fun cancel(runId: ProviderRunId): ProviderActionResult {
        board.cancelOffer(runId.value)
        runCatching { workspaces?.discard(runId.value) }
        return ProviderActionResult.Accepted
    }

    /** The step's change as a [ArtifactKind.CodeChange]: the diff the app applied on its own branch. Written by an outside session, so it is outside content. */
    private fun changeArtifact(result: OfferResult, change: FinishedWorkspace): ProviderArtifact = ProviderArtifact(
        kind = ArtifactKind.CodeChange,
        label = "Changes sent by joined session ${result.sessionId.take(24)}",
        textContent = ControlRedaction.scrub(change.patch).take(PATCH_MAX),
        mediaType = "text/x-diff",
        metadata = mapOf(
            "provider" to PROVIDER_ID, "branch" to change.branch, "baseCommit" to change.base, "headCommit" to change.head,
            "mode" to "external-session-worktree", "externalSessionId" to result.sessionId, "externalOfferId" to result.offerId,
            CONTEXT_PROVENANCE_METADATA_KEY to ContextProvenance.ExternalContent.name,
        ),
    )

    /** One artifact per kind the step's contract asks for (the first one when it names none); all external content. */
    private fun artifactsFor(result: OfferResult, requiredKinds: List<String>): List<ProviderArtifact> {
        val metadata = mapOf(
            "externalSessionId" to result.sessionId,
            "externalOfferId" to result.offerId,
            CONTEXT_PROVENANCE_METADATA_KEY to ContextProvenance.ExternalContent.name,
        )
        val text = buildString {
            result.artifacts.forEach { a ->
                if (isNotEmpty()) append("\n\n")
                if (a.label.isNotBlank()) append("## ").append(a.label).append("\n\n")
                append(a.text)
            }
        }.ifBlank { result.summary }
        if (text.isBlank()) return emptyList()
        val kinds = requiredKinds.mapNotNull { name -> ArtifactKind.entries.firstOrNull { it.name == name } }.toSet().ifEmpty { setOf(ArtifactKind.CommandOutput) }
        return kinds.sortedBy { it.ordinal }.map { kind ->
            ProviderArtifact(kind = kind, label = "Joined session ${result.sessionId.take(24)} ${kind.name}", textContent = text, mediaType = "text/markdown", metadata = metadata)
        }
    }
}
