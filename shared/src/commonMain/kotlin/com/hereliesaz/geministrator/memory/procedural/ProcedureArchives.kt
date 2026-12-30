package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.contentMark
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
 * What importing this snapshot deposits into [held]: nothing it already holds. A procedure version, evidence record or receipt that differs
 * from the held one of the same identity is added under an identity carrying a mark of its content (a procedure's name, an evidence id, a
 * receipt's task run), so the same document brought in again finds it. Nothing held is replaced or removed. A source (artifact) is addressed
 * by the SHA-256 of its own bytes, so one the bank already holds byte for byte is the same record.
 */
internal suspend fun ProcedureSnapshot.addedWith(held: ProcedureSnapshot): ProcedureMutation {
    fun mark(text: String): String = "i${contentMark(text)}."
    val heldDefinitions = held.definitions.associateBy { it.ref }
    val refs = HashMap<ProcedureReference, ProcedureReference>()
    val addedDefinitions = mutableListOf<ProcedureDefinition>()
    definitions.forEach { definition ->
        val mine = heldDefinitions[definition.ref]
        when (mine) {
            null -> addedDefinitions += definition
            definition -> Unit
            else -> {
                val ref = definition.ref.copy(name = prefixed(mark(definition.toString()), definition.ref.name, 128))
                refs[definition.ref] = ref
                if (ref !in heldDefinitions) addedDefinitions += definition.copy(ref = ref)
            }
        }
    }
    val heldTraces = held.traces.associateBy { it.receiptKey }
    val receipts = HashMap<String, ProcedureTrace>()
    val addedTraces = mutableListOf<ProcedureTrace>()
    traces.forEach { trace ->
        val mine = heldTraces[trace.receiptKey]
        when (mine) {
            null -> addedTraces += trace
            trace -> Unit
            else -> {
                val moved = trace.copy(taskRunId = prefixed(mark(trace.toString()), trace.taskRunId, 256))
                receipts[trace.receiptKey] = moved
                if (moved.receiptKey !in heldTraces) addedTraces += moved
            }
        }
    }
    val heldEvidence = held.evidence.associateBy { it.id }
    val imported = definitions.mapTo(hashSetOf()) { it.ref }
    val used = held.evidence.associateBy { it.procedure to it.receiptId }
    val addedEvidence = mutableListOf<ProcedureEvidence>()
    for (record in evidence) {
        if (record.procedure !in imported) continue
        val trace = receipts[record.receiptId]
        var moved = record.copy(
            procedure = refs[record.procedure] ?: record.procedure,
            taskRunId = trace?.taskRunId ?: record.taskRunId,
            receiptId = trace?.receiptKey ?: record.receiptId,
        )
        val mine = used[moved.procedure to moved.receiptId]
        if (mine != null) {
            if (mine.copy(id = moved.id) == moved) continue
            // A receipt counts once, so an altered record of one comes in on a copy of its receipt.
            val source = traces.firstOrNull { it.receiptKey == record.receiptId } ?: continue
            val copy = source.copy(taskRunId = prefixed(mark(moved.toString()), source.taskRunId, 256))
            moved = moved.copy(taskRunId = copy.taskRunId, receiptId = copy.receiptKey)
            if ((moved.procedure to moved.receiptId) in used) continue
            if (copy.receiptKey !in heldTraces) addedTraces += copy
        }
        val taken = heldEvidence[moved.id]
        if (taken == null) {
            addedEvidence += moved
        } else if (taken != moved) {
            val id = prefixed(mark(moved.toString()), moved.id, 128)
            if (id !in heldEvidence) addedEvidence += moved.copy(id = id)
        }
    }
    val heldDigests = held.artifacts.mapTo(hashSetOf()) { it.digest }
    return ProcedureMutation(
        definitionsToAdd = addedDefinitions,
        evidenceToAdd = addedEvidence,
        tracesToAdd = addedTraces,
        artifactsToAdd = artifacts.filter { it.digest !in heldDigests },
    )
}
