package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskClock
import com.hereliesaz.geministrator.domain.TimeLimit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MIN = 60_000L
private val auto8 = Allowance(8 * MIN, 16 * MIN, Basis.Baseline)

/** A clock begun at [now] under [auto8], as the run machine begins one. */
private fun clockAt(now: Long) = TaskClock(
    attempt = 1, startedAtEpochMillis = now, autoMillis = auto8.millis, autoHardMillis = auto8.hardMillis,
    lastSeenEpochMillis = now, progressAtEpochMillis = now,
)

class ActiveClockTest {
    @Test fun activeTimeIsElapsedMinusWaits() {
        assertEquals(7 * MIN, ActiveClock.active(clockAt(0).copy(waitedMillis = 3 * MIN), 10 * MIN))
    }

    @Test fun openWaitIsNotCounted() {
        assertEquals(4 * MIN, ActiveClock.active(clockAt(0).copy(waitingSinceEpochMillis = 4 * MIN), 100 * MIN))
    }

    @Test fun afterRestartAddsDowntimeToWaited() {
        val c = ActiveClock.afterRestart(clockAt(0), 90 * MIN)
        assertEquals(90 * MIN, c.waitedMillis)
        assertEquals(0L, ActiveClock.active(c, 90 * MIN))
    }

    @Test fun clockStepBackwardsNeverGoesNegative() {
        assertEquals(0L, ActiveClock.active(clockAt(10 * MIN), 5 * MIN))
    }
}

class DeadlinePolicyTest {
    private val none = SourceTrait()

    @Test fun baselineByKind() {
        assertEquals(2 * MIN, DeadlinePolicy.baseline(WorkKind.HostedModel, StepSize(), none))
        assertEquals(10 * MIN, DeadlinePolicy.baseline(WorkKind.CliAgent, StepSize(), none))
        assertEquals(20 * MIN, DeadlinePolicy.baseline(WorkKind.ExternalAgent, StepSize(), none))
        assertEquals(30 * MIN, DeadlinePolicy.baseline(WorkKind.LongCreative, StepSize(), none))
    }

    @Test fun contextAndUpstreamRaiseBaseline() {
        val small = DeadlinePolicy.baseline(WorkKind.CliAgent, StepSize(), none)
        val big = DeadlinePolicy.baseline(WorkKind.CliAgent, StepSize(contextTokens = 30_000, upstreamArtifacts = 2), none)
        assertEquals(small + 3 * MIN + MIN, big)
    }

    @Test fun keylessAddsFactorAndPaceSlack() {
        val plain = DeadlinePolicy.baseline(WorkKind.HostedModel, StepSize(), none)
        val keyless = DeadlinePolicy.baseline(WorkKind.HostedModel, StepSize(), SourceTrait(keyless = true))
        assertEquals(plain * 3 / 2 + 2 * MIN, keyless)
        val paced = DeadlinePolicy.baseline(WorkKind.HostedModel, StepSize(), SourceTrait(true, 30_000))
        assertEquals(keyless + 30_000, paced)
    }

    @Test fun humanAndNestedAreUnlimited() {
        assertTrue(DeadlinePolicy.resolveAuto(WorkKind.Human, StepSize(), none).unlimited)
        assertTrue(DeadlinePolicy.resolveAuto(WorkKind.Nested, StepSize(), none).unlimited)
    }

    @Test fun keeperMinutesWinOverEverything() {
        val auto = DeadlinePolicy.resolveAuto(WorkKind.CliAgent, StepSize(), none)
        val e = DeadlinePolicy.effective(TimeLimit.Minutes(90), auto)
        assertEquals(90 * MIN, e.millis)
        assertEquals(180 * MIN, e.hardMillis)
        assertEquals(Basis.Keeper, e.basis)
        assertEquals(auto, DeadlinePolicy.effective(TimeLimit.Auto, auto))
    }

