package com.hereliesaz.geministrator.template

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.launchDisputeTestSwarm
import com.hereliesaz.geministrator.launchTrainingSwarm
import com.hereliesaz.geministrator.queen.Dispute
import com.hereliesaz.geministrator.queen.DisputeOption
import com.hereliesaz.geministrator.queen.InvestigationKind
import com.hereliesaz.geministrator.queen.InvestigationRequest
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import com.hereliesaz.geministrator.queen.DisputeModelSource
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.ApplicationRuntime
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** The roles a run is made with use the keeper's selected generation, and fall back to the generic parent. */
class RoleResolutionTest {
    private val planner = BuiltInRoles.Planner
    private val worker = BuiltInRoles.Worker

    private fun revision(role: com.hereliesaz.geministrator.domain.RoleDefinition, version: Int, wording: String, status: TemplateStatus = TemplateStatus.Approved, at: Long = 10) =
        RoleTemplates.base(role).let { base ->
            TemplateRevision(
                kind = TemplateKind.Role, templateId = role.id.value, version = version, parentVersion = 1, generation = 1,
                mutation = setOf(TunableField.Wording), body = base.body.copy(wording = wording, budgetTokens = 5_000L), locked = base.locked,
                before = role.instructions, after = wording, fitness = "f", proposalId = "p$version", status = status, adoptedAtEpochMillis = at,
            )
        }

    @AfterTest
    fun reset() {
        DeviceTemplates.store = null
    }

    @Test
    fun aSelectedRevisionIsWhatTheRunUsesAndOtherRolesAreUntouched() {
        val resolved = RoleTemplates.resolveAll(listOf(planner, worker), listOf(revision(planner, 2, "Plan in five steps.")))
        assertEquals("Plan in five steps.", resolved[0].instructions)
        assertEquals(5_000L, resolved[0].tokenBudget)
        assertEquals(planner.capabilitiesRequired, resolved[0].capabilitiesRequired)
        assertEquals(planner.authorities, resolved[0].authorities)
        assertSame(worker, resolved[1])
    }

    @Test
    fun aRetiredOrCandidateRevisionFallsBackToTheGenericParent() {
        val retired = revision(planner, 2, "Retired.", status = TemplateStatus.Reverted)
        val candidate = revision(planner, 3, "Candidate.", status = TemplateStatus.Candidate)
        assertEquals(listOf(planner), RoleTemplates.resolveAll(listOf(planner), listOf(retired, candidate)))
    }

    @Test
    fun theLatestSelectionWinsAndAKeepersOwnEditStillWins() {
        val older = revision(planner, 2, "Older.", at = 10)
        val newer = revision(planner, 3, "Newer.", at = 20)
        assertEquals("Newer.", RoleTemplates.resolveAll(listOf(planner), listOf(older, newer)).single().instructions)
        val edited = planner.copy(instructions = "The keeper wrote this.")
        assertEquals(listOf(edited), RoleTemplates.resolveAll(listOf(edited), listOf(older, newer)))
    }

    @Test
    fun aRevisionWhoseLockedFieldsNoLongerMatchTheRoleIsNeverUsed() {
        val forged = revision(planner, 2, "Forged.").copy(locked = RoleTemplates.base(planner).locked + ("capabilities" to "ShellExecution"))
        assertEquals(listOf(planner), RoleTemplates.resolveAll(listOf(planner), listOf(forged)))
    }

    @Test
    fun launchRolesReadTheStoreAndNoRevisionsLeavesThemAsTheyAre() = runTest {
        val store = InMemoryTemplateStore()
        store.adopt(revision(planner, 2, "Plan in five steps."))
        DeviceTemplates.store = store
        assertEquals("Plan in five steps.", LaunchRoles.resolve(listOf(planner)).single().instructions)
        DeviceTemplates.store = InMemoryTemplateStore()
        assertEquals(listOf(planner), LaunchRoles.resolve(listOf(planner)))
    }

    @Test
    fun theQueensOwnCallsSpeakAsTheSelectedGenerationAndTheStoreIsNotRewritten() = runTest {
        val store = InMemoryTemplateStore()
        store.adopt(revision(planner, 2, "Plan in five steps."))
        DeviceTemplates.store = store
        val scope = CoroutineScope(SupervisorJob())
        val persistence = InMemoryWorkflowPersistence()
        val runtime = ApplicationRuntime.create(providers = emptyList(), scope = scope, persistence = persistence)
        try {
            var heard: List<RoleDefinition> = emptyList()
            runtime.disputeModelSource = DisputeModelSource { roles -> heard = roles; null }
            runtime.trainingModels()
            assertEquals("Plan in five steps.", heard.single { it.id == planner.id }.instructions)
            assertTrue(persistence.roles.all().none { it.instructions == "Plan in five steps." })
        } finally {
            runtime.close()
            scope.cancel()
        }
    }

    @Test
    fun trainingAndDisputeSwarmsUseTheSelectedGenerationAndTheStoredRolesStay() = runTest {
        val store = InMemoryTemplateStore()
        store.adopt(revision(planner, 2, "Plan in five steps."))
        DeviceTemplates.store = store
        val scope = CoroutineScope(SupervisorJob())
        val persistence = InMemoryWorkflowPersistence()
        val projectId = ProjectId("p")
        persistence.projects.put(Project(projectId, "P", createdAtEpochMillis = 1, updatedAtEpochMillis = 1))
        persistence.runs.put(
            WorkflowRun(
                id = WorkflowRunId("source"), projectId = projectId, workflowDefinitionId = WorkflowDefinitionId("d"), objective = "o",
                status = WorkflowRunStatus.Completed, taskRuns = emptyMap(), createdAtEpochMillis = 1, updatedAtEpochMillis = 1,
            ),
        )
        val runtime = ApplicationRuntime.create(providers = emptyList(), scope = scope, persistence = persistence)
        try {
            val dispute = Dispute("Which?", listOf(DisputeOption("a", "One", safe = true), DisputeOption("b", "Two", safe = true)), emptyMap())
            val tested = runtime.launchDisputeTestSwarm("source", dispute, InvestigationRequest(InvestigationKind.Test, "speed", listOf("a", "b")))
            val trained = runtime.launchTrainingSwarm("source", "release notes", planner.id.value)
            listOf(tested, trained).forEach { id ->
                val run = checkNotNull(persistence.runs.get(WorkflowRunId(checkNotNull(id))))
                assertEquals("Plan in five steps.", run.roleSnapshot.single { it.id == planner.id }.instructions)
            }
            assertEquals(planner.instructions, persistence.roles.get(planner.id)?.instructions)
        } finally {
            runtime.close()
            scope.cancel()
        }
    }
}
