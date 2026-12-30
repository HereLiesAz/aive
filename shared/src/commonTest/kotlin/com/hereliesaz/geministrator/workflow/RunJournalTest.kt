package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.events.AgentAssigned
import com.hereliesaz.geministrator.events.ArtifactCreated
import com.hereliesaz.geministrator.events.ExecutorAssigned
import com.hereliesaz.geministrator.events.ExternalRunCancelFailed
import com.hereliesaz.geministrator.events.HumanDecisionRequired
import com.hereliesaz.geministrator.events.ProviderUsageRecorded
import com.hereliesaz.geministrator.events.TaskEscalated
import com.hereliesaz.geministrator.events.TaskFailed
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.VerificationFailed
import com.hereliesaz.geministrator.events.WorkflowFailed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The machine's journal entries become the events the Kotlin loop writes (docs/RUST-ENGINE-RUNLOOP.md, default 43). */
class RunJournalTest {
    private val run = WorkflowRunId("r")
    private val a = TaskDefinitionId("a")
    private val handle = ManagedSessionHandle(TaskRunId("tr"), AgentProviderId("p"), ProviderRunId("pr"))
    private val usage = ManagedSessionUsage(inputTokens = 3, outputTokens = 4, tokensAvoided = 9, model = "m")
    private val artifact = ArtifactRef(ArtifactId("art"), ArtifactKind.Requirement, TaskRunId("tr"), "label", textContent = "t", createdAtEpochMillis = 1)

    private val source = object : RunJournalSource {
        override fun executorOf(taskId: TaskDefinitionId): TaskExecutor = TaskExecutor.HumanApproval("Sign off")
        override fun responsibilityRoleOf(taskId: TaskDefinitionId) = RoleDefinitionId("resp")
        override fun handleOf(taskId: TaskDefinitionId) = handle
        override fun usageOf(taskId: TaskDefinitionId, report: RunUsageReport) = usage
        override fun artifactOf(taskId: TaskDefinitionId, artifactId: String) = artifact.takeIf { it.id.value == artifactId }
        override fun outcomeUncertainReason(taskId: TaskDefinitionId) = "Outcome unknown"
    }

    private fun event(entry: RunJournalEntry) = journalEvent(entry, run, source, 7)

    @Test fun aStartIsThreeEventsWithTheActingRoleTheExecutorAndTheAttempt() {
        assertEquals(AgentAssigned(run, a, RoleDefinitionId("coder"), 7), event(RunJournalEntry.AgentAssigned(a, RoleDefinitionId("coder"))))
        assertEquals(
            ExecutorAssigned(run, a, TaskExecutor.HumanApproval("Sign off"), RoleDefinitionId("resp"), 7),
            event(RunJournalEntry.ExecutorAssigned(a)),
        )
        assertEquals(TaskStarted(run, a, 2, 7), event(RunJournalEntry.TaskStarted(a, 2)))
    }

    @Test fun aHumanDecisionIsWordedByItsCause() {
        assertEquals(HumanDecisionRequired(run, a, "Sign off", 7), event(RunJournalEntry.HumanDecisionRequired(a, RunDecision.HumanApproval)))
        assertEquals(HumanDecisionRequired(run, a, "Plan approval", 7), event(RunJournalEntry.HumanDecisionRequired(a, RunDecision.PlanGate)))
        assertEquals(
            HumanDecisionRequired(run, a, "Outcome unknown", 7),
            event(RunJournalEntry.HumanDecisionRequired(a, RunDecision.Escalated(RunEscalation.OutcomeUncertain))),
        )
        assertEquals(
            HumanDecisionRequired(run, a, "too slow", 7),
            event(RunJournalEntry.HumanDecisionRequired(a, RunDecision.Escalated(RunEscalation.Given("too slow")))),
        )
        assertEquals(TaskEscalated(run, a, "too slow", occurredAtEpochMillis = 7), event(RunJournalEntry.TaskEscalated(a, RunEscalation.Given("too slow"))))
    }

    @Test fun aRejectedEscalationFailsTheTaskAndTheRun() {
        assertEquals(TaskFailed(run, a, "Escalation rejected", 7), event(RunJournalEntry.TaskFailed(a)))
        assertEquals(WorkflowFailed(run, "Escalation rejected", 7), event(RunJournalEntry.WorkflowFailed))
    }

    @Test fun usageIsRecordedWithTheHandleAndAStoppedSessionSavedNothing() {
        val observed = event(RunJournalEntry.ProviderUsageRecorded(a, RunUsageReport.Observed)) as ProviderUsageRecorded
        assertEquals(AgentProviderId("p"), observed.providerId)
        assertEquals(ProviderRunId("pr"), observed.providerRunId)
        assertEquals(9, observed.tokensAvoided)
        val stopped = event(RunJournalEntry.ProviderUsageRecorded(a, RunUsageReport.Stopped)) as ProviderUsageRecorded
        assertEquals(0, stopped.tokensAvoided)
        assertEquals(3L, stopped.inputTokens)
    }

    @Test fun theRestKeepsItsFields() {
        assertEquals(ArtifactCreated(run, a, artifact, 7), event(RunJournalEntry.ArtifactCreated(a, "art")))
        assertNull(event(RunJournalEntry.ArtifactCreated(a, "gone")))
        assertEquals(VerificationFailed(run, a, "no good", 7), event(RunJournalEntry.VerificationFailed(a, "no good")))
        assertEquals(
            ExternalRunCancelFailed(run, a, "pr", "refused", 7),
            event(RunJournalEntry.ExternalRunCancelFailed(a, runId = "pr", reason = "refused")),
        )
    }
}
