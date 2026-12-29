package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.memory.MemoryLineage
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Habits, the habit log and sequences are read one operation at a time through the catalog. They must equal
 * what forming from every stored receipt at once gives, including past the old 1,000-receipt read.
 */
class HabitKeyedReadEqualityTest {
    private val ops = (1..60).map { "github-action:job-$it.yml" }

    private fun receipts(random: Random, workflowId: String, count: Int, start: Long): List<ProcedureTrace> {
        val out = mutableListOf<ProcedureTrace>()
        var at = start
        repeat(count) { i ->
            at += 1 + random.nextLong(5)
            val operation = ops[random.nextInt(ops.size)]
            val run = "tr-$workflowId-$i"
            val failed = random.nextInt(4) == 0
            out += ProcedureTrace(
                workflowId = workflowId, projectId = "p", taskRunId = run, taskDefinitionId = "t", attempt = 1,
                phase = ProcedureTracePhase.Reconcile, executorKind = "Exec",
                outcome = if (failed) ProcedureTraceOutcome.Failed else ProcedureTraceOutcome.Completed,
                recordedAtEpochMillis = at, operation = operation,
                slots = if (random.nextBoolean()) listOf(ProcedureTraceSlot("n", ProcedureParameterType.Integer, "${random.nextInt(3)}")) else emptyList(),
            )
            if (random.nextInt(3) == 0) {
                out += ProcedureTrace(
                    workflowId = workflowId, projectId = "p", taskRunId = run, taskDefinitionId = "t", attempt = 1,
                    phase = ProcedureTracePhase.Verification, executorKind = "Exec",
                    outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = at + 1, operation = operation,
                    verification = if (random.nextBoolean()) ProcedureTraceVerification.Verified else ProcedureTraceVerification.Rejected,
                )
            }
            if (random.nextInt(25) == 0) {
                out += ProcedureTrace(
                    workflowId = workflowId, projectId = "p", taskRunId = "d-$run", taskDefinitionId = "t", attempt = 1,
                    phase = ProcedureTracePhase.Deliberation, executorKind = "Exec",
                    outcome = ProcedureTraceOutcome.Completed, recordedAtEpochMillis = at + 2, operation = operation,
                    deliberation = ProcedureTraceDeliberation(
                        ProcedureDeliberationOutcome.Overrides, "keeper", "because", "use another", ops[(ops.indexOf(operation) + 1) % ops.size],
                    ),
                )
            }
        }
        return out
    }

    @Test
    fun keyedReadsEqualFormingFromEveryReceipt() = runBlocking {
        repeat(2) { seed ->
            val random = Random(seed)
            val lineage = MemoryLineage()
            lineage.registerWorkflow("root", "p", emptyList(), 1L)
            lineage.registerWorkflow("child", "p", listOf("root"), 2L)
            val stores = mutableMapOf<String, InMemoryProcedureStore>()
            val catalog = ProcedureBankCatalog(lineage) { stores.getOrPut(it) { InMemoryProcedureStore(it) } }
            val all = mutableListOf<ProcedureTrace>()
            listOf("root" to 1_300, "child" to 400).forEach { (id, n) ->
                val traces = receipts(random, id, n, if (id == "root") 0L else 100_000L)
                val store = catalog.own(id)
                assertEquals(true, store.commit(0, ProcedureMutation(tracesToAdd = traces)))
                all += traces
            }
            // More operations than a list of habits was once cut to, and every one is a habit.
            assertEquals(ops.size, catalog.formedHabits("child").size)
            assertEquals(all.count { it.operation != null }, catalog.habitOperations("child").values.sum())
            assertEquals(formHabitsNatively(all), catalog.formedHabits("child"))
            assertEquals(HabitLog.entries(all, null, 40), catalog.habitEntries("child", null, 40))
            assertEquals(HabitLog.entries(all, ops[0], 15), catalog.habitEntries("child", ops[0], 15))
        }
    }
}
