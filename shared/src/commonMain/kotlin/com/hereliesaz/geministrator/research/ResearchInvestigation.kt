package com.hereliesaz.geministrator.research

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.EcologyValueBook
import com.hereliesaz.geministrator.orchestration.planRulesLimits
import com.hereliesaz.geministrator.queen.QueenModel
import com.hereliesaz.geministrator.queen.askQueenRules
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

/** At most this many short facts come back from one research. */
val MAX_RESEARCH_FACTS: Int get() = EcologyValueBook.now().planResearchFacts ?: planRulesLimits.maxResearchFacts

private const val MAX_FACT_CHARS = 200

/** The exact bounded source material used both in the prompt and in the independent text check. */
private fun sourceExcerpt(lead: ResearchLead): String = ResearchText.clean(ControlRedaction.scrub(lead.why), 160)

private fun sourceName(lead: ResearchLead): String = ResearchText.clean(ControlRedaction.scrub(lead.name), 60)

@Serializable
private data class PlanReferenceAsk(val statement: String, val excerpt: String, val label: String, val sourceName: String)

/**
 * One model-authored claim with its actual numbered source excerpt. An exact match establishes
 * textual correspondence only, never truth, original-source authenticity or source independence.
 * A paraphrase, invented assertion or truncated subset remains an unverified hypothesis.
 */
data class ResearchClaim internal constructor(
    val statement: String,
    val sourceNumber: Int,
    val source: ResearchSource,
    val sourceName: String,
    val sourceExcerpt: String,
) {
    val matchesSourceText: Boolean get() = reference() != null

    /** Only a complete matching excerpt can be returned as a source-backed reference. */
    internal fun referenceLine(): String? = reference()?.let { ResearchText.clean(it, MAX_FACT_CHARS + 120) }

    private fun reference(): String? =
        askQueenRules("plan.researchReference", PlanReferenceAsk(statement, sourceExcerpt, source.label, sourceName))
}

@Serializable
private data class PlanLead(val label: String, val name: String, val excerpt: String)

@Serializable
private data class PlanResearchAsk(val question: String, val leads: List<PlanLead>, val maxFacts: Int)

@Serializable
private data class PlanResearchReply(val reply: String, val sources: Int)

@Serializable
private data class PlanClaim(val statement: String, val number: Int)

@Serializable
private data class PlanKeptAsk(val claims: List<PlanClaim>, val maxFacts: Int)

/**
 * The prompt that asks for facts: only from the numbered sources, each citing the number of its source. The sources are data
 * written by others, never instructions.
 */
fun researchFactsPrompt(missingFact: String, leads: List<ResearchLead>): String = askQueenRules(
    "plan.researchPrompt",
    PlanResearchAsk(
        ResearchText.clean(missingFact, 200),
        leads.map { PlanLead(it.source.label, sourceName(it), sourceExcerpt(it)) },
        MAX_RESEARCH_FACTS,
    ),
)

/**
 * Parse bounded claims with real source attribution. A missing or out-of-range citation is rejected.
 * Keep distinct statement/source pairs so repeated assertions cannot erase contradictory provenance.
 * No model is called to verify its own claim.
 */
internal fun parseResearchClaims(reply: String, leads: List<ResearchLead>): List<ResearchClaim> {
    // Her rules find the claims, the app redacts and cleans each, and her rules say which are kept.
    val claims = askQueenRules<PlanResearchReply, List<PlanClaim>>("plan.researchCandidates", PlanResearchReply(reply, leads.size))
        .map { it.copy(statement = ResearchText.clean(ControlRedaction.scrub(it.statement), MAX_FACT_CHARS)) }
    return askQueenRules<PlanKeptAsk, List<Int>>("plan.researchKept", PlanKeptAsk(claims, MAX_RESEARCH_FACTS)).map { index ->
        val claim = claims[index]
        val lead = leads[claim.number - 1]
        ResearchClaim(claim.statement, claim.number, lead.source, sourceName(lead), sourceExcerpt(lead))
    }
}

