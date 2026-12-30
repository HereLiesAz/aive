package com.hereliesaz.geministrator.workflow.refinement

import com.hereliesaz.geministrator.persistence.ChunkedStringSettings
import com.hereliesaz.geministrator.persistence.readQuarantining
import com.hereliesaz.geministrator.persistence.refuseIfUnreadable
import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.isTerminal
import com.hereliesaz.geministrator.workflow.ArtifactVerdicts
import com.hereliesaz.geministrator.workflow.improvement.isAfter
import com.hereliesaz.geministrator.workflow.improvement.isCheck
import com.russhwolf.settings.Settings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * One training example from a refinement-ladder run: what a level was asked and answered, whether
 * the answer is structurally sound, and what its gate decided ([kind] `level`); or how the whole
 * ladder ended ([kind] `outcome`). Gate verdicts are the labels. They come from a reviewing agent,
 * not from an exact checker, so a corpus built from them says so (tools/refinement_training).
 *
 * Any other agent's step that something else checked is one too ([kind] `step`): what it was asked, what it was given, its
 * answer, and whether that was accepted ([gateVerdict]), by a test or by a reviewer ([labelSource]).
 *
 * Text fields are scrubbed of key shapes and truncated. The dataset is opt-in, stays on the device,
 * and leaves it only through an explicit export.
 */
@Serializable
data class LadderDatasetRecord(
    val schema: String = SCHEMA,
    /** Stable per observation, so a record seen twice is stored once. */
    val id: String,
    val kind: String,
    /** `<workflow run id>/<original task id>`: the records of one ladder share it. For a step, the run's id. */
    val ladder: String,
    val taskId: String,
    val level: Int? = null,
    val total: Int? = null,
    val attempt: Int = 1,
    /** The level task's objective as its agent was given it. */
    val objective: String? = null,
    val artifact: String? = null,
    /** The artifact parsed as `aive.ladder.level.v1`. */
    val structured: Boolean = false,
    /** Structured and sound against the coarser level (empty [errors]). */
    val valid: Boolean = false,
    val errors: List<String> = emptyList(),
    val gateVerdict: String? = null,
    val finalStatus: String? = null,
    val verifierVerdict: String? = null,
    /** A step's role. */
    val role: String? = null,
    /** What the steps a step waits for handed it. */
    val given: String? = null,
    /** What accepted or turned back a step: [LABEL_TEST] or [LABEL_REVIEW]. */
    val labelSource: String? = null,
    val capturedAtEpochMillis: Long,
) {
    companion object {
        const val SCHEMA: String = "aive.ladder.record.v1"
        const val KIND_LEVEL: String = "level"
        const val KIND_OUTCOME: String = "outcome"
        const val KIND_STEP: String = "step"
        const val LABEL_TEST: String = "test"
        const val LABEL_REVIEW: String = "review"
    }
}

/** Derives records from a run. Pure and repeatable: the same run gives the same ids. */
object LadderDatasetExtractor {
    const val MAX_TEXT: Int = 6000

    fun extract(definition: WorkflowDefinition, run: WorkflowRun): List<LadderDatasetRecord> =
        ladders(definition, run) + steps(definition, run)

    /**
     * The finished agent's steps that something other than the agent itself has judged. A test or CI step decides where there is
     * one: passing accepts every step it was run after, as the score ledger has it, and failing with a result turns back
     * those it reads directly. Without one, a verdict on the step by a step that reads it directly decides. Read
     * again as the run goes on, so a later test overrules an earlier review.
     */
    private fun steps(definition: WorkflowDefinition, run: WorkflowRun): List<LadderDatasetRecord> =
        definition.tasks.mapNotNull { task ->
            if (RefinementLadderIds.parse(task.id.value) != null) return@mapNotNull null
            val done = run.taskRuns[task.id]?.takeIf { it.status == TaskRunStatus.Completed } ?: return@mapNotNull null
            val executor = done.executor ?: task.executor
            val role = done.assignedRoleId ?: task.roleId
            if (role == null || (executor != null && executor !is TaskExecutor.RoleAgent)) return@mapNotNull null
            // A step that judges is not judged by what later came of the work.
            if (done.artifacts.any { ArtifactVerdicts.of(it) != null }) return@mapNotNull null
            val answer = done.firstText() ?: return@mapNotNull null
            val (verdict, source) = judged(definition, run, task) ?: return@mapNotNull null
            LadderDatasetRecord(
                id = "${run.id.value}/${task.id.value}/step/a${done.attempt}",
                kind = LadderDatasetRecord.KIND_STEP,
                ladder = run.id.value,
                taskId = task.id.value,
                attempt = done.attempt,
                objective = clean(task.objective),
                artifact = clean(answer),
                gateVerdict = verdict,
                role = role.value,
                given = task.dependsOn.mapNotNull { run.taskRuns[it]?.firstText() }.joinToString("\n\n").ifBlank { null }?.let(::clean),
                labelSource = source,
                capturedAtEpochMillis = run.updatedAtEpochMillis,
            )
        }

