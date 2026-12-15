package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.domain.BlockingReason
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowKeeperPause
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HiveLifecycleTest {
    private val definition = qDefinition(qTask("a"), qTask("b"))

    @Test
    fun aRestedHiveSaysSoWithHowFarItGot() {
        val run = qRun(qTaskRun("a", TaskRunStatus.Completed), qTaskRun("b", TaskRunStatus.Ready)).copy(keeperPause = WorkflowKeeperPause(5L))
        val note = hiveLifecycleNote(definition, run)!!
        assertEquals(QueenVoice.HiveRested, note.voice)
        assertEquals(listOf("1", "2"), note.args)
        assertEquals(note.id, hiveLifecycleNote(definition, run)!!.id, "stable")
    }

    @Test
    fun aHiveWithEveryOpenStepBlockedSaysTheFirstReason() {
        val why = BlockingReason("no-source", "No Source can take this step")
        val run = qRun(qTaskRun("a", TaskRunStatus.Blocked).copy(blockingReason = why), qTaskRun("b", TaskRunStatus.Blocked).copy(blockingReason = why))
        val note = hiveLifecycleNote(definition, run)!!
        assertEquals(QueenVoice.HiveBlocked, note.voice)
        assertEquals("No Source can take this step", note.args.single())
    }

    @Test
    fun aWorkingHiveSaysNothing() {
        assertNull(hiveLifecycleNote(definition, qRun(qTaskRun("a", TaskRunStatus.Running), qTaskRun("b", TaskRunStatus.Blocked).copy(blockingReason = BlockingReason("x", "y")))))
    }

    @Test
    fun aStoppedHiveSaysYouStoppedIt() {
        val run = qRun(qTaskRun("a", TaskRunStatus.Completed), qTaskRun("b", TaskRunStatus.Cancelled)).copy(status = WorkflowRunStatus.Cancelled)
        val note = hiveLifecycleNote(definition, run)!!
        assertEquals(QueenVoice.HiveStopped, note.voice)
        assertEquals(listOf("1", "2"), note.args)
    }

    @Test
    fun aFailedHiveSaysWhichStepAndWhy() {
        val run = qRun(qTaskRun("a", TaskRunStatus.Completed), qTaskRun("b", TaskRunStatus.Failed).copy(blockingReason = BlockingReason("quota", "The Source ran out of allowance")))
            .copy(status = WorkflowRunStatus.Failed)
        val note = hiveLifecycleNote(definition, run)!!
        assertEquals(QueenVoice.HiveFailedBecause, note.voice)
        assertEquals("2", note.args[0])
        assertEquals("The Source ran out of allowance", note.args[2])
    }

    @Test
    fun aFinishedHiveHasNoLifecycleNoteAndTheEndingIsSaidOnce() {
        val done = qRun(qTaskRun("a", TaskRunStatus.Completed), qTaskRun("b", TaskRunStatus.Completed)).copy(status = WorkflowRunStatus.Completed)
        assertNull(hiveLifecycleNote(definition, done))
        val stopped = qRun(qTaskRun("a", TaskRunStatus.Completed), qTaskRun("b", TaskRunStatus.Cancelled)).copy(status = WorkflowRunStatus.Cancelled)
        val said = queenUpdate(definition, stopped, emptyList(), QueenLevel.Quiet).map { it.voice }
        assertEquals(1, said.count { it == QueenVoice.HiveStopped || it == QueenVoice.FinishedStopped })
    }
}
