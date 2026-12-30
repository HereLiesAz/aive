package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.queen.engineerRole
import com.hereliesaz.geministrator.queen.qRun
import com.hereliesaz.geministrator.queen.qTaskRun
import com.hereliesaz.geministrator.workflow.ApprovalGateKind
import com.hereliesaz.geministrator.workflow.ApprovalGateStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A plea the queen sends up waits on a person; only the keeper's approval grants it, and a restart loses nothing. */
class TakeoverGatesTest {
    private val host = engineerRole
    private fun run() = qRun(qTaskRun("a", TaskRunStatus.Ready)).copy(roleSnapshot = listOf(host))

    @Test
    fun theKeepersApprovalGrantsItAndNothingElseDoes() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val watch = AntagonistWatch()
        val gates = TakeoverGates(persistence, watch)
        val run = run().also { persistence.runs.put(it) }

        watch.leaveEscalation(run.id.value, Escalation(0, host.id, "I would do it better."))
        watch.leaveEscalation(run.id.value, Escalation(0, host.id, "I would do it better.")) // sent up twice: still one gate
        val waiting = gates.apply(run, 10)
        assertNull(waiting.takeovers.firstOrNull()) // nothing is granted by asking
        val open = persistence.approvalGates.unresolved(run.id)
        assertEquals(1, open.size)
        assertEquals(ApprovalGateKind.AntagonistTakeover, open.single().kind)
        assertTrue(open.single().requiresHuman)
        assertTrue("I would do it better." in open.single().reason)
        assertNull(gates.apply(waiting, 11).takeovers.firstOrNull()) // still waiting; no cycle grants it

        assertTrue(gates.decide(run, approved = true, nowEpochMillis = 12))
        val granted = assertNotNull(gates.apply(run, 13).takeovers.firstOrNull())
        assertEquals(host.id, granted.hostRoleId)
        assertEquals(TakeoverApprover.Keeper, granted.approvedBy)
        assertFalse(gates.decide(run, approved = true, nowEpochMillis = 14)) // nothing left waiting
    }

    @Test
    fun aDeclinedPleaGrantsNothingAndAskingAgainDoesNotReopenIt() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val watch = AntagonistWatch()
        val gates = TakeoverGates(persistence, watch)
        val run = run().also { persistence.runs.put(it) }
        watch.leaveEscalation(run.id.value, Escalation(0, host.id, "plea"))
        gates.apply(run, 1)
        assertTrue(gates.decide(run, approved = false, nowEpochMillis = 2))
        assertNull(gates.apply(run, 3).takeovers.firstOrNull())
        assertEquals(ApprovalGateStatus.Rejected, persistence.approvalGates.get(com.hereliesaz.geministrator.queen.antagonistTakeoverGateId(run.id.value, host.id.value))?.status)
        // Sent up again, the same gate is still the keeper's earlier no: it is not reopened.
        watch.leaveEscalation(run.id.value, Escalation(0, host.id, "plea"))
        gates.apply(run, 4)
        assertTrue(persistence.approvalGates.unresolved(run.id).isEmpty())
    }

    @Test
    fun aRestartLosesNoPleaTheKeeperHasAlreadyAnswered() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val run = run().also { persistence.runs.put(it) }
        val before = AntagonistWatch()
        before.leaveEscalation(run.id.value, Escalation(0, host.id, "plea"))
        TakeoverGates(persistence, before).apply(run, 1)
        // The app restarts: a new watch knows nothing, and the gate is found again from the store.
        val after = AntagonistWatch()
        val gates = TakeoverGates(persistence, after)
        assertNull(gates.apply(run, 2).takeovers.firstOrNull())
        gates.decide(run, approved = true, nowEpochMillis = 3)
        assertEquals(TakeoverApprover.Keeper, gates.apply(run, 4).takeovers.firstOrNull()?.approvedBy)
    }

    @Test
    fun aRunThatAlreadyHasItsTakeoverOpensNoGate() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val watch = AntagonistWatch()
        val taken = com.hereliesaz.geministrator.queen.grantTakeover(run(), host, TakeoverApprover.Queen, "p", 1)!!
        watch.leaveEscalation(taken.id.value, Escalation(0, host.id, "second try"))
        TakeoverGates(persistence, watch).apply(taken, 2)
        assertTrue(persistence.approvalGates.unresolved(taken.id).isEmpty())
    }
}
