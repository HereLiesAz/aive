package com.hereliesaz.geministrator.persistence

import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.cash.sqldelight.db.SqlDriver
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.domain.ApprovalGateId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.ChainStatus
import com.hereliesaz.geministrator.events.ChainTip
import com.hereliesaz.geministrator.events.EventChain
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.persistence.db.WorkflowDatabase
import com.hereliesaz.geministrator.workflow.ApprovalGate
import com.hereliesaz.geministrator.workflow.ApprovalGateRepository
import com.hereliesaz.geministrator.workflow.ApprovalGateStatus
import com.hereliesaz.geministrator.workflow.FailureEscalationDecisionCommit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

/**
 * Workflow state in SQLite, one row per record (see Workflow.sq). A write touches only the rows it
 * changes, so its cost no longer grows with the user's run history the way the Settings snapshot's
 * did (docs/architecture/PERSISTENCE.md). Rows hold the same JSON as the Settings snapshot, so
 * export, import and .ive files are identical across backends.
 *
 * One writer at a time, as before: every operation holds [mutex], and multi-row changes are one
 * transaction.
 *
 * A row that cannot be decoded is quarantined, not fatal: reads skip it (a lookup by ID finds
 * nothing), its payload is copied into `meta` under a `quarantine:` key so a later write to the same
 * ID cannot lose it, and it is listed in [quarantinedRecords]. One bad row therefore never reports
 * the whole store as corrupt, which would offer [recoverFromCorruption] and clear every record.
 */
