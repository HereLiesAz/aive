package com.hereliesaz.geministrator.providers

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.leftOutOf
import com.hereliesaz.geministrator.memory.MEMORY_PROTOCOL_PROMPT_LABEL
import com.hereliesaz.geministrator.memory.MEMORY_RECALL_PROMPT_LABEL
import com.hereliesaz.geministrator.memory.MemoryBlend
import com.hereliesaz.geministrator.memory.RECALLED_ON_REQUEST_LABEL
import com.hereliesaz.geministrator.memory.joinInShares
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One generation by an on-device model, with the token counts its tokenizer saw, or, when the runtime counts none,
 * estimates of them ([tokensEstimated]).
 */
data class OnDeviceTextGeneration(
    val text: String,
    val inputTokens: Long? = null,
    val outputTokens: Long? = null,
    val tokensEstimated: Boolean = false,
)

/**
 * A text generator backed by a model installed on this device. Platforms implement it over the
 * local generator plumbing they already have (ONNX Runtime and an installed instruct model).
 */
interface OnDeviceTextGenerator {
    /** True while the model is installed; checked before every routing decision. */
    fun isReady(): Boolean

    /**
     * Why this device would decline a generation started now (hot, or too little free memory to load the model),
     * or null. Read before routing: a task the device cannot run is never sent to it.
     */
    fun holdReason(): String? = null

    suspend fun generate(system: String, user: String, maxNewTokens: Int): OnDeviceTextGeneration

    /**
     * The same call with the user text in two parts, `stablePrefix + dynamic`: the leading part repeats
     * across calls for the same role, so an engine may keep its work on it. The default ignores the split.
     */
    suspend fun generate(
        system: String,
        stablePrefix: String,
        dynamic: String,
        maxNewTokens: Int,
    ): OnDeviceTextGeneration = generate(system, stablePrefix + dynamic, maxNewTokens)

    /** How this generator's prompt-prefix cache has done, or null when it keeps none or none is loaded. */
    fun prefixStats(): PromptPrefixStats? = null
}

/**
 * Small text tasks on the device's own model: summarise, classify, extract, rewrite. It advertises
 * no [com.hereliesaz.geministrator.domain.AgentCapability], so it covers only tasks that need none,
 * never repository access, and [com.hereliesaz.geministrator.workflow.AgentProviderRegistry] prefers
 * it only for tasks whose estimated input fits [maxInputTokens]. It is never chosen to staff a role
 * on its own: the hive still needs a provider of record.
 *
 * Each run is one generation. Usage is reported like any provider's, with cost 0. A runtime that counts no tokens
 * reports estimates, and the artifact says so ([META_TOKEN_COUNTS]).
 */
