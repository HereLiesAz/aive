package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AntagonistStage
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.TakeoverApprover
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.queen.QueenModel
import com.hereliesaz.geministrator.queen.qRun
import com.hereliesaz.geministrator.queen.qTaskRun
import com.hereliesaz.geministrator.workflow.ApprovalGateKind
import com.hereliesaz.geministrator.workflow.WorkflowRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Antagonist's flow through the real runtime object, with scripted models: unasked review, audit, the queen hearing both sides,
 * and either her grant or the keeper's gate; no relaunch of a failing review; and the review of an ended run. The cycle is simulated by
 * calling [antagonistWatchLocked] as the runtime does, once a moment, on the state it returned.
 */
class AntagonistRuntimeFlowTest {
    private val host = BuiltInRoles.ImplementationEngineer

    private fun run(status: WorkflowRunStatus = WorkflowRunStatus.Running): WorkflowRun =
        qRun(qTaskRun("done", TaskRunStatus.Completed, role = host.id), qTaskRun("next", TaskRunStatus.Ready, role = host.id), status = status)
            .copy(roleSnapshot = listOf(host, BuiltInRoles.Antagonist))

    /** The Antagonist argues and asks the queen to respond; she answers what she is asked. [escalate] is what she says about whose it is. */
    private fun models(antagonistCalls: AtomicInteger, escalate: String, review: String = "FINDINGS: step next repeats done.\nTAKEOVER: ${host.id.value}\n") =
        DisputeModels(
            queen = QueenModel { prompt ->
                when {
                    "Is this yours to decide" in prompt -> "ESCALATE: $escalate"
                    "Continue this internal conversation" in prompt -> { delay(300); "REVIEW: none\nPERSUADED: #1\nI am persuaded." }
                    else -> "REVIEW: none\nI hear the case."
                }
            },
            voices = mapOf(
                BuiltInRoles.Antagonist.id.value to QueenModel { prompt ->
                    antagonistCalls.incrementAndGet()
                    when {
                        "Write your audit" in prompt -> { delay(300); "The engineer is incompetent: it repeated done and I would not." }
                        "Reply in this shape only" in prompt -> review
                        else -> "REVIEW: needed\nI argue the engineer is incompetent."
                    }
                },
            ),
        )

    private suspend fun cycles(runtime: ApplicationRuntime, from: WorkflowRuntimeState, until: (WorkflowRuntimeState) -> Boolean): WorkflowRuntimeState {
        var state = from
        repeat(150) {
            state = runtime.antagonistWatchLocked(state, 1_000L + it)
            if (until(state)) return state
            delay(40)
        }
        return state
    }

    private fun <T> withRuntime(block: suspend (ApplicationRuntime, InMemoryWorkflowPersistence) -> T): T = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val persistence = InMemoryWorkflowPersistence()
            block(ApplicationRuntime.create(providers = emptyList(), scope = scope, persistence = persistence), persistence)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun aPersuadedQueenWhoSaysItIsHersGrantsItAndTheCaseIsRecordedAlongTheWay() = withRuntime { runtime, persistence ->
        val calls = AtomicInteger()
        runtime.disputeModels = models(calls, escalate = "NO")
        val start = run().also { persistence.runs.put(it) }
        var sawAuditing = false
        var sawAssessing = false
        val end = cycles(runtime, WorkflowRuntimeState(start)) { state ->
            sawAuditing = sawAuditing || state.run.antagonistAttacks.firstOrNull()?.stage == AntagonistStage.Auditing
            sawAssessing = sawAssessing || state.run.antagonistAttacks.firstOrNull()?.stage == AntagonistStage.Assessing
            state.run.takeovers.isNotEmpty()
        }
        val taken = assertNotNull(end.run.takeovers.firstOrNull(), "the queen was persuaded and said it was hers")
        assertEquals(host.id, taken.hostRoleId)
        assertEquals(TakeoverApprover.Queen, taken.approvedBy)
        assertEquals(emptyList(), end.run.antagonistAttacks, "a granted takeover ends the case")
        assertEquals(host.id, end.run.antagonistReviews.single().askedToTake)
        assertTrue("incompetent" in taken.plea)
        assertTrue(sawAuditing, "the case was recorded while it audited")
        assertTrue(sawAssessing, "and while the queen heard both sides")
        assertEquals(taken, persistence.runs.get(start.id)?.takeovers?.firstOrNull(), "and it is persisted")
    }