class SqlWorkflowPersistence(
    driver: SqlDriver,
    private val json: Json = SettingsWorkflowPersistence.defaultJson,
    /**
     * Where the blocking SQLite calls run. The platforms' drivers are synchronous, so on the UI thread each read or
     * write stalls a frame; the apps pass an IO dispatcher. Null runs on the caller, which a test's scheduler needs.
     */
    private val dispatcher: CoroutineDispatcher? = null,
) : DurableWorkflowPersistence {
    private val database = WorkflowDatabase(driver)
    private val queries = database.workflowQueries
    private val mutex = Mutex()

    override var lastCorruptionError: Throwable? = null
        private set

    /** Rows skipped because they could not be decoded, in the order they were found this process. */
    var quarantinedRecords: List<QuarantinedRecord> = emptyList()
        private set

    override val projects: ProjectRepository = object : ProjectRepository {
        override suspend fun put(project: Project) = locked { writeProject(project) }
        override suspend fun get(id: ProjectId): Project? =
            locked { queries.project(id.value).awaitAsOneOrNull()?.decode(Project.serializer()) }
        override suspend fun all(): List<Project> =
            locked { queries.allProjects().awaitAsList().mapNotNull { it.decode(Project.serializer()) } }
    }

    override val definitions: WorkflowDefinitionRepository = object : WorkflowDefinitionRepository {
        override suspend fun put(definition: WorkflowDefinition) = locked { writeDefinition(definition) }
        override suspend fun get(id: WorkflowDefinitionId): WorkflowDefinition? =
            locked { queries.definition(id.value).awaitAsOneOrNull()?.decode(WorkflowDefinition.serializer()) }
        override suspend fun all(): List<WorkflowDefinition> =
            locked { queries.allDefinitions().awaitAsList().mapNotNull { it.decode(WorkflowDefinition.serializer()) } }
        override suspend fun delete(id: WorkflowDefinitionId) {
            locked { queries.deleteDefinition(id.value) }
        }
    }

    override val runs: WorkflowRunRepository = object : WorkflowRunRepository {
        override suspend fun put(run: WorkflowRun) = locked { writeRun(run) }
        override suspend fun get(id: WorkflowRunId): WorkflowRun? =
            locked { queries.run(id.value).awaitAsOneOrNull()?.decode(WorkflowRun.serializer()) }
        override suspend fun byProject(projectId: ProjectId): List<WorkflowRun> = locked {
            queries.runsByProject(projectId.value).awaitAsList().mapNotNull { it.decode(WorkflowRun.serializer()) }
        }
    }

    override val events: WorkflowEventRepository = object : WorkflowEventRepository {
        override suspend fun append(event: WorkflowEvent) = locked { writeEvent(event) }
        override suspend fun forRun(workflowRunId: WorkflowRunId): List<WorkflowEvent> = locked {
            queries.eventsForRun(workflowRunId.value).awaitAsList().mapNotNull { it.decode(WorkflowEvent.serializer()) }
        }
    }

    override val roles: RoleRepository = object : RoleRepository {
        override suspend fun put(role: RoleDefinition) = locked { writeRole(role) }
        override suspend fun get(id: RoleDefinitionId): RoleDefinition? =
            locked { queries.role(id.value).awaitAsOneOrNull()?.decode(RoleDefinition.serializer()) }
        override suspend fun all(): List<RoleDefinition> =
            locked { queries.allRoles().awaitAsList().mapNotNull { it.decode(RoleDefinition.serializer()) } }
    }

    override val artifacts: ArtifactRepository = object : ArtifactRepository {
        override suspend fun put(artifact: ArtifactRef) = locked { writeArtifact(artifact) }
        override suspend fun get(id: ArtifactId): ArtifactRef? =
            locked { queries.artifact(id.value).awaitAsOneOrNull()?.decode(ArtifactRef.serializer()) }
        override suspend fun forRun(run: WorkflowRun): List<ArtifactRef> = locked {
            run.taskRuns.values.map { it.id }.distinct()
                .flatMap { taskRunId -> queries.artifactsForTaskRun(taskRunId.value).awaitAsList() }
                .sortedBy { it.created_at }
                .mapNotNull { it.payload.decode(ArtifactRef.serializer()) }
        }
    }

    override val approvalGates: ApprovalGateRepository = object : ApprovalGateRepository {
        override suspend fun put(gate: ApprovalGate) = locked { writeGate(gate) }
        override suspend fun get(id: ApprovalGateId): ApprovalGate? =
            locked { queries.gate(id.value).awaitAsOneOrNull()?.decode(ApprovalGate.serializer()) }
        override suspend fun unresolved(workflowRunId: WorkflowRunId): List<ApprovalGate> = locked {
            queries.openGatesForRun(workflowRunId.value).awaitAsList().mapNotNull { it.decode(ApprovalGate.serializer()) }
        }
    }

    override suspend fun runsUpdatedSince(sinceEpochMillis: Long): List<WorkflowRun> = locked {
        queries.runsUpdatedSince(sinceEpochMillis).awaitAsList().mapNotNull { it.decode(WorkflowRun.serializer()) }
    }

    override suspend fun eventsSince(runId: WorkflowRunId, sinceEpochMillis: Long): List<WorkflowEvent> = locked {
        queries.eventsForRunSince(runId.value, sinceEpochMillis).awaitAsList().mapNotNull { it.decode(WorkflowEvent.serializer()) }
    }

    override suspend fun replaceCatalog(definitions: List<WorkflowDefinition>, roles: List<RoleDefinition>) = locked {
        database.transaction {
            queries.deleteDefinitions()
            queries.deleteRoles()
            definitions.distinctBy(WorkflowDefinition::id).forEach { writeDefinition(it) }
            roles.distinctBy(RoleDefinition::id).forEach { writeRole(it) }
        }
    }

    override suspend fun commitFailureEscalationDecision(commit: FailureEscalationDecisionCommit): Boolean = locked {
        database.transactionWithResult {
            val current = queries.gate(commit.expectedGateId.value).awaitAsOneOrNull()
                ?.decode(ApprovalGate.serializer())
                ?: return@transactionWithResult false
            if (current.status != ApprovalGateStatus.Pending) return@transactionWithResult false
            require(commit.decidedGate.id == current.id) {
                "Escalation decision gate ${commit.decidedGate.id.value} does not match ${current.id.value}"
            }
            require(commit.nextRun.id == current.workflowRunId) {
                "Escalation decision run ${commit.nextRun.id.value} does not match ${current.workflowRunId.value}"
            }
            require(commit.decisionEvent.gateId == current.id) {
                "Escalation decision event does not match gate ${current.id.value}"
            }
            writeGate(commit.decidedGate)
            writeRun(commit.nextRun)
            writeEvent(commit.decisionEvent)
            true
        }
    }

    override suspend fun exportJson(): String = locked {
        json.encodeToString(PersistenceSnapshot.serializer(), snapshotUnlocked())
    }

    override suspend fun exportProjectFile(projectId: ProjectId, savedAtEpochMillis: Long): String = locked {
        encodeProjectFile(snapshotUnlocked(), projectId, savedAtEpochMillis, json)
    }

    override suspend fun importProjectFile(encoded: String): Project {
        val decoded = decodeProjectFile(encoded, json)
        locked {
            val imported = decoded.copy(roles = quarantineImportedRoles(snapshotUnlocked().roles, decoded.roles))
            database.transaction {
                // Imported runs replace their own events, artifacts and gates so repeated loads are idempotent.
                imported.runs.forEach { run ->
                    queries.deleteEventsForRun(run.id.value)
                    queries.deleteChainMeta(chainKey(run.id.value))
                    queries.deleteGatesForRun(run.id.value)
                    run.taskRuns.values.forEach { queries.deleteArtifactsForTaskRun(it.id.value) }
                }
                writeSnapshot(imported)
            }
        }
        return decoded.projects.single()
    }

    override suspend fun importJson(encoded: String) {
        val imported = decodeImportSnapshot(encoded, json)
        locked {
            database.transaction {
                clearUnlocked()
                writeSnapshot(imported)
            }
        }
    }

    override suspend fun clearWorkflowData() = locked { database.transaction { clearUnlocked() } }

    override suspend fun exportDamaged(): String? = locked {
        val records = mutableListOf<Pair<String, String>>()
        val unreadable = mutableListOf<String>()
        for ((kind, read) in rawTables) {
            try {
                read().forEach { records += kind to it }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                // Nothing is cleared here, so what can be read is still worth keeping; the file names what could not.
                unreadable += kind
            }
        }
        damagedDataFile(records, unreadable)
    }

    private fun table(kind: String, read: suspend () -> List<String>): Pair<String, suspend () -> List<String>> = Pair(kind, read)

    /** Every table's raw payloads, by the kind of record it holds. */
    private val rawTables: List<Pair<String, suspend () -> List<String>>> = listOf(
        table("Project") { queries.allProjects().awaitAsList() },
        table("WorkflowDefinition") { queries.allDefinitions().awaitAsList() },
        table("WorkflowRun") { queries.allRuns().awaitAsList() },
        table("WorkflowEvent") { queries.allEvents().awaitAsList() },
        table("RoleDefinition") { queries.allRoles().awaitAsList() },
        table("ArtifactRef") { queries.allArtifacts().awaitAsList() },
        table("ApprovalGate") { queries.allGates().awaitAsList() },
    )

    override suspend fun recoverFromCorruption(): Boolean {
        val hadData = locked {
            // Recovery clears the rows; copy every raw payload of every table into `meta` first (it is never cleared), as
            // quarantine does for one unreadable row, so the damaged data can still be inspected or repaired. A table that
            // cannot be read stops the recovery before anything is cleared.
            val kept = keepRowsAsideUnlocked()
            database.transaction { clearUnlocked() }
            lastRecoveryNote = if (kept > 0) {
                "Recovery cleared the workflow store; $kept raw records were kept in the database's meta table under '$CORRUPT_PREFIX'."
            } else {
                null
            }
            kept > 0
        }
        lastCorruptionError = null
        return hadData
    }

    /** What the last [recoverFromCorruption] kept aside before clearing, or null when it kept nothing. */
    override var lastRecoveryNote: String? = null
        private set

    /**
     * Copies each row's raw payload into `meta` as `corrupt:<kind>:<hash>` (a second identical payload gets `#2`, and so on, so
     * duplicate rows are each kept); returns how many. Every table is read before anything is written, and a table that cannot be
     * read throws, so recovery never clears rows it did not first keep.
     */
    private suspend fun keepRowsAsideUnlocked(): Int {
        val rows = mutableListOf<Pair<String, String>>()
        for ((kind, read) in rawTables) {
            val payloads = try {
                read()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                throw IllegalStateException("Recovery stopped: the $kind records could not be read to keep aside, so nothing was cleared.", failure)
            }
            payloads.forEach { rows += kind to it }
        }
        pruneKeptCorruptRowsUnlocked(room = rows.size)
        val seen = mutableMapOf<String, Int>()
        rows.forEach { (kind, payload) ->
            val key = "$CORRUPT_PREFIX$kind:${stableHash64(payload)}"
            val occurrence = (seen[key] ?: 0) + 1
            seen[key] = occurrence
            queries.putMeta(if (occurrence == 1) key else "$key#$occurrence", payload)
        }
        return rows.size
    }

    /** Drops the oldest kept-aside corrupt rows so that, with [room] more, no more than [MAX_KEPT_CORRUPT_ROWS] stay. */
    private suspend fun pruneKeptCorruptRowsUnlocked(room: Int) {
        val keys = queries.corruptMetaKeys().awaitAsList()
        val excess = keys.size + room - MAX_KEPT_CORRUPT_ROWS
        if (excess <= 0) return
        keys.take(excess).forEach { queries.deleteMeta(it) }
        AppLog.record("workflows", "Pruned $excess of the oldest kept-aside corrupt workflow records (the cap is $MAX_KEPT_CORRUPT_ROWS).")
    }

    private suspend fun <T> locked(block: suspend () -> T): T = mutex.withLock {
        if (dispatcher == null) lockedUnconfined(block) else withContext(dispatcher) { lockedUnconfined(block) }
    }

    private suspend fun <T> lockedUnconfined(block: suspend () -> T): T = block()

    private suspend fun snapshotUnlocked(): PersistenceSnapshot = PersistenceSnapshot(
        version = SettingsWorkflowPersistence.CURRENT_SCHEMA_VERSION,
        projects = queries.allProjects().awaitAsList().mapNotNull { it.decode(Project.serializer()) },
        definitions = queries.allDefinitions().awaitAsList().mapNotNull { it.decode(WorkflowDefinition.serializer()) },
        runs = queries.allRuns().awaitAsList().mapNotNull { it.decode(WorkflowRun.serializer()) },
        events = queries.allEvents().awaitAsList().mapNotNull { it.decode(WorkflowEvent.serializer()) },
        roles = queries.allRoles().awaitAsList().mapNotNull { it.decode(RoleDefinition.serializer()) },
        artifacts = queries.allArtifacts().awaitAsList().mapNotNull { it.decode(ArtifactRef.serializer()) },
        approvalGates = queries.allGates().awaitAsList().mapNotNull { it.decode(ApprovalGate.serializer()) },
    )

    private suspend fun writeSnapshot(snapshot: PersistenceSnapshot) {
        snapshot.projects.forEach { writeProject(it) }
        snapshot.definitions.forEach { writeDefinition(it) }
        snapshot.runs.forEach { writeRun(it) }
        snapshot.events.sortedBy { it.occurredAtEpochMillis }.forEach { writeEvent(it) }
        snapshot.roles.forEach { writeRole(it) }
        snapshot.artifacts.forEach { writeArtifact(it) }
        snapshot.approvalGates.forEach { writeGate(it) }
    }

    private suspend fun clearUnlocked() {
        queries.clearProjects()
        queries.deleteDefinitions()
        queries.clearRuns()
        queries.clearEvents()
        queries.deleteAllChainMeta()
        queries.deleteRoles()
        queries.clearArtifacts()
        queries.clearGates()
    }

    private suspend fun writeProject(project: Project) {
        guardOverwrite("project:${project.id.value}", Project.serializer()) { queries.project(project.id.value).awaitAsOneOrNull() }
        queries.upsertProject(project.id.value, project.encode(Project.serializer()))
    }

    private suspend fun writeDefinition(definition: WorkflowDefinition) {
        guardOverwrite("definition:${definition.id.value}", WorkflowDefinition.serializer()) { queries.definition(definition.id.value).awaitAsOneOrNull() }
        queries.upsertDefinition(definition.id.value, definition.encode(WorkflowDefinition.serializer()))
    }

    private suspend fun writeRun(run: WorkflowRun) {
        guardOverwrite("run:${run.id.value}", WorkflowRun.serializer()) { queries.run(run.id.value).awaitAsOneOrNull() }
        queries.upsertRun(run.id.value, run.projectId.value, run.updatedAtEpochMillis, run.encode(WorkflowRun.serializer()))
    }

    private suspend fun writeEvent(event: WorkflowEvent) {
        val runId = event.workflowRunId.value
        val payload = event.encode(WorkflowEvent.serializer())
        // The event and its chain tip commit together or not at all: a stop between them would leave a chain that reads Altered
        // with no edit made, or a run that stays unchained for good.
        database.transaction {
            val recorded = queries.meta(chainKey(runId)).awaitAsOneOrNull()?.let(ChainTip::parse)
            // Only a run with no recorded chain needs to know whether it had events before (a bounded look, never a count).
            val hadEvents = recorded == null && queries.eventExistsForRun(runId).awaitAsOneOrNull() != null
            queries.appendEvent(runId, event.occurredAtEpochMillis, payload)
            // The chain continues from the recorded tip, or starts with a run's first event. A run that already had events
            // before the chain existed has none recorded and stays without one: its old events cannot be vouched for.
            val tip = when {
                recorded != null -> ChainTip(recorded.count + 1, EventChain.next(recorded.tip, payload))
                !hadEvents -> ChainTip(1, EventChain.next(EventChain.GENESIS, payload))
                else -> null
            }
            if (tip != null) queries.putMeta(chainKey(runId), tip.encode())
        }
    }

    override suspend fun eventChainStatus(runId: WorkflowRunId): ChainStatus = locked {
        val recorded = queries.meta(chainKey(runId.value)).awaitAsOneOrNull()?.let(ChainTip::parse)
        if (recorded == null) {
            ChainStatus.NoChain
        } else {
            val rows = queries.eventRowsForRunBySeq(runId.value).awaitAsList()
            val actual = EventChain.fold(rows.map { it.payload })
            // The Log orders events by their time column, which the payload hash does not cover: a column that no longer
            // matches the time inside its own authenticated payload is an edit too.
            val timesAgree = rows.all { row ->
                row.payload.decode(WorkflowEvent.serializer())?.occurredAtEpochMillis?.let { it == row.occurred_at } ?: true
            }
            if (actual == recorded && timesAgree) ChainStatus.Intact(actual.count) else ChainStatus.Altered(recorded, actual)
        }
    }

    private fun chainKey(runId: String) = "chain:$runId"

    private suspend fun writeRole(role: RoleDefinition) {
        guardOverwrite("role:${role.id.value}", RoleDefinition.serializer()) { queries.role(role.id.value).awaitAsOneOrNull() }
        queries.upsertRole(role.id.value, role.encode(RoleDefinition.serializer()))
    }

    private suspend fun writeArtifact(artifact: ArtifactRef) {
        guardOverwrite("artifact:${artifact.id.value}", ArtifactRef.serializer()) { queries.artifact(artifact.id.value).awaitAsOneOrNull() }
        queries.upsertArtifact(
            artifact.id.value,
            artifact.taskRunId.value,
            artifact.createdAtEpochMillis,
            artifact.encode(ArtifactRef.serializer()),
        )
    }

    private suspend fun writeGate(gate: ApprovalGate) {
        val open = gate.status == ApprovalGateStatus.Pending || gate.status == ApprovalGateStatus.Applying
        guardOverwrite("gate:${gate.id.value}", ApprovalGate.serializer()) { queries.gate(gate.id.value).awaitAsOneOrNull() }
        queries.upsertGate(gate.id.value, gate.workflowRunId.value, if (open) 1L else 0L, gate.createdAtEpochMillis, gate.encode(ApprovalGate.serializer()))
    }

    private fun <T> T.encode(serializer: KSerializer<T>): String = json.encodeToString(serializer, this)

    /** Rows already checked or written this process, so a write reads the row it replaces only once. */
    private val checkedBeforeWrite = HashSet<String>()

    /**
     * Before the first write to a row, quarantines the row it would replace if that cannot be decoded, so a write
     * to an ID nothing has read yet cannot destroy the only copy of an unreadable payload.
     */
    private suspend fun <T> guardOverwrite(rowKey: String, serializer: KSerializer<T>, existing: suspend () -> String?) {
        if (!checkedBeforeWrite.add(rowKey)) return
        existing()?.decode(serializer)
    }

    /** The decoded row, or null after quarantining a row that cannot be decoded. */
    private suspend fun <T> String.decode(serializer: KSerializer<T>): T? = try {
        json.decodeFromString(serializer, this)
    } catch (failure: Exception) {
        val kind = serializer.descriptor.serialName.substringAfterLast('.')
        val key = "$QUARANTINE_PREFIX$kind:${stableHash64(this)}"
        queries.putMeta(key, this)
        if (quarantinedRecords.none { it.key == key }) {
            quarantinedRecords = quarantinedRecords + QuarantinedRecord(key, kind, failure.message.orEmpty())
        }
        null
    }

    private fun PersistenceSnapshot.hasContent(): Boolean =
        projects.isNotEmpty() || definitions.isNotEmpty() || runs.isNotEmpty() || events.isNotEmpty() ||
            roles.isNotEmpty() || artifacts.isNotEmpty() || approvalGates.isNotEmpty()

    private companion object {
        /** FNV-1a 64 over the payload, hex: wide enough that two different unreadable payloads do not share a key. */
        fun stableHash64(text: String): String {
            var hash = -0x340d631b7bdddcdbL
            for (char in text) {
                hash = hash xor char.code.toLong()
                hash *= 0x100000001b3L
            }
            return hash.toULong().toString(16).padStart(16, '0')
        }

        const val QUARANTINE_PREFIX = "quarantine:"
        const val CORRUPT_PREFIX = "corrupt:"
        const val MAX_KEPT_CORRUPT_ROWS = 1000
    }
}

/** An unreadable row: [key] holds its payload in the `meta` table; [kind] is the record type. */
data class QuarantinedRecord(val key: String, val kind: String, val reason: String)
