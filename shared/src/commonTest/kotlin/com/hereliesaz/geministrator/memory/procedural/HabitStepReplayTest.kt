package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.TaskExecutor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HabitStepReplayTest {
    private fun habit(operation: String = "github-action:ci.yml", verified: Int = 3, rejected: Int = 0) = FormedHabit(
        executorKind = "GitHubAction", operation = operation, uses = 3, completedUses = 3, failedUses = 0,
        verifiedUses = verified, rejectedUses = rejected, slots = emptyList(), firstUsedAtEpochMillis = 1, lastUsedAtEpochMillis = 2,
        strength = HabitStrength.Low,
    )

    @Test
    fun aVerifiedHabitProposesAnOrdinaryGatedStepWithoutAnyPriorApproval() {
        val tasks = HabitStepReplay.plan(listOf(habit()), emptyList(), "Run the ci build", ReplayLedgerState())
        val task = tasks.single()
        assertEquals(TaskExecutor.GitHubAction("ci.yml"), task.executor)
        // The step asks for a person; adding it to a workflow puts a human-approval task in front of it until continued use is approved.
        assertEquals(ApprovalPolicy.HumanApproval, task.approvalPolicy)
    }

    @Test
    fun theEligibilityMatrixEachFalseConditionMeansNothingIsProposed() {
        val ok = ReplayLedgerState()
        fun plan(h: FormedHabit, s: ReplayLedgerState = ok) = HabitStepReplay.plan(listOf(h), emptyList(), "Run the ci build", s)
        assertEquals(1, plan(habit()).size)
        assertTrue(plan(habit(verified = 2)).isEmpty())
        // A rejection alone no longer disqualifies: the count restarts (see HabitDeclineRestartsCountTest).
        assertEquals(1, plan(habit(rejected = 1)).size)
        // The keeper narrowed the operation to no kind of executor: nothing is allowed, so nothing is proposed.
        val none = ReplayLedgerState(operationBounds = mapOf("github-action:ci.yml" to ReplayPermissions(ProcedureSideEffect.Privileged, emptySet())))
        assertTrue(plan(habit(), none).isEmpty())
        assertTrue(plan(habit().copy(executorKind = "Distributed")).isEmpty())
        assertTrue(plan(habit().copy(strength = HabitStrength.Forming)).isEmpty())
    }

    @Test
    fun aSequenceBecomesChainedGatedSteps() {
        val a = habit("github-action:ci.yml")
        val b = habit("deployment:staging")
        val sequence = FormedSequence(listOf(a.operation, b.operation), runs = 3, cleanRuns = 3, lastSeenAtEpochMillis = 1, offered = true)
        val tasks = HabitStepReplay.plan(listOf(a, b), listOf(sequence), "Run the ci build", ReplayLedgerState())
        assertEquals(2, tasks.size)
        assertEquals(setOf(tasks[0].id), tasks[1].dependsOn)
        // With one step not yet approved three times since its last decline, the sequence is not proposed; the other habit alone still is.
        val one = HabitStepReplay.plan(listOf(a, b.copy(verifiedUses = 2)), listOf(sequence), "Run the ci build", ReplayLedgerState())
        assertEquals(1, one.size)
    }

    @Test
    fun theRecordPicksBetweenHabitsThatAnswerTheTaskEquallyWell() {
        val one = habit("github-action:ci-one.yml")
        val two = habit("github-action:ci-two.yml")
        var offered = emptyList<String>()
        fun operation(choose: (List<String>) -> String?) =
            HabitStepReplay.plan(listOf(one, two), emptyList(), "Run the ci build", ReplayLedgerState(), choose = choose).single().name
        val usual = operation { keys -> null.also { if (keys.isNotEmpty()) offered = keys } }
        assertEquals(2, offered.size)
        assertEquals("Habit: ${offered.first().removePrefix("habit:")}", usual)
        assertEquals("Habit: ${offered.last().removePrefix("habit:")}", operation { it.lastOrNull() })
    }

    @Test
    fun continuedUseIsPerOperationAndSurvivesRevocationAsNoDeletion() {
        val l = HabitReplayLedger()
        assertEquals(false, l.isContinuedUseApproved("deployment:staging"))
        l.approveContinuedUse("deployment:staging")
        assertEquals(true, l.isContinuedUseApproved("deployment:staging"))
        l.revokeContinuedUse("deployment:staging")
        assertEquals(false, l.isContinuedUseApproved("deployment:staging"))
    }
}
