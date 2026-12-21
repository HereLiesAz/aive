package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.workflow.CodingWorkflowSuite
import com.hereliesaz.geministrator.workflow.schedule.ScheduleCadence
import com.hereliesaz.geministrator.workflow.schedule.WorkflowSchedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Schedules section's "add the coding suite" action, and the keeper's copy standing in for a built-in hive. */
class CodingSuiteWiringTest {
    private val suite = CodingWorkflowSuite.all()

    private fun scheduleFor(hive: String) =
        WorkflowSchedule("schedule-$hive", hive, hive, "objective", ScheduleCadence.daily(7), createdAtEpochMillis = 1)

    @Test
    fun theSuiteIsOfferedWhileAnySuggestedScheduleIsMissing() {
        val all = suite.filter { it.schedule != null }.map { scheduleFor(it.definition.id.value) }
        assertTrue(codingSuiteSchedulesMissing(emptyList()))
        assertTrue(codingSuiteSchedulesMissing(all.drop(1)))
        assertFalse(codingSuiteSchedulesMissing(all))
    }

    @Test
    fun onlyTheKeepersOwnCopyReplacesABuiltInHive() {
        val builtIn = suite.map { it.definition }.take(2)
        val edited = builtIn.first().copy(name = "Mine")
        val launched = builtIn.last().copy(name = "As launched")

        val result = preferAuthored(builtIn, listOf(edited, launched), setOf(edited.id))

        assertEquals(listOf("Mine", builtIn.last().name), result.map { it.name })
    }
}
