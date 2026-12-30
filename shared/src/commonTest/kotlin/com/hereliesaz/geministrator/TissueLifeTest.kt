package com.hereliesaz.geministrator

import com.hereliesaz.conveyance.h2g2.H2g2TerrariumRelationshipKind
import com.hereliesaz.conveyance.h2g2.H2g2WorkflowState
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ConcurrencyPolicy
import com.hereliesaz.geministrator.domain.LeftOutKind
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.SpendCapKind
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.domain.WorkflowSpendPause
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.workflow.CognitiveEvent
import com.hereliesaz.geministrator.workflow.CognitiveEventKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Every life event the world draws comes from the run's own records, and nothing is drawn where the record is silent. */
class TissueLifeTest {
    private val engineer = BuiltInRoles.ImplementationEngineer
    private val qa = BuiltInRoles.QaEngineer
    private val roles = listOf(engineer, qa)
    private val provider = AgentProviderId("a")

    private fun task(id: String, role: RoleDefinition = engineer, vararg deps: String, condition: TaskCondition = TaskCondition.Always) = TaskDefinition(
        id = TaskDefinitionId(id), name = id, objective = "Do $id", roleId = role.id,
        dependsOn = deps.map(::TaskDefinitionId).toSet(), condition = condition, executor = TaskExecutor.RoleAgent(role.id),
    )

    private fun hive(vararg tasks: TaskDefinition, places: Int = 4) =
        WorkflowDefinition(id = WorkflowDefinitionId("hive"), name = "Hive", tasks = tasks.toList(), concurrencyPolicy = ConcurrencyPolicy(places))

    private fun taskRun(task: TaskDefinition, status: TaskRunStatus, runId: String = "run") = TaskRun(
        id = TaskRunId("$runId-${task.id.value}"), taskDefinitionId = task.id, status = status, assignedRoleId = task.roleId,
        assignedProviderId = provider, providerRunId = ProviderRunId("$runId-session-${task.id.value}"),
        artifacts = if (status != TaskRunStatus.Completed) emptyList() else listOf(
            ArtifactRef(ArtifactId("$runId-artifact-${task.id.value}"), ArtifactKind.Research, TaskRunId("$runId-${task.id.value}"), task.name,
                textContent = "work", createdAtEpochMillis = 1L),
        ),
    )

    private fun run(definition: WorkflowDefinition, vararg taskRuns: TaskRun, id: String = "run", status: WorkflowRunStatus = WorkflowRunStatus.Running) = WorkflowRun(
        id = WorkflowRunId(id), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o", status = status,
        taskRuns = taskRuns.associateBy { it.taskDefinitionId }, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
        roleSnapshot = roles, definitionSnapshot = definition,
    )

    private fun life(definition: WorkflowDefinition, run: WorkflowRun, budget: Map<String, Int> = emptyMap()) = projectLife(definition, run, roles, budget)

    @Test
    fun aHealthyRunShowsNoneOfThem() {
        val a = task("a")
        val definition = hive(a)
        assertEquals(TissueLife(), life(definition, run(definition, taskRun(a, TaskRunStatus.Running))))
    }

    @Test
    fun aCreatureIsCutOffWhileItsProviderFailsItAndNotOnceItHasFinished() {
        val a = task("a")
        val b = task("b")
        val definition = hive(a, b)
        val waiting = taskRun(a, TaskRunStatus.Retrying).copy(attempt = 2, retryNotBefore = 9L)
        val moved = taskRun(b, TaskRunStatus.Running).copy(attempt = 2, failedProviders = listOf(AgentProviderId("down")))
        assertEquals(setOf("a", "b"), life(definition, run(definition, waiting, moved)).cutOff)
        val finished = taskRun(b, TaskRunStatus.Completed).copy(attempt = 2, failedProviders = listOf(AgentProviderId("down")))
        // A retry that waits for no provider (a turned-back output) is not an outage.
        assertEquals(emptySet(), life(definition, run(definition, waiting.copy(retryNotBefore = null), finished)).cutOff)
    }