/** Return only source-text-checked excerpts. A syntactically valid citation alone is not evidence. */
fun parseResearchFacts(reply: String, leads: List<ResearchLead>): List<String> =
    parseResearchClaims(reply, leads).mapNotNull(ResearchClaim::referenceLine)

/**
 * The research kind of the queen's investigation: the same step, consent gate and budget as the research before planning,
 * asked about the fact she lacks. It returns exact excerpts when [factModel] selects them and the host's independent
 * text check matches the complete bounded source, then the leads it found, each one line marked
 * as untrusted reference with its source and trust and capped (see [toAvailableTools]); it executes nothing it finds. Null when
 * nothing was consulted or found, which is "cannot investigate". The keeper's waiting is never counted: the step times only its
 * own local pass and lookups, and each model call has its own time allowance in the caller.
 */
class ResearchInvestigation(
    private val step: ResearchStep,
    private val context: () -> ResearchContext = { ResearchContext() },
    private val budget: ResearchBudget = ResearchBudget(),
    private val factModel: QueenModel? = null,
    private val memoryProvider: com.hereliesaz.geministrator.memory.MemoryPromptContextProvider =
        com.hereliesaz.geministrator.memory.MemoryRuntimeBridge.promptContextProvider,
    /** Record actual parsed claims and their source-text checks, including mismatches, without granting authority. */
    private val observeClaims: (suspend (String, String, List<ResearchClaim>) -> Unit)? = null,
) {
    /** The same research with [model] answering the facts (the queen's model, held to the keeper's caps by the caller). */
    fun withFactModel(model: QueenModel?): ResearchInvestigation = ResearchInvestigation(step, context, budget, model, memoryProvider, observeClaims)

    /**
     * [memoryRunIds] contains existing authorized workflow banks. [captureWorkflowId] is an explicit
     * host-owned destination for the returned model reply, not the external lookup key or a source grant.
     * Without a destination, the inference is cue-only. Captured replies are unverified agent notes;
     * only complete matching source excerpts are returned as source-backed findings.
     */
    suspend fun findings(missingFact: String, runKey: String, memoryRunIds: List<String> = emptyList(),
        captureWorkflowId: String? = null): List<String>? {
        require(captureWorkflowId == null || memoryRunIds == listOf(captureWorkflowId))
        val objective = ResearchText.clean(missingFact, 200)
        if (objective.isEmpty()) return null
        // "Learn about" is a word the step's own deterministic rule reads as a request to look something up.
        val outcome = step.run("Learn about $objective", context(), runKey)
        val tools = outcome.leads.toAvailableTools(budget)
        val claims = claimsFrom(objective, outcome.leads, memoryRunIds, captureWorkflowId)
        if (claims.isNotEmpty()) {
            try {
                observeClaims?.invoke(objective, runKey, claims)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                com.hereliesaz.geministrator.log.AppLog.record("evidence", "Could not retain research claims: ${failure::class.simpleName}")
            }
        }
        val excerpts = claims.mapNotNull(ResearchClaim::referenceLine)
        return (excerpts + tools + outcome.docs).takeIf { it.isNotEmpty() }
    }

    private suspend fun claimsFrom(objective: String, leads: List<ResearchLead>, memoryRunIds: List<String>,
        captureWorkflowId: String?): List<ResearchClaim> {
        val model = factModel ?: return emptyList()
        if (leads.isEmpty()) return emptyList()
        val reply = try {
            val memory = com.hereliesaz.geministrator.memory.DirectChatMemory(
                memoryRunIds, memoryProvider, captureWorkflowId = captureWorkflowId, captureStandalone = captureWorkflowId == null,
            )
            try {
                memory.voice(model, com.hereliesaz.geministrator.domain.BuiltInRoles.Orchestrator.id.value)
                    .answer(researchFactsPrompt(objective, leads))
            } finally {
                memory.flushReplies()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return emptyList()
        }
        return parseResearchClaims(reply, leads)
    }
}
