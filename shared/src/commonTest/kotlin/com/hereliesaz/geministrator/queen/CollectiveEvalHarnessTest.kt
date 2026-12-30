package com.hereliesaz.geministrator.queen

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CollectiveEvalHarnessTest {
    /** A fake provider: answers from a script by task, optionally changing its mind when it sees the others agree. */
    private class Fake(override val id: String, private val first: Map<String, String>, private val yields: Boolean = false,
                       override val estimate: Double = 10.0) : EvalAgent {
        var calls = 0
        override suspend fun answer(task: EvalTask, others: List<String>): EvalReply {
            calls++
            val own = first.getValue(task.id)
            val answer = if (yields && others.isNotEmpty() && others.all { it == others.first() }) others.first() else own
            return EvalReply(answer, estimate)
        }
    }

    private val tasks = listOf(EvalTask("t1", "q1"), EvalTask("t2", "q2"))
    private val verifier = EvalVerifier { task, answer -> if (answer == "right-${task.id}") Verified.Pass else Verified.Fail }

    @Test
    fun theSameTasksRunInEveryModeAndMatchedGroupsAreFormedUnderOneBudget() = runTest {
        val agents = listOf(
            Fake("a", mapOf("t1" to "right-t1", "t2" to "wrong")),
            Fake("b", mapOf("t1" to "right-t1", "t2" to "right-t2")),
            Fake("c", mapOf("t1" to "wrong", "t2" to "right-t2"), yields = true),
        )
        val (trials, overhead) = CollectiveEvalHarness.run(tasks, agents, verifier, budget = 1_000.0)
        assertEquals(6, trials.size)
        assertEquals(EvalMode.entries.toSet(), trials.map { it.mode }.toSet())
        val groups = matchedBudgetGroups(trials, tolerance = 1.0)
        assertEquals(2, groups.size)
        // The isolated majority of three is right on both tasks; the report counts only verified trials.
        val isolated = reportByMode(groups).single { it.mode == EvalMode.Isolated }
        assertEquals(1.0, isolated.quality)
        assertNotNull(meanRounds(overhead, EvalMode.Collective))
        assertEquals(1.0, meanRounds(overhead, EvalMode.Isolated))
        assertEquals(2.0, meanRounds(overhead, EvalMode.Collective))
        assertEquals(0.0, meanMessagesShown(overhead, EvalMode.Isolated))
        assertTrue(meanMessagesShown(overhead, EvalMode.Collective)!! > meanMessagesShown(overhead, EvalMode.Centralized)!!)
    }

    @Test
    fun everyModeMaySpendWhatTheCollectiveSpentAndDoes() = runTest {
        val agents = listOf("a", "b", "c").map { Fake(it, mapOf("t1" to "right-t1", "t2" to "right-t2")) }
        val (trials, overhead) = CollectiveEvalHarness.run(tasks, agents, verifier, budget = 1_000.0)
        assertEquals(setOf(60.0), trials.map { it.budgetSpent }.toSet())
        assertEquals(2, matchedBudgetGroups(trials, tolerance = 0.0).size)
        // The separate answers that made up the spending are not talk, and only the first of each agent is its first answer.
        assertEquals(1.0, meanRounds(overhead, EvalMode.Isolated))
        assertEquals(5.0, meanMessagesShown(overhead, EvalMode.Centralized))
        assertTrue(trials.all { it.initialAnswers.size == 3 })
    }

    @Test
    fun anAnswerThatCostsNothingIsNotAskedForWithoutEnd() = runTest {
        val free = listOf("a", "b").map { Fake(it, mapOf("t1" to "right-t1", "t2" to "right-t2"), estimate = 0.0) }
        CollectiveEvalHarness.run(tasks, free, verifier, budget = 10.0)
        assertTrue(free.all { it.calls < 20 })
    }

    @Test
    fun noModeEverSpendsPastTheBudgetAndAModeThatCannotAffordAStepSkipsIt() = runTest {
        val agents = listOf(Fake("a", mapOf("t1" to "right-t1", "t2" to "right-t2")), Fake("b", mapOf("t1" to "right-t1", "t2" to "right-t2")))
        // Budget for the two independent answers only: centralized and collective cannot take their second step.
        val (trials, overhead) = CollectiveEvalHarness.run(tasks, agents, verifier, budget = 20.0)
        assertTrue(trials.all { it.budgetSpent <= 20.0 })
        assertEquals(1.0, meanRounds(overhead, EvalMode.Collective))
        assertEquals(1.0, meanRounds(overhead, EvalMode.Centralized))
        // Everyone spent the same, so the groups match at the tightest tolerance.
        assertEquals(2, matchedBudgetGroups(trials, tolerance = 0.0).size)
    }

    @Test
    fun noBudgetMeansNoAnswerAndAnUnverifiedTrialNeverCountsAsSuccessOrFailure() = runTest {
        val agents = listOf(Fake("a", mapOf("t1" to "right-t1", "t2" to "x")), Fake("b", mapOf("t1" to "right-t1", "t2" to "x")))
        val (trials, _) = CollectiveEvalHarness.run(tasks, agents, verifier, budget = 5.0)
        assertTrue(trials.all { it.verified == Verified.Unverified && it.budgetSpent == 0.0 })
        assertEquals(null, qualityRate(trials))
    }

    @Test
    fun theCollectiveKeepsDissentThatTheOtherModesFoldAway() = runTest {
        val agents = listOf(Fake("a", mapOf("t1" to "right-t1", "t2" to "right-t2")), Fake("b", mapOf("t1" to "other", "t2" to "right-t2")))
        val (trials, _) = CollectiveEvalHarness.run(listOf(tasks.first()), agents, verifier, budget = 1_000.0)
        val collective = trials.single { it.mode == EvalMode.Collective }
        val isolated = trials.single { it.mode == EvalMode.Isolated }
        assertEquals(setOf("right-t1", "other"), collective.finalPositions)
        assertEquals(1, isolated.finalPositions.size)
        assertEquals(1.0, disagreementRetention(listOf(collective)))
        assertEquals(0.0, disagreementRetention(listOf(isolated)))
    }
}
