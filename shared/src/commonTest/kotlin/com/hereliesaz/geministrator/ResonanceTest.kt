package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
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
import com.hereliesaz.geministrator.domain.keepingAttempts
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Delivery is not acceptance: what a producer earns depends on what its consumers did with the artifact. */
class ResonanceTest {
    private val engineer = BuiltInRoles.ImplementationEngineer
    private val qa = BuiltInRoles.QaEngineer
    private val roles = listOf(engineer, qa)

    private fun task(id: String, role: RoleDefinition, vararg deps: String) = TaskDefinition(
        id = TaskDefinitionId(id), name = id, objective = "Do $id", roleId = role.id,
        dependsOn = deps.map(::TaskDefinitionId).toSet(), executor = TaskExecutor.RoleAgent(role.id),
    )

    // plan (engineer) -> build (engineer) -> review (QA)
    private val definition = WorkflowDefinition(
        id = WorkflowDefinitionId("resonance"), name = "Resonance",
        tasks = listOf(task("plan", engineer), task("build", engineer, "plan"), task("review", qa, "build")),
    )

    private fun run(
        id: String = "run",
        build: TaskRunStatus = TaskRunStatus.Completed,
        review: TaskRunStatus = TaskRunStatus.Completed,
        reviewText: String? = null,
        reviewBlocked: Boolean = false,
    ): WorkflowRun {
        fun runOf(taskId: String, status: TaskRunStatus, provider: String, text: String? = null): Pair<TaskDefinitionId, TaskRun> {
            val t = definition.tasks.first { it.id.value == taskId }
            return t.id to TaskRun(
                id = TaskRunId("$id-$taskId"), taskDefinitionId = t.id, status = status, attempt = 1,
                assignedRoleId = t.roleId, assignedProviderId = AgentProviderId(provider),
                providerRunId = ProviderRunId("$id-session-$taskId"),
                artifacts = listOf(ArtifactRef(ArtifactId("$id-artifact-$taskId"),
                    if (text != null) ArtifactKind.Verification else ArtifactKind.Research,
                    TaskRunId("$id-$taskId"), taskId, textContent = text ?: "work", createdAtEpochMillis = 1L)),
                blockingReason = if (reviewBlocked && taskId == "review")
                    BlockingReason("gate-verdict-blocked", "turned back") else null,
            )
        }
        return WorkflowRun(
            id = WorkflowRunId(id), projectId = ProjectId("p"), workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Completed,
            taskRuns = mapOf(runOf("plan", TaskRunStatus.Completed, "a"), runOf("build", build, "a"),
                runOf("review", review, "b", reviewText)),
            createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            roleSnapshot = roles, definitionSnapshot = definition,
        )
    }

    /** [delivered]: consumer task -> producer task whose artifact reached its request; null = no report at all. */
    private fun reports(run: WorkflowRun, delivered: Map<String, String?>) = run.taskRuns.values.mapNotNull { task ->
        val name = task.taskDefinitionId.value
        if (name !in delivered) return@mapNotNull null
        ProviderUsageRecorded(run.id, task.taskDefinitionId, requireNotNull(task.assignedProviderId),
            requireNotNull(task.providerRunId), model = "m", modelConsistent = true, occurredAtEpochMillis = 2L,
            deliveredArtifactIds = delivered[name]?.let { setOf("${run.id.value}-artifact-$it") } ?: emptySet())
    }

    private val fullDelivery = mapOf("build" to "plan", "review" to "build")
    private val noDelivery = mapOf("build" to null, "review" to null)