    private fun judged(definition: WorkflowDefinition, run: WorkflowRun, task: TaskDefinition): Pair<String, String>? {
        val direct = definition.tasks.filter { task.id in it.dependsOn }
        val tests = definition.tasks.filter { other ->
            (run.taskRuns[other.id]?.executor ?: other.executor)?.isCheck() == true && definition.isAfter(other, task.id)
        }
        val failed = tests.any { test ->
            // One that failed with nothing to show did not get as far as testing the work.
            test in direct && run.taskRuns[test.id]?.let { it.status == TaskRunStatus.Failed && it.artifacts.isNotEmpty() } == true
        }
        if (failed) return "reject" to LadderDatasetRecord.LABEL_TEST
        if (tests.any { run.taskRuns[it.id]?.status == TaskRunStatus.Completed }) return "approve" to LadderDatasetRecord.LABEL_TEST
        val verdicts = direct.flatMap { run.taskRuns[it.id]?.artifacts.orEmpty() }.mapNotNull { ArtifactVerdicts.of(it) }
        val verdict = verdicts.firstOrNull { it.blocks } ?: verdicts.firstOrNull() ?: return null
        return verdict.name.lowercase() to LadderDatasetRecord.LABEL_REVIEW
    }

    private fun TaskRun.firstText(): String? = artifacts.firstNotNullOfOrNull { it.textContent?.takeIf(String::isNotBlank) }

    private fun ladders(definition: WorkflowDefinition, run: WorkflowRun): List<LadderDatasetRecord> {
        val ladderTasks = definition.tasks.mapNotNull { task ->
            RefinementLadderIds.parse(task.id.value)?.let { task to it }
        }
        if (ladderTasks.isEmpty()) return emptyList()

        val records = mutableListOf<LadderDatasetRecord>()
        for (base in ladderTasks.map { it.second.baseTaskId }.distinct()) {
            val ladder = "${run.id.value}/$base"
            val levels = ladderTasks
                .filter { it.second.baseTaskId == base && it.second.kind == RefinementLadderIds.Kind.Level }
                .sortedBy { it.second.index }
            val total = levels.size
            var coarser: LadderArtifact? = null

            for ((task, parsed) in levels) {
                val index = parsed.index ?: continue
                val levelRun = run.taskRuns[task.id]
                val gateRun = run.taskRuns[TaskDefinitionId(RefinementLadderIds.gate(base, index))]
                val levelText = levelRun
                    ?.takeIf { it.status == TaskRunStatus.Completed }
                    ?.artifacts
                    ?.firstOrNull { it.kind == ArtifactKind.TaskPlan && !it.textContent.isNullOrBlank() }
                    ?.textContent
                if (levelRun == null || levelText == null || gateRun == null || !gateRun.status.isTerminal()) {
                    coarser = null
                    continue
                }
                val verdict = gateRun.artifacts.firstNotNullOfOrNull { ArtifactVerdicts.of(it) }
                if (gateRun.status != TaskRunStatus.Completed && verdict == null) {
                    coarser = null
                    continue
                }

                val decoded = LadderArtifactCodec.decode(levelText)
                val errors = when (decoded) {
                    is LadderParse.Parsed -> LadderArtifactValidator.validate(decoded.artifact, index, total, coarser)
                    is LadderParse.Malformed -> listOf(decoded.reason)
                }
                coarser = (decoded as? LadderParse.Parsed)?.artifact
                    ?.takeIf { errors.isEmpty() && verdict?.blocks == false }

                records += LadderDatasetRecord(
                    id = "$ladder/level-$index/a${levelRun.attempt}",
                    kind = LadderDatasetRecord.KIND_LEVEL,
                    ladder = ladder,
                    taskId = task.id.value,
                    level = index,
                    total = total,
                    attempt = levelRun.attempt,
                    objective = clean(task.objective),
                    artifact = clean(levelText),
                    structured = decoded is LadderParse.Parsed,
                    valid = errors.isEmpty(),
                    errors = errors,
                    gateVerdict = verdict?.name?.lowercase(),
                    capturedAtEpochMillis = run.updatedAtEpochMillis,
                )
            }

            val verifierRun = run.taskRuns[TaskDefinitionId(RefinementLadderIds.verifier(base))]
            if (verifierRun != null && verifierRun.status.isTerminal()) {
                records += LadderDatasetRecord(
                    id = "$ladder/outcome",
                    kind = LadderDatasetRecord.KIND_OUTCOME,
                    ladder = ladder,
                    taskId = base,
                    total = total,
                    finalStatus = run.taskRuns[TaskDefinitionId(base)]?.status?.name,
                    verifierVerdict = verifierRun.artifacts.firstNotNullOfOrNull { ArtifactVerdicts.of(it) }
                        ?.name?.lowercase(),
                    capturedAtEpochMillis = run.updatedAtEpochMillis,
                )
            }
        }
        return records
    }

