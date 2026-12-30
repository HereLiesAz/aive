package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.promptInstructions
import com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch
import kotlinx.serialization.Serializable

/**
 * Rank distinct eligible roles from the current catalog for initial and requested advisory recruitment.
 * This never launches a task or gives a role its tools. Respect explicit pins and favor a different
 * configured Source and model identifier for the second assessment. Neither establishes
 * model-family or evidential independence.
 * At most one slot prefers a relevant previously observed exact instance; the other remains
 * description-ranked for independent exploration. No observed episode proves competence.
 * Factory calls construct text-only adapters, not inference calls.
 * The ranking and the choice are the queen's, in Rust (`aive-queen`, `evidence`).
 */
/** Ninety days: a pointer older than this is aged below an equally relevant fresh one. */
internal const val DEFAULT_POINTER_STALE_MILLIS: Long = 90L * 24 * 60 * 60 * 1000

internal fun selectCollectiveSpecialists(
    question: String,
    roster: List<RoleDefinition>,
    facilitatorSources: List<ModelUse>,
    modelFor: ((String?) -> QueenModel?)?,
    fallback: Map<String, QueenModel>,
    experience: List<CollectiveExpertiseMatch> = emptyList(),
    returningInstances: Set<String> = emptySet(),
    /** Verified skill counts by instance id: only an additive tie-break among equally relevant pointers, never gating. */
    verifiedSkills: Map<String, Long> = emptyMap(),
    /** With a time, among equally relevant and equally skilled pointers a fresher one wins and a stale one (older than [staleAfterMillis]) loses. Pointers are aged, never dropped. */
    nowEpochMillis: Long? = null,
    staleAfterMillis: Long = DEFAULT_POINTER_STALE_MILLIS,
): List<Pair<RoleDefinition, QueenModel>> {
    val order = askQueenRules<RecruitRoster, List<Int>>("evidence.candidates", RecruitRoster(question, roster.map {
        RecruitRole(it.id.value, it.name, it.description, it.enabled, it.executionSource == RoleExecutionSource.Agent)
    }, BuiltInRoles.Orchestrator.id.value))
    val candidates = order.map(roster::get)
    val sourceIds = (modelFor?.invoke(null)?.uses.orEmpty() + facilitatorSources).map { it.sourceId }.distinct()
    // Every model a candidate could be given, and who it would then be; the choice among them is hers.
    val built = mutableMapOf<String, QueenModel?>()
    val offered = candidates.map { role ->
        val pin = role.preferredProviderId?.value
        if (modelFor == null) listOfNotNull(fallback[role.id.value]?.let { null to it })
        else (pin?.let { listOf(it) } ?: sourceIds).mapNotNull { source ->
            built.getOrPut(source) { modelFor(source) }?.let { source to it }
        }
    }
    val picks = askQueenRules<RecruitSelection, List<RecruitPick>>("evidence.specialists", RecruitSelection(
        question,
        candidates.mapIndexed { index, role ->
            RecruitCandidate(role.id.value, role.name, role.description, role.preferredProviderId?.value,
                offered[index].map { (source, model) ->
                    RecruitOffer(source, model.uses.map { RecruitUse(it.sourceId, it.modelId, it.billsPerToken) },
                        specialistInstanceId(role, model.uses))
                })
        },
        sourceIds,
        modelFor != null,
        experience.map {
            RecruitEpisode(it.roleId, it.specialistId, it.matchedEpisodes, it.lastEpisodeAtEpochMillis,
                nowEpochMillis != null && it.isStale(nowEpochMillis, staleAfterMillis))
        },
        returningInstances,
        verifiedSkills,
    ))
    return picks.map {
        val role = candidates[it.role]
        val chosen = offered[it.role][it.offer].second
        val model = if (modelFor == null) chosen else voiceModel(chosen, role.name, role.promptInstructions())
        role to model
    }
}

@Serializable
private data class RecruitRole(val id: String, val name: String, val description: String, val enabled: Boolean, val agent: Boolean)

@Serializable
private data class RecruitRoster(val question: String, val roster: List<RecruitRole>, val excluded: String)

@Serializable
private data class RecruitUse(val sourceId: String, val modelId: String?, val billsPerToken: Boolean)

@Serializable
private data class RecruitOffer(val source: String?, val uses: List<RecruitUse>, val instanceId: String)

@Serializable
private data class RecruitCandidate(val id: String, val name: String, val description: String, val pin: String?,
    val offers: List<RecruitOffer>)

@Serializable
private data class RecruitEpisode(val roleId: String, val specialistId: String, val matchedEpisodes: Int,
    val lastEpisodeAt: Long?, val stale: Boolean)

@Serializable
private data class RecruitSelection(val question: String, val candidates: List<RecruitCandidate>, val sourceIds: List<String>,
    val factory: Boolean, val experience: List<RecruitEpisode>, val returningInstances: Set<String>,
    val verifiedSkills: Map<String, Long>)

@Serializable
private data class RecruitPick(val role: Int, val offer: Int)
