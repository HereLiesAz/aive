package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.azphalt.AuthoredWorkflowStore
import com.hereliesaz.geministrator.azphalt.WorkflowCompositionComponentKind
import com.hereliesaz.geministrator.distributed.slices
import com.hereliesaz.geministrator.domain.ApprovalPolicy
import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.events.TaskBecameReady
import com.hereliesaz.geministrator.events.TaskStarted
import com.hereliesaz.geministrator.events.WorkflowEvent
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.persistence.InMemoryWorkflowPersistence
import com.hereliesaz.geministrator.workflow.tickBeforeStart
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HiveCompositionsTest {
    private class Authored : AuthoredWorkflowStore {
        private val ids = mutableSetOf<WorkflowDefinitionId>()
        override suspend fun all() = ids.toSet()
        override suspend fun add(id: WorkflowDefinitionId) { ids += id }
        override suspend fun remove(id: WorkflowDefinitionId) { ids -= id }
    }

    private val worker = BuiltInRoles.Worker
    private val queen = BuiltInRoles.Orchestrator
    private fun id(value: String) = TaskDefinitionId(value)
    private fun step(name: String, vararg deps: String) =
        TaskDefinition(id(name), name, name, worker.id, dependsOn = deps.map(::TaskDefinitionId).toSet(), executor = TaskExecutor.RoleAgent(worker.id))
    private fun hive(name: String, vararg tasks: TaskDefinition) = WorkflowDefinition(WorkflowDefinitionId(name), name, tasks = tasks.toList())
    private val chain = hive("h", step("a"), step("b", "a"), step("c", "b"))
    private fun valid(edit: HiveEdit) = assertIs<HiveEdit.Valid>(edit).definition

    @Test
    fun aReadyStepWaitsForTheChosenOneAndAPostKeepsItsApprovalAheadOfIt() {
        val tests = valid(HiveCompositions.add(chain, TerrariumNewcomer.Step(TerrariumStep.Tests), id("c"), "Check it"))
        assertEquals("Check it", tests.tasks.last().name)
        assertEquals(setOf(id("c")), tests.tasks.last().dependsOn)

        val posted = valid(HiveCompositions.add(chain, TerrariumNewcomer.PostToChat, id("c"), "ignored"))
        val (approval, post) = posted.tasks.takeLast(2)
        assertIs<TaskExecutor.HumanApproval>(approval.executor)
        assertEquals(setOf(id("c")), approval.dependsOn)
        assertTrue(approval.id in post.dependsOn)
    }

    @Test
    fun takingOutSeveralRefusesTheWholeHiveAndAnApprovalStep() {
        assertEquals(listOf("c"), valid(HiveCompositions.takeOut(chain, setOf(id("a"), id("b")))).tasks.map { it.id.value })
        assertIs<HiveEdit.Refused>(HiveCompositions.takeOut(chain, setOf(id("a"), id("b"), id("c"))))
        val gated = hive("g", step("a").copy(approvalPolicy = ApprovalPolicy.HumanApproval), step("b", "a"))
        assertIs<HiveEdit.Refused>(HiveCompositions.takeOut(gated, setOf(id("a"))))
    }

    @Test
    fun aFoldedPairUnfoldsToTheSameOrder() {
        val fold = assertIs<HiveFold.Folded>(HiveCompositions.fold(chain, setOf(id("a"), id("b")), WorkflowDefinitionId("inside-1")))
        assertEquals(listOf(WorkflowDefinitionId("inside-1")), fold.parent.nestedHives())
        assertEquals(WorkflowDefinitionId("inside-1"), fold.inside.id)
        val nested = fold.parent.tasks.single { it.nestedHive() != null }
        val open = valid(HiveCompositions.replace(fold.parent, nested.id, fold.inside))
        val space = nested.id.value
        assertEquals(setOf("c", "$space.a", "$space.b"), open.tasks.map { it.id.value }.toSet())
        assertEquals(setOf(id("$space.b")), open.tasks.single { it.id.value == "c" }.dependsOn)
        assertIs<HiveFold.Refused>(HiveCompositions.fold(chain, setOf(id("a")), WorkflowDefinitionId("inside-2")))
    }

    @Test
    fun anotherHiveComesInAsOneStepOrAsItsOwnWithoutASecondQueen() {
        val ruled = hive("r", step("lead"), TaskDefinition(id("queen"), "Queen", "Rule", queen.id, executor = TaskExecutor.RoleAgent(queen.id)))
        val base = chain.copy(tasks = chain.tasks + TaskDefinition(id("mine"), "Queen", "Rule", queen.id, executor = TaskExecutor.RoleAgent(queen.id)))
        val one = valid(HiveCompositions.nest(base, ruled, id("c")))
        assertEquals(ruled.id, one.tasks.last().nestedHive())
        assertEquals(setOf(id("c")), one.tasks.last().dependsOn)
        val own = valid(HiveCompositions.inline(base, ruled, id("c")))
        assertEquals(base.tasks.size + 1, own.tasks.size)
        assertEquals(setOf(id("c")), own.tasks.last().dependsOn)
    }

    @Test
    fun aRoleStepCanBeGivenToAHiveAndTooManyStepsAreRefused() {
        val given = valid(HiveCompositions.replace(chain, id("b"), hive("pair", step("x"), step("y", "x"))))
        assertEquals(setOf(id("a")), given.tasks.single { it.id.value == "b.x" }.dependsOn)
        assertEquals(setOf(id("b.y")), given.tasks.single { it.id.value == "c" }.dependsOn)
        val full = hive("full", *(1..HiveStructureEdits.MAX_STEPS).map { step("s$it") }.toTypedArray())
        assertIs<HiveEdit.Refused>(HiveCompositions.inline(chain, full, null))
        assertIs<HiveEdit.Refused>(HiveCompositions.nest(full, chain, null))
    }

    @Test
    fun onlyALocalJavaScriptStepIsSplitAndOnePartIsTheWholeStepAgain() {
        val script = TaskExecutor.Script(ScriptLanguage.JavaScript, "return aive.slice;", ScriptRunner.LocalSandbox)
        val scripted = hive("s", step("a").copy(roleId = null, executor = script))
        val split = valid(HiveCompositions.split(scripted, id("a"), 3))
        assertEquals(3, split.tasks.single().slices())
        assertEquals(script, valid(HiveCompositions.split(split, id("a"), 1)).tasks.single().executor)
        assertIs<HiveEdit.Refused>(HiveCompositions.split(scripted, id("a"), 9))
        assertIs<HiveEdit.Refused>(HiveCompositions.split(chain, id("a"), 2))
    }

    @Test
    fun savingACopySavesTheHivesInsideItUnderIdsOfTheirOwn() = runTest {
        val persistence = InMemoryWorkflowPersistence()
        val stored = hive("stored", step("z"))
        persistence.definitions.put(stored)
        val authored = Authored()
        val host = WorkflowLibraryHost(persistence, null, authored, launchWorkflow = { _, _, _, _ -> error("must not launch") }, onPackagesChanged = {})
        val fold = assertIs<HiveFold.Folded>(HiveCompositions.fold(chain, setOf(id("a"), id("b")), WorkflowDefinitionId("inside-1")))
        val copy = valid(HiveCompositions.nest(fold.parent, stored, null))
        val known = mapOf(fold.inside.id to fold.inside, stored.id to stored)

        val saved = host.forkAuthored(copy, "Mine", HiveCompositions.inside(copy, known))

        assertNull(persistence.definitions.get(WorkflowDefinitionId("inside-1")))
        assertTrue(stored.id in saved.nestedHives())
        val inner = saved.nestedHives().single { it != stored.id }
        assertEquals(fold.inside.tasks, assertNotNull(persistence.definitions.get(inner)).tasks)
        assertEquals(setOf(saved.id, inner), authored.all())
    }

    @Test
    fun theHivesOfferedAreTheKeepersOwnAndRolesAreLeftToAddAStep() = runTest {
        val host = WorkflowLibraryHost(InMemoryWorkflowPersistence(), null, Authored(), launchWorkflow = { _, _, _, _ -> }, onPackagesChanged = {})
        val offered = host.components(listOf(chain))
        assertEquals(chain, offered.single { it.kind == WorkflowCompositionComponentKind.Workflow }.asHive())
        assertTrue(offered.filter { it.kind == WorkflowCompositionComponentKind.Role }.all { it.asHive() == null })
    }

    @Test
    fun aForkFromAStepStandsJustBeforeItStarted() {
        val run = WorkflowRunId("r")
        val events = listOf<WorkflowEvent>(TaskBecameReady(run, id("a"), 1L), TaskStarted(run, id("a"), 1, 2L), TaskBecameReady(run, id("b"), 3L), TaskStarted(run, id("b"), 1, 4L))
        assertEquals(3L, tickBeforeStart(events, id("b")))
        assertNull(tickBeforeStart(events, id("c")))
    }
}