    private fun clean(text: String): String = ControlRedaction.scrub(text).take(MAX_TEXT)
}

/**
 * These with [records] added, and how many were: those whose ids are new, and a step judged otherwise than before, in place
 * of what it said. The newest [capacity] of steps and the newest [capacity] of the rest are kept, so neither crowds the other out.
 */
private fun List<LadderDatasetRecord>.adding(records: List<LadderDatasetRecord>, capacity: Int): Pair<List<LadderDatasetRecord>, Int> {
    val byId = associateByTo(LinkedHashMap<String, LadderDatasetRecord>()) { it.id }
    var added = 0
    for (record in records) {
        val held = byId[record.id]
        if (held != null && (record.kind != LadderDatasetRecord.KIND_STEP || held.gateVerdict == record.gateVerdict)) continue
        byId.remove(record.id)
        byId[record.id] = record
        added++
    }
    val (steps, others) = byId.values.partition { it.kind == LadderDatasetRecord.KIND_STEP }
    return (others.takeLast(capacity) + steps.takeLast(capacity)) to added
}

interface LadderDatasetStore {
    /** Adds the records whose ids are new, and takes a step's newest verdict; returns how many were written. */
    suspend fun append(records: List<LadderDatasetRecord>): Int

    suspend fun all(): List<LadderDatasetRecord>

    suspend fun clear()
}

/** Keeps the newest [capacity] records of steps and of ladders; older ones are dropped. */
class InMemoryLadderDatasetStore(
    private val capacity: Int = DEFAULT_CAPACITY,
) : LadderDatasetStore {
    private val mutex = Mutex()
    private var records: List<LadderDatasetRecord> = emptyList()

    override suspend fun append(records: List<LadderDatasetRecord>): Int = mutex.withLock {
        val (kept, added) = this.records.adding(records, capacity)
        this.records = kept
        added
    }

    override suspend fun all(): List<LadderDatasetRecord> = mutex.withLock { records }

    override suspend fun clear() = mutex.withLock { records = emptyList() }

    companion object {
        const val DEFAULT_CAPACITY: Int = 200
    }
}

/**
 * A bounded dataset kept in [settings] as one JSON list. Unreadable content reads as empty, a copy of it is kept, and
 * an append refuses to write over it, so what was captured is never lost. Capture never affects a run either way; [clear]
 * starts afresh.
 */
class SettingsLadderDatasetStore(
    settings: Settings,
    private val key: String = KEY,
    private val capacity: Int = InMemoryLadderDatasetStore.DEFAULT_CAPACITY,
) : LadderDatasetStore {
    private val settings: Settings = ChunkedStringSettings.unbounded(settings)
    private val mutex = Mutex()

    override suspend fun append(records: List<LadderDatasetRecord>): Int = mutex.withLock {
        settings.refuseIfUnreadable(key) { json.decodeFromString(serializer, it) }
        val (kept, added) = read().adding(records, capacity)
        if (added > 0) settings.putString(key, json.encodeToString(serializer, kept))
        added
    }

    override suspend fun all(): List<LadderDatasetRecord> = mutex.withLock { read() }

    override suspend fun clear() = mutex.withLock { settings.remove(key) }

    private fun read(): List<LadderDatasetRecord> =
        settings.readQuarantining(key) { json.decodeFromString(serializer, it) } ?: emptyList()

    companion object {
        const val KEY: String = "ladder.dataset.v1"
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        private val serializer = ListSerializer(LadderDatasetRecord.serializer())
    }
}

/**
 * What a capture holds, as counts, so the keeper can see how close it is to being enough to train on.
 * A level row is [usable] when it is structured, sound against the level above, and its gate approved
 * it: the same test the corpus builder applies, so the number shown is the number it would keep.
 */
