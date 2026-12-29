package com.hereliesaz.geministrator.memory.procedural

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Owner ruling: a decline restarts the count of verified uses; it never disqualifies a habit for good. Every earlier use,
 * approval and decline stays in the receipts and is shown as a fact.
 */
class HabitDeclineRestartsCountTest {
    private val op = "github-action:ci.yml"

    private fun receipt(
        run: String,
        at: Long,
        phase: ProcedureTracePhase = ProcedureTracePhase.Reconcile,
        verification: ProcedureTraceVerification = ProcedureTraceVerification.Unknown,
        kind: String = "GitHubAction",
    ) = ProcedureTrace(
        workflowId = run, projectId = "project", taskRunId = "tr-$run", taskDefinitionId = "build", attempt = 1,
        phase = phase, executorKind = kind, outcome = ProcedureTraceOutcome.Completed,
        recordedAtEpochMillis = at, operation = op, verification = verification,
    )

    /** A use finished at [at] and approved by a reviewing task right after. */
    private fun approvedUse(run: String, at: Long) = listOf(
        receipt(run, at),
        receipt(run, at + 1, ProcedureTracePhase.Verification, ProcedureTraceVerification.Verified),
    )

    /** A use a reviewing task turned back. */
    private fun turnedBackUse(run: String, at: Long) = listOf(
        receipt(run, at),
        receipt(run, at + 1, ProcedureTracePhase.Verification, ProcedureTraceVerification.Rejected),
    )

    /** The keeper declining the habit's approval task: a rejection receipt with no execution of its own. */
    private fun keeperDecline(run: String, at: Long) =
        receipt(run, at, ProcedureTracePhase.Verification, ProcedureTraceVerification.Rejected, HabitFormation.KEEPER_DECLINE_KIND)

    /** A written decision that the habit stands: it answers the contrast a turned-back use opens (a gate this ruling leaves as it was). */
    private fun stands(at: Long) = ProcedureTrace(
        workflowId = "d$at", projectId = "project", taskRunId = "td$at", taskDefinitionId = "decide", attempt = 1,
        phase = ProcedureTracePhase.Deliberation, executorKind = "GitHubAction", outcome = ProcedureTraceOutcome.Completed,
        recordedAtEpochMillis = at, operation = op,
        deliberation = ProcedureTraceDeliberation(ProcedureDeliberationOutcome.Stands, "keeper", "It stands."),
    )

    private fun habit(traces: List<ProcedureTrace>) = formHabitsNatively(traces).single()
    private fun eligible(habit: FormedHabit) = HabitStepReplay.eligible(habit, ReplayLedgerState())

    @Test
    fun threeVerifiedUsesMakeAHabitEligible() {
        val traces = (1..3).flatMap { approvedUse("r$it", it * 10L) }
        val h = habit(traces)
        assertEquals(3, h.verifiedUses)
        assertNull(h.lastDeclineAtEpochMillis)
        assertTrue(eligible(h))
        assertFalse(eligible(habit((1..2).flatMap { approvedUse("r$it", it * 10L) })))
    }

    @Test
    fun aReviewerTurningAUseBackRestartsTheCountToZero() {
        val traces = (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40)
        val h = habit(traces)
        assertEquals(0, h.verifiedUses)
        assertEquals(3, h.verifiedUsesBeforeDecline)
        assertEquals(1, h.rejectedUses)
        assertEquals(41L, h.lastDeclineAtEpochMillis)
        assertFalse(eligible(h))
    }

    @Test
    fun theKeeperDecliningTheApprovalTaskRestartsTheCountToo() {
        val traces = (1..3).flatMap { approvedUse("r$it", it * 10L) } + keeperDecline("gate", 40)
        val h = habit(traces)
        assertEquals(3, h.uses)
        assertEquals(0, h.verifiedUses)
        assertEquals(3, h.verifiedUsesBeforeDecline)
        assertEquals(1, h.keeperDeclines)
        assertFalse(eligible(h))
    }

