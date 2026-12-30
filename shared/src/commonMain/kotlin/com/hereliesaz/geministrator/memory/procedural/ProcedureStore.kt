package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.memoryBankKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * A versioned add-only catalog. It intentionally does not store executable payloads or promotion
 * flags. The only supported mutation in this foundation is proposing a new definition or recording
 * attributed evidence; "Verified" in a received report is not a trusted promotion decision.
 */
@Serializable
data class ProcedureSnapshot(
    val revision: Long = 0L,
    val definitions: List<ProcedureDefinition> = emptyList(),
    val evidence: List<ProcedureEvidence> = emptyList(),
    /** Source-redacted execution receipts, every one kept, independent of summarized contextual memory. */
    val traces: List<ProcedureTrace> = emptyList(),
    val artifacts: List<ProcedureArtifact> = emptyList(),
)

@Serializable
data class ProcedureMutation(
    val definitionsToAdd: List<ProcedureDefinition> = emptyList(),
    val evidenceToAdd: List<ProcedureEvidence> = emptyList(),
    val tracesToAdd: List<ProcedureTrace> = emptyList(),
    val artifactsToAdd: List<ProcedureArtifact> = emptyList(),
)

/** Revisions prevent one candidate writer from overwriting another writer's evidence. */
interface ProcedureStore {
    suspend fun read(): ProcedureSnapshot

    /** Every named operation the bank holds receipts for, with how many records are stored for it (runs folded into one are one). */
    suspend fun traceOperations(): Map<String, Int>

    /** What is stored for [operation]: its folded runs ([ProcedureTrace.folded]), then the whole receipts, oldest first. Nothing is capped. */
    suspend fun tracesFor(operation: String): List<ProcedureTrace>

    /** The source stored under [digest], or null. */
    suspend fun artifact(digest: String): ProcedureArtifact?

    /** False on revision conflict; invalid or cross-bank writes throw. */
    suspend fun commit(expectedRevision: Long, mutation: ProcedureMutation): Boolean

    /**
     * Adds [mutation] whatever the revision and without reading the bank, less the receipts (by key) and sources (by digest) it already holds.
     * False when nothing was left to add. Invalid or cross-bank writes throw.
     */
    suspend fun addMissing(mutation: ProcedureMutation): Boolean
}

/**
 * Per-workflow test/preview implementation, using exactly the same invariants as the
 * Rust-owned procedure store ([openNativeProcedureStore]). No persistence is claimed, and receipts stay whole: nothing is folded.
 */