    @Test
    fun aCompletedConsumerAcceptsAReadAndAnApprovalOutranksIt() {
        val reading = run(review = TaskRunStatus.Running)
        val read = resonanceEvidence(reading, reports(reading, fullDelivery)).getValue(engineer.id)
        assertEquals(ResonanceRunEvidence(reads = 1, approvals = 0, barren = false), read)

        val approved = run(reviewText = "VERDICT: approve")
        val both = resonanceEvidence(approved, reports(approved, fullDelivery)).getValue(engineer.id)
        assertEquals(ResonanceRunEvidence(reads = 1, approvals = 1, barren = false), both)
        assertEquals(5_000 + 400 + 800, ResonanceHistory().advance(approved, reports(approved, fullDelivery)).balances[engineer.id])
    }

    @Test
    fun anotherAttemptAddsAndTakesNothingAway() {
        val approved = run(reviewText = "VERDICT: approve")
        val first = reports(approved, fullDelivery)
        val build = TaskDefinitionId("build")
        val review = TaskDefinitionId("review")

        // Both sent round again and not yet started: what the first attempt did still counts.
        val rewound = approved.copy(taskRuns = approved.taskRuns + listOf(build, review).associateWith {
            approved.taskRuns.getValue(it).copy(
                status = TaskRunStatus.Ready, attempt = 2, assignedProviderId = null, providerRunId = null, artifacts = emptyList(),
            )
        }).keepingAttempts(approved)
        assertEquals(6_200, ResonanceHistory().advance(rewound, first).balances[engineer.id])

        // The second attempt's output is approved too: it adds to the first, and the plan it read again is not counted twice.
        val built = approved.taskRuns.getValue(build)
        val again = approved.copy(taskRuns = approved.taskRuns +
            (build to built.copy(attempt = 2, providerRunId = ProviderRunId("run-session-build-2"),
                artifacts = built.artifacts.map { it.copy(id = ArtifactId("run-artifact-build-2")) })) +
            (review to approved.taskRuns.getValue(review).copy(attempt = 2, providerRunId = ProviderRunId("run-session-review-2"))),
        ).keepingAttempts(approved)
        val second = reports(again, mapOf("build" to "plan", "review" to "build")).map { report ->
            if (report.taskDefinitionId == review) report.copy(deliveredArtifactIds = setOf("run-artifact-build-2")) else report
        }
        assertEquals(7_000, ResonanceHistory().advance(again, first + second).balances[engineer.id])
    }

    @Test
    fun aRunJudgedPoorFeedsNobody() {
        val approved = run(reviewText = "VERDICT: approve")
        val judged = ResonanceHistory().advance(approved, reports(approved, fullDelivery), poor = true)
        assertEquals(4_000, judged.balances[engineer.id])
    }

    @Test
    fun aMarkIsAddedToWhatTheRunAlreadyCost() {
        val approved = run(reviewText = "VERDICT: approve")
        // The keeper's poor verdict keeps its own cost.
        val keeper = ResonanceHistory().advance(
            approved, reports(approved, fullDelivery), poor = true, marks = mapOf(engineer.id to -5),
        )
        assertEquals(3_500, keeper.balances[engineer.id])
        val queen = ResonanceHistory().advance(
            approved, reports(approved, fullDelivery), marks = mapOf(engineer.id to -5), queenPoor = true,
        )
        assertEquals(4_500, queen.balances[engineer.id])
        val good = ResonanceHistory().advance(approved, reports(approved, fullDelivery), marks = mapOf(engineer.id to 2))
        assertEquals(5_000 + 400 + 800 + 200, good.balances[engineer.id])
    }

    @Test
    fun deliveryAloneIsNeitherCreditNorBarren() {
        // The consumer failed after reading: delivered, never consumed.
        val failed = run(build = TaskRunStatus.Failed, review = TaskRunStatus.Running)
        assertNull(resonanceEvidence(failed, reports(failed, fullDelivery))[engineer.id])
        // No delivery report at all is unknown, not ignored.
        val unreported = run()
        assertEquals(emptyMap(), resonanceEvidence(unreported, emptyList()))
        // A reviewer that completed without a stated verdict used the work; acceptance is unproven.
        val unstated = run(reviewText = null)
        val noPlan = reports(unstated, mapOf("review" to "build"))
        assertNull(resonanceEvidence(unstated, noPlan)[engineer.id]?.takeIf { it.barren })
    }

