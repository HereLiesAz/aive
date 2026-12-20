package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScheduleNoteLineTest {
    @Test
    fun aFailureNoteHandsBackOnlyTheExceptionTextBehindItsPrefix() {
        assertEquals("java.net.UnknownHostException: api.example.com", scheduleFailureRaw("Could not start: java.net.UnknownHostException: api.example.com"))
        assertEquals("kotlin.IllegalStateException: boom", scheduleFailureRaw("Could not check mail: kotlin.IllegalStateException: boom"))
    }

    @Test
    fun theAppsOwnNotesAreLeftAsTheyAre() {
        assertNull(scheduleFailureRaw("Started after the app reopened."))
        assertNull(scheduleFailureRaw("Due, but a run has not finished; it starts when that run does."))
        assertNull(scheduleFailureRaw(""))
    }
}