class InMemoryProcedureStore(
    val workflowId: String,
    initial: ProcedureSnapshot = ProcedureSnapshot(),
) : ProcedureStore {
    private val mutex = Mutex()
    private var snapshot: ProcedureSnapshot = initial

    init {
        require(memoryBankKey(workflowId) == workflowId)
        validateInitial(initial)
    }

    override suspend fun read(): ProcedureSnapshot = mutex.withLock { snapshot }

    override suspend fun traceOperations(): Map<String, Int> = mutex.withLock {
        snapshot.traces.mapNotNull { it.operation }.groupingBy { it }.eachCount()
    }

    override suspend fun tracesFor(operation: String): List<ProcedureTrace> =
        mutex.withLock { snapshot.traces.filter { it.operation == operation } }

    override suspend fun artifact(digest: String): ProcedureArtifact? =
        mutex.withLock { snapshot.artifacts.firstOrNull { it.digest == digest } }

    override suspend fun addMissing(mutation: ProcedureMutation): Boolean = mutex.withLock {
        val receipts = snapshot.traces.mapTo(hashSetOf()) { it.receiptKey }
        val digests = snapshot.artifacts.mapTo(hashSetOf()) { it.digest }
        val missing = mutation.copy(
            tracesToAdd = mutation.tracesToAdd.filter { receipts.add(it.receiptKey) },
            artifactsToAdd = mutation.artifactsToAdd.filter { digests.add(it.digest) },
        )
        if (missing == ProcedureMutation()) return@withLock false
        add(missing)
        true
    }

    override suspend fun commit(expectedRevision: Long, mutation: ProcedureMutation): Boolean = mutex.withLock {
        if (snapshot.revision != expectedRevision) return@withLock false
        add(mutation)
        true
    }

    private suspend fun add(mutation: ProcedureMutation) {
        require(mutation.definitionsToAdd.isNotEmpty() || mutation.evidenceToAdd.isNotEmpty() || mutation.tracesToAdd.isNotEmpty() || mutation.artifactsToAdd.isNotEmpty()) {
            "Empty procedural memory mutation"
        }
        val newDefinitions = snapshot.definitions + mutation.definitionsToAdd
        val newEvidence = snapshot.evidence + mutation.evidenceToAdd
        val newTraces = snapshot.traces + mutation.tracesToAdd
        val newArtifacts = snapshot.artifacts + mutation.artifactsToAdd
        require(newDefinitions.all { it.ref.workflowId == workflowId }) {
            "Cannot write a procedure belonging to another workflow bank"
        }
        require(newDefinitions.map { it.ref }.distinct().size == newDefinitions.size) {
            "A procedure version is immutable and may be inserted only once"
        }
        require(newEvidence.all { it.procedure.workflowId == workflowId }) {
            "Cannot bank evidence for another workflow"
        }
        require(newEvidence.map { it.id }.distinct().size == newEvidence.size) {
            "Duplicate procedural evidence id"
        }
        require(newEvidence.map { it.procedure to it.receiptId }.distinct().size == newEvidence.size) {
            "An execution receipt may be recorded only once per procedure"
        }
        val validRefs = newDefinitions.mapTo(hashSetOf()) { it.ref }
        require(newEvidence.all { it.procedure in validRefs }) {
            "Evidence must reference an existing procedure in this bank"
        }
        require(newTraces.all { it.workflowId == workflowId }) {
            "Cannot bank a trace for another workflow"
        }
        require(newTraces.map { it.receiptKey }.distinct().size == newTraces.size) {
            "An execution receipt can be stored only once per workflow and attempt"
        }
        require(newArtifacts.all { it.workflowId == workflowId }) { "Cannot store another workflow's procedure artifact" }
        require(newArtifacts.map { it.digest }.distinct().size == newArtifacts.size) { "Duplicate procedure artifact digest" }
        mutation.artifactsToAdd.forEach { it.verify() }
        snapshot = ProcedureSnapshot(snapshot.revision + 1, newDefinitions, newEvidence, newTraces, newArtifacts)
    }

    private fun validateInitial(initial: ProcedureSnapshot) {
        require(initial.revision >= 0)
        require(initial.definitions.all { it.ref.workflowId == workflowId })
        require(initial.definitions.map { it.ref }.distinct().size == initial.definitions.size)
        require(initial.evidence.all { it.procedure.workflowId == workflowId })
        require(initial.evidence.map { it.id }.distinct().size == initial.evidence.size)
        require(initial.evidence.map { it.procedure to it.receiptId }.distinct().size == initial.evidence.size)
        val refs = initial.definitions.mapTo(hashSetOf()) { it.ref }
        require(initial.evidence.all { it.procedure in refs })
        require(initial.traces.all { it.workflowId == workflowId })
        require(initial.traces.map { it.receiptKey }.distinct().size == initial.traces.size)
        require(initial.artifacts.all { it.workflowId == workflowId })
        require(initial.artifacts.map { it.digest }.distinct().size == initial.artifacts.size)
    }
}

/**
 * A workflow may inspect its own candidates and those of its ancestors, but never write through
 * the lineage view. Neighbouring project and repository workflows and unrelated projects are not discoverable as candidates.
 * Shared names do not collapse distinct workflow-scoped versions.
 */