    @Test
    fun outputNobodyWasHandedIsBarrenAndTheLastTaskIsExempt() {
        val r = run()
        val evidence = resonanceEvidence(r, reports(r, mapOf("build" to "unrelated", "review" to "unrelated")))
        assertEquals(ResonanceRunEvidence(0, 0, barren = true), evidence.getValue(engineer.id))
        assertNull(evidence[qa.id]) // review has no dependents: its output goes to the keeper
        assertEquals(4_000, ResonanceHistory().advance(r, reports(r, mapOf("build" to "unrelated", "review" to "unrelated"))).balances[engineer.id])
    }

    @Test
    fun aReviewerTurningWorkBackIsUsedButNotFeeding() {
        val rejected = run(review = TaskRunStatus.Failed, reviewText = "VERDICT: reject", reviewBlocked = true)
        val evidence = resonanceEvidence(rejected, reports(rejected, mapOf("build" to "unrelated", "review" to "build")))
        assertTrue(evidence.getValue(engineer.id).barren)
        val revised = run(reviewText = "VERDICT: revise")
        val mixed = resonanceEvidence(revised, reports(revised, fullDelivery)).getValue(engineer.id)
        assertEquals(ResonanceRunEvidence(reads = 1, approvals = 0, barren = false), mixed)
    }

    @Test
    fun historyIsIdempotentClampedAndSilenceReachesZero() {
        val feed = run("feed", reviewText = "VERDICT: approve")
        val full = ResonanceHistory(balances = mapOf(engineer.id to 9_500)).advance(feed, reports(feed, fullDelivery))
        assertEquals(10_000, full.balances[engineer.id])
        assertEquals(full, full.advance(feed, reports(feed, fullDelivery)))

        var history = ResonanceHistory()
        val states = (1..5).map { n ->
            val barren = run("barren-$n")
            history = history.advance(barren, reports(barren, mapOf("build" to "unrelated", "review" to "unrelated")))
            resonanceStateOf(history.balances.getValue(engineer.id))
        }
        assertEquals(listOf(ResonanceState.Faint, ResonanceState.Faint, ResonanceState.Faint,
            ResonanceState.Fading, ResonanceState.Silent), states)
        assertEquals(0, history.balances[engineer.id])
        assertEquals(0, history.advance(run("barren-6"), emptyList()).balances[engineer.id]) // no evidence, no change
    }

    @Test
    fun onlyAHatchedEnabledAgentWithSpentResonanceIsRetired() {
        val hatched = engineer.copy(id = RoleDefinitionId("child"), hatchedFromRunId = "run-1", enabled = true)
        val stillHeard = hatched.copy(id = RoleDefinitionId("heard"))
        val disabled = hatched.copy(id = RoleDefinitionId("off"), enabled = false)
        val balances = mapOf(engineer.id to 0, hatched.id to 0, stillHeard.id to 100, disabled.id to 0)
        assertEquals(listOf(hatched.id), silentRoles(listOf(engineer, hatched, stillHeard, disabled), balances).map { it.id })
        assertEquals(emptyList(), silentRoles(listOf(hatched), emptyMap()))
    }

    @Test
    fun needsCarriesTheRoleResonanceOnlyForAnAgent() {
        val r = run()
        val needs = assertNotNull(creatureNeeds(TaskDefinitionId("build"), definition, r, roles,
            reports(r, fullDelivery), resonance = mapOf(engineer.id to 4_200)))
        assertEquals(4_200, needs.resonanceHundredths)
        assertNull(assertNotNull(creatureNeeds(TaskDefinitionId("build"), definition, r, roles)).resonanceHundredths)
    }

