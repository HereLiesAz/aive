package com.hereliesaz.geministrator.workflow.schedule

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ScheduleClockTest {
    private val hour = 3_600_000L
    private val day = 24 * hour

    // 2026-11-08 is a Sunday: epoch day 20765.
    private val sunday = 20_765L * day

    private fun schedule(
        id: String = "s",
        cadence: ScheduleCadence = ScheduleCadence.daily(7),
        enabled: Boolean = true,
        created: Long = sunday,
        last: Long? = null,
    ) = WorkflowSchedule(
        id = id, workflowId = "hive", name = id, objective = "Do it", cadence = cadence, enabled = enabled,
        createdAtEpochMillis = created, lastStartedAtEpochMillis = last,
    )

    @Test
    fun daysOfTheWeekCountFromMondayAndEpochDayZeroWasAThursday() {
        assertEquals(4, ScheduleClock.dayOfWeek(0))
        assertEquals(7, ScheduleClock.dayOfWeek(20_765))
        assertEquals(1, ScheduleClock.dayOfWeek(20_766))
    }

    @Test
    fun dailyIsTheNextTimeOfDayStrictlyAfter() {
        val daily = ScheduleCadence.daily(7)
        assertEquals(sunday + 7 * hour, ScheduleClock.nextSlot(daily, sunday + 2 * hour))
        assertEquals(sunday + day + 7 * hour, ScheduleClock.nextSlot(daily, sunday + 7 * hour), "a slot already reached is not due again")
        assertEquals(sunday + day + 7 * hour, ScheduleClock.nextSlot(daily, sunday + 9 * hour))
    }

    @Test
    fun weeklyIsTheNextMatchingDayAndHourStrictlyAfter() {
        val monday8 = ScheduleCadence.weekly(dayOfWeek = 1, hourUtc = 8)
        assertEquals(sunday + day + 8 * hour, ScheduleClock.nextSlot(monday8, sunday + 12 * hour))
        assertEquals(sunday + 8 * day + 8 * hour, ScheduleClock.nextSlot(monday8, sunday + day + 8 * hour))
        val sunday6 = ScheduleCadence.weekly(dayOfWeek = 7, hourUtc = 6)
        assertEquals(sunday + 7 * day + 6 * hour, ScheduleClock.nextSlot(sunday6, sunday + 6 * hour))
    }

    @Test
    fun everyHoursCountsFromTheLastStartOrFromWhenItWasMade() {
        val s = schedule(cadence = ScheduleCadence.everyHours(6), created = sunday)
        assertEquals(sunday + 6 * hour, ScheduleClock.nextDue(s))
        assertEquals(sunday + 10 * hour, ScheduleClock.nextDue(s.copy(lastStartedAtEpochMillis = sunday + 4 * hour)))
    }

    @Test
    fun aNewScheduleDoesNotStartForASlotThatAlreadyPassedAndAnOffOneNeverStarts() {
        val s = schedule(created = sunday + 9 * hour)
        assertTrue(!ScheduleClock.isDue(s, sunday + 10 * hour), "today's 07:00 was before it was made")
        assertTrue(ScheduleClock.isDue(s, sunday + day + 7 * hour))
        assertTrue(!ScheduleClock.isDue(s.copy(enabled = false), sunday + 10 * day))
    }

    @Test
    fun changingWhatStartsAScheduleNeverMakesAPastSlotDue() {
        val s = schedule(cadence = ScheduleCadence.weekly(dayOfWeek = 1, hourUtc = 7), created = sunday, last = sunday + day + 7 * hour)
        val at = sunday + 4 * day + 9 * hour
        val daily = s.startedBy(ScheduleCadence.daily(7), s.trigger, at)
        assertEquals(sunday + 5 * day + 7 * hour, ScheduleClock.nextDue(daily), "the daily slots since the last start are not owed")
        // Saving it as it was changes nothing about when it is due.
        assertEquals(s, s.startedBy(s.cadence, s.trigger, at))
    }

    @Test
    fun aChangeOfTriggerKeepsTodaysCountAndLooksAtTheMailboxAfresh() {
        val mail = ScheduleTrigger(ScheduleTrigger.Kind.EmailArrival, mailFilter = "from:bank")
        val ledger = TriggerLedger(listOf("m1"), dayIndex = 3, firedToday = 4, lastFiredAtEpochMillis = 5, lastMailCheckAtEpochMillis = 6)
        val s = schedule().copy(trigger = mail, triggerLedger = ledger)
        assertEquals(ledger.copy(lastMailCheckAtEpochMillis = null), s.startedBy(s.cadence, mail.copy(mailFilter = "from:work"), 9).triggerLedger)
        val limits = s.startedBy(s.cadence, mail.copy(minIntervalMinutes = 60, dailyCap = 2), 9)
        assertEquals(ledger, limits.triggerLedger)
        assertEquals(60 to 2, limits.trigger.minIntervalMinutes to limits.trigger.dailyCap)
    }

    @Test
    fun manyMissedSlotsStartOnceAndTheMostOverdueGoesFirst() {
        val late = schedule("late", ScheduleCadence.everyHours(1), created = sunday)
        val later = schedule("later", ScheduleCadence.everyHours(24), created = sunday)
        val now = sunday + 5 * day
        val first = decideSchedules(listOf(later, late), now)
        assertEquals("late", assertIs<ScheduleDecision.Start>(first).schedule.id)
        // Once started, its next slot is counted from now: one start, not one per missed slot.
        val after = late.copy(lastStartedAtEpochMillis = now)
        assertEquals("later", assertIs<ScheduleDecision.Start>(decideSchedules(listOf(after, later), now)).schedule.id)
        assertEquals(now + hour, ScheduleClock.nextDue(after))
    }

    @Test
    fun aRunOfTheSameHiveHoldsItsScheduleOnlyAndNothingDueIsIdle() {
        val due = schedule(created = sunday)
        val hold = decideSchedules(listOf(due), sunday + 3 * day, running = setOf(due.id))
        assertEquals(HoldReason.RunActive, assertIs<ScheduleDecision.Hold>(hold).reason)
        val other = schedule("other", ScheduleCadence.everyHours(24), created = sunday)
        val beside = decideSchedules(listOf(due, other), sunday + 3 * day, running = setOf(due.id))
        assertEquals("other", assertIs<ScheduleDecision.Start>(beside).schedule.id)
        assertEquals(ScheduleDecision.Idle, decideSchedules(listOf(due), sunday + hour))
        assertEquals(ScheduleDecision.Idle, decideSchedules(emptyList(), sunday))
    }

    @Test
    fun outOfRangeCadencesAreRefused() {
        assertFailsWith<IllegalArgumentException> { ScheduleCadence.daily(24) }
        assertFailsWith<IllegalArgumentException> { ScheduleCadence.weekly(0, 1) }
        assertFailsWith<IllegalArgumentException> { ScheduleCadence.everyHours(0) }
    }

    @Test
    fun anOffsetMovesTheHourAndTheDayOfWeekWithIt() {
        // Daily 07:00 at UTC-6 is 13:00 UTC.
        val daily = ScheduleCadence.daily(7)
        assertEquals(sunday + 13 * hour, ScheduleClock.nextSlot(daily, sunday + 2 * hour, utcOffsetMinutes = -360))
        // Monday 01:00 at UTC-6 is Monday 07:00 UTC; Sunday 22:00 UTC is already Sunday 16:00 there.
        val monday1 = ScheduleCadence.weekly(dayOfWeek = 1, hourUtc = 1)
        assertEquals(sunday + day + 7 * hour, ScheduleClock.nextSlot(monday1, sunday + 22 * hour, utcOffsetMinutes = -360))
        // At UTC+5:30 it is already Monday 03:30 when UTC says Sunday 22:00: that Monday's 01:00 has passed, so next week's.
        assertEquals(sunday + 8 * day + 1 * hour - 330 * 60_000L, ScheduleClock.nextSlot(monday1, sunday + 22 * hour, utcOffsetMinutes = 330))
        assertFailsWith<IllegalArgumentException> {
            WorkflowSchedule(id = "s", workflowId = "h", name = "n", objective = "o", cadence = daily, utcOffsetMinutes = 15 * 60, createdAtEpochMillis = 0)
        }
    }

    // Epoch days of 2026: Mar 8 (second Sunday of March), Mar 29 (last Sunday), Nov 1 (first Sunday of November).
    private val mar8 = 20_520L
    private val mar29 = 20_541L
    private val nov1 = 20_758L

    private fun at(epochDay: Long, hourUtc: Int) = epochDay * day + hourUtc * hour

    private fun next(cadence: ScheduleCadence, after: Long, offsetHours: Int, rule: DaylightSaving) =
        ScheduleClock.nextSlot(cadence, after, offsetHours * 60, rule)

    @Test
    fun aUnitedStatesScheduleKeepsItsLocalHourAcrossBothClockChanges() {
        val daily = ScheduleCadence.daily(7)
        val us = DaylightSaving.UnitedStates
        // New Orleans (UTC-6 in winter): 07:00 is 13:00 UTC in winter and 12:00 UTC in summer.
        assertEquals(at(mar8 - 1, 13), next(daily, at(mar8 - 2, 14), -6, us))
        assertEquals(at(mar8, 12), next(daily, at(mar8 - 1, 14), -6, us), "the clocks went forward in the small hours")
        assertEquals(at(nov1, 13), next(daily, at(nov1 - 1, 14), -6, us), "and back")
        assertEquals(at(nov1 + 1, 13), next(daily, at(nov1, 14), -6, us))
        // Without a rule the hour is the same UTC hour all year, as before.
        assertEquals(at(mar8, 13), next(daily, at(mar8 - 1, 14), -6, DaylightSaving.None))
    }

    @Test
    fun aEuropeanScheduleFollowsTheLastSundaysAndAWallTimeTheClocksSkipRunsAfterTheGap() {
        val daily = ScheduleCadence.daily(7)
        assertEquals(at(mar29 - 1, 6), next(daily, at(mar29 - 2, 12), 1, DaylightSaving.Europe))
        assertEquals(at(mar29, 5), next(daily, at(mar29 - 1, 12), 1, DaylightSaving.Europe))
        // 02:00 on the day the US clocks go forward does not exist: it runs at 03:00 (08:00 UTC), once.
        assertEquals(at(mar8, 8), next(ScheduleCadence.daily(2), at(mar8 - 1, 12), -6, DaylightSaving.UnitedStates))
        assertEquals(at(mar8 + 1, 7), next(ScheduleCadence.daily(2), at(mar8, 8), -6, DaylightSaving.UnitedStates))
    }

    @Test
    fun everyNHoursIgnoresDaylightSaving() {
        assertEquals(at(mar8, 10), next(ScheduleCadence.everyHours(6), at(mar8, 4), -6, DaylightSaving.UnitedStates))
    }
}