class ProcedureBankCatalog(
    private val lineage: MemoryLineage,
    private val openBank: suspend (workflowId: String) -> ProcedureStore = { InMemoryProcedureStore(it) },
) {
    private val mutex = Mutex()
    private val opened = mutableMapOf<String, ProcedureStore>()

    suspend fun own(workflowId: String): ProcedureStore {
        val key = requireNotNull(memoryBankKey(workflowId)) { "Missing procedure workflow" }
        return mutex.withLock { opened.getOrPut(key) { openBank(key) } }
    }

    suspend fun visible(workflowId: String): List<ProcedureCandidate> {
        val key = requireNotNull(memoryBankKey(workflowId))
        val ancestors = lineage.ancestorsOf(key)
        val ownCandidates = own(key).read().definitions.map { ProcedureCandidate(it, inherited = false) }
        val inherited = ancestors.flatMap { ancestor ->
            own(ancestor).read().definitions.map { ProcedureCandidate(it, inherited = true) }
        }
        return ownCandidates + inherited
    }

    private suspend fun habitBanks(workflowId: String): List<String> {
        val key = requireNotNull(memoryBankKey(workflowId))
        return (listOf(key) + lineage.ancestorsOf(key) + lineage.readOnlyNeighboursOf(key)).distinct()
    }

    /**
     * The artifact with [digest] from the banks a habit of [workflowId] can form from (the same reach as [habitOperations]), checked
     * against its own content, or null. A bank that cannot be read is an error.
     */
    suspend fun habitArtifact(workflowId: String, digest: String): ProcedureArtifact? {
        if (memoryBankKey(workflowId) == null) return null
        for (bank in habitBanks(workflowId)) {
            val found = own(bank).artifact(digest)
            if (found != null) {
                try {
                    found.verify()
                    return found
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A source that does not match its address is never run.
                }
            }
        }
        return null
    }

    /**
     * Every named operation [workflowId]'s habits can form from, with the number of records stored for it
     * across the banks in reach: its own, its ancestors', and, read-only, those of the runs that continue it and of the other workflows of its
     * project and of its repository ([MemoryLineage.readOnlyNeighboursOf]). A bank that cannot be read is an error: its receipts
     * are never taken for none. Every run counts,
     * folded or whole; the number is read from the bank's index, not by loading its receipts.
     */
    suspend fun habitOperations(workflowId: String): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        habitBanks(workflowId).forEach { bank ->
            own(bank).traceOperations().forEach { (operation, count) ->
                counts[operation] = (counts[operation] ?: 0) + count
            }
        }
        return counts.toList().sortedBy { it.first }.toMap()
    }

    /** Every record for [operation] in reach of [workflowId] (see [habitOperations]), none dropped. */
    suspend fun habitTracesFor(workflowId: String, operation: String): List<ProcedureTrace> =
        habitBanks(workflowId).flatMap { bank -> own(bank).tracesFor(operation) }

    /** Every record in reach of [workflowId]'s habits, none dropped: what the native sequence, offer and eligibility calls read. */
    internal suspend fun habitTraces(workflowId: String): List<ProcedureTrace> =
        habitOperations(workflowId).keys.flatMap { habitTracesFor(workflowId, it) }

    /**
     * The habits [workflowId] has formed, one operation's receipts in memory at a time (plus those of the
     * alternative an override names), formed by the native core ([formHabitsNatively]). Equal to forming from every receipt at once.
     */
    suspend fun formedHabits(workflowId: String, settings: HabitSettings = HabitSettings()): List<FormedHabit> {
        val formedHabits = mutableListOf<FormedHabit>()
        for (operation in habitOperations(workflowId).keys) {
            val own = habitTracesFor(workflowId, operation)
            val alternatives = own.mapNotNull { it.deliberation?.alternativeOperation }.filter { it != operation }.distinct()
            formHabitsNatively(own + alternatives.flatMap { habitTracesFor(workflowId, it) }, settings)
                .firstOrNull { it.operation == operation }?.let { formedHabits += it }
        }
        return formedHabits.sortedWith(HabitFormation.HABIT_ORDER)
    }

    /** The newest [limit] log lines for [operation] (all operations when null), one operation's receipts at a time. */
    suspend fun habitEntries(workflowId: String, operation: String?, limit: Int): List<HabitLogEntry> {
        var kept = emptyList<HabitLogEntry>()
        for (name in habitOperations(workflowId).keys) {
            if (operation != null && name != operation) continue
            kept = (kept + HabitLog.entries(habitTracesFor(workflowId, name), name, limit))
                .sortedWith(HabitLog.ORDER).take(limit)
        }
        return kept
    }

    suspend fun lookup(workflowId: String, ref: ProcedureReference): ProcedureCandidate? =
        visible(workflowId).firstOrNull { it.definition.ref == ref }
}