    @Test
    fun aConsumersSupplyIsSharedAmongTheProducersItAccepted() {
        val dummy = BuiltInRoles.CrashTestDummy
        val planner = BuiltInRoles.Planner
        val shared = WorkflowDefinition(
            id = WorkflowDefinitionId("share"), name = "Share",
            tasks = listOf(task("p1", engineer), task("p2", dummy), task("c", planner, "p1", "p2")),
        )
        fun taskRun(id: String, role: RoleDefinition) = TaskDefinitionId(id) to TaskRun(
            id = TaskRunId("s-$id"), taskDefinitionId = TaskDefinitionId(id), status = TaskRunStatus.Completed, attempt = 1,
            assignedRoleId = role.id, assignedProviderId = AgentProviderId("a"), providerRunId = ProviderRunId("s-session-$id"),
            artifacts = listOf(ArtifactRef(ArtifactId("s-artifact-$id"), ArtifactKind.Research, TaskRunId("s-$id"), id,
                textContent = "work", createdAtEpochMillis = 1L)),
        )
        val settled = WorkflowRun(
            id = WorkflowRunId("share-run"), projectId = ProjectId("p"), workflowDefinitionId = shared.id, objective = "o",
            status = WorkflowRunStatus.Completed,
            taskRuns = mapOf(taskRun("p1", engineer), taskRun("p2", dummy), taskRun("c", planner)),
            createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            roleSnapshot = listOf(engineer, dummy, planner), definitionSnapshot = shared,
        )
        fun handed(vararg from: String) = ProviderUsageRecorded(settled.id, TaskDefinitionId("c"), AgentProviderId("a"),
            ProviderRunId("s-session-c"), model = "m", modelConsistent = true, occurredAtEpochMillis = 2L,
            deliveredArtifactIds = from.map { "s-artifact-$it" }.toSet())
        // Two producers read by one consumer split one read: 4 points between them, 2 each.
        val both = resonanceEvidence(settled, listOf(handed("p1", "p2")))
        assertEquals(200, both.getValue(engineer.id).credit)
        assertEquals(200, both.getValue(dummy.id).credit)
        assertEquals(5_200, ResonanceHistory().advance(settled, listOf(handed("p1", "p2"))).balances[engineer.id])
        // Handed only one, the consumer's whole read goes to it, and the one it passed over is left barren.
        val one = resonanceEvidence(settled, listOf(handed("p1")))
        assertEquals(400, one.getValue(engineer.id).credit)
        assertTrue(one.getValue(dummy.id).barren)
        assertEquals(0, one.getValue(dummy.id).credit)
    }

    @Test
    fun aProducerWithNothingDeliverableWasNotPassedOver() {
        // plan produced only a URI: providers hand over text artifacts, so it could not have been shown to build.
        val base = run()
        val plan = TaskDefinitionId("plan")
        val source = base.taskRuns.getValue(plan)
        val uriOnly = base.copy(taskRuns = base.taskRuns + (plan to source.copy(artifacts = listOf(
            ArtifactRef(ArtifactId("run-artifact-plan"), ArtifactKind.Research, source.id, "plan", uri = "file:///plan.txt", createdAtEpochMillis = 1L)))))
        val buildTask = definition.tasks.first { it.id.value == "build" }
        val deliveries = reportedArtifactDeliveries(uriOnly, reports(uriOnly, mapOf("build" to "unrelated", "review" to "build")))
        assertEquals(ResonanceOutcome.Unknown, resonanceOutcome(uriOnly, plan, buildTask, deliveries, uriOnly.roleSnapshot.associateBy { it.id }))
        // With a text artifact that the consumer was not handed, it is passed over.
        val withText = base
        val passedOver = reportedArtifactDeliveries(withText, reports(withText, mapOf("build" to "unrelated", "review" to "build")))
        assertEquals(ResonanceOutcome.Ignored, resonanceOutcome(withText, plan, buildTask, passedOver, withText.roleSnapshot.associateBy { it.id }))
    }

