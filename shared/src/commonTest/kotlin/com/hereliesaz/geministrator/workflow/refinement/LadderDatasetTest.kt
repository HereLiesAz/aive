package com.hereliesaz.geministrator.workflow.refinement

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.CompoundInferencePolicy
import com.hereliesaz.geministrator.domain.EnvironmentPlanningPolicy
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RefinementLevel
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.TestDesignPolicy
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.persistence.PersistenceCorruptionException
import com.hereliesaz.geministrator.workflow.RefinementLadderExpander
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LadderDatasetTest {
    private val base = TaskDefinitionId("work")
    private val definition: WorkflowDefinition = RefinementLadderExpander.expand(
        WorkflowDefinition(
            id = WorkflowDefinitionId("ladder"),
            name = "Ladder",
            testDesignPolicy = TestDesignPolicy.None,
            tasks = listOf(
                TaskDefinition(
                    id = base,
                    name = "Work",
                    objective = "Verify the build",
                    roleId = BuiltInRoles.ImplementationEngineer.id,
                    executor = TaskExecutor.RoleAgent(BuiltInRoles.ImplementationEngineer.id),
                    environmentPlanningPolicy = EnvironmentPlanningPolicy.NotRequired,
                    compoundInferencePolicy = CompoundInferencePolicy.RefinementLadder(
                        levels = listOf(
                            RefinementLevel(BuiltInRoles.ProductManager.id, "intent", structured = true),
                            RefinementLevel(BuiltInRoles.Architect.id, "steps", structured = true),
                        ),
                        gateReviewerRoleId = BuiltInRoles.AdversarialReviewer.id,
                        finalRoleId = BuiltInRoles.ImplementationEngineer.id,
                    ),
                ),
            ),
        ),
        BuiltInRoles.all,
    )

    private val level1 = LadderArtifactCodec.encode(
        LadderArtifact(level = 1, of = 2, summary = "s", decisions = listOf(LadderDecision("d1", "Run the build"))),
    )
    private val level2 = LadderArtifactCodec.encode(
        LadderArtifact(
            level = 2,
            of = 2,
            summary = "s",
            decisions = listOf(LadderDecision("e1", "Build", refines = listOf("d1"))),
            steps = listOf(LadderStep("build", "Run the build")),
        ),
    )

    private fun taskRun(id: String, status: TaskRunStatus, kind: ArtifactKind? = null, text: String? = null) = TaskRun(
        id = TaskRunId("r-$id"),
        taskDefinitionId = TaskDefinitionId(id),
        status = status,
        assignedRoleId = null,
        artifacts = if (kind == null) {
            emptyList()
        } else {
            listOf(ArtifactRef(ArtifactId("a-$id"), kind, TaskRunId("r-$id"), "x", textContent = text, createdAtEpochMillis = 1L))
        },
    )

    private fun run(vararg runs: TaskRun) = WorkflowRun(
        id = WorkflowRunId("run"),
        projectId = ProjectId("p"),
        workflowDefinitionId = definition.id,
        objective = "Ship",
        status = WorkflowRunStatus.Running,
        taskRuns = runs.associateBy { it.taskDefinitionId },
        createdAtEpochMillis = 1L,
        updatedAtEpochMillis = 9L,
    )

    private val finished = run(
        taskRun("work--rl-level-1", TaskRunStatus.Completed, ArtifactKind.TaskPlan, level1),
        taskRun("work--rl-gate-1", TaskRunStatus.Completed, ArtifactKind.Verification, "VERDICT: approve\nok"),
        taskRun("work--rl-level-2", TaskRunStatus.Completed, ArtifactKind.TaskPlan, level2),
        taskRun("work--rl-gate-2", TaskRunStatus.Failed, ArtifactKind.Verification, "VERDICT: reject\nwidens"),
        taskRun("work", TaskRunStatus.Blocked),
        taskRun("work--rl-verifier", TaskRunStatus.Cancelled),
    )

    @Test
    fun extractorLabelsEachLevelWithItsGateAndChecksItAgainstTheLevelAbove() {
        val records = LadderDatasetExtractor.extract(definition, finished)
        val levels = records.filter { it.kind == LadderDatasetRecord.KIND_LEVEL }.sortedBy { it.level }
        assertEquals(listOf("run/work/level-1/a1", "run/work/level-2/a1"), levels.map { it.id })
        assertEquals(listOf("approve", "reject"), levels.map { it.gateVerdict })
        assertTrue(levels.all { it.structured && it.valid })
        assertEquals(2, levels[0].total)
        assertTrue("Verify the build" in levels[0].objective.orEmpty())
        val outcome = records.single { it.kind == LadderDatasetRecord.KIND_OUTCOME }
        assertEquals("run/work/outcome", outcome.id)
        assertEquals("Blocked", outcome.finalStatus)
    }

    @Test
    fun aLevelThatDoesNotCoverTheOneAboveIsRecordedAsInvalid() {
        val shallow = LadderArtifactCodec.encode(
            LadderArtifact(
                level = 2,
                of = 2,
                summary = "s",
                decisions = listOf(LadderDecision("e1", "Other", refines = emptyList())),
                steps = listOf(LadderStep("build", "Run")),
            ),
        )
        val records = LadderDatasetExtractor.extract(
            definition,
            run(
                taskRun("work--rl-level-1", TaskRunStatus.Completed, ArtifactKind.TaskPlan, level1),
                taskRun("work--rl-gate-1", TaskRunStatus.Completed, ArtifactKind.Verification, "VERDICT: approve"),
                taskRun("work--rl-level-2", TaskRunStatus.Completed, ArtifactKind.TaskPlan, shallow),
                taskRun("work--rl-gate-2", TaskRunStatus.Completed, ArtifactKind.Verification, "VERDICT: approve"),
            ),
        )
        val second = records.single { it.level == 2 }
        assertFalse(second.valid)
        assertTrue(second.errors.any { "not refined" in it })
    }

    @Test
    fun proseLevelsAndUnfinishedGatesAreHandledAndKeysAreScrubbed() {
        // Built at run time so no key-shaped literal sits in the source.
        val secret = "sk-" + "a1B2c3D4".repeat(5)
        val records = LadderDatasetExtractor.extract(
            definition,
            run(
                taskRun("work--rl-level-1", TaskRunStatus.Completed, ArtifactKind.TaskPlan, "A prose plan with $secret"),
                taskRun("work--rl-gate-1", TaskRunStatus.Completed, ArtifactKind.Verification, "VERDICT: approve"),
                taskRun("work--rl-level-2", TaskRunStatus.Completed, ArtifactKind.TaskPlan, level2),
                taskRun("work--rl-gate-2", TaskRunStatus.Running),
            ),
        )
        val only = records.single()
        assertFalse(only.structured)
        assertFalse(secret in only.artifact.orEmpty())
        assertNull(records.firstOrNull { it.level == 2 })
        assertTrue(LadderDatasetExtractor.extract(definition, run()).isEmpty())
    }

    @Test
    fun captureRecordsOnlyWhenSwitchedOnAndKeepsEachRecordOnce(): Unit = runBlocking {
        val capture = LadderDatasetCapture(MapSettings())
        capture.observe(definition, finished)
        assertEquals("", capture.exportJsonl())

        capture.enabled = true
        capture.observe(definition, finished)
        capture.observe(definition, finished)
        val lines = capture.exportJsonl().lines()
        assertEquals(3, lines.size)
        assertTrue(lines.all { "aive.ladder.record.v1" in it })

        capture.clear()
        assertEquals("", capture.exportJsonl())
    }

    @Test
    fun storesDropTheOldestPastCapacityAndNeverOverwriteCorruption(): Unit = runBlocking {
        val store = InMemoryLadderDatasetStore(capacity = 2)
        fun record(id: String) =
            LadderDatasetRecord(id = id, kind = "level", ladder = "l", taskId = "t", capturedAtEpochMillis = 1L)
        assertEquals(3, store.append(listOf(record("a"), record("b"), record("c"))))
        assertEquals(listOf("b", "c"), store.all().map { it.id })
        assertEquals(0, store.append(listOf(record("c"))))

        val settings = MapSettings().apply { putString(SettingsLadderDatasetStore.KEY, "{not json") }
        val durable = SettingsLadderDatasetStore(settings)
        assertTrue(durable.all().isEmpty())
        assertFailsWith<PersistenceCorruptionException> { durable.append(listOf(record("x"))) }
        assertEquals("{not json", settings.getStringOrNull(SettingsLadderDatasetStore.KEY))
        assertNotNull(settings.getStringOrNull(SettingsLadderDatasetStore.KEY + ".corrupt"))
        durable.clear()
        assertEquals(1, durable.append(listOf(record("x"))))
        assertEquals(listOf("x"), durable.all().map { it.id })
    }

    private val engineer = BuiltInRoles.ImplementationEngineer.id

    private fun step(id: String, executor: TaskExecutor = TaskExecutor.RoleAgent(engineer), vararg after: String) = TaskDefinition(
        id = TaskDefinitionId(id),
        name = id,
        objective = "Do $id",
        roleId = if (executor is TaskExecutor.RoleAgent) engineer else null,
        executor = executor,
        dependsOn = after.map(::TaskDefinitionId).toSet(),
    )

    /** a, then b, a review of b and a test after both. */
    private val checked = WorkflowDefinition(
        id = WorkflowDefinitionId("checked"),
        name = "Checked",
        testDesignPolicy = TestDesignPolicy.None,
        tasks = listOf(
            step("a"),
            step("b", after = arrayOf("a")),
            step("review", after = arrayOf("b")),
            step("test", TaskExecutor.TestRunner("check"), "b"),
        ),
    )

    private fun stepsOf(vararg runs: TaskRun) = LadderDatasetExtractor.extract(checked, run(*runs)).associateBy { it.taskId }

    @Test
    fun aReviewLabelsTheStepItReadsAndALaterTestOverrulesIt() {
        val a = taskRun("a", TaskRunStatus.Completed, ArtifactKind.Research, "what a found")
        val b = taskRun("b", TaskRunStatus.Completed, ArtifactKind.CodeChange, "what b wrote")
        val turnedBack = taskRun("review", TaskRunStatus.Failed, ArtifactKind.Review, "VERDICT: revise\nno")

        assertTrue(stepsOf(a, b).isEmpty(), "nothing but the agents has said anything of them")

        val reviewed = stepsOf(a, b, turnedBack)
        assertEquals(setOf("b"), reviewed.keys, "the review read b, not a, and is not itself judged")
        val row = reviewed.getValue("b")
        assertEquals(LadderDatasetRecord.KIND_STEP, row.kind)
        assertEquals("revise", row.gateVerdict)
        assertEquals("review", row.labelSource)
        assertEquals("Do b", row.objective)
        assertEquals("what a found", row.given)
        assertEquals("what b wrote", row.artifact)
        assertEquals(engineer.value, row.role)
        assertEquals("run", row.ladder)

        val tested = stepsOf(a, b, turnedBack, taskRun("test", TaskRunStatus.Completed))
        assertEquals(mapOf("a" to "approve", "b" to "approve"), tested.mapValues { it.value.gateVerdict })
        assertTrue(tested.values.all { it.labelSource == "test" })
        assertEquals(row.id, tested.getValue("b").id, "the same step, judged again")
    }

    @Test
    fun aFailedTestTurnsBackOnlyWhatItReadsAndOnlyWithAResultToShow() {
        val a = taskRun("a", TaskRunStatus.Completed, ArtifactKind.Research, "what a found")
        val b = taskRun("b", TaskRunStatus.Completed, ArtifactKind.CodeChange, "what b wrote")
        val failed = stepsOf(a, b, taskRun("test", TaskRunStatus.Failed, ArtifactKind.TestResult, "2 failed"))
        assertEquals(mapOf("b" to "reject"), failed.mapValues { it.value.gateVerdict })
        assertTrue(stepsOf(a, b, taskRun("test", TaskRunStatus.Failed)).isEmpty())
    }

    @Test
    fun whatARunJudgedPoorLeftIsNeitherCountedNorExported(): Unit = runBlocking {
        fun record(id: String, kind: String, ladder: String) =
            LadderDatasetRecord(id = id, kind = kind, ladder = ladder, taskId = "t", gateVerdict = "approve", capturedAtEpochMillis = 1L)
        val store = InMemoryLadderDatasetStore()
        store.append(listOf(record("kept", "step", "run-1"), record("step", "step", "run-2"), record("level", "level", "run-2/base")))
        val capture = LadderDatasetCapture(MapSettings(), store)
        capture.poorRuns = { setOf("run-2") }
        assertEquals(1, capture.summary().records)
        assertTrue("run-2" !in capture.exportJsonl())
        // The verdict changes back and they count again.
        capture.poorRuns = { emptySet() }
        assertEquals(3, capture.summary().records)
    }

    @Test
    fun aStepJudgedAgainTakesTheNewVerdictAndStepsDoNotCrowdOutLevels(): Unit = runBlocking {
        fun record(id: String, kind: String, verdict: String) =
            LadderDatasetRecord(id = id, kind = kind, ladder = "l", taskId = "t", gateVerdict = verdict, capturedAtEpochMillis = 1L)
        for (store in listOf(InMemoryLadderDatasetStore(capacity = 2), SettingsLadderDatasetStore(MapSettings(), capacity = 2))) {
            store.append(listOf(record("level", "level", "approve"), record("s1", "step", "approve"), record("s2", "step", "approve")))
            assertEquals(1, store.append(listOf(record("s1", "step", "reject"), record("s2", "step", "approve"), record("level", "level", "reject"))))
            assertEquals(mapOf("level" to "approve", "s2" to "approve", "s1" to "reject"), store.all().associate { it.id to it.gateVerdict })
            store.append(listOf(record("s3", "step", "approve")))
            assertEquals(listOf("level", "s1", "s3"), store.all().map { it.id })

            val summary = LadderDatasetSummary.of(store.all())
            assertEquals(1, summary.stepsAccepted)
            assertEquals(1, summary.stepsTurnedBack)
        }
    }
}