class OnDeviceTextAgentProvider(
    private val generator: OnDeviceTextGenerator,
    private val maxInputTokensOverride: Int? = null,
    private val maxNewTokens: Int = DEFAULT_MAX_NEW_TOKENS,
) : AgentProvider {
    override val id: AgentProviderId = ID

    /** Task text routed here: the override, else the active runtime's own limit (LiteRT-LM has a smaller context). */
    val maxInputTokens: Int
        get() = maxInputTokensOverride
            ?: (generator as? OnDeviceTextRuntimeSource)?.activeRuntime()?.maxInputTokens
            ?: DEFAULT_MAX_INPUT_TOKENS
    override val workKind: com.hereliesaz.geministrator.workflow.WorkKind get() = com.hereliesaz.geministrator.workflow.WorkKind.OnDeviceModel

    /** A task prompt cut after the role block; see [renderTaskParts]. [recallChars] of the [recallOffered] characters of memory are in it. */
    data class TaskParts(val stable: String, val dynamic: String, val recallOffered: Int = 0, val recallChars: Int = 0)

    private enum class Phase { AwaitingApproval, Ready, Cancelled }

    private class Session(val request: AgentTaskRequest, val phase: MutableStateFlow<Phase>)

    private val mutex = Mutex()
    private val sessions = mutableMapOf<ProviderRunId, Session>()
    private var nextSequence = 1L

    /** Whether the model is installed and this device can run it now; otherwise the provider takes no work. */
    fun isAvailable(): Boolean = runCatching { generator.isReady() && generator.holdReason() == null }.getOrDefault(false)

    /** Why an installed model cannot run now, for the error that says why nothing took the task; null otherwise. */
    fun holdReason(): String? = runCatching { generator.holdReason() }.getOrNull()

    override val billing: com.hereliesaz.geministrator.providers.ProviderBilling get() = com.hereliesaz.geministrator.providers.ProviderBilling.Free


    override suspend fun capabilities(): AgentCapabilities = AgentCapabilities(supported = emptySet())

    override suspend fun draftPlan(request: AgentTaskRequest): String =
        generateOrThrow(
            request,
            planOnly = true,
        ).text.take(MAX_PLAN_PREVIEW_CHARS)

    override suspend fun start(request: AgentTaskRequest): AgentRunHandle {
        val runId = mutex.withLock {
            val sequence = nextSequence++
            ProviderRunId("${id.value}/${request.taskRunId.value}/$sequence").also { runId ->
                sessions[runId] = Session(request, MutableStateFlow(initialPhase(request, planApproved = false)))
            }
        }
        return AgentRunHandle(runId, leftOutOf(LeftOutKind.Memory, recallCut(request, maxInputTokens)))
    }

    override suspend fun reconnect(
        runId: ProviderRunId,
        request: AgentTaskRequest,
        planGenerated: Boolean,
        planApproved: Boolean,
        planPreview: String?,
    ): ProviderActionResult {
        mutex.withLock {
            runId.value.substringAfterLast('/').toLongOrNull()?.let { recovered ->
                nextSequence = maxOf(nextSequence, recovered + 1L)
            }
            if (runId !in sessions) {
                sessions[runId] = Session(request, MutableStateFlow(initialPhase(request, planApproved)))
            }
        }
        return ProviderActionResult.Accepted
    }

    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = flow {
        val session = mutex.withLock { sessions[runId] }
            ?: error("On-device session ${runId.value} is not available in this process")
        try {
            if (session.phase.value == Phase.AwaitingApproval) {
                val plan = generateOrThrow(session.request, planOnly = true)
                emit(AgentEvent.PlanGenerated(runId, plan.text.take(MAX_PLAN_PREVIEW_CHARS)))
                if (session.phase.first { it != Phase.AwaitingApproval } == Phase.Cancelled) {
                    emit(AgentEvent.Failed(runId, CANCELLED))
                    return@flow
                }
                emit(AgentEvent.PlanApproved(runId))
            }
            if (session.phase.value == Phase.Cancelled) {
                emit(AgentEvent.Failed(runId, CANCELLED))
                return@flow
            }
            emit(AgentEvent.Progress(runId, "Writing on this device…"))
            val parts = renderTaskParts(session.request, planOnly = false, maxInputTokens)
            if (parts.recallChars < parts.recallOffered) {
                emit(AgentEvent.Progress(runId, "This model has room for ${parts.recallChars} of the ${parts.recallOffered} characters memory recalled; each memory is shortened to fit."))
            }
            val mark = TimeSource.Monotonic.markNow()
            val result = try {
                generateOrThrow(session.request, planOnly = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                // Throwable, not Exception: a model too large for memory surfaces as OutOfMemoryError.
                emit(AgentEvent.Failed(runId, "On-device model: ${failure.message?.takeIf(String::isNotBlank) ?: failure::class.simpleName}"))
                return@flow
            }
            val latency = mark.elapsedNow().inWholeMilliseconds
            // cancel() only flips the phase; a generation already running finishes and is dropped.
            if (session.phase.value == Phase.Cancelled) {
                emit(AgentEvent.Failed(runId, CANCELLED))
                return@flow
            }
            emit(
                AgentEvent.ArtifactProduced(
                    runId,
                    ProviderArtifact(
                        kind = session.request.requiredArtifacts.firstOrNull() ?: ArtifactKind.Research,
                        label = "On-device response",
                        textContent = result.text,
                        mediaType = "text/markdown",
                        metadata = buildMap {
                            put("provider", id.value)
                            put("taskRunId", session.request.taskRunId.value)
                            if (result.tokensEstimated) put(META_TOKEN_COUNTS, "estimated")
                        },
                    ),
                ),
            )
            emit(
                AgentEvent.UsageReported(
                    runId = runId,
                    inputTokens = result.inputTokens,
                    outputTokens = result.outputTokens,
                    costUsd = 0.0,
                    latencyMillis = latency,
                    deliveredArtifactIds = session.request.contextArtifacts.filter { !it.textContent.isNullOrBlank() }
                        .mapTo(linkedSetOf()) { it.id.value },
                ),
            )
            emit(AgentEvent.Completed(runId))
        } finally {
            mutex.withLock { sessions.remove(runId) }
        }
    }

    override suspend fun sendMessage(runId: ProviderRunId, message: String): ProviderActionResult =
        ProviderActionResult.Rejected("The on-device model runs one generation per task; start a new task for follow-up work.")

    override suspend fun approvePlan(runId: ProviderRunId): ProviderActionResult {
        val session = mutex.withLock { sessions[runId] }
            ?: return ProviderActionResult.Rejected("On-device session ${runId.value} is not available")
        if (session.phase.value == Phase.Cancelled) {
            return ProviderActionResult.Rejected("On-device session ${runId.value} is cancelled")
        }
        session.phase.value = Phase.Ready
        return ProviderActionResult.Accepted
    }

    override suspend fun cancel(runId: ProviderRunId): ProviderActionResult {
        mutex.withLock { sessions[runId] }?.phase?.value = Phase.Cancelled
        return ProviderActionResult.Accepted
    }

    private fun initialPhase(request: AgentTaskRequest, planApproved: Boolean): Phase =
        if (request.requirePlanApproval && !planApproved) Phase.AwaitingApproval else Phase.Ready

    private suspend fun generateOrThrow(request: AgentTaskRequest, planOnly: Boolean): OnDeviceTextGeneration {
        check(isAvailable()) { "The on-device model is not installed" }
        val parts = renderTaskParts(request, planOnly, maxInputTokens)
        return generator.generate(
            system = SYSTEM_PROMPT,
            stablePrefix = parts.stable,
            dynamic = parts.dynamic,
            maxNewTokens = maxNewTokens,
        )
    }

    companion object {
        val ID = AgentProviderId("on-device")

        /** Artifact metadata key, present with the value `estimated` when the reported token counts are estimates. */
        const val META_TOKEN_COUNTS: String = "tokenCounts"

        /** About 6,000 characters: the length the local instruct model handles well alongside its answer. */
        const val DEFAULT_MAX_INPUT_TOKENS: Int = 1_500
        const val DEFAULT_MAX_NEW_TOKENS: Int = 512
        private const val MAX_PLAN_PREVIEW_CHARS = 8_000
        private const val CANCELLED = "On-device session cancelled"

        /** The one system prompt every on-device task sends; the adapter corpus (tools/app_integration_training) reads it from here. */
        const val SYSTEM_PROMPT =
            "You are a careful assistant doing one small text task: summarise, classify, extract or rewrite. " +
                "Work only from the text given. Return only the result, with no preamble. " +
                "Do not claim to have read files, run commands or changed anything."

        /**
         * The task as the on-device model sees it: the role's own instructions (not the swarm's
         * shared preamble), the objective, its acceptance criteria and upstream text artifacts.
         * [estimateTokens] of the same parts is what routing compares with [maxInputTokens].
         */
        fun renderTask(request: AgentTaskRequest, planOnly: Boolean = false, maxInputTokens: Int? = null): String =
            renderTaskParts(request, planOnly, maxInputTokens).let { it.stable + it.dynamic }

        /**
         * [estimateTokens] of the prompt as it is rendered ([renderTask]), memory recall included: the one
         * estimate of a built request's input. Before dispatch no request exists and recall is not yet
         * drawn, so [estimateTaskInputTokens][com.hereliesaz.geministrator.workflow.estimateTaskInputTokens]
         * counts the part that cannot be shortened; recall is fitted at render time (see [renderTaskParts]).
         */
        fun estimateRequestTokens(request: AgentTaskRequest, planOnly: Boolean = false): Int =
            estimateTokens(renderTask(request, planOnly).length)

        /**
         * [renderTask] in two parts whose concatenation is exactly its text. [TaskParts.stable] is the
         * leading `ROLE\n<role>\n\n` block (empty when there is no role); it repeats across every task of a
         * role, plan-only or not, so an engine can keep its work on it.
         *
         * Invariant: a non-empty [TaskParts.stable] ends with a blank line (`\n\n`) and [TaskParts.dynamic]
         * always begins with `TASK`, a letter. Qwen's pre-tokenizer isolates a run of newlines, so the
         * tokens of the two parts read one after the other are the tokens of the whole text.
         *
         * A `Memory protocol` block (stable prefix or dynamic context) renders as `MEMORY PROTOCOL\n<text>\n\n`
         * into [TaskParts.stable] right after the ROLE block: it is constant text, so the head stays
         * byte-identical across calls while memory is on. Absent, nothing is rendered.
         *
         * Memory recall ([MEMORY_RECALL_LABELS] blocks of the dynamic context) renders after the acceptance
         * criteria and before the artifacts, in the dynamic part only, so the stable prefix never changes with
         * recall. The model's own limit is the only one: when [maxInputTokens] is given and the prompt with
         * recall would exceed it, recall is given the room the rest leaves and every memory is shortened to its
         * share of it ([fitRecall]); the criteria and artifacts are what the task is, and stay whole.
         */
        fun renderTaskParts(request: AgentTaskRequest, planOnly: Boolean = false, maxInputTokens: Int? = null): TaskParts {
            val role = request.promptContext.stablePrefix.firstOrNull { it.label == ROLE_BLOCK_LABEL }?.content
                ?: request.roleInstructions
            val roleBlock = if (role.isNotBlank()) "ROLE\n" + role.trim() + "\n\n" else ""
            val protocol = memoryProtocol(request)
            val protocolBlock = if (protocol != null) "MEMORY PROTOCOL\n$protocol\n\n" else ""
            var stable = roleBlock + protocolBlock
            fun render(recall: List<Pair<String, String>>): String = buildString {
                append("TASK\n").append(request.objective.trim()).append("\n\n")
                if (request.acceptanceCriteria.isNotEmpty()) {
                    append("ACCEPTANCE CRITERIA\n")
                    request.acceptanceCriteria.forEachIndexed { index, criterion ->
                        append(index + 1).append(". ").append(criterion.description.trim()).append("\n")
                    }
                    append("\n")
                }
                request.situation()?.let { append("SITUATION\n").append(it).append("\n\n") }
                recall.forEach { (label, content) -> append(label.uppercase()).append("\n").append(content).append("\n\n") }
                request.contextArtifacts.forEach { artifact ->
                    val text = artifact.textContent?.takeIf(String::isNotBlank) ?: return@forEach
                    append(artifact.label.uppercase()).append("\n").append(text.trim()).append("\n\n")
                }
                if (planOnly) {
                    append("PLAN ONLY\nReply with a short numbered plan for this task. Do not perform it yet.")
                }
            }.trim()
            val offered = recallBlocks(request)
            var recall = offered
            var dynamic = render(recall)
            if (recall.isNotEmpty() && maxInputTokens != null && estimateTokens(stable.length + dynamic.length) > maxInputTokens) {
                // What the rest of the prompt leaves, less the blank line that parts recall from what is before it.
                val room = maxInputTokens * CHARS_PER_TOKEN - stable.length - render(emptyList()).length - 2
                recall = fitRecall(offered, room)
                dynamic = render(recall)
            }
            // The protocol is rules, not recall: it is not shortened with it. Only
            // when the prompt still exceeds the limit without recall is it dropped, and last.
            if (protocolBlock.isNotEmpty() && maxInputTokens != null && estimateTokens(stable.length + dynamic.length) > maxInputTokens) {
                stable = roleBlock
            }
            return TaskParts(stable, dynamic, offered.sumOf { it.second.length }, recall.sumOf { it.second.length })
        }

        /** How many lines of recall [renderTaskParts] shortens or drops for a model that reads [maxInputTokens]. */
        internal fun recallCut(request: AgentTaskRequest, maxInputTokens: Int?): Int {
            val parts = renderTaskParts(request, planOnly = false, maxInputTokens)
            if (parts.recallChars >= parts.recallOffered) return 0
            return recallBlocks(request).flatMap { it.second.lines() }.count { it.isNotBlank() && it !in parts.dynamic }
        }

        /** The trimmed text of the request's `Memory protocol` block, from either part of its prompt context. */
        internal fun memoryProtocol(request: AgentTaskRequest): String? =
            (request.promptContext.stablePrefix + request.promptContext.dynamicContext)
                .firstOrNull { it.label == MEMORY_PROTOCOL_PROMPT_LABEL }
                ?.content?.trim()?.takeIf(String::isNotEmpty)

        /**
         * The memory blocks of the request's dynamic context ([MEMORY_RECALL_LABELS]), as (label, trimmed content), in the order given and
         * whole. `Habits` is not passed: an approved habit is replayed without a model.
         */
        internal fun recallBlocks(request: AgentTaskRequest): List<Pair<String, String>> =
            request.promptContext.dynamicContext.filter { it.label in MEMORY_RECALL_LABELS }
                .mapNotNull { block -> block.content.trim().takeIf(String::isNotEmpty)?.let { block.label to it } }

        /**
         * [blocks] within [maxChars] of rendered text, labels included. Whole when they fit; otherwise each block has a share of the room and
         * each line of it a share of that, cut at a word, as any recall that is too long is ([joinInShares]). Lines are left out only when the
         * room cannot hold a few words of each.
         */
        internal fun fitRecall(blocks: List<Pair<String, String>>, maxChars: Int): List<Pair<String, String>> {
            // Rendered as LABEL, newline, content, blank line.
            fun overhead(block: Pair<String, String>) = block.first.length + 3
            if (blocks.sumOf { overhead(it) + it.second.length } <= maxChars) return blocks
            val room = maxChars - blocks.sumOf(::overhead)
            if (room < MemoryBlend.MIN_SHARE) return if (blocks.size > 1) fitRecall(blocks.dropLast(1), maxChars) else emptyList()
            val shares = MemoryBlend.shares(blocks.map { it.second.length }, List(blocks.size) { 1.0 }, room, separator = 0)
            return blocks.mapIndexedNotNull { i, (label, content) ->
                if (shares[i] == 0) return@mapIndexedNotNull null
                if (content.length <= shares[i]) return@mapIndexedNotNull label to content
                content.lines().filter(String::isNotBlank).joinInShares(shares[i], "\n").trim().takeIf(String::isNotEmpty)?.let { label to it }
            }
        }

        /**
         * The dynamic-context labels rendered as recall: `Memory`, `Recalled on request`, `Relevant memory`, `Memory timeline`.
         * Not `Habits` (replayed without a model), nor the swarm preamble or other blocks.
         */
        val MEMORY_RECALL_LABELS: Set<String> = setOf("Memory", RECALLED_ON_REQUEST_LABEL, MEMORY_RECALL_PROMPT_LABEL, "Memory timeline")

        /** Rough token count for [chars] characters of English text (four characters a token). */
        fun estimateTokens(chars: Int): Int = (chars.coerceAtLeast(0) + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN

        /** The label of the role-instructions block in [PromptContext.stablePrefix]. */
        const val ROLE_BLOCK_LABEL: String = "Role"

        private const val CHARS_PER_TOKEN = 4
    }
}

/**
 * The on-device provider when the keeper turned it on in the Keeper's room and the model is
 * installed; otherwise null, and nothing is routed to the device.
 */
fun onDeviceTextProviderOrNull(
    enabled: Boolean,
    generator: OnDeviceTextGenerator?,
): OnDeviceTextAgentProvider? =
    if (enabled && generator != null && runCatching { generator.isReady() }.getOrDefault(false)) {
        OnDeviceTextAgentProvider(generator)
    } else {
        null
    }
