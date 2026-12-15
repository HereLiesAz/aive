package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.MemoryResponsibility
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ResponsibilityRowsTest {
    private fun r(id: String, last: Long?, spent: Int = 0) =
        MemoryResponsibility(id, "reviews $id", intervalMillis = 1_800_000L, budgetUnits = 50, lastRunAtEpochMillis = last, lastUnitsSpent = spent)

    @Test
    fun rowsSayWhenEachLastRanNewestFirstAndNeverRunLast() {
        val now = 10_000_000L
        val rows = responsibilityRows(listOf(r("c", null), r("a", now - 5 * 60_000L, 7), r("b", now - 60 * 60_000L)), now)
        assertEquals(listOf("a", "b", "c"), rows.map { it.id })
        assertEquals(5L, rows[0].lastRanMinutesAgo)
        assertEquals(7, rows[0].lastUnitsSpent)
        assertEquals(30L, rows[0].everyMinutes)
        assertNull(rows[2].lastRanMinutesAgo)
    }

    @Test
    fun aClockBehindTheLastRunNeverGivesANegativeAge() {
        assertEquals(0L, responsibilityRows(listOf(r("a", 5_000_000L)), now = 1_000_000L).single().lastRanMinutesAgo)
    }
}
