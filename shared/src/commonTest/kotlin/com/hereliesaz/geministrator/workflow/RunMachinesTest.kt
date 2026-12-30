package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.queen.qDefinition
import com.hereliesaz.geministrator.queen.qRun
import com.hereliesaz.geministrator.queen.qTask
import com.hereliesaz.geministrator.queen.qTaskRun
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One machine per live run: kept between passes, told only what changed, and never shared by two passes at once. */
class RunMachinesTest {
    private val a = TaskDefinitionId("a")
    private val b = TaskDefinitionId("b")
    private val definition = qDefinition(qTask("a"), qTask("b"))

    private class Machine : RunMachineHandle {
        val reopenings = mutableListOf<RunReopening?>()
        var closed = false
        var refuses = false

        override fun step(inputs: List<RunInput>, passes: Int, reopen: RunReopening?): RunStepResult {
            check(!closed) { "stepped after it was closed" }
            if (refuses) throw IllegalArgumentException("refused")
            reopenings += reopen
            return RunStepResult(emptyList(), null, emptyList(), emptyList(), persist = false)
        }

        override fun snapshot(): String = "snapshot"

        override fun close() {
            closed = true
        }
    }

    private val opened = mutableListOf<Machine>()
    private val machines = RunMachines { Machine().also { opened += it } }

    private fun run(second: TaskRunStatus = TaskRunStatus.Ready): WorkflowRun =
        qRun(qTaskRun("a", TaskRunStatus.Running), qTaskRun("b", second))

    private fun pass(opening: RunOpening) {
        machines.open(opening).use { it.step(emptyList()) }
    }

    @Test
    fun aSecondPassReusesTheMachineAndSendsOnlyWhatChanged() {
        pass(RunOpening(definition, run()))
        pass(RunOpening(definition, run(TaskRunStatus.Running)))
        pass(RunOpening(definition, run(TaskRunStatus.Running)))

        val machine = opened.single()
        assertNull(machine.reopenings[0], "a machine just opened already has the run")
        assertEquals(setOf(b), machine.reopenings[1]?.changed)
        assertEquals(emptySet(), machine.reopenings[2]?.changed)
    }

    @Test
    fun theFactsARunDoesNotHoldCountAsChanges() {
        pass(RunOpening(definition, run()))
        pass(RunOpening(definition, run(), unavailableExecutors = setOf(a)))
        pass(RunOpening(definition, run(), estimates = mapOf(b to 5L)))

        assertEquals(listOf(null, setOf(a), setOf(a, b)), opened.single().reopenings.map { it?.changed })
    }

    @Test
    fun theRunIsSentWithTheFirstStepOfAPassOnly() {
        pass(RunOpening(definition, run()))
        machines.open(RunOpening(definition, run(TaskRunStatus.Running))).use {
            it.step(emptyList())
            it.step(emptyList())
        }
        assertEquals(listOf(null, setOf(b), null), opened.single().reopenings.map { it?.changed })
    }

    @Test
    fun aPassThatNeverSteppedLeavesTheChangeToBeSent() {
        pass(RunOpening(definition, run()))
        machines.open(RunOpening(definition, run(TaskRunStatus.Running))).close()
        pass(RunOpening(definition, run(TaskRunStatus.Running)))
        assertEquals(setOf(b), opened.single().reopenings.last()?.changed)
    }

    @Test
    fun aPassInsideAnotherOverTheSameRunHasItsOwnMachine() {
        val opening = RunOpening(definition, run())
        machines.open(opening).use { outer ->
            machines.open(opening).use { inner -> inner.step(emptyList()) }
            outer.step(emptyList())
        }
        assertEquals(2, opened.size)
        assertEquals(1, opened.count { it.closed }, "one is kept and the other closed")
    }

    @Test
    fun anEditedDefinitionOpensAgain() {
        pass(RunOpening(definition, run()))
        pass(RunOpening(definition.copy(name = "edited"), run()))
        assertEquals(listOf(true, false), opened.map { it.closed })
        assertNull(opened.last().reopenings.single())
    }

    @Test
    fun aMachineThatRefusedIsNotKept() {
        pass(RunOpening(definition, run()))
        opened.single().refuses = true
        assertFailsWith<IllegalArgumentException> { pass(RunOpening(definition, run())) }
        assertTrue(opened.single().closed)
        pass(RunOpening(definition, run()))
        assertEquals(2, opened.size)
    }

    @Test
    fun aFinishedRunsMachineIsClosed() {
        pass(RunOpening(definition, run()))
        machines.forget(run().id)
        machines.forget(run().id)
        assertTrue(opened.single().closed)
    }

    @Test
    fun theRunsUsedLongestAgoAreClosed() {
        for (i in 1..9) pass(RunOpening(definition, run().copy(id = WorkflowRunId("run-$i"))))
        assertEquals(listOf(true) + List(8) { false }, opened.map { it.closed })
    }
}
