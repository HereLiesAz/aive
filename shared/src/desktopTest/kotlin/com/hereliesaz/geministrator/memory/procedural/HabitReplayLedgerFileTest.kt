package com.hereliesaz.geministrator.memory.procedural

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app's replay ledger is a file the native core owns: a reopened one is what was left, and one that cannot be read replays nothing. */
class HabitReplayLedgerFileTest {
    private val ci = "github-action:ci.yml"

    private fun file(): File = File.createTempFile("aive-replay-ledger", ".db").apply { deleteOnExit() }

    private fun run(i: Int, name: String) = ReplaySourceRun(
        "w$i", "t$i", 1, "writer", ReplayInputs("Write the status update for $name", emptyList()),
        "Research", "Status update for $name - all checks passed and the team approved the rollout plan for this release.", 100, 40, i.toLong(),
    )

    private val query = ReplayQuery("writer", ReplayInputs("Write the status update for Heron2 v3.0.0", emptyList()), emptySet(), false)

    @Test
    fun everythingIsThereAfterAReopen() {
        val path = file().absolutePath
        val ledger = HabitReplayLedger(path)
        assertNull(ledger.problem.value)
        listOf("Falcon v1.4.2", "Osprey v2.0.1", "Heron v0.9.7").forEachIndexed { i, n -> ledger.recordSource(run(i, n)) }
        ledger.approveContinuedUse(ci)
        ledger.boundOperation("deployment:x", ReplayPermissions(ProcedureSideEffect.Mutating, emptySet()))
        val reopened = HabitReplayLedger(path)
        assertEquals(ledger.state.value, reopened.state.value)
        assertTrue(reopened.isContinuedUseApproved(ci))
        assertIs<ReplayDecision.Replay>(HabitReplayPlanner(reopened).decide(query))
        // The accepted runs are there too: the same one again is no new evidence.
        reopened.decline(reopened.state.value.habits.single().id, "turned back", -1)
        reopened.recordSource(run(0, "Falcon v1.4.2"))
        assertEquals(3, reopened.state.value.habits.single().acceptedSinceDecline)
    }

    @Test
    fun aLedgerThatCannotBeReadIsLeftAsItIsAndNothingReplays() {
        val file = file().apply { writeText("this was a ledger once") }
        val ledger = HabitReplayLedger(file.absolutePath)
        assertNotNull(ledger.problem.value)
        assertNull(ledger.readable)
        ledger.approveContinuedUse(ci)
        assertFalse(ledger.isContinuedUseApproved(ci), "an edit of a ledger that did not open is refused")
        assertFalse(ledger.boundOperation(ci, ReplayPermissions()))
        assertIs<ReplayDecision.NotApplicable>(HabitReplayPlanner(ledger).decide(query))
        assertEquals("this was a ledger once", file.readText())
    }
}
