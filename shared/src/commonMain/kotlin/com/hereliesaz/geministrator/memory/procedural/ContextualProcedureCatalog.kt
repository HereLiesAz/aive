package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryBanks
import com.hereliesaz.geministrator.memory.MemoryLineage

/**
 * Read-only link to Aive's contextual memory. An untrusted candidate is shown only while its
 * referenced source episodes remain present in its producing workflow's own lineage.
 * Presence is not verification and this component never enables execution.
 */
class ContextualProcedureCatalog(
    private val procedures: ProcedureBankCatalog,
    private val memories: MemoryBanks,
    private val lineage: MemoryLineage,
) {
    suspend fun sourceBackedCandidates(workflowId: String): List<ProcedureCandidate> {
        val candidates = procedures.visible(workflowId)
        // The banks are asked for the episodes the procedures name, and for no other.
        val available = candidates.groupBy { it.definition.ref.workflowId }.mapValues { (producer, of) ->
            val named = of.flatMapTo(linkedSetOf()) { it.definition.sourceEpisodeIds }
            (listOf(producer) + lineage.ancestorsOf(producer)).flatMapTo(hashSetOf()) { bank ->
                memories.store(bank).episodesByIds(named).filter { it.workflowRunId == bank }.map { it.id }
            }
        }
        return candidates.filter { candidate ->
            available.getValue(candidate.definition.ref.workflowId).containsAll(candidate.definition.sourceEpisodeIds)
        }
    }
}
