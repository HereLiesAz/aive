package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.orchestration.PlanReviewRequest
import com.hereliesaz.geministrator.orchestration.PlanReviewer
import com.hereliesaz.geministrator.orchestration.PlanVerdict
import com.hereliesaz.geministrator.orchestration.parsePlanVerdict
import com.hereliesaz.geministrator.orchestration.planReviewPrompt
import com.hereliesaz.geministrator.orchestration.withSource
import com.hereliesaz.geministrator.queen.ModelUse
import com.hereliesaz.geministrator.queen.reviewerSourceOrder
import com.hereliesaz.geministrator.orchestration.reportCutOffReply
import com.hereliesaz.geministrator.orchestration.reportLaunchProgress
import com.hereliesaz.geministrator.orchestration.reportModelReply
import com.hereliesaz.geministrator.queen.AnswerTextSink
import com.hereliesaz.geministrator.queen.AnswerTokenTally
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import com.hereliesaz.geministrator.providers.spentTokens

/**
 * Plan reviewer backed by the keeper's linked cloud LLMs (orchestration/PlanReview.kt).
 *
 * A reviewer left to the app tries each linked LLM in turn, as the planner does, and the next one when
 * a provider fails or gives no verdict. A reviewer pinned to a provider (its role's own choice) never
 * switches silently: if that provider cannot answer, the review fails and says so. It sends the plan, which
 * the keeper's planner just wrote, only to LLMs the keeper has linked.
 */
class TextGenerationPlanReviewer(private val candidates: List<PlanningApiEntry>) : PlanReviewer {
    /** Every Source it may ask, for the gate's price check: the dearest of them is the one the gate must allow for. */
    override val uses: List<ModelUse> get() = candidates.map { ModelUse(it.id, it.api.modelId, it.api.billsPerToken) }