    @Test
    fun onlyRepeatedFailureIsFiringAgainTooOften() {
        val a = task("a")
        val definition = hive(a)
        fun refiring(attempt: Int, held: Int = 0) =
            life(definition, run(definition, taskRun(a, TaskRunStatus.Running).copy(attempt = attempt, heldAttempts = held))).refiring
        assertEquals(emptySet(), refiring(2))
        assertEquals(setOf("a"), refiring(3))
        assertEquals(emptySet(), refiring(3, held = 1), "an attempt a spend limit stopped did not fail")
    }

    @Test
    fun fourUnreviewedProducersOverdriveOneAgentAndAReviewerAmongThemPreventsIt() {
        fun overdriven(count: Int, reviewer: Boolean): Set<String> {
            val producers = (1..count).map { task("p$it", if (reviewer && it == 1) qa else engineer) }
            val sink = task("sink", engineer, *producers.map { it.id.value }.toTypedArray())
            val definition = hive(*(producers + sink).toTypedArray())
            val runs = producers.map { taskRun(it, TaskRunStatus.Completed) } + taskRun(sink, TaskRunStatus.Running)
            return life(definition, run(definition, *runs.toTypedArray())).overdriven
        }
        assertEquals(setOf("sink"), overdriven(4, reviewer = false))
        assertEquals(emptySet(), overdriven(4, reviewer = true))
        assertEquals(emptySet(), overdriven(3, reviewer = false))
    }

    @Test
    fun aReadyCreatureIsCrowdedOnlyWhenEveryPlaceIsTaken() {
        val a = task("a")
        val b = task("b")
        val runs = arrayOf(taskRun(a, TaskRunStatus.Running), taskRun(b, TaskRunStatus.Ready))
        val full = hive(a, b, places = 1)
        assertEquals(setOf("b"), life(full, run(full, *runs)).crowded)
        val roomy = hive(a, b, places = 2)
        assertEquals(emptySet(), life(roomy, run(roomy, *runs)).crowded)
    }

    private fun report(run: WorkflowRun, task: String, latency: Long?, avoided: Long = 0, leftOut: Map<LeftOutKind, Int> = emptyMap(), session: String = "run-session-$task") =
        ProviderUsageRecorded(
            run.id, TaskDefinitionId(task), provider, ProviderRunId(session), latencyMillis = latency, tokensAvoided = avoided,
            occurredAtEpochMillis = 1L, leftOut = leftOut,
        )

    @Test
    fun aSourceIsSlowOnlyAgainstItsOwnUsualAndOnlyWithEnoughRecord() {
        val a = task("a")
        val b = task("b")
        val definition = hive(a, b)
        val current = run(definition, taskRun(a, TaskRunStatus.Completed), taskRun(b, TaskRunStatus.Running))
        val earlier = List(FEVER_MIN_RECORDS) { report(current, "a", 100L) }
        val usual = usualPace(earlier)
        assertEquals(mapOf(provider to 100L), usual)
        assertEquals(emptyMap(), usualPace(earlier.drop(1)), "too little record has no usual")
        assertEquals(emptyMap(), usualPace(earlier.drop(1) + report(current, "a", 1L, avoided = 9L)), "a replayed habit is no request")
        fun slow(vararg latencies: Long, against: Map<AgentProviderId, Long> = usual) =
            projectLife(definition, current, roles, emptyMap(), latencies.map { report(current, "a", it) }, against).sourceFever
        assertEquals(setOf("b"), slow(100L, 300L, 300L), "only the unfinished creature wears it")
        assertEquals(emptySet(), slow(300L), "one long request may be a large task")
        assertEquals(emptySet(), slow(300L, 300L, 299L), "it has recovered")
        assertEquals(emptySet(), slow(9_000L, 9_000L, against = emptyMap()))
    }

    @Test
    fun aSourceThatFailedTwoTasksIsFeverishForTheOthersStillOnIt() {
        val a = task("a")
        val b = task("b")
        val c = task("c")
        val definition = hive(a, b, c)
        val other = AgentProviderId("other")
        fun left(task: TaskDefinition) = taskRun(task, TaskRunStatus.Running).copy(assignedProviderId = other, failedProviders = listOf(provider))
        val using = taskRun(c, TaskRunStatus.Running)
        assertEquals(mapOf("c" to SourceFever.Failing), readSourceFever(run(definition, left(a), left(b), using), emptyList(), emptyMap()))
        assertEquals(emptyMap(), readSourceFever(run(definition, left(a), taskRun(b, TaskRunStatus.Running), using), emptyList(), emptyMap()))
    }