    @Test
    fun theAntagonistNeverFallsSilentOrIsRetired() {
        val antagonist = BuiltInRoles.Antagonist.copy(hatchedFromRunId = "run-1", enabled = true)
        val hatched = engineer.copy(id = RoleDefinitionId("child"), hatchedFromRunId = "run-1", enabled = true)
        // Even spent and "hatched", the Antagonist is not on the list; the ordinary child is.
        assertEquals(listOf(hatched.id), silentRoles(listOf(antagonist, hatched), mapOf(antagonist.id to 0, hatched.id to 0)).map { it.id })
    }

    @Test
    fun theLinesOfOnePlaceDoNotSplitAMeal() {
        fun credit(place: String?): Int {
            val lines = WorkflowDefinition(
                id = WorkflowDefinitionId("places"), name = "Places",
                tasks = listOf(task("a", engineer).copy(place = place), task("b", engineer).copy(place = place),
                    task("use", BuiltInRoles.Worker, "a", "b")),
            )
            val runs = lines.tasks.associate { t ->
                val name = t.id.value
                t.id to TaskRun(
                    id = TaskRunId("r-$name"), taskDefinitionId = t.id, status = TaskRunStatus.Completed, attempt = 1,
                    assignedRoleId = t.roleId, assignedProviderId = AgentProviderId("a"), providerRunId = ProviderRunId("s-$name"),
                    artifacts = listOf(ArtifactRef(ArtifactId("r-artifact-$name"), ArtifactKind.Research,
                        TaskRunId("r-$name"), name, textContent = "work", createdAtEpochMillis = 1L)),
                )
            }
            val run = WorkflowRun(
                id = WorkflowRunId("r"), projectId = ProjectId("p"), workflowDefinitionId = lines.id, objective = "o",
                status = WorkflowRunStatus.Completed, taskRuns = runs, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
                roleSnapshot = roles + BuiltInRoles.Worker, definitionSnapshot = lines,
            )
            val delivered = ProviderUsageRecorded(run.id, TaskDefinitionId("use"), AgentProviderId("a"),
                ProviderRunId("s-use"), model = "m", modelConsistent = true, occurredAtEpochMillis = 2L,
                deliveredArtifactIds = setOf("r-artifact-a", "r-artifact-b"))
            return resonanceEvidence(run, listOf(delivered)).getValue(engineer.id).credit
        }
        // Two lines to one place are each paid as the only producer; two separate producers share.
        assertEquals(credit(null) * 2, credit("p"))
    }

    @Test
    fun aWakeKeepsAnEditMadeWhileTheRecordWasRead() {
        val asleep = engineer.copy(id = RoleDefinitionId("child"), hatchedFromRunId = "run-1", enabled = false, dormant = true)
        val renamed = asleep.copy(name = "Renamed")
        val chosen = asleep.copy(id = RoleDefinitionId("chosen"), enabled = true, dormant = false)
        assertEquals(
            listOf(renamed.copy(enabled = true, dormant = false)),
            stillWaking(listOf(renamed, chosen), setOf(asleep.id, chosen.id)),
        )
    }

    @Test
    fun aDormantRoleWakesWhenItsResonanceComesBack() {
        val asleep = engineer.copy(id = RoleDefinitionId("child"), hatchedFromRunId = "run-1", enabled = false, dormant = true)
        val spent = asleep.copy(id = RoleDefinitionId("spent"))
        val unrecorded = asleep.copy(id = RoleDefinitionId("unrecorded"))
        val off = asleep.copy(id = RoleDefinitionId("off"), dormant = false)
        val balances = mapOf(asleep.id to 100, spent.id to 0, off.id to 100)
        assertEquals(setOf(asleep.id), wakingRoles(listOf(asleep, spent, unrecorded, off), balances))
        // One already asleep is not sent to sleep again.
        assertEquals(emptyList(), silentRoles(listOf(spent), balances))
    }
}
