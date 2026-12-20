package com.hereliesaz.geministrator.memory.procedural

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProcedureTraceRetentionTest {
    private fun trace(n: Int) = ProcedureTrace(
        workflowId = "w", projectId = "p", taskRunId = "run-$n", taskDefinitionId = "t", attempt = 1,
        phase = ProcedureTracePhase.Reconcile, executorKind = "GitHubAction",
        outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = n.toLong(),
    )

    @Test
    fun receiptsPastTheFormerCapAreAllKeptInOrder() = runTest {
        val store = InMemoryProcedureStore("w")
        assertTrue(store.commit(0L, ProcedureMutation(tracesToAdd = (1..5_000).map(::trace))))
        assertTrue(store.commit(1L, ProcedureMutation(tracesToAdd = (5_001..5_003).map(::trace))))
        val traces = store.read().traces
        assertEquals(5_003, traces.size)
        assertEquals("run-1", traces.first().taskRunId)
        assertEquals("run-5003", traces.last().taskRunId)
    }
}
