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

class HiveStructureEditsTest {
    private val worker = BuiltInRoles.Worker
    private fun step(id: String, vararg deps: String) =
        TaskDefinition(TaskDefinitionId(id), id, id, worker.id, dependsOn = deps.map(::TaskDefinitionId).toSet())
    private fun hive(vararg tasks: TaskDefinition) = WorkflowDefinition(WorkflowDefinitionId("h"), "H", tasks = tasks.toList())
    private val chain = hive(step("a"), step("b", "a"), step("c", "b"))

    @Test
    fun renameChangesOnlyTheNameAndRefusesBlankOrUnchanged() {
        val renamed = assertIs<HiveEdit.Valid>(HiveStructureEdits.rename(chain, TaskDefinitionId("b"), "  Review  "))
        assertEquals("Review", renamed.definition.tasks[1].name)
        assertEquals(chain.tasks.map { it.dependsOn }, renamed.definition.tasks.map { it.dependsOn })
        assertIs<HiveEdit.Refused>(HiveStructureEdits.rename(chain, TaskDefinitionId("b"), "   "))
        assertIs<HiveEdit.Refused>(HiveStructureEdits.rename(chain, TaskDefinitionId("b"), "b"))
        assertIs<HiveEdit.Refused>(HiveStructureEdits.rename(chain, TaskDefinitionId("zzz"), "x"))
    }

    @Test
    fun aStepsJobAndRoleAreChangedWithoutTouchingWhatItWaitsForOrWhereItRuns() {
        val b = TaskDefinitionId("b")
        val job = (HiveStructureEdits.job(chain, b, "  Check every link  ", listOf("No dead link", " ", "A list of what was checked")) as HiveEdit.Valid).definition.tasks[1]
        assertEquals("Check every link", job.objective)
        assertEquals(listOf("No dead link", "A list of what was checked"), job.acceptanceCriteria.map { it.description })
        assertEquals(chain.tasks[1].dependsOn, job.dependsOn)
        assertIs<HiveEdit.Refused>(HiveStructureEdits.job(chain, b, " ", emptyList()))

        val reviewer = BuiltInRoles.Antagonist
        val placed = hive(step("a"), step("b", "a").copy(executor = TaskExecutor.Distributed(TaskExecutor.RoleAgent(worker.id))))
        val recast = (HiveStructureEdits.recast(placed, b, reviewer, listOf(worker, reviewer)) as HiveEdit.Valid).definition.tasks[1]
        assertEquals(reviewer.id, recast.roleId)
        assertEquals(TaskExecutor.Distributed(TaskExecutor.RoleAgent(reviewer.id)), recast.executor)
        assertEquals(placed.tasks[1].dependsOn, recast.dependsOn)
        val script = hive(step("a").copy(executor = TaskExecutor.TestRunner("check")))
        assertIs<HiveEdit.Refused>(HiveStructureEdits.recast(script, TaskDefinitionId("a"), reviewer))
    }

    @Test
    fun duplicateMakesAFreshIdThatNothingWaitsOn() {
        val twice = (HiveStructureEdits.duplicate(chain, TaskDefinitionId("b")) as HiveEdit.Valid).definition
        val again = (HiveStructureEdits.duplicate(twice, TaskDefinitionId("b")) as HiveEdit.Valid).definition
        assertEquals(setOf("a", "b", "c", "b-copy", "b-copy-2"), again.tasks.map { it.id.value }.toSet())
        val copy = again.tasks.first { it.id.value == "b-copy" }
        assertEquals(setOf(TaskDefinitionId("a")), copy.dependsOn)
        assertTrue(again.tasks.none { t -> TaskDefinitionId("b-copy") in t.dependsOn })
    }

    @Test
    fun removalBridgesWhatWaitedOnItAndRefusesWhatItCannotRepair() {
        val removed = (HiveStructureEdits.remove(chain, TaskDefinitionId("b")) as HiveEdit.Valid).definition
        assertEquals(listOf("a", "c"), removed.tasks.map { it.id.value })
        assertEquals(setOf(TaskDefinitionId("a")), removed.tasks.last().dependsOn)
        val byOutcome = hive(step("a"), step("b", "a").copy(condition = TaskCondition.OnFailure(TaskDefinitionId("a"))))
        assertIs<HiveEdit.Refused>(HiveStructureEdits.remove(byOutcome, TaskDefinitionId("a")))
        assertIs<HiveEdit.Refused>(HiveStructureEdits.remove(hive(step("only")), TaskDefinitionId("only")))
    }

    @Test
    fun removingAGateIsRefusedByTheRevisionGate() {
        val gated = hive(step("a").copy(approvalPolicy = com.hereliesaz.geministrator.domain.ApprovalPolicy.HumanApproval), step("b", "a"))
        assertIs<HiveEdit.Refused>(HiveStructureEdits.remove(gated, TaskDefinitionId("a")))
    }

    @Test
    fun addMakesAnAgentStepFromTheRoleAndRefusesUnknownWaitsAndTooMany() {
        val added = (HiveStructureEdits.add(chain, worker, "Check it", setOf(TaskDefinitionId("c"))) as HiveEdit.Valid).definition
        val made = added.tasks.last()
        assertEquals("check-it", made.id.value)
        assertEquals(worker.id, made.roleId)
        assertEquals(setOf(TaskDefinitionId("c")), made.dependsOn)
        assertIs<HiveEdit.Refused>(HiveStructureEdits.add(chain, worker, "X", setOf(TaskDefinitionId("nope"))))
        assertIs<HiveEdit.Refused>(HiveStructureEdits.add(chain, worker, " "))
        val full = hive(*(1..HiveStructureEdits.MAX_STEPS).map { step("s$it") }.toTypedArray())
        assertIs<HiveEdit.Refused>(HiveStructureEdits.add(full, worker, "One more"))
    }

    @Test
    fun theDraftKeepsEditsUndoableAndARefusedEditChangesNothing() {
        val draft = HiveDependencyDraft(chain)
        draft.edit { HiveStructureEdits.rename(it, TaskDefinitionId("a"), "First") }
        draft.edit { HiveStructureEdits.remove(it, TaskDefinitionId("b")) }
        assertEquals(2, draft.definition.tasks.size)
        val before = draft.definition
        assertIs<HiveEdit.Refused>(draft.edit { HiveStructureEdits.remove(it, TaskDefinitionId("zzz")) })
        assertEquals(before, draft.definition)
        draft.undo(); draft.undo()
        assertEquals(chain, draft.definition)
    }
}
