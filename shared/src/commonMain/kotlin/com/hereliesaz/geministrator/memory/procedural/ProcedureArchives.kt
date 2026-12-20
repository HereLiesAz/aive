package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A single workflow's explicit, inspection-only procedure export. */
@Serializable
data class ProcedureArchive(
    val formatVersion: Int = 1,
    val workflowId: String,
    val snapshot: ProcedureSnapshot,
)

/**
 * Import is an explicit user operation, never an MCP side effect.
 * Referential, cryptographic and lineage provenance checks happen before any storage mutation.
 */
object ProcedureArchives {
    private const val MAX_ARCHIVE_CHARS = 4_000_000
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }

    fun export(workflowId: String, snapshot: ProcedureSnapshot): String {
        require(snapshot.definitions.all { it.ref.workflowId == workflowId })
        require(snapshot.traces.all { it.workflowId == workflowId })
        require(snapshot.artifacts.all { it.workflowId == workflowId })
        return json.encodeToString(ProcedureArchive.serializer(), ProcedureArchive(workflowId = workflowId, snapshot = snapshot))
    }

    suspend fun decode(
        serialized: String,
        destinationWorkflowId: String,
        availableSourceEpisodes: Set<MemoryEpisodeId>,
    ): ProcedureSnapshot {
        require(serialized.length <= MAX_ARCHIVE_CHARS) { "Procedure archive exceeds size limit" }
        val archive = json.decodeFromString(ProcedureArchive.serializer(), serialized)
        require(archive.formatVersion == 1) { "Unsupported procedural memory archive" }
        require(archive.workflowId == destinationWorkflowId) { "Cross-workflow procedure import is not permitted" }
        val imported = archive.snapshot
        // Constructor validates duplicate identities, referential integrity and workflow isolation.
        InMemoryProcedureStore(destinationWorkflowId, imported)
        imported.artifacts.forEach { it.verify() }
        require(imported.definitions.all { definition ->
            definition.sourceEpisodeIds.all { it in availableSourceEpisodes }
        }) { "Imported procedure cites a missing or non-lineage episode" }
        require(imported.evidence.all { it.sourceEpisodeId in availableSourceEpisodes }) {
            "Imported procedure evidence cites a missing episode"
        }
        val availableDigests = imported.artifacts.mapTo(hashSetOf()) { it.digest }
        require(imported.definitions.all { it.contentDigest in availableDigests }) {
            "Every imported procedure requires its original content-addressed source"
        }
        return imported
    }
}

/**
 * What this imported snapshot would add to [held]: every procedure version, evidence record, receipt and source the bank does not hold yet.
 * A record the bank already holds is the same record (a procedure version is immutable) and stays exactly as it is.
 */
internal fun ProcedureSnapshot.newTo(held: ProcedureSnapshot): ProcedureMutation {
    val heldRefs = held.definitions.mapTo(hashSetOf()) { it.ref }
    val definitions = definitions.filter { it.ref !in heldRefs }
    val refs = heldRefs + definitions.map { it.ref }
    val heldEvidence = held.evidence.mapTo(hashSetOf()) { it.id }
    val heldReceipts = held.evidence.mapTo(hashSetOf()) { it.procedure to it.receiptId }
    val evidence = evidence.filter { it.id !in heldEvidence && (it.procedure to it.receiptId) !in heldReceipts && it.procedure in refs }
    val heldTraces = held.traces.mapTo(hashSetOf()) { it.receiptKey }
    val heldDigests = held.artifacts.mapTo(hashSetOf()) { it.digest }
    return ProcedureMutation(
        definitionsToAdd = definitions,
        evidenceToAdd = evidence,
        tracesToAdd = traces.filter { it.receiptKey !in heldTraces },
        artifactsToAdd = artifacts.filter { it.digest !in heldDigests },
    )
}
