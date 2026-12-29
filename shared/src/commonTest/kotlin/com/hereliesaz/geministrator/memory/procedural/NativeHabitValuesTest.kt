package com.hereliesaz.geministrator.memory.procedural

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The habit logic over formed values, answered by the native core (slice 6 of docs/archive/RUST-MEMORY-SWITCHOVER.md, fifth step). */
class NativeHabitValuesTest {
    private fun habit(operation: String, uses: Int, verified: Int) = FormedHabit(
        executorKind = "GitHubAction", operation = operation, uses = uses, completedUses = uses, failedUses = 0, verifiedUses = verified,
        rejectedUses = 0, slots = emptyList(), firstUsedAtEpochMillis = 1L, lastUsedAtEpochMillis = 2L,
        strength = if (uses >= 3) HabitStrength.Low else HabitStrength.Forming, recentUses = minOf(uses, 3), usesSinceDecline = uses,
    )

    @Test
    fun eligibilityReadsTheCountsAndTheStandInIsTheSumOfItsMembers() {
        val ci = "github-action:ci.yml"
        assertEquals(listOf(true, false), habitValuesEligibleNatively(listOf(habit(ci, 4, 3), habit(ci, 4, 2)), ReplayLedgerState()))
        val member = { uses: Int -> habit("service:mcp-action:sha256:${"a".repeat(64)}", uses, 0).copy(executorKind = ActionHabits.EXECUTOR_KIND) }
        val op = ActionHabits.operationOf("sha256:" + "b".repeat(64))
        val stand = habitValuesAggregateNatively(listOf(member(1), member(2)), op)
        assertEquals(3, stand.uses)
        assertEquals(listOf(true), habitValuesEligibleNatively(listOf(stand), ReplayLedgerState()))
        assertEquals(listOf(false), habitValuesEligibleNatively(listOf(habitValuesAggregateNatively(listOf(member(1), member(1)), op)), ReplayLedgerState()))
    }

    @Test
    fun anObjectiveNamesHabitsAndSequencesByTheirCues() {
        val habits = listOf(habit("github-action:ci.yml", 5, 3), habit("github-action:release.yml", 5, 3), habit("github-action:ci-fast.yml", 2, 0))
        assertEquals(listOf("github-action:ci.yml"), habitValuesSelectNatively(habits, "Run CI on main").map { it.habit.operation })
        assertEquals(listOf("ci"), habitCuesOfNatively("github-action:ci.yml"))
        val sequences = listOf(
            FormedSequence(listOf("github-action:lint.yml", "github-action:package.yml"), 3, 3, 1L, true),
            FormedSequence(listOf("github-action:other.yml", "github-action:x.yml"), 3, 3, 1L, true),
        )
        assertEquals(listOf(sequences[0]), habitValuesSelectSequencesNatively(sequences, "run the lint"))
        val stats = habitStatsNatively(habits, sequences)
        assertEquals(3, stats.habits)
        assertEquals(2, stats.offered)
        assertEquals(2, stats.sequences)
    }

    @Test
    fun aSequenceReferenceNamesItsOperationsAndABodyReadsBackAsItsFields() {
        val ref = sequenceRefNatively(listOf("a:b", "c:d"))
        assertEquals("seq:a:b>c:d", ref)
        assertEquals(listOf("a:b", "c:d"), sequenceOperationsNatively(ref))
        assertNull(sequenceOperationsNatively("seq:only"))
        val source = """{"operation":"mcp:srv/search","args":{"query":"x","limit":5},"gate":"McpConsentRun","effectHint":true}"""
        val read = assertNotNull(actionBodyReadNatively(source))
        assertEquals("mcp:srv/search", read.body.operation)
        assertTrue(read.body.needsApproval)
        assertEquals("mcp:srv/search\u001flimit\u001equery", read.frame)
        assertNull(actionBodyReadNatively("{}"))
    }
}
