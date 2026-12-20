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

    private fun habit(traces: List<ProcedureTrace>) = HabitFormation.form(traces).single()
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
        val h = habit((1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + keeperDecline("gate", 50) + approvedUse("r5", 60))
        val text = HabitOffers.describe(h, nowEpochMillis = 100)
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
    }

    @Test
    fun aTurnedBackUseStillOpensAContrastUntilADecisionAnswersIt() {
        // The contrast gate is unchanged by the ruling: the same configured values completed and turned back stays open until written about.
        val h = habit((1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40) + (5..7).flatMap { approvedUse("r$it", it * 10L) })
        assertEquals(3, h.verifiedUses)
        assertEquals(1, h.openContrasts.size)
        assertFalse(eligible(h))
    }

    @Test
    fun noQuarantineWithholdsAHabit() {
        val traces = (1..3).flatMap { approvedUse("r$it", it * 10L) } + turnedBackUse("r4", 40)
        assertEquals(1, habit(traces).rejectedUses)
        // Quarantine no longer exists: the legacy list withholds nothing.
        assertTrue(eligible(habit((1..3).flatMap { approvedUse("r$it", it * 10L) })))
        assertTrue(HabitStepReplay.eligible(habit((1..3).flatMap { approvedUse("r$it", it * 10L) }), ReplayLedgerState(quarantinedOperations = listOf(op))))
    }
}
