package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.events.ChainStatus
import com.hereliesaz.geministrator.events.ChainTip
import com.hereliesaz.geministrator.events.ProviderResponseRecorded
import com.hereliesaz.geministrator.events.ResponseRecordFault
import com.hereliesaz.geministrator.events.ResponseRecordMismatch
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.log.RunEventWords
import com.hereliesaz.geministrator.persistence.WorkflowEventRepository
import com.hereliesaz.geministrator.providers.ProviderArtifact
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The record of what providers answered: kept in the run's journal, checked on resume, and never a reason to refuse an answer. */
class ResponseDigestChainTest {
    private val run = WorkflowRunId("run-1")
    private val task = TaskDefinitionId("write")
    private val handle = ManagedSessionHandle(TaskRunId("task-run-1"), AgentProviderId("provider"), ProviderRunId("session-1"))

    private class Journal(val events: MutableList<WorkflowEvent> = mutableListOf()) : WorkflowEventRepository {
        override suspend fun append(event: WorkflowEvent) { events += event }
        override suspend fun forRun(workflowRunId: WorkflowRunId): List<WorkflowEvent> = events.filter { it.workflowRunId == workflowRunId }

        val answers get() = events.filterIsInstance<ProviderResponseRecorded>()
        val findings get() = events.filterIsInstance<ResponseRecordMismatch>()
    }

    private fun report(text: String) = ProviderArtifact(ArtifactKind.Research, "Report", textContent = text)

    private suspend fun Journal.session(resumed: Boolean, redelivers: Boolean = false) =
        ProviderResponseRecord(this) { 1L }.also { it.open(handle, run, task, resumed, redelivers) }

    private suspend fun ProviderResponseRecord.say(text: String) = record(handle, ResponseDigest.ofMessage(text), null)
    private suspend fun ProviderResponseRecord.deliver(text: String) = record(handle, ResponseDigest.of(report(text)), "Report")

    @Test
    fun aSessionsChainContinuesAcrossARestart(): Unit = runBlocking {
        val journal = Journal()
        journal.session(resumed = false).run { say("one"); say("two") }
        journal.session(resumed = true).say("three")

        assertEquals(listOf(1L, 2L, 3L), journal.answers.map { it.sequence })
        assertEquals(emptyList(), ResponseDigestChain.breaks(journal.answers))
        assertEquals(emptyList(), journal.findings)
    }

    @Test
    fun anEditedOrMissingAnswerBreaksTheChainWhereItStood(): Unit = runBlocking {
        val journal = Journal()
        journal.session(resumed = false).run { say("one"); say("two"); say("three") }
        val answers = journal.answers

        assertEquals(listOf(2L), ResponseDigestChain.breaks(answers.map { if (it.sequence == 2L) it.copy(payloadSha256 = "f".repeat(64)) else it }))
        assertEquals(listOf(3L), ResponseDigestChain.breaks(answers.filter { it.sequence != 2L }))
        assertEquals(emptyList(), ResponseDigestChain.breaks(answers.reversed()), "the order rows are read in is not the order they were said in")
    }

    @Test
    fun aBrokenRecordIsSaidOnceAndTheSessionGoesOn(): Unit = runBlocking {
        val journal = Journal()
        journal.session(resumed = false).run { say("one"); say("two") }
        val first = journal.events.indexOfFirst { it is ProviderResponseRecorded }
        journal.events[first] = (journal.events[first] as ProviderResponseRecorded).copy(payloadSha256 = "f".repeat(64))

        journal.session(resumed = true).say("three")
        journal.session(resumed = true)

        val finding = journal.findings.single()
        assertEquals(ResponseRecordFault.ChainBroken, finding.fault)
        assertNotNull(RunEventWords.wordsOf(finding), "the keeper is told in the chat")
        assertEquals(3, journal.answers.size)
    }

    @Test
    fun theSameWordsTwiceAreTwoAnswersAndNoFinding(): Unit = runBlocking {
        val journal = Journal()
        journal.session(resumed = false).run { say("done"); say("done") }

        assertEquals(2, journal.answers.size)
        assertEquals(emptyList(), journal.findings)
        assertNull(RunEventWords.wordsOf(journal.answers.first()), "an ordinary answer is bookkeeping")
    }

    @Test
    fun aProviderThatDeliversAgainAddsNothingUnlessItsAnswerChanged(): Unit = runBlocking {
        val journal = Journal()
        journal.session(resumed = false).deliver("the report")

        journal.session(resumed = true, redelivers = true).deliver("the report")
        assertEquals(1, journal.answers.size)
        assertEquals(emptyList(), journal.findings)

        journal.session(resumed = true, redelivers = true).deliver("another report")
        assertEquals(ResponseRecordFault.AnswerChanged, journal.findings.single().fault)
        assertEquals(2, journal.answers.size)
    }

    @Test
    fun aProviderThatWritesItsAnswerAnewIsNotAccused(): Unit = runBlocking {
        val journal = Journal()
        journal.session(resumed = false).deliver("first draft")
        journal.session(resumed = true).deliver("second draft")

        assertEquals(2, journal.answers.size)
        assertEquals(emptyList(), journal.findings)
    }

    @Test
    fun anArtifactOfTheRunHasTheDigestItArrivedWith() {
        val sent = report("the report")
        fun stored(text: String) = ArtifactRef(
            ArtifactId("a"), sent.kind, handle.taskRunId, sent.label, textContent = text,
            metadata = mapOf("added" to "later"), createdAtEpochMillis = 5L,
        )

        assertEquals(ResponseDigest.of(sent), ResponseDigest.of(stored("the report")))
        assertEquals(ResponseDigest.of(sent).artifactKey, ResponseDigest.of(stored("edited")).artifactKey)
        assertNotEquals(ResponseDigest.of(sent).payloadSha256, ResponseDigest.of(stored("edited")).payloadSha256)
        assertTrue(ResponseDigest.ofMessage("the report").payloadSha256 != ResponseDigest.of(sent).payloadSha256)
    }

    private fun storedRun(vararg artifacts: ArtifactRef) = WorkflowRun(
        id = run, projectId = ProjectId("project"), workflowDefinitionId = WorkflowDefinitionId("hive"), objective = "write",
        status = WorkflowRunStatus.Completed,
        taskRuns = mapOf(
            task to TaskRun(
                id = handle.taskRunId, taskDefinitionId = task, status = TaskRunStatus.Completed, assignedRoleId = null,
                artifacts = artifacts.toList(),
            ),
        ),
        createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
    )

    private fun storedReport(text: String, label: String = "Report") =
        ArtifactRef(ArtifactId("a-$label"), ArtifactKind.Research, handle.taskRunId, label, textContent = text, createdAtEpochMillis = 5L)

    @Test
    fun readingARunBackFindsAnAlteredArtifactAndAnAlteredJournalOnce(): Unit = runBlocking {
        val journal = Journal()
        journal.session(resumed = false).deliver("the report")
        // A run that is only read back has no open session.
        val reader = ProviderResponseRecord(journal) { 2L }

        reader.checkRun(storedRun(storedReport("the report"), storedReport("made by the app", "Note")), ChainStatus.Intact(1))
        assertEquals(emptyList(), journal.findings)

        val altered = ChainStatus.Altered(recorded = ChainTip(2, "a"), actual = ChainTip(1, "b"))
        repeat(2) { reader.checkRun(storedRun(storedReport("edited")), altered) }
        assertEquals(listOf(ResponseRecordFault.JournalAltered, ResponseRecordFault.ArtifactAltered), journal.findings.map { it.fault })
    }
}
