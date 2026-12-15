package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleExecutionSource
import com.hereliesaz.geministrator.domain.promptInstructions
import com.hereliesaz.geministrator.orchestration.bySimilarityTo
import com.hereliesaz.geministrator.memory.CollectiveExpertiseMatch

/**
 * Rank distinct eligible roles from the current catalog for initial and requested advisory recruitment.
 * This never launches a task or gives a role its tools. Respect explicit pins and favor a different
 * configured Source and model identifier for the second assessment. Neither establishes
 * model-family or evidential independence.
 * At most one slot prefers a relevant previously observed exact instance; the other remains
 * description-ranked for independent exploration. No observed episode proves competence.
 * Factory calls construct text-only adapters, not inference calls.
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
    val candidates = roster.filter {
        it.enabled && it.executionSource == RoleExecutionSource.Agent && it.id != BuiltInRoles.Orchestrator.id
    }.groupBy { it.id }.values.mapNotNull { it.singleOrNull() }
        .sortedWith(bySimilarityTo<RoleDefinition>(question) { "${it.name} ${it.description}" }.thenBy { it.id.value })
    val used = mutableSetOf<String>()
    val usedModels = mutableSetOf<String>()
    val sourceIds = (modelFor?.invoke(null)?.uses.orEmpty() + facilitatorSources).map { it.sourceId }.distinct()
    val selected = mutableListOf<Pair<RoleDefinition, QueenModel>>()
    // Resolve a historical pointer only against the current eligible role revision and route.
    // Preserve pins and never grant a role/model solely because its past identity was observed.
    val matches = candidates.mapNotNull { role ->
        val ids = experience.filter { it.roleId == role.id.value && it.matchedEpisodes > 0 }
            .map { it.specialistId }.toSet()
        if (ids.isEmpty()) return@mapNotNull null
        val pin = role.preferredProviderId?.value
        val possible = if (modelFor == null) {
            listOfNotNull(fallback[role.id.value]?.takeIf { model ->
                pin == null || (model.uses.isNotEmpty() && model.uses.all { it.sourceId == pin })
            })
        } else {
            (pin?.let { listOf(it) } ?: sourceIds).mapNotNull { source ->
                modelFor(source)?.takeIf { it.uses.isNotEmpty() && it.uses.all { use -> use.sourceId == source } }
                    ?.let { voiceModel(it, role.name, role.promptInstructions()) }
            }
        }
        possible.firstOrNull { specialistInstanceId(role, it.uses) in ids }?.let { role to it }
    }
    // Candidates are relevance-ordered; only among those exactly as relevant as the first may verified skill reorder.
    val relevance = bySimilarityTo<RoleDefinition>(question) { "${it.name} ${it.description}" }
    val experienced = matches.firstOrNull()?.let { top ->
        matches.filter { relevance.compare(it.first, top.first) == 0 }
            .maxWithOrNull(
                compareBy<Pair<RoleDefinition, QueenModel>> { verifiedSkills[specialistInstanceId(it.first, it.second.uses)] ?: 0L }
                    .thenBy { pair ->
                        val seen = experience.firstOrNull { it.specialistId == specialistInstanceId(pair.first, pair.second.uses) }
                        if (nowEpochMillis != null && seen?.isStale(nowEpochMillis, staleAfterMillis) == true) 0 else 1
                    }
                    .thenBy { pair -> experience.firstOrNull { it.specialistId == specialistInstanceId(pair.first, pair.second.uses) }?.lastEpisodeAtEpochMillis ?: Long.MIN_VALUE },
            )
    }
    val ordered = listOfNotNull(experienced?.first) + candidates.filterNot { it.id == experienced?.first?.id }
    for (role in ordered) {
        val pin = role.preferredProviderId?.value
        val choices = if (pin != null) listOf(pin) else sourceIds.sortedBy { it in used }
        val model = if (modelFor == null) {
            fallback[role.id.value]?.takeIf {
                pin == null || (it.uses.isNotEmpty() && it.uses.all { use -> use.sourceId == pin })
            }
        } else {
            val available = choices.mapNotNull { source ->
                modelFor(source)?.takeIf { it.uses.isNotEmpty() && it.uses.all { use -> use.sourceId == source } }
            }
            // Prefer distinct configured identifiers among unused Sources; unknown is not diversity.
            val returning = available.firstOrNull { specialistInstanceId(role, it.uses) in returningInstances }
            val chosen = returning ?: available.firstOrNull { candidate ->
                experienced != null && experienced.first.id == role.id && candidate.uses == experienced.second.uses
            } ?: if (usedModels.isEmpty() || pin != null) available.firstOrNull()
            else available.sortedWith(compareBy<QueenModel> { candidate ->
                candidate.uses.any { it.sourceId in used }
            }.thenBy { candidate ->
                val ids = candidate.uses.mapNotNull { it.modelId?.takeIf(String::isNotBlank) }
                ids.isEmpty() || ids.any { it in usedModels }
            }).firstOrNull()
            chosen?.let { voiceModel(it, role.name, role.promptInstructions()) }
        } ?: continue
        selected += role to model
        used += model.uses.map { it.sourceId }
        usedModels += model.uses.mapNotNull { it.modelId?.takeIf(String::isNotBlank) }
    }
    return selected
}
