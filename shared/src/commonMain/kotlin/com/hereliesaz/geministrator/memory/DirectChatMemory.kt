package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.queen.specialistInstanceId
import com.hereliesaz.geministrator.orchestration.ModelReply
import com.hereliesaz.geministrator.orchestration.OrchestrationAgentRuntime
import com.hereliesaz.geministrator.orchestration.OrchestrationPacket
import com.hereliesaz.geministrator.orchestration.OrchestrationPlan
import com.hereliesaz.geministrator.orchestration.PlanReviewRequest
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.orchestration.PlanVerdict
import com.hereliesaz.geministrator.orchestration.planReviewPrompt
import com.hereliesaz.geministrator.queen.ModelUse
import com.hereliesaz.geministrator.queen.QueenModel
import com.hereliesaz.geministrator.runCatchingCancellable
import com.hereliesaz.geministrator.log.AppLog
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/**
 * Direct conversations do not have a managed provider session. Compute fresh, bounded tags
 * for each actual model call from the heredity of the conversation's runs, whatever the originating or
 * receiving role. No full passages or memory addresses enter a planning packet.
 * The wrappers preserve model selection, pricing metadata, cancellation and response contracts.
 */
internal class DirectChatMemory(
    private val workflowIds: List<String>,
    private val provider: MemoryPromptContextProvider = MemoryRuntimeBridge.promptContextProvider,
    /** Explicit host-owned destination for actual replies; null leaves ordinary direct calls cue-only. */
    captureWorkflowId: String? = null,
    /** Host-owned standalone inference has a source identity for its replies; it adds nothing to what recall reaches. */
    captureStandalone: Boolean = false,
) {
    init {
        require(captureWorkflowId == null || workflowIds == listOf(captureWorkflowId))
        require(!captureStandalone || captureWorkflowId == null)
    }

    private val captureWorkflowId = captureWorkflowId ?: if (captureStandalone) {
        "session:direct:" + (1..2).joinToString("") { Random.nextLong().toULong().toString(16).padStart(16, '0') }
    } else null

    /** The bank a standalone exchange's replies are kept in; null when they go to a run's own, or nowhere. */
    val chatBank: String? = this.captureWorkflowId.takeIf { captureStandalone }

    private val captureMutex = Mutex()
    private val captureTurn = Random.nextLong().toString()
    private var replySequence = 0L
    private val stagedReplies = mutableListOf<String>()

    /** Journal what the model answered, never its input. */
    @OptIn(ExperimentalTime::class)
    private suspend fun captureReply(roleId: String, reply: String, attribution: String) {
        val workflow = captureWorkflowId ?: return
        val text = reply.trim()
        if (text.isBlank()) return
        withContext(NonCancellable) {
            captureMutex.withLock {
                val id = "direct-reply:$captureTurn:${replySequence++}"
                val now = Clock.System.now().toEpochMilliseconds()
                val request = MemoryBankRequest(
                    sourceSessionId = id,
                    text = text,
                    label = "$attribution; role=$roleId".take(512),
                    sourceKind = MemorySourceKind.AgentNote,
                    scope = MemoryBankScope(workflowRunId = workflow, roleId = roleId),
                    bankedAtEpochMillis = now,
                    occurredAtEpochMillis = now,
                )
                stagedReplies += id
                runCatchingCancellable { provider.stageRunDirectReply(workflow, request) }.onFailure {
                    AppLog.record("memory", "Direct reply capture failed: ${it::class.simpleName}")
                }
            }
        }
    }

    /** Release at the exchange boundary, even if a later model call failed or was cancelled. */
    suspend fun flushReplies() {
        val workflow = captureWorkflowId ?: return
        withContext(NonCancellable) {
            captureMutex.withLock {
                if (stagedReplies.isEmpty()) return@withLock
                val ids = stagedReplies.toList()
                stagedReplies.clear()
                runCatchingCancellable { provider.bankRunDirectReplies(workflow, ids) }.onFailure {
                    AppLog.record("memory", "Direct reply release failed: ${it::class.simpleName}")
                }
            }
        }
    }

    private suspend fun tags(session: DirectChatCueSession, text: String): List<String> =
        runCatchingCancellable {
            session.tags(text.take(12_000))
                .filter { it.startsWith("#") && it.length in 2..81 &&
                    it.drop(1).all { ch -> ch.isLetterOrDigit() || ch in "-_." } }
                .distinct().take(6)
        }.getOrDefault(emptyList())

    private suspend fun observed(session: DirectChatCueSession, text: String) {
        runCatchingCancellable { session.observeReply(text) }
    }

    /**
     * Runs one model [call] and banks the model's own words for it: every reply it gave, a cut off one and one that came to nothing too.
     * [stated] is what the call returned, for a model that reports none of its words (null when what it returned is banked by the caller).
     */
    private suspend fun <T> captured(roleId: String, what: String, source: (T) -> String?, stated: ((T) -> String)?, call: suspend () -> T): T {
        if (captureWorkflowId == null) return call()
        val heard = ModelReply()
        suspend fun bank(replies: List<ModelReply.Reply>, sourceId: String?) = replies.forEach {
            captureReply(roleId, it.text, "$what${if (it.cutOff) ", cut off" else ""} (unverified); reported Source=${sourceId ?: "unknown"}; model=unknown")
        }
        val result = try {
            withContext(heard) { call() }
        } catch (failure: Throwable) {
            bank(heard.replies, null)
            throw failure
        }
        // Only the last whole reply is known to be the reported Source's: an earlier one may be from a model the call moved on from.
        val answer = if (stated == null) null else heard.replies.lastOrNull()?.takeUnless { it.cutOff } ?: ModelReply.Reply(stated(result), cutOff = false)
        bank(if (answer != null && heard.replies.lastOrNull() === answer) heard.replies.dropLast(1) else heard.replies, null)
        if (answer != null) bank(listOf(answer), source(result))
        return result
    }

    private suspend fun capturedPlan(roleId: String, what: String, base: OrchestrationAgentRuntime, call: suspend () -> OrchestrationPlan) =
        captured(roleId, what, { base.lastSourceId }, { Json.encodeToString(OrchestrationPlan.serializer(), it) }, call)

    /** A verdict in the form a reviewer is asked to give it. */
    private fun statedVerdict(verdict: PlanVerdict): String = buildString {
        appendLine(if (verdict is PlanVerdict.Approve) "VERDICT: APPROVE" else "VERDICT: REJECT")
        appendLine(verdict.reasons)
        verdict.suggestions.forEach { appendLine(listOf("SUGGEST", it.kind.name, it.text, it.why, it.stepId.orEmpty()).joinToString(" | ")) }
    }

    /** Each companion gets its own cues, not another planner's annotated packet. */
    fun planner(base: OrchestrationAgentRuntime, roleId: String): OrchestrationAgentRuntime =
        object : OrchestrationAgentRuntime {
            override val lastSourceId: String? get() = base.lastSourceId
            private val session = provider.openDirectChat(workflowIds, roleId)
            override val planners: List<OrchestrationAgentRuntime> by lazy {
                base.planners.map { planner(it, BuiltInRoles.Planner.id.value) }
            }

            private suspend fun annotated(packet: OrchestrationPacket): OrchestrationPacket {
                val cues = tags(session, buildString {
                    append(packet.objective)
                    packet.currentPlan.forEach { append('\n').append(it.objective) }
                    packet.failures.forEach { append('\n').append(it.summary) }
                    append('\n').append(packet.instruction)
                })
                if (cues.isEmpty()) return packet
                return packet.copy(artifacts = packet.artifacts +
                    ("Associative memory tags: " +
                        cues.joinToString(" ")))
            }

            override suspend fun plan(packet: OrchestrationPacket): OrchestrationPlan = capturedPlan(roleId, "Planner reply", base) { base.plan(annotated(packet)) }.also {
                observed(session, it.steps.joinToString("\n") { step -> step.objective })
            }
            override suspend fun repair(packet: OrchestrationPacket): OrchestrationPlan = capturedPlan(roleId, "Planner repair reply", base) { base.repair(annotated(packet)) }.also {
                observed(session, it.steps.joinToString("\n") { step -> step.objective })
            }
        }

    /** A reviewer associates independently, without inheriting another participant's attention state. */
    fun reviewer(base: PlanReviewer, roleId: String): PlanReviewer = object : PlanReviewer {
        private val session = provider.openDirectChat(workflowIds, roleId)
        override val uses: List<ModelUse> get() = base.uses
        override suspend fun review(request: PlanReviewRequest): PlanVerdict {
            val cues = tags(session, planReviewPrompt(request.copy(memoryTags = emptyList())))
            return captured(roleId, "Reviewer reply", { it.answeredBy }, ::statedVerdict) { base.review(request.copy(memoryTags = cues)) }.also { verdict ->
                observed(session, verdict.toString())
            }
        }
    }

    /**
     * A host-owned resumable conversation can restore attention for the same configured role
     * revision and model route. Unknown/ambiguous roster or route identity stays transient;
     * never assign a replacement model the old participant's exposure state. Scope and role
     * remain separate parts of the checkpoint key, not access grants.
     */
    fun configuredVoice(base: QueenModel, roleId: String, conversationId: String,
        roles: List<RoleDefinition>): QueenModel {
        val role = roles.singleOrNull { it.id.value == roleId }
        val uses = base.uses
        if (role == null || uses.isEmpty() || uses.any { it.sourceId.isBlank() || it.modelId.isNullOrBlank() })
            return voice(base, roleId)
        return voice(base, roleId, conversationId, specialistInstanceId(role, uses, "direct-attention-v1"))
    }

    /** Tags are not added to a dispute's listed facts and cannot supply authority. */
    fun voice(base: QueenModel, roleId: String, conversationId: String? = null,
        participantId: String = roleId): QueenModel = object : QueenModel {
        private val session = if (conversationId == null) provider.openDirectChat(workflowIds, roleId)
            else provider.resumeDirectChat(workflowIds, roleId, conversationId, participantId)
        override val uses: List<ModelUse> get() = base.uses
        override suspend fun answer(prompt: String): String {
            val cues = tags(session, prompt)
            val asked = if (cues.isEmpty()) prompt else prompt + "\n\nAssociative memory tags: " + cues.joinToString(" ")
            return captured(roleId, "Direct agent reply", { null }, stated = null) { base.answer(asked) }.also {
                    val source = base.uses.singleOrNull()
                    captureReply(roleId, it, "Direct agent reply (unverified); " +
                        "configured Source=${source?.sourceId ?: "unknown or multiple"}; model=${source?.modelId ?: "unknown"}")
                    observed(session, it)
                }
        }
    }
}