    @Test
    fun aRequestCutToFitIsReadFromItsPresentSessionAndRankedOffersDoNotCount() {
        val a = task("a")
        val definition = hive(a)
        val current = run(definition, taskRun(a, TaskRunStatus.Running))
        fun overfed(vararg reports: ProviderUsageRecorded) = projectLife(definition, current, roles, emptyMap(), reports.toList()).overfed
        val files = mapOf(LeftOutKind.Files to 2)
        assertEquals(setOf("a"), overfed(report(current, "a", null, leftOut = files)))
        assertEquals(emptySet(), overfed(report(current, "a", null, leftOut = files, session = "an earlier attempt")))
        val recall = report(current, "a", null, leftOut = mapOf(LeftOutKind.Memory to 40))
        assertEquals(emptySet(), overfed(recall), "recall always offers more than fits")
        assertEquals(mapOf("a" to mapOf(LeftOutKind.Memory to 40, LeftOutKind.Files to 2)), reportedLeftOut(current, listOf(recall, report(current, "a", null, leftOut = files))))
        assertEquals(emptySet(), overfed(report(current, "a", null)))
    }

    @Test
    fun aCompletedRecoveryStepClearsTheFailureItWaitedFor() {
        val work = task("work")
        val recovery = task("recovery", engineer, "work", condition = TaskCondition.OnFailure(TaskDefinitionId("work")))
        val definition = hive(work, recovery)
        fun tissue(recovered: TaskRunStatus) =
            projectTissue(definition, run(definition, taskRun(work, TaskRunStatus.Failed), taskRun(recovery, recovered)), emptyMap(), roles)
        assertEquals(listOf(SPATIAL_MARK_FAILED), spatialMarks(tissue(TaskRunStatus.Running), "work"))
        assertEquals(listOf(SPATIAL_MARK_CLEARED), spatialMarks(tissue(TaskRunStatus.Completed), "work"))
    }

    @Test
    fun aBudgetRunningOutIsReadFromTheRoleAndFromTheSpendStop() {
        val a = task("a")
        val b = task("b")
        val definition = hive(a, b)
        val running = run(definition, taskRun(a, TaskRunStatus.Running), taskRun(b, TaskRunStatus.Running))
        assertEquals(setOf("a"), life(definition, running, mapOf("a" to 20, "b" to 21)).lowBudget)
        val stopped = running.copy(spendPause = WorkflowSpendPause(SpendCapKind.RunCost, "cap", 1.0, 1.0, emptyList(), 0))
        assertTrue(life(definition, stopped).spendStopped)
    }

    @Test
    fun theQueenWearsTheWholeHivesSleepAndItsSpendStop() {
        val rest = TissueScene(emptyList(), emptyMap(), null)
        assertEquals(emptyList(), queenMarks(rest))
        assertEquals(listOf(SPATIAL_MARK_LOW_BUDGET, SPATIAL_MARK_ASLEEP), queenMarks(rest.copy(life = TissueLife(spendStopped = true), asleep = true)))
    }

    @Test
    fun aConsultationIsDrawnOnlyWhereBothEndsAreKnown() {
        val a = task("a")
        val review = task("review", qa)
        val definition = hive(a, review)
        val current = run(definition, taskRun(a, TaskRunStatus.Running), taskRun(review, TaskRunStatus.Running))
        fun note(kind: CognitiveEventKind = CognitiveEventKind.NoteSent, to: String? = "run-review", run: String? = "run", from: String? = "run-a") =
            CognitiveEvent(1L, kind, engineer.id.value, qa.id.value, "n", run = run, fromTask = from, toTask = to)
        assertEquals(setOf("a" to "review"), projectConsultations(current, listOf(note(), note(CognitiveEventKind.NoteAcknowledged))))
        assertEquals(emptySet(), projectConsultations(current, listOf(
            note(CognitiveEventKind.NoteRejected), note(CognitiveEventKind.NoteUncertain), note(run = "other"), note(run = null), note(from = null), note(to = null), note(to = "run-nobody"),
        )))
        // Two creatures share the role that was asked: the one that heard is the one recorded.
        val second = task("second", qa)
        val shared = hive(a, review, second)
        assertEquals(setOf("a" to "review"), projectConsultations(
            run(shared, taskRun(a, TaskRunStatus.Running), taskRun(review, TaskRunStatus.Running), taskRun(second, TaskRunStatus.Running)), listOf(note()),
        ))
    }

