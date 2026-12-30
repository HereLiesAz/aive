package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AntagonistStage
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A review that records nothing is not tried again every second, and the watch knows what is still unapplied. */
class AntagonistWatchTest {
    @Test
    fun aLookIsTriedOnceAndNotAgainUntilNewWorkHasEnded() = runTest {
        val watch = AntagonistWatch()
        assertTrue(watch.begin("r", settled = 2, final = false))
        assertFalse(watch.begin("r", 2, false), "in flight")
        watch.end("r")
        // The review came to nothing (no model, no verdict): the same look is not tried again, so a failing model costs one call.
        assertFalse(watch.begin("r", 2, false))
        // New work has ended, or the run has: a new look.
        assertTrue(watch.begin("r", 3, false).also { watch.end("r") })
        assertTrue(watch.begin("r", 3, true))
    }

    @Test
    fun aRunIsLookedAtAtMostAFewTimesWhateverCameOfThem() = runTest {
        val watch = AntagonistWatch()
        var made = 0
        for (settled in 1..30) if (watch.begin("r", settled, false)) { made++; watch.end("r") }
        assertTrue(made in 1..8, "$made looks")
    }

    @Test
    fun theWatchKnowsWhatIsStillWaitingToBeApplied() = runTest {
        val watch = AntagonistWatch()
        assertFalse(watch.hasWork("r"))
        watch.leaveAttack("r", 0, RoleDefinitionId("x"), AntagonistStage.Auditing)
        assertTrue(watch.hasWork("r"))
        watch.take("r")
        assertFalse(watch.hasWork("r"))
        watch.begin("r", 1, false)
        assertTrue(watch.hasWork("r")) // in flight
        watch.end("r")
        assertFalse(watch.hasWork("r"))
        watch.leaveEscalation("r", Escalation(0, RoleDefinitionId("x"), "plea"))
        assertTrue(watch.hasWork("r"))
    }

    @Test
    fun noNewLookWhileWhatTheLastOneLeftIsUnapplied() = runTest {
        val watch = AntagonistWatch()
        watch.leaveCase("r", 0)
        assertFalse(watch.begin("r", 1, false), "the run does not show it yet")
        watch.take("r")
        assertTrue(watch.begin("r", 1, false), "a refusal for this is not a look tried")
    }
}
