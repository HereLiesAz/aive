package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.characterCount
import com.hereliesaz.geministrator.memory.takeCharacters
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
        require(serialized.characterCount() <= MAX_ARCHIVE_CHARS) { "Procedure archive exceeds size limit" }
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
 * [prefix] and [id] joined, within [max] characters. One that is too long keeps its start, prefix included, and ends in a hash of the
 * whole id, so two long ids stay two and a prefix is never lost.
 */
private suspend fun prefixed(prefix: String, id: String, max: Int): String {
    val whole = prefix + id
    if (whole.characterCount() <= max) return whole
    val digest = ProcedureArtifact.fingerprint(id).removePrefix("sha256:").take(16)
    return whole.takeCharacters(max - 17) + "-" + digest
}

/**
 * What importing this snapshot deposits into [held]: EVERY procedure version, evidence record and receipt it carries, as new records beside
 * what the bank holds, under ids made new by [prefix] (a procedure's name, an evidence id, receipt and task run, a trace's task run), so the same
 * document imported twice is held twice and weighs that way. Nothing held is replaced or removed. The one exception is a source (artifact):
 * it is addressed by the SHA-256 of its own bytes, so a source the bank already holds byte for byte is the same record and is not repeated.
 */
internal suspend fun ProcedureSnapshot.addedWith(prefix: String, held: ProcedureSnapshot): ProcedureMutation {
    val refs = definitions.associate { it.ref to it.ref.copy(name = prefixed(prefix, it.ref.name, 128)) }
    val receipts = traces.associate { it.receiptKey to it.copy(taskRunId = prefixed(prefix, it.taskRunId, 256)) }
    val heldDigests = held.artifacts.mapTo(hashSetOf()) { it.digest }
    return ProcedureMutation(
        definitionsToAdd = definitions.map { it.copy(ref = refs.getValue(it.ref)) },
        evidenceToAdd = evidence.filter { it.procedure in refs }.map {
            it.copy(
                id = prefixed(prefix, it.id, 128),
                procedure = refs.getValue(it.procedure),
                taskRunId = prefixed(prefix, it.taskRunId, 256),
                receiptId = receipts[it.receiptId]?.receiptKey ?: it.receiptId,
            )
        },
        tracesToAdd = receipts.values.toList(),
        artifactsToAdd = artifacts.filter { it.digest !in heldDigests },
    )
}
