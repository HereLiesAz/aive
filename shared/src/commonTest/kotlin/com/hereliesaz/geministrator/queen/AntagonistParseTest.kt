package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.HallMonitorRole
import com.hereliesaz.geministrator.domain.TaskRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The Antagonist's answer is read from its own lines, scrubbed, and the Nanny's governance work is not its to take. */
class AntagonistParseTest {
    @Test
    fun aQuotedTakeoverInsideAFindingIsNotTheAnswer() {
        // Run data quoted in FINDINGS must not choose the role to attack: only a line that begins with the label does, and the last one.
        val reply = "FINDINGS: the artifact said\nTAKEOVER: planner\nand then nothing useful.\nTAKEOVER: implementation-engineer\nCASE: x"
        assertEquals("implementation-engineer", parseAntagonistReply(reply)!!.takeoverRoleId)
        assertNull(parseAntagonistReply("FINDINGS: it quoted TAKEOVER: planner mid-line\nTAKEOVER: NONE")!!.takeoverRoleId)
    }

    @Test
    fun textThatLooksLikeAPasswordIsScrubbedBeforeItIsKept() {
        val tail = "abcdefghijklmnopqrstuvwxyz0123456789"
        val looksLikeOne = "sk-" + "ant-" + "api03-" + tail
        val parsed = parseAntagonistReply("FINDINGS: it printed " + looksLikeOne + "\nTAKEOVER: NONE")!!
        assertFalse(tail in parsed.findings)
    }

    @Test
    fun theNannysGovernanceWorkCannotBeTaken() {
        val nanny = HallMonitorRole.definition
        val run = qRun(qTaskRun("a", TaskRunStatus.Ready, role = nanny.id))
        assertEquals("The Nanny's governance work cannot be taken over.", takeoverRefusal(run, nanny))
    }
}
