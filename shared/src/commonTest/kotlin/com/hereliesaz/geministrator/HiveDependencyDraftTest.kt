package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.AuthoredWorkflowStore
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.StepEffect
import com.hereliesaz.geministrator.domain.TaskCondition
import com.hereliesaz.geministrator.domain.TaskContract
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TemplateRef
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.workflow.WorkflowValidationError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HiveDependencyDraftTest {
    private val drafter = step("drafter")
    private val reviewer = step("reviewer")
    private val original = workflow(drafter, reviewer)

    @Test
    fun previewDoesNotChangeTheDraftAndUndoRestoresEachChange() {
        val draft = HiveDependencyDraft(original)
        val preview = assertIs<HiveStrandChange.Valid>(draft.preview(reviewer.id, drafter.id, add = true))
        assertEquals(setOf(drafter.id), preview.definition.tasks.last().dependsOn)
        assertEquals(original, draft.definition)
        assertFalse(draft.canUndo)

        assertIs<HiveStrandChange.Valid>(draft.apply(reviewer.id, drafter.id, add = true))
        val linked = draft.definition
        val projected = draftStrands(linked, setOf(drafter.id.value, reviewer.id.value)).single()
        assertEquals(drafter.id.value, projected.from)
        assertEquals(reviewer.id.value, projected.to)
        assertFalse(projected.active)

        assertIs<HiveStrandChange.Valid>(draft.apply(reviewer.id, drafter.id, add = false))
        assertEquals(original, draft.definition)
        draft.undo()
        assertEquals(linked, draft.definition)
        draft.undo()
        assertEquals(original, draft.definition)
        assertTrue(original.tasks.last().dependsOn.isEmpty())
    }

    @Test
    fun circularAndDuplicateChangesDoNotReplaceValidDraft() {
        val draft = HiveDependencyDraft(original)
        draft.apply(reviewer.id, drafter.id, add = true)
        val valid = draft.definition
        val rejected = assertIs<HiveStrandChange.Invalid>(draft.apply(drafter.id, reviewer.id, add = true))
        assertIs<WorkflowValidationError.Cycle>(rejected.error)
        assertIs<WorkflowValidationError.SelfDependency>(
            assertIs<HiveStrandChange.Invalid>(draft.preview(drafter.id, drafter.id, add = true)).error,
        )
        assertIs<HiveStrandChange.Unavailable>(draft.apply(reviewer.id, drafter.id, add = true))
        assertEquals(valid, draft.definition)
    }

    @Test
    fun approvalAndBoundInputSurviveRemovalAttempts() {
        val approval = step("approval").copy(roleId = null, executor = TaskExecutor.HumanApproval())
        val approved = drafter.copy(dependsOn = setOf(approval.id))
        val effect = reviewer.copy(
            dependsOn = setOf(approved.id),
            contract = TaskContract(TemplateRef("effect", 1), effects = setOf(StepEffect.MutatesConnectedSource)),
        )
        val guarded = HiveDependencyDraft(workflow(approval, approved, effect))
        assertIs<WorkflowValidationError.MissingStepApproval>(
            assertIs<HiveStrandChange.Invalid>(guarded.apply(effect.id, approved.id, add = false)).error,
        )
        assertIs<HiveStrandChange.Unavailable>(guarded.apply(approved.id, approval.id, add = false))
        assertFalse(guarded.canUndo)

        val bound = reviewer.copy(dependsOn = setOf(drafter.id),
            contract = TaskContract(TemplateRef("review", 1), inputs = mapOf("draft" to "@drafter.output")))
        val withInput = HiveDependencyDraft(workflow(drafter, bound))
        assertIs<WorkflowValidationError.UnboundContractInput>(
            assertIs<HiveStrandChange.Invalid>(withInput.apply(bound.id, drafter.id, add = false)).error,
        )
        assertEquals(bound, withInput.definition.tasks.last())
    }

    @Test
    fun conditionalSchedulingIsNotSilentlyRewritten() {
        val conditional = reviewer.copy(condition = TaskCondition.OnAnyOutcome(drafter.id))
        val draft = HiveDependencyDraft(workflow(drafter, conditional))
        val result = assertIs<HiveStrandChange.Invalid>(draft.apply(drafter.id, reviewer.id, add = true))
        assertIs<WorkflowValidationError.Cycle>(result.error)
        assertEquals(conditional, draft.definition.tasks.last())
    }

    @Test
    fun forkPersistsExactGraphUnderFreshIdWithoutLaunchingOrEditingLive() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        persistence.definitions.put(original)
        val authored = object : AuthoredWorkflowStore {
            private val ids = mutableSetOf<WorkflowDefinitionId>()
            override suspend fun all() = ids.toSet()
            override suspend fun add(id: WorkflowDefinitionId) { ids += id }
            override suspend fun remove(id: WorkflowDefinitionId) { ids -= id }
        }
        val host = WorkflowLibraryHost(
            persistence, null, authored,
            launchWorkflow = { _, _, _, _ -> error("must not launch") },
            onPackagesChanged = {},
            onDefinitionSaved = { error("must not update live runs") },
        )
        val draft = HiveDependencyDraft(original)
        draft.apply(reviewer.id, drafter.id, add = true)
        val saved = host.forkAuthored(draft.definition, "My copy")

        assertNotEquals(original.id, saved.id)
        assertEquals(draft.definition.copy(id = saved.id, name = "My copy"), saved)
        assertEquals(original, persistence.definitions.get(original.id))
        assertEquals(saved, persistence.definitions.get(saved.id))
        assertEquals(setOf(saved.id), authored.all())
    }

    private fun step(id: String) = TaskDefinition(TaskDefinitionId(id), id, id, BuiltInRoles.Worker.id)

    private fun workflow(vararg tasks: TaskDefinition) =
        WorkflowDefinition(WorkflowDefinitionId("original"), "Original", tasks = tasks.toList())
}
