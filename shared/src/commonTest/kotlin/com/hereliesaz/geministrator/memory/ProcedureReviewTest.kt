package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.memory.procedural.FormedHabit
import com.hereliesaz.geministrator.memory.procedural.HabitContrast
import com.hereliesaz.geministrator.memory.procedural.HabitStrength
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProcedureReviewTest {
    private fun habit(
        op: String,
        uses: Int = 4,
        failed: Int = 0,
        verified: Int = 4,
        rejected: Int = 0,
        recentFailed: Int = 0,
        contrasts: List<HabitContrast> = emptyList(),
    ) = FormedHabit(
        executorKind = "mcp", operation = op, uses = uses, completedUses = uses - failed, failedUses = failed, verifiedUses = verified,
        rejectedUses = rejected, slots = emptyList(), firstUsedAtEpochMillis = 1L, lastUsedAtEpochMillis = 2L, strength = HabitStrength.Low,
        recentUses = uses, recentFailedUses = recentFailed, openContrasts = contrasts,
    )

    @Test
    fun aProcedureWithNothingToLookAtIsNotMentioned() {
        assertTrue(ProcedureReview.findings(listOf(habit("a"))).isEmpty())
        assertNull(ProcedureReview.note(emptyList()))
    }

    @Test
    fun receiptsAndOpenContrastsAreStatedAsFacts() {
        val h = habit("deploy", failed = 1, verified = 1, rejected = 1, recentFailed = 1, contrasts = listOf(HabitContrast("env=prod", 3, 1)))
        val line = ProcedureReview.findings(listOf(h)).single()
        assertTrue("1 open contrast: env=prod completed 3, turned back or failed 1" in line, line)
        assertTrue("1 of the last 4 uses failed" in line, line)
        assertTrue("1 uses turned back by a reviewer" in line, line)
        assertTrue("2 uses no reviewer has looked at" in line, line) // 4 uses, 1 verified, 1 turned back
        listOf("correct", "wrong", "better", "outdated").forEach { assertFalse(it in line) }
    }

    @Test
    fun theReviewIsBoundedByTheBudgetAndTheNoteIsCapped() {
        val habits = List(10) { habit("op$it", recentFailed = 1) }
        val (note, spent) = ProcedureReview.review(habits, 3)
        assertEquals(3, spent)
        assertTrue(note!!.startsWith("Procedures with facts to look at: 3."))
        val (big, _) = ProcedureReview.review(habits, 10)
        assertTrue(big!!.length <= 500 && "10." in big)
        assertEquals(0, ProcedureReview.review(habits, 0).second)
    }
}