    @Test
    fun aPleaTheQueenSendsUpWaitsOnTheKeeperAndOnlyHisApprovalGrantsIt() = withRuntime { runtime, persistence ->
        runtime.disputeModels = models(AtomicInteger(), escalate = "YES")
        val start = run().also { persistence.runs.put(it) }
        val waiting = cycles(runtime, WorkflowRuntimeState(start)) { runtime.takeoverPleas.containsKey(start.id.value) }
        assertTrue(runtime.takeoverPleas.containsKey(start.id.value), "the keeper is asked, in Messages")
        assertEquals(emptyList(), waiting.run.takeovers, "nothing is granted by asking")
        assertEquals(AntagonistStage.Assessing, waiting.run.antagonistAttacks.firstOrNull()?.stage, "it stays burrowed while the keeper decides")
        assertEquals(1, persistence.approvalGates.unresolved(start.id).count { it.kind == ApprovalGateKind.AntagonistTakeover })

        assertTrue(runtime.decideAntagonistTakeover(start.id.value, approved = true))
        val granted = cycles(runtime, waiting) { it.run.takeovers.isNotEmpty() }
        assertEquals(TakeoverApprover.Keeper, granted.run.takeovers.single().approvedBy)
        assertEquals(emptyList(), granted.run.antagonistAttacks)
        cycles(runtime, granted) { !runtime.takeoverPleas.containsKey(start.id.value) }
        assertTrue(!runtime.takeoverPleas.containsKey(start.id.value), "the note leaves Messages once decided")
    }

    @Test
    fun aKeepersNoLeavesNothingGrantedAndNoCaseOnTheHive() = withRuntime { runtime, persistence ->
        runtime.disputeModels = models(AtomicInteger(), escalate = "YES")
        val start = run().also { persistence.runs.put(it) }
        val waiting = cycles(runtime, WorkflowRuntimeState(start)) { runtime.takeoverPleas.containsKey(start.id.value) }
        assertTrue(runtime.decideAntagonistTakeover(start.id.value, approved = false))
        val after = cycles(runtime, waiting) { it.run.antagonistAttacks.isEmpty() && !runtime.takeoverPleas.containsKey(start.id.value) }
        assertEquals(emptyList(), after.run.takeovers)
        assertEquals(emptyList(), after.run.antagonistAttacks, "a declined plea ends the case")
    }

    @Test
    fun aReviewThatRecordsNothingIsNotRelaunchedEveryCycle() = withRuntime { runtime, persistence ->
        val calls = AtomicInteger()
        // The Antagonist answers, but not in the shape asked for: no review, whatever the model says.
        runtime.disputeModels = models(calls, escalate = "NO", review = "I have thoughts.")
        val start = run().also { persistence.runs.put(it) }
        cycles(runtime, WorkflowRuntimeState(start)) { false }
        assertEquals(1, calls.get(), "one paid call for this look, not one a cycle")
        assertTrue(runtime.antagonistWatchLocked(WorkflowRuntimeState(start), 9_999L).run.antagonistReviews.isEmpty())
    }

    @Test
    fun anEndedRunStillGetsItsLastReviewApplied() = withRuntime { runtime, persistence ->
        runtime.disputeModels = models(AtomicInteger(), escalate = "NO", review = "FINDINGS: it all held.\nTAKEOVER: NONE\n")
        val ended = run(WorkflowRunStatus.Completed).also { persistence.runs.put(it) }
        val end = cycles(runtime, WorkflowRuntimeState(ended)) { state -> state.run.antagonistReviews.any { it.final } }
        assertTrue(end.run.antagonistReviews.single().final, "the review made when it ended is applied")
        assertEquals(emptyList(), end.run.takeovers, "a run that ended takes nothing")
    }
}
