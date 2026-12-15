package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.TaskRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals

/** The same thing the queen notices keeps one id however its count or clock moves, so Messages says it once. */
class QueenNoteStabilityTest {
    private val definition = qDefinition(qTask("a"), qTask("b"), qTask("c"))

    private fun blockedRun(vararg ids: String) = qRun(
        *ids.map { qTaskRun(it, TaskRunStatus.Blocked).copy(blockingReason = BlockingReason("no-source", "x")) }.toTypedArray(),
    )

    @Test
    fun aRepeatedBlockKeepsItsIdWhenMoreStepsJoinIt() {
        fun id(run: com.hereliesaz.geministrator.domain.WorkflowRun): String {
            val signals = queenSignals(definition, run, emptyList())
            return watchRelay(definition, run, signals)!!.id
        }
        assertEquals(id(blockedRun("a", "b")), id(blockedRun("a", "b", "c")))
    }

    @Test
    fun aStallKeepsItsIdWhileNothingMoves() {
        val run = blockedRun("a", "b")
        val minute = listOf(QueenSignal.Stalled("a", 10))
        val later = listOf(QueenSignal.Stalled("a", 11))
        assertEquals(watchRelay(definition, run, minute)!!.id, watchRelay(definition, run, later)!!.id)
    }

    @Test
    fun aStepThatKeepsFailingIsNoticedOnce() {
        fun id(attempt: Int) = watchRelay(
            definition,
            qRun(qTaskRun("a", TaskRunStatus.Running, attempt = attempt)),
            listOf(QueenSignal.RepeatedFailure("a", attempt - 1)),
        )!!.id
        assertEquals(id(3), id(4))
    }
}