    @Test
    fun aRejectedUseIsNotAVerifiedUse() {
        val h = habit((1..2).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r3", 30))
        assertEquals(0, h.verifiedUses)
        assertEquals(3, h.uses)
    }

    @Test
    fun threeMoreVerifiedUsesAfterTheDeclineMakeItEligibleAgain() {
        val before = (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + stands(45)
        val after = (5..7).flatMap { approvedUse("r$it", it * 10L) }
        val h = habit(before + after)
        assertEquals(3, h.verifiedUses)
        assertEquals(3, h.verifiedUsesBeforeDecline)
        assertEquals(1, h.rejectedUses)
        assertTrue(eligible(h))
        // A keeper decline works the same way.
        val k = habit((1..3).flatMap { approvedUse("r$it", it * 10L) } + keeperDecline("gate", 40) + after)
        assertTrue(eligible(k))
    }

    @Test
    fun aDeclineFollowedByFewerThanThreeKeepsItIneligible() {
        val h = habit((1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + (5..6).flatMap { approvedUse("r$it", it * 10L) })
        assertEquals(2, h.verifiedUses)
        assertFalse(eligible(h))
    }

    @Test
    fun aSecondDeclineRestartsAgain() {
        val h = habit(
            (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) +
                (5..7).flatMap { approvedUse("r$it", it * 10L) } + keeperDecline("gate", 80),
        )
        assertEquals(0, h.verifiedUses)
        assertEquals(6, h.verifiedUsesBeforeDecline)
        assertFalse(eligible(h))
    }

    @Test
    fun earlierUsesAndDeclinesStayVisibleAsFactsWithoutJudgingWords() {
        val traces = (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + keeperDecline("gate", 50) + approvedUse("r5", 60)
        val text = describeHabitsNatively(traces, nowEpochMillis = 100).single()
        assertTrue("3 approved before the last decline and 1 since" in text, text)
        assertTrue("1 turned back" in text, text)
        assertTrue("1 declined at its approval task" in text, text)
        assertFalse(Regex("(?i)\\b(bad|unsafe|unreliable|disqualif|banned)").containsMatchIn(text), text)
    }

    @Test
    fun theBehaviourSurvivesAReloadFromStoredReceipts() {
        val traces = (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + stands(45) + (5..7).flatMap { approvedUse("r$it", it * 10L) }
        val json = Json.encodeToString(ListSerializer(ProcedureTrace.serializer()), traces)
        val reloaded = Json.decodeFromString(ListSerializer(ProcedureTrace.serializer()), json)
        assertEquals(habit(traces), habit(reloaded))
        assertTrue(eligible(habit(reloaded)))
        val cut = Json.decodeFromString(ListSerializer(ProcedureTrace.serializer()), json).filter { it.workflowId != "r7" }
        assertFalse(eligible(habit(cut)))
        // The pre-decline contrast survives the reload as history, with no decision needed.
        val noDecision = reloaded.filter { it.deliberation == null }
        assertTrue(habit(noDecision).openContrasts.isEmpty())
        assertEquals(1, habit(noDecision).contrastsBeforeDecline.size)
        assertTrue(eligible(habit(noDecision)))
    }

    @Test
    fun rejectThenThreeVerifiedUsesWithNoContrastSinceIsEligible() {
        val h = habit((1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + (5..7).flatMap { approvedUse("r$it", it * 10L) })
        assertEquals(3, h.verifiedUses)
        assertTrue(h.openContrasts.isEmpty())
        assertEquals(1, h.contrastsBeforeDecline.size)
        assertTrue(eligible(h))
    }

    @Test
    fun aContrastFormedAfterTheDeclineBlocksUntilAStandsDecision() {
        // A failure after the last decline, with completions after it, is a contrast formed since.
        val failedSince = receipt("r7", 70).copy(outcome = ProcedureTraceOutcome.Failed)
        val blocked = habit(
            (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + failedSince +
                (8..10).flatMap { approvedUse("r$it", it * 10L) },
        )
        assertEquals(1, blocked.openContrasts.size)
        assertEquals(3, blocked.verifiedUses)
        assertFalse(HabitStepReplay.eligible(blocked, ReplayLedgerState()))
        val answered = habit(
            (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + failedSince +
                (8..10).flatMap { approvedUse("r$it", it * 10L) } + stands(200),
        )
        assertTrue(answered.openContrasts.isEmpty())
        assertTrue(eligible(answered))
    }

    @Test
    fun theContrastBeforeTheDeclineIsShownAsHistoryInTheOffer() {
        val traces = (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + (5..7).flatMap { approvedUse("r$it", it * 10L) }
        val text = describeHabitsNatively(traces, 1_000L).single()
        assertTrue(text.contains("Contrast before the last decline (history, not open)"), text)
        assertFalse(text.contains("Open contrast"), text)
    }

    @Test
    fun noQuarantineWithholdsAHabit() {
        // Turned back again and again, it is still offered, and three approved uses after the last one make it eligible.
        val turnedBack = (1..9).flatMap { turnedBackUse("t$it", it * 10L) }
        assertFalse(eligible(habit(turnedBack)))
        assertTrue(habit(turnedBack).offered)
        val earnedAgain = habit(turnedBack + (10..12).flatMap { approvedUse("r$it", it * 10L) })
        assertEquals(9, earnedAgain.rejectedUses)
        assertTrue(eligible(earnedAgain))
    }
}