    @Test
    fun aSynapseGrowsWithEachRunThatCrossedItAndThinsWhenEveryRunPassedItOver() {
        val a = task("a")
        val b = task("b", engineer, "a")
        val definition = hive(a, b)
        fun after(runs: Int, delivered: Boolean?): SynapseUse? = (1..runs).fold(emptyMap<Pair<String, String>, SynapseUse>()) { use, n ->
            val settled = run(definition, taskRun(a, TaskRunStatus.Completed, "r$n"), taskRun(b, TaskRunStatus.Completed, "r$n"), id = "r$n", status = WorkflowRunStatus.Completed)
            val reports = if (delivered == null) emptyList() else listOf(ProviderUsageRecorded(
                settled.id, b.id, provider, ProviderRunId("r$n-session-b"), model = "m", modelConsistent = true, occurredAtEpochMillis = 2L,
                deliveredArtifactIds = if (delivered) setOf("r$n-artifact-a") else emptySet(),
            ))
            advanceSynapseUse(use, settled, reports)
        }["a" to "b"]
        assertEquals(SynapseUse(crossed = 2), after(2, delivered = true))
        assertEquals(SynapseUse(passedOver = 3), after(3, delivered = false))
        assertEquals(null, after(3, delivered = null), "no report is unknown, not unused")
        assertEquals(1f, synapseStrength(null))
        assertEquals(1f, synapseStrength(SynapseUse(passedOver = 2)))
        assertEquals(.5f, synapseStrength(SynapseUse(passedOver = 3)))
        assertTrue(synapseStrength(SynapseUse(crossed = 1)) > 1f)
        assertEquals(2f, synapseStrength(SynapseUse(crossed = 50)))
    }

    private fun creature(id: String, x: Float, marks: List<String> = emptyList()) =
        SpatialCreature(id, id, null, SpatialPoint(x, 0f, 0f), 7, H2g2WorkflowState.Pending, SpatialForm.Creature, marks = marks)

    private fun frame(creatures: List<SpatialCreature>, links: List<SpatialConnection> = emptyList(), consultations: List<Pair<String, String>> = emptyList()): SpatialRenderFrame {
        val queen = SpatialCreature("queen", "Queen", null, SpatialPoint.Origin, 1, H2g2WorkflowState.Pending, SpatialForm.Nucleus)
        return SpatialHiveScene("run", "hive", queen, creatures, links, SpatialMemoryProjection(emptyList(), emptyList()), consultations = consultations)
            .renderFrame(SpatialTissueJournal("run"))
    }

    @Test
    fun theFrameDrawsAConsultationBesideTheDependencyAndThickensAUsedStrand() {
        val pair = listOf(creature("a", 3f), creature("b", 6f))
        fun link(strength: Float) = listOf(SpatialConnection("a", "b", H2g2TerrariumRelationshipKind.Dependency, false, strength = strength))
        val plain = frame(pair, link(1f)).cords.single { it.kind == "Dependency" }
        val drawn = frame(pair, link(2f), listOf("a" to "b")).cords
        assertEquals(plain.width * 2f, drawn.single { it.kind == "Dependency" }.width)
        assertEquals(1, drawn.count { it.kind == "Consultation" })
    }

    @Test
    fun everyMarkAddsFiniteGeometry() {
        fun triangles(marks: List<String>) =
            SpatialRenderFrame(listOf(frame(listOf(creature("a", 3f, marks))).bodies.single { it.id == "a" }), emptyList(), emptyList()).triangles()
        val bare = triangles(emptyList()).size
        for (mark in listOf(SPATIAL_MARK_CLEARED, SPATIAL_MARK_CUT_OFF, SPATIAL_MARK_REFIRING, SPATIAL_MARK_OVERDRIVEN, SPATIAL_MARK_CROWDED, SPATIAL_MARK_LOW_BUDGET, SPATIAL_MARK_SOURCE_FEVER, SPATIAL_MARK_OVERFED, SPATIAL_MARK_ASLEEP)) {
            val drawn = triangles(listOf(mark))
            assertTrue(drawn.size > bare && drawn.all(Float::isFinite), mark)
        }
    }
}