    override suspend fun review(request: PlanReviewRequest): PlanVerdict {
        val pinned = request.pinnedProviderId
        // Unpinned, a Source other than the planner's goes first (a truer second opinion); the planner's own is the last resort.
        val order = if (pinned == null) {
            reviewerSourceOrder(request.plannerSourceId, null, candidates.map { it.id }).mapNotNull { id -> candidates.firstOrNull { it.id == id } }
        } else {
            candidates.filter { it.id == pinned }
        }
        if (order.isEmpty()) {
            error(if (pinned == null) "No linked LLM can review the plan" else "${request.reviewerName} is pinned to $pinned, which is not linked")
        }
        val prompt = planReviewPrompt(request)
        var last: Throwable? = null
        for ((index, candidate) in order.withIndex()) {
            try {
                val reply = candidate.api.generate(prompt).text
                reportModelReply(reply)
                return (parsePlanVerdict(reply) ?: error("${candidate.name} gave no verdict")).withSource(candidate.id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                last = failure
                reportCutOffReply(failure)
                // A pinned reviewer is the keeper's choice: it does not move to another provider by itself.
                if (pinned != null) throw failure
                order.getOrNull(index + 1)?.let { next ->
                    reportLaunchProgress("${candidate.name} could not review the plan; asking ${next.name}…")
                }
            }
        }
        throw last ?: error("No linked LLM can review the plan")
    }
}

/** The plan reviewer for the linked LLMs; null when none is linked. */
fun configuredPlanReviewer(linked: Map<String, String>): PlanReviewer? =
    configuredPlanningApis(linked).takeIf { it.isNotEmpty() }?.let(::TextGenerationPlanReviewer)

/**
 * The queen's model, in two modes. Automatic (no pin, the default): the linked Sources in the routing order, keyless ones
 * included, moving to the next when one fails, and saying so. Pinned: only [pinnedProviderId] (it never switches silently). Her answer is validated by `acceptRuling`; this only carries text.
 */
class TextGenerationQueenModel(
    private val candidates: List<PlanningApiEntry>,
    private val pinnedProviderId: String? = null,
) : com.hereliesaz.geministrator.queen.BoundedAdvisoryModel {
    /** Run-accounted calls require a single explicitly pinned native adapter. */
    private val boundedApi: TextGenerationApi? get() = pinnedProviderId?.let { id ->
        candidates.singleOrNull { it.id == id }?.api?.takeIf { it.advisoryInputUpperBound != null }
    }
    override val advisoryInputUpperBound: Long? get() = boundedApi?.advisoryInputUpperBound
    override val advisoryOutputLimit: Int? get() = boundedApi?.outputTokenCap?.coerceAtMost(512)

    override suspend fun answerBounded(prompt: String, maxOutputTokens: Int): com.hereliesaz.geministrator.queen.BoundedAdvisoryResult {
        val api = checkNotNull(boundedApi) { "No bounded pinned adapter" }
        require(maxOutputTokens in 1..checkNotNull(advisoryOutputLimit))
        val result = try {
            api.generateRunAccounted(prompt, maxOutputTokens)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // A truncated response is not advice, but reported usage still belongs to the run.
            val spent = failure.spentTokens() ?: throw failure
            return com.hereliesaz.geministrator.queen.BoundedAdvisoryResult(
                "", spent.spentInputTokens, spent.spentOutputTokens, spent.spentCachedInputTokens)
        }
        return com.hereliesaz.geministrator.queen.BoundedAdvisoryResult(
            result.text, result.inputTokens, result.outputTokens, result.cachedInputTokens)
    }

    /** Every Source she may try, for the price check before a call: with no pin she may move to any of them. */
    override val uses: List<com.hereliesaz.geministrator.queen.ModelUse>
        get() = (if (pinnedProviderId == null) candidates else candidates.filter { it.id == pinnedProviderId })
            .map { com.hereliesaz.geministrator.queen.ModelUse(it.id, it.api.modelId, it.api.billsPerToken) }

    override suspend fun answer(prompt: String): String {
        // Unpinned, her own order: a Source with the keeper's key and a known price first, then any keyed one, then a keyless one.
        val order = if (pinnedProviderId == null) {
            val traits = candidates.map { entry ->
                com.hereliesaz.geministrator.queen.SourceTraits(
                    id = entry.id,
                    keyed = entry.api.billsPerToken,
                    priced = !entry.api.billsPerToken || com.hereliesaz.geministrator.providers.ModelPriceTable.Default.priceFor(entry.id, entry.api.modelId) != null,
                    healthy = true,
                )
            }
            com.hereliesaz.geministrator.queen.queenSourceOrder(null, traits).mapNotNull { id -> candidates.firstOrNull { it.id == id } }
        } else {
            candidates.filter { it.id == pinnedProviderId }
        }
        if (order.isEmpty()) error("No linked LLM can answer for the queen")
        // Inside a dispute the call keeps each Source's request limit (waiting its turn, counted as her wait) and tells the Story of a move.
        val call = com.hereliesaz.geministrator.queen.currentQueenCallContext()
        val tally = currentCoroutineContext()[AnswerTokenTally]
        val sink = currentCoroutineContext()[AnswerTextSink]
        var last: Throwable? = null
        for ((index, candidate) in order.withIndex()) {
            try {
                if (call != null && !call.awaitTurn(candidate.id)) error("${candidate.name} has no turn within the queen's wait")
                val result = if (sink == null) candidate.api.generate(prompt)
                else candidate.api.stream(prompt) { chunk -> if (chunk is TextGenerationChunk.Text) sink.text(chunk.text) }
                tally?.report(result.inputTokens, result.outputTokens)
                return result.text
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                last = failure
                reportCutOffReply(failure)
                // Pinned: the keeper's choice, it never moves (it waits its turn, and fails when that is too far off). Automatic: the next Source in the routing order, said in the Story.
                failure.spentTokens()?.let { tally?.report(it.spentInputTokens, it.spentOutputTokens) }
                // Part of this Source's answer may already have been passed on; another's cannot follow it.
                if (pinnedProviderId != null || sink?.spoke == true) throw failure
                order.getOrNull(index + 1)?.let { next ->
                    reportLaunchProgress("${candidate.name} could not answer for the queen; asking ${next.name}…")
                    call?.moved(candidate.name, next.name, failure.message ?: failure::class.simpleName ?: "no answer")
                }
            }
        }
        throw last ?: error("No linked LLM can answer for the queen")
    }
}

/** The queen's model for the linked LLMs; null when none is linked. */
fun configuredQueenModel(linked: Map<String, String>, pinnedProviderId: String? = null): com.hereliesaz.geministrator.queen.QueenModel? =
    configuredPlanningApis(linked).takeIf { it.isNotEmpty() }?.let { TextGenerationQueenModel(it, pinnedProviderId) }