data class LadderDatasetSummary(
    val records: Int,
    val ladders: Int,
    val usablePerLevel: Map<Int, Int>,
    val structured: Int,
    val turnedBack: Int,
    val outcomes: Int,
    val stepsAccepted: Int = 0,
    val stepsTurnedBack: Int = 0,
) {
    companion object {
        /** Rows the corpus builder wants before it calls a level, or the steps, ready. */
        const val ROWS_NEEDED: Int = 200

        fun of(records: List<LadderDatasetRecord>): LadderDatasetSummary {
            val levels = records.filter { it.kind == LadderDatasetRecord.KIND_LEVEL }
            val steps = records.filter { it.kind == LadderDatasetRecord.KIND_STEP }
            return LadderDatasetSummary(
                records = records.size,
                ladders = records.filter { it.kind != LadderDatasetRecord.KIND_STEP }.map { it.ladder }.distinct().size,
                usablePerLevel = levels
                    .filter { it.level != null && it.structured && it.valid && it.gateVerdict == "approve" }
                    .groupingBy { it.level!! }.eachCount()
                    .entries.sortedBy { it.key }.associate { it.key to it.value },
                structured = levels.count { it.structured },
                turnedBack = levels.count { it.gateVerdict == "reject" || it.gateVerdict == "revise" },
                outcomes = records.count { it.kind == LadderDatasetRecord.KIND_OUTCOME },
                stepsAccepted = steps.count { it.gateVerdict == "approve" },
                stepsTurnedBack = steps.count { it.gateVerdict != "approve" },
            )
        }
    }
}

/** One record as a line for a screen: when, which step or level of which ladder, and what was said of it. */
fun LadderDatasetRecord.line(): String {
    val what = if (kind == LadderDatasetRecord.KIND_STEP) {
        "step $taskId of $ladder: $labelSource ${gateVerdict ?: "not stated"}"
    } else if (kind == LadderDatasetRecord.KIND_LEVEL) {
        "level ${level ?: "?"}/${total ?: "?"} of $ladder: " +
            (if (structured) "structured" else "not structured") +
            (if (valid) ", sound" else ", not sound") +
            ", gate ${gateVerdict ?: "not stated"}"
    } else {
        "ladder $ladder ended ${finalStatus ?: "unknown"}" + (verifierVerdict?.let { ", verifier $it" } ?: "")
    }
    return "${com.hereliesaz.geministrator.log.formatLogTime(capturedAtEpochMillis)}  $what"
}

object LadderDatasetExporter {
    private val json = Json { encodeDefaults = true }

    /** One JSON object per line, the corpus builder's input. */
    fun toJsonl(records: List<LadderDatasetRecord>): String =
        records.joinToString("\n") { json.encodeToString(LadderDatasetRecord.serializer(), it) }
}

/** Where the engine reports each persisted run, so a capture can read it. */
interface LadderDatasetSink {
    suspend fun observe(definition: WorkflowDefinition, run: WorkflowRun)
}

object NoOpLadderDatasetSink : LadderDatasetSink {
    override suspend fun observe(definition: WorkflowDefinition, run: WorkflowRun) = Unit
}

/** Records checked steps and ladder runs while the keeper has switched capture on (off by default). */
class LadderDatasetCapture(
    private val settings: Settings,
    private val store: LadderDatasetStore = SettingsLadderDatasetStore(settings),
) : LadderDatasetSink {
    var enabled: Boolean
        get() = settings.getBoolean(ENABLED_KEY, false)
        set(value) = settings.putBoolean(ENABLED_KEY, value)

    /** The runs whose result was judged poor: what they left is kept, and neither counted nor exported while they are. */
    var poorRuns: suspend () -> Set<String> = { emptySet() }

    private suspend fun standing(): List<LadderDatasetRecord> {
        val poor = poorRuns()
        // A step's ladder is its run's id; a ladder's is the run's id and the task.
        return store.all().filter { it.ladder.substringBefore('/') !in poor }
    }

    override suspend fun observe(definition: WorkflowDefinition, run: WorkflowRun) {
        if (!enabled) return
        val records = LadderDatasetExtractor.extract(definition, run)
        if (records.isNotEmpty()) store.append(records)
    }

    suspend fun exportJsonl(): String = LadderDatasetExporter.toJsonl(standing())

    suspend fun summary(): LadderDatasetSummary = LadderDatasetSummary.of(standing())

    /** The newest [limit] records, newest first. */
    suspend fun recent(limit: Int = 30): List<LadderDatasetRecord> =
        store.all().sortedByDescending { it.capturedAtEpochMillis }.take(limit)

    suspend fun clear() = store.clear()

    companion object {
        const val ENABLED_KEY: String = "ladder.dataset.capture.enabled"
    }
}

/** Process-local seam, like `MemoryRuntimeBridge`: a no-op until a runtime attaches a capture. */
object LadderDatasetBridge {
    var sink: LadderDatasetSink = NoOpLadderDatasetSink
        private set

    var capture: LadderDatasetCapture? = null
        private set

    fun attach(settings: Settings): LadderDatasetCapture =
        LadderDatasetCapture(settings).also {
            capture = it
            sink = it
        }

    fun reset() {
        sink = NoOpLadderDatasetSink
        capture = null
    }
}