    @Test fun offReturnsNoLimit() {
        assertTrue(DeadlinePolicy.effective(TimeLimit.Off, auto8).unlimited)
    }

    @Test fun allowanceNeverBelowKindMinimumOrAboveMaximum() {
        val huge = StepSize(contextTokens = 100_000_000, upstreamArtifacts = 1_000_000)
        assertEquals(20 * MIN, DeadlinePolicy.baseline(WorkKind.HostedModel, huge, SourceTrait(true, 10 * MIN)))
        assertEquals(2 * MIN, DeadlinePolicy.baseline(WorkKind.HostedModel, StepSize(), none, rolePercent = 1))
    }

    @Test fun roleMultiplierBounded() {
        val base = DeadlinePolicy.baseline(WorkKind.CliAgent, StepSize(contextTokens = 100_000), none)
        val low = DeadlinePolicy.baseline(WorkKind.CliAgent, StepSize(contextTokens = 100_000), none, rolePercent = 10)
        val high = DeadlinePolicy.baseline(WorkKind.CliAgent, StepSize(contextTokens = 100_000), none, rolePercent = 900)
        assertEquals(base * 75 / 100, low)
        assertEquals(minOf(base * 150 / 100, 60 * MIN), high)
    }

    @Test fun identicalInputsGiveIdenticalAllowance() {
        val a = DeadlinePolicy.resolveAuto(WorkKind.ToolLoopModel, StepSize(5000, 1), none, listOf(1, 2, 3))
        assertEquals(a, DeadlinePolicy.resolveAuto(WorkKind.ToolLoopModel, StepSize(5000, 1), none, listOf(1, 2, 3)))
    }

    @Test fun hardIsTwiceOrFiveMinutesPast() {
        assertEquals(10 * MIN, DeadlinePolicy.hardFor(MIN * 5))
        assertEquals(40 * MIN, DeadlinePolicy.hardFor(20 * MIN))
    }
}

class DeadlineAdaptTest {
    private val base = 10 * MIN

    @Test fun fewerThanFiveSamplesKeepsBaseline() {
        assertEquals(base, DeadlinePolicy.adapt(base, List(4) { 40 * MIN }, WorkKind.CliAgent))
    }

    @Test fun p90TimesSlackBlendedByCount() {
        // 10 samples of 12 min: p90 12, x1.5 = 18, weight 10/20: (10 + 18) / 2 = 14 minutes.
        assertEquals(14 * MIN, DeadlinePolicy.adapt(base, List(10) { 12 * MIN }, WorkKind.CliAgent))
    }

    @Test fun boundedToHalfAndTripleBaseline() {
        assertEquals(30 * MIN, DeadlinePolicy.adapt(base, List(40) { 500 * MIN }, WorkKind.CliAgent))
        // The kind's own minimum holds even when half the baseline is lower.
        assertEquals(10 * MIN, DeadlinePolicy.adapt(base, List(40) { MIN }, WorkKind.CliAgent))
    }

    @Test fun censoredExpiredAttemptsRaiseTheEstimate() {
        val fast = List(10) { 4 * MIN }
        val withExpired = fast + List(10) { 20 * MIN }
        assertTrue(DeadlinePolicy.adapt(20 * MIN, withExpired, WorkKind.ExternalAgent) >
            DeadlinePolicy.adapt(20 * MIN, fast, WorkKind.ExternalAgent))
    }
}

class DeadlineTextTest {
    @Test fun aStoppedCreaturesTextReadsAsTimedOut() {
        val text = deadlineTimedOutMessage(16 * MIN, 8 * MIN)
        assertEquals("Timed out after 16 minutes of work (allowed 8 minutes)", text)
        assertEquals(com.hereliesaz.geministrator.ErrorKind.TimedOut, com.hereliesaz.geministrator.classifyError(text))
    }

    @Test fun oneMinuteIsNotOneMinutes() =
        assertEquals("Timed out after 1 minute of work (allowed 1 minute)", deadlineTimedOutMessage(0, MIN))
}
