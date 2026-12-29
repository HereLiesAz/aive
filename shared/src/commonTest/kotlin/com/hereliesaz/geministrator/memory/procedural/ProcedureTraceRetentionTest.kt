package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryLineage
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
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

    @Test
    fun theSameWordsAboutTwoHabitsAreTwoReceipts() {
        fun flagged(operation: String) = trace(1).copy(
            phase = ProcedureTracePhase.Flag, operation = operation,
            flag = ProcedureTraceFlag(ProcedureFlagSource.Handled, "qa", "The run was flaky."),
        )
        assertNotEquals(flagged("github-action:a.yml").receiptKey, flagged("github-action:b.yml").receiptKey)
        assertEquals(flagged("github-action:a.yml").receiptKey, flagged("github-action:a.yml").receiptKey)
    }

    @Test
    fun aBankThatCannotBeReadIsAnErrorNotNoHabits() = runTest {
        val broken = object : ProcedureStore {
            override suspend fun read(): ProcedureSnapshot = error("damaged")
            override suspend fun traceOperations(): Map<String, Int> = error("damaged")
            override suspend fun tracesFor(operation: String): List<ProcedureTrace> = error("damaged")
            override suspend fun artifact(digest: String): ProcedureArtifact? = error("damaged")
            override suspend fun commit(expectedRevision: Long, mutation: ProcedureMutation): Boolean = error("damaged")
            override suspend fun addMissing(mutation: ProcedureMutation): Boolean = error("damaged")
        }
        val catalog = ProcedureBankCatalog(MemoryLineage()) { broken }
        assertFailsWith<IllegalStateException> { catalog.formedHabits("w") }
        assertFailsWith<IllegalStateException> { catalog.habitArtifact("w", "sha256:" + "0".repeat(64)) }
        assertFailsWith<IllegalStateException> { catalog.visible("w") }
    }
}
