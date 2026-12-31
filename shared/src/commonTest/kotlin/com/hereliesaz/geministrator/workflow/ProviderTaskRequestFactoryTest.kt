package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.ArtifactId
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.ArtifactRef
import com.hereliesaz.geministrator.domain.PayloadRedactionPolicy
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.providers.situation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderTaskRequestFactoryTest {
    private fun step(id: String, role: String?, vararg after: String, held: Boolean = false) = TaskDefinition(
        id = TaskDefinitionId(id), name = id, objective = id, roleId = role?.let(::RoleDefinitionId),
        dependsOn = after.map(::TaskDefinitionId).toSet(), holdOutput = held,
    )

    private fun upstreamOf(target: String, commits: Map<String, String>, vararg steps: TaskDefinition): String? {
        val definition = WorkflowDefinition(id = WorkflowDefinitionId("definition"), name = "Definition", tasks = steps.toList())
        val run = WorkflowRun(
            id = WorkflowRunId("run"), projectId = ProjectId("project"), workflowDefinitionId = definition.id, objective = "o",
            status = WorkflowRunStatus.Running, createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L,
            taskRuns = steps.associate { step ->
                val runId = TaskRunId("${step.id.value}-run")
                step.id to TaskRun(
                    id = runId, taskDefinitionId = step.id, status = TaskRunStatus.Completed, assignedRoleId = step.roleId,
                    artifacts = commits[step.id.value]?.let {
                        listOf(ArtifactRef(id = ArtifactId("a-${step.id.value}"), kind = ArtifactKind.CodeChange, taskRunId = runId, label = "change",
                            textContent = "diff", metadata = mapOf("headCommit" to it), createdAtEpochMillis = 1L))
                    }.orEmpty(),
                )
            },
        )
        return upstreamCommitOf(definition, run, steps.single { it.id.value == target })
    }

    @Test
    fun aStepBuildsOnTheNearestFinishedCommitThroughAReviewAndAnApproval() {
        val chain = arrayOf(step("build", "dev"), step("review", "critic", "build"), step("approve", null, "review"), step("more", "dev", "approve"))
        assertEquals("aaaaaaa", upstreamOf("more", mapOf("build" to "aaaaaaa"), *chain))
        assertEquals("bbbbbbb", upstreamOf("more", mapOf("build" to "aaaaaaa", "review" to "bbbbbbb"), *chain))
        assertEquals(null, upstreamOf("more", emptyMap(), *chain))
        assertEquals(null, upstreamOf("build", mapOf("build" to "aaaaaaa"), *chain), "a step never builds on its own turned-back attempt")
    }

    @Test
    fun betweenEquallyNearWorkASpecialistGoesOnFromItsOwn() {
        val steps = arrayOf(step("mine", "dev"), step("theirs", "docs"), step("next", "dev", "mine", "theirs"))
        assertEquals("aaaaaaa", upstreamOf("next", mapOf("mine" to "aaaaaaa", "theirs" to "bbbbbbb"), *steps))
        val held = arrayOf(step("mine", "dev", held = true), step("theirs", "docs"), step("next", "dev", "mine", "theirs"))
        assertEquals("bbbbbbb", upstreamOf("next", mapOf("mine" to "aaaaaaa", "theirs" to "bbbbbbb"), *held), "held output is not built on")
    }

    @Test
    fun aStepIsSentItsSituationWithWhoSaidWhatAndWhatWaits() {
        val architect = RoleDefinition(id = RoleDefinitionId("architect"), name = "Architect", description = "d", instructions = "")
        val definition = WorkflowDefinition(
            id = WorkflowDefinitionId("definition"),
            name = "Definition",
            tasks = listOf(
                TaskDefinition(id = TaskDefinitionId("design"), name = "Design", objective = "Lay it out", roleId = architect.id),
                TaskDefinition(
                    id = TaskDefinitionId("build"),
                    name = "Build",
                    objective = "Build it",
                    roleId = architect.id,
                    dependsOn = setOf(TaskDefinitionId("design")),
                ),
                TaskDefinition(
                    id = TaskDefinitionId("check"),
                    name = "Check",
                    objective = "Say what does not hold.",
                    roleId = architect.id,
                    dependsOn = setOf(TaskDefinitionId("build")),
                ),
            ),
        )
        val said = ArtifactRef(
            id = ArtifactId("plan"),
            kind = ArtifactKind.CodeChange,
            taskRunId = TaskRunId("design-run"),
            label = "The layout",
            textContent = "two modules",
            createdAtEpochMillis = 1L,
        )
        val designRun = TaskRun(TaskRunId("design-run"), TaskDefinitionId("design"), TaskRunStatus.Completed, assignedRoleId = architect.id, artifacts = listOf(said))
        val buildRun = TaskRun(TaskRunId("build-run"), TaskDefinitionId("build"), TaskRunStatus.Ready, assignedRoleId = architect.id)
        val run = WorkflowRun(
            id = WorkflowRunId("run"),
            projectId = ProjectId("project"),
            workflowDefinitionId = definition.id,
            objective = "Ship",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(TaskDefinitionId("design") to designRun, TaskDefinitionId("build") to buildRun),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
            roleSnapshot = listOf(architect),
        )

        val request = buildProviderTaskRequest(
            project = Project(id = run.projectId, name = "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L),
            definition = definition,
            run = run,
            task = definition.tasks[1],
            taskRun = buildRun,
            role = architect,
        )

        val situation = requireNotNull(request.situation())
        assertTrue("- Check (Architect): Say what does not hold." in situation, situation)
        assertTrue("#1 by Architect, step \"Design\": The layout" in situation, situation)
        assertTrue("Permitted: no repository comes with this task." in situation, situation)
        // It is prompt context, never the role's instructions, which are read for secrets the task names.
        assertFalse("The layout" in request.roleInstructions)
    }

    @Test
    fun providerRequestIncludesResolvedRoleSurfaces() {
        val role = RoleDefinition(
            id = RoleDefinitionId("data-role"),
            name = "Data role",
            description = "Reads attached data",
            instructions = "Use the attached customer data.",
        )
        val taskId = TaskDefinitionId("target")
        val definition = WorkflowDefinition(
            id = WorkflowDefinitionId("definition"),
            name = "Definition",
            tasks = listOf(
                TaskDefinition(
                    id = taskId,
                    name = "Analyze",
                    objective = "Analyze customers",
                    roleId = role.id,
                ),
            ),
        )
        val taskRun = TaskRun(
            id = TaskRunId("target-run"),
            taskDefinitionId = taskId,
            status = TaskRunStatus.Ready,
            assignedRoleId = role.id,
        )
        val run = WorkflowRun(
            id = WorkflowRunId("run"),
            projectId = ProjectId("project"),
            workflowDefinitionId = definition.id,
            objective = "Analyze",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(taskId to taskRun),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
            parentWorkflowRunIds = listOf(WorkflowRunId("earlier-a"), WorkflowRunId("earlier-b")),
        )
        val surfaces = listOf(
            AiveRoleSurfaceEnvelope(
                alias = "customers",
                kind = "spreadsheet",
                writable = false,
                table = AiveSurfaceTable(
                    columns = listOf("name"),
                    rows = listOf(mapOf("name" to "Ada")),
                ),
            ),
        )

        val request = buildProviderTaskRequest(
            project = Project(
                id = run.projectId,
                name = "Project",
                createdAtEpochMillis = 1L,
                updatedAtEpochMillis = 1L,
            ),
            definition = definition,
            run = run,
            task = definition.tasks.single(),
            taskRun = taskRun,
            role = role,
            resolvedSurfaces = surfaces,
        )

        val block = request.promptContext.dynamicContext.single { it.label == "Attached role surfaces" }
        assertTrue(block.content.contains("\"customers\""))
        assertTrue(block.content.contains("\"Ada\""))
        // A merged run's parents reach memory through the orchestration context.
        assertEquals(listOf(WorkflowRunId("earlier-a"), WorkflowRunId("earlier-b")), request.orchestrationContext.parentWorkflowRunIds)
    }

    @Test
    fun providerRequestAppliesRedactionToResumeAndPromptContext() {
        val dependencyId = TaskDefinitionId("dependency")
        val targetId = TaskDefinitionId("target")
        val role = RoleDefinition(
            id = RoleDefinitionId("secret-role"),
            name = "Secret role",
            description = "test",
            instructions = "TOP SECRET ROLE INSTRUCTIONS",
        )
        val blockedArtifact = ArtifactRef(
            id = ArtifactId("blocked"),
            kind = ArtifactKind.Review,
            taskRunId = TaskRunId("dependency-run"),
            label = "Sensitive review",
            textContent = "do not send",
            createdAtEpochMillis = 1L,
        )
        val allowedArtifact = ArtifactRef(
            id = ArtifactId("allowed"),
            kind = ArtifactKind.CodeChange,
            taskRunId = TaskRunId("dependency-run"),
            label = "Allowed change",
            textContent = "safe",
            createdAtEpochMillis = 1L,
        )
        val definition = WorkflowDefinition(
            id = WorkflowDefinitionId("definition"),
            name = "Definition",
            tasks = listOf(
                TaskDefinition(
                    id = dependencyId,
                    name = "TOP SECRET DEPENDENCY NAME",
                    objective = "Dependency",
                    roleId = role.id,
                ),
                TaskDefinition(
                    id = targetId,
                    name = "TOP SECRET TARGET NAME",
                    objective = "TOP SECRET TASK OBJECTIVE",
                    roleId = role.id,
                    dependsOn = setOf(dependencyId),
                ),
            ),
            payloadRedactionPolicy = PayloadRedactionPolicy(
                excludedArtifactKinds = setOf(ArtifactKind.Review),
                redactObjective = true,
                redactRoleInstructions = true,
            ),
        )
        val dependencyRun = TaskRun(
            id = TaskRunId("dependency-run"),
            taskDefinitionId = dependencyId,
            status = TaskRunStatus.Completed,
            assignedRoleId = role.id,
            artifacts = listOf(blockedArtifact, allowedArtifact),
        )
        val targetRun = TaskRun(
            id = TaskRunId("target-run"),
            taskDefinitionId = targetId,
            status = TaskRunStatus.Running,
            assignedRoleId = role.id,
        )
        val run = WorkflowRun(
            id = WorkflowRunId("run"),
            projectId = ProjectId("project"),
            workflowDefinitionId = definition.id,
            objective = "TOP SECRET WORKFLOW OBJECTIVE",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(dependencyId to dependencyRun, targetId to targetRun),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        )

        val utilities = RecordingLocalOrchestrationUtilities()
        val request = buildProviderTaskRequest(
            project = Project(
                id = run.projectId,
                name = "Project",
                createdAtEpochMillis = 1L,
                updatedAtEpochMillis = 1L,
            ),
            definition = definition,
            run = run,
            task = definition.tasks.last(),
            taskRun = targetRun,
            role = role,
            orchestrationUtilities = utilities,
        )

        assertEquals("[redacted]", request.objective)
        assertFalse(request.roleInstructions.contains(role.instructions))
        assertEquals(listOf(allowedArtifact), request.contextArtifacts)
        // What was said is numbered with who said it; a redacted run names no step, and an excluded kind is not told at all.
        val situation = requireNotNull(request.situation())
        assertTrue("#1 by Secret role: Allowed change" in situation, situation)
        assertFalse("Sensitive review" in situation, situation)
        assertTrue("say which, by its number" in situation, situation)
        val promptText = (request.promptContext.stablePrefix + request.promptContext.dynamicContext)
            .joinToString("\n") { it.content }
        assertFalse(promptText.contains("TOP SECRET"))
        assertTrue(promptText.contains("[redacted]"))
        assertTrue(request.promptContext.dynamicContext.any { it.label == "Execution state" })
        assertTrue(request.promptContext.dynamicContext.any { it.label == "Handoff" })
        assertTrue(request.promptContext.dynamicContext.any { it.label == "Local control assessment" })
        assertTrue(request.promptContext.dynamicContext.any { it.label == "Verification plan" })
        assertEquals(1, utilities.executionSummaryCalls)
        assertEquals(1, utilities.handoffCalls)
        assertEquals(1, utilities.completionCalls)
        assertEquals(1, utilities.escalationCalls)
        assertEquals(1, utilities.verificationPlanningCalls)
    }
}
