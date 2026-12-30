package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.Project
import com.hereliesaz.geministrator.domain.ProjectId
import com.hereliesaz.geministrator.domain.RoleDefinition
import com.hereliesaz.geministrator.domain.RoleDefinitionId
import com.hereliesaz.geministrator.domain.RoleSurface
import com.hereliesaz.geministrator.domain.ScriptLanguage
import com.hereliesaz.geministrator.domain.ScriptRunner
import com.hereliesaz.geministrator.domain.SpreadsheetSource
import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId
import com.hereliesaz.geministrator.domain.TaskExecutor
import com.hereliesaz.geministrator.domain.TaskRun
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.TaskRunStatus
import com.hereliesaz.geministrator.domain.WorkSlice
import com.hereliesaz.geministrator.domain.WorkflowDefinition
import com.hereliesaz.geministrator.domain.WorkflowDefinitionId
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.domain.WorkflowRunStatus
import com.hereliesaz.geministrator.mcp.ScriptBridge
import com.hereliesaz.geministrator.mcp.ScriptLimits
import com.hereliesaz.geministrator.mcp.ScriptRunResult
import com.hereliesaz.geministrator.mcp.ScriptSandboxRuntime
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import com.hereliesaz.geministrator.workflow.TaskExecutorContext
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Local JavaScript steps on the desktop: the real QuickJS sandbox, a real spreadsheet surface in a temp folder. */
class DesktopJavaScriptExecutorIntegrationTest {
    private lateinit var root: File
    private lateinit var surfaces: DesktopRoleSurfaceIntegration

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("aive-local-js-test").toFile()
        surfaces = DesktopRoleSurfaceIntegration(HttpClient(MockEngine { respond("", HttpStatusCode.OK) }), root)
    }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun script(source: String, runner: ScriptRunner = ScriptRunner.LocalSandbox, language: ScriptLanguage = ScriptLanguage.JavaScript) =
        TaskExecutor.Script(language, source, runner)

    private val people = RoleSurface.Spreadsheet(
        alias = "people",
        source = SpreadsheetSource.AppFile("people.csv"),
        writable = true,
    )

    private fun context(
        executor: TaskExecutor,
        surfaces: List<RoleSurface> = emptyList(),
        attempt: Int = 1,
    ): TaskExecutorContext {
        val taskId = TaskDefinitionId("task")
        val taskRunId = TaskRunId("task-run")
        val task = TaskDefinition(taskId, "Tally", "Tally the people", roleId = RoleDefinitionId("role"), executor = executor)
        val workflow = WorkflowDefinition(WorkflowDefinitionId("workflow"), "Workflow", tasks = listOf(task))
        val project = Project(ProjectId("project"), "Project", createdAtEpochMillis = 1L, updatedAtEpochMillis = 1L)
        val taskRun = TaskRun(taskRunId, taskId, TaskRunStatus.Running, assignedRoleId = RoleDefinitionId("role"), executor = executor, attempt = attempt)
        val run = WorkflowRun(
            id = WorkflowRunId("run"),
            projectId = project.id,
            workflowDefinitionId = workflow.id,
            objective = "Count",
            status = WorkflowRunStatus.Running,
            taskRuns = mapOf(taskId to taskRun),
            createdAtEpochMillis = 1L,
            updatedAtEpochMillis = 1L,
        )
        val role = RoleDefinition(RoleDefinitionId("role"), "Clerk", "Counts", "Count rows", surfaces = surfaces)
        return TaskExecutorContext(project, workflow, run, task, taskRun, executor, 42L, role)
    }

    private fun integration() = DesktopJavaScriptExecutorIntegration(RoleSurfaceRuntimeRegistry(listOf(surfaces)))

    @Test
    fun supportsOnlyLocalJavaScript() {
        val integration = integration()

        assertTrue(integration.supports(script("return 1;")))
        assertFalse(integration.supports(script("return 1;", language = ScriptLanguage.Python)))
        assertFalse(integration.supports(script("return 1;", runner = ScriptRunner.GitHubActions("w.yml"))))
        assertFalse(integration.supports(TaskExecutor.TestRunner("./gradlew test")))
        assertEquals("local-javascript", integration.orchestrationToolId)
    }

    @Test
    fun aPairedDeviceIsOfferedScriptsAndASliceReadsItsPart() = runBlocking<Unit> {
        assertTrue("script" in desktopDistributedExecutorKinds(emptyMap()))
        val whole = context(script("return aive.slice === null ? 'whole' : aive.slice.index + ' of ' + aive.slice.count;"))
        val part = integration().dispatch(whole.copy(slice = WorkSlice(1, 3)))
        assertEquals("\"1 of 3\"", part.artifacts.single().textContent)
        assertEquals("\"whole\"", integration().dispatch(whole).artifacts.single().textContent)
    }

    @Test
    fun aScriptWithNoReturnCompletesWithoutArtifacts() = runBlocking<Unit> {
        val result = integration().dispatch(context(script("const x = 1;")))

        assertEquals(TaskRunStatus.Completed, result.status)
        assertEquals("local-js:task-run:1", result.externalRunId)
        assertEquals(emptyList(), result.artifacts)
        assertEquals(1f, result.progress)
        assertEquals("Local JavaScript completed", result.progressMessage)
    }

    @Test
    fun theResultObjectBecomesMessageOutputAndArtifacts() = runBlocking<Unit> {
        val source = """
            return {
              status: 'completed',
              message: 'Counted ' + aive.taskName,
              output: 'attempt ' + aive.attempt,
              artifacts: [
                { label: 'Report', kind: 'report', textContent: '# done', mediaType: 'text/markdown', metadata: { rows: '3' } },
                { label: 'Elsewhere', kind: 'nonsense', uri: 'https://example.test/x' }
              ]
            };
        """.trimIndent()

        val result = integration().dispatch(context(script(source), attempt = 2))

        assertEquals(TaskRunStatus.Completed, result.status)
        assertEquals("Counted Tally", result.progressMessage)
        assertEquals("local-js:task-run:2", result.externalRunId)
        assertEquals(listOf("task-run:script:2:0", "task-run:script:2:1", "task-run:script:2:output"), result.artifacts.map { it.id.value })
        assertEquals(ArtifactKind.entries.firstOrNull { it.name.equals("report", true) } ?: ArtifactKind.CommandOutput, result.artifacts[0].kind)
        assertEquals("# done", result.artifacts[0].textContent)
        assertEquals(mapOf("rows" to "3"), result.artifacts[0].metadata)
        assertEquals(ArtifactKind.CommandOutput, result.artifacts[1].kind)
        assertEquals("https://example.test/x", result.artifacts[1].uri)
        assertEquals("attempt 2", result.artifacts[2].textContent)
        assertEquals(42L, result.artifacts[2].createdAtEpochMillis)
    }

    @Test
    fun aReturnedStringOrNumberIsTheOutputText() = runBlocking<Unit> {
        val result = integration().dispatch(context(script("return 'plain';")))

        assertEquals(TaskRunStatus.Completed, result.status)
        assertEquals("\"plain\"", result.artifacts.single().textContent)
    }

    @Test
    fun aFailedStatusFailsTheStepAndAppliesNoMutations() = runBlocking<Unit> {
        val source = """
            return { status: 'failed', message: 'nope',
              surfaceMutations: [{ alias: 'people', operation: 'AppendRows', rows: [{ id: '1' }] }] };
        """.trimIndent()

        val result = integration().dispatch(context(script(source), listOf(people)))

        assertEquals(TaskRunStatus.Failed, result.status)
        assertEquals("nope", result.progressMessage)
        assertNull(result.progress)
        assertFalse(File(root, "spreadsheets/people.csv").exists())
    }

    @Test
    fun aScriptSeesTheResolvedSurfacesInAFrozenEnvelope() = runBlocking<Unit> {
        File(root, "spreadsheets").mkdirs()
        File(root, "spreadsheets/people.csv").writeText("id,name\n1,Ada\n2,Grace\n")
        val source = """
            const s = aive.surfaces[0];
            let frozen = false;
            try { 'use strict'; aive.attempt = 99; } catch (e) { frozen = true; }
            return { output: s.alias + ':' + s.kind + ':' + s.table.rows.map(function (r) { return r.name; }).join('+') + ':' + aive.attempt + ':' + (typeof fetch) };
        """.trimIndent()

        val result = integration().dispatch(context(script(source), listOf(people)))

        assertEquals("people:spreadsheet:Ada+Grace:1:undefined", result.artifacts.single().textContent)
    }

    @Test
    fun surfaceMutationsAreAppliedOnceEvenIfTheStepIsDispatchedAgain() = runBlocking<Unit> {
        val source = """
            return { surfaceMutations: [
              { alias: 'people', operation: 'AppendRows', rows: [{ id: '1', name: 'Ada' }] },
              { alias: 'people', operation: 'AppendRows', rows: [{ id: '2', name: 'Grace' }] }
            ] };
        """.trimIndent()
        val integration = integration()
        val step = context(script(source), listOf(people))

        assertEquals(TaskRunStatus.Completed, integration.dispatch(step).status)
        assertEquals(TaskRunStatus.Completed, integration.dispatch(step).status)

        val rows = RoleSurfaceRuntimeRegistry(listOf(surfaces)).resolve(listOf(people)).single().table!!.rows
        assertEquals(listOf(mapOf("id" to "1", "name" to "Ada"), mapOf("id" to "2", "name" to "Grace")), rows)
    }

    @Test
    fun aMutationForAnUnknownSurfaceFailsTheDispatch() {
        val source = "return { surfaceMutations: [{ alias: 'ghost', operation: 'AppendRows', rows: [{ id: '1' }] }] };"

        val failure = assertFailsWith<IllegalArgumentException> {
            runBlocking { integration().dispatch(context(script(source), listOf(people))) }
        }

        assertTrue("unknown surface alias ghost" in failure.message.orEmpty())
    }

    @Test
    fun anArtifactWithNoContentFailsTheDispatch() {
        val source = "return { artifacts: [{ label: 'Empty' }] };"

        assertFailsWith<IllegalArgumentException> { runBlocking { integration().dispatch(context(script(source))) } }
    }

    @Test
    fun aScriptThatThrowsFailsTheDispatchWithItsMessage() {
        val failure = assertFailsWith<IllegalStateException> {
            runBlocking { integration().dispatch(context(script("throw new Error('boom');"))) }
        }

        assertTrue("Local JavaScript failed" in failure.message.orEmpty())
        assertTrue("boom" in failure.message.orEmpty())
    }

    @Test
    fun aPromiseIsRefusedBecauseTheSandboxIsSynchronous() {
        val failure = assertFailsWith<IllegalStateException> {
            runBlocking { integration().dispatch(context(script("return Promise.resolve({ status: 'completed' });"))) }
        }

        assertTrue("promise" in failure.message.orEmpty())
    }

    @Test
    fun aRunawayScriptIsStoppedByTheTimeLimit() {
        val sandbox = com.hereliesaz.geministrator.mcp.QuickJsScriptSandbox()
        val integration = DesktopJavaScriptExecutorIntegration(
            sandbox = sandbox,
            limits = ScriptLimits(guestTimeMillis = 500, totalTimeMillis = 2_000),
        )

        val failure = assertFailsWith<IllegalStateException> {
            runBlocking { integration.dispatch(context(script("while (true) {}"))) }
        }

        assertTrue("Local JavaScript failed" in failure.message.orEmpty())
    }

    @Test
    fun theSandboxIsGivenTheAndroidThirtySecondLimitAndAnEmptyToolBridge() = runBlocking<Unit> {
        var seenLimits: ScriptLimits? = null
        var seenTools: List<String>? = null
        val recording = object : ScriptSandboxRuntime {
            override val description = "recording"
            override suspend fun run(script: String, limits: ScriptLimits, bridge: ScriptBridge): ScriptRunResult {
                seenLimits = limits
                seenTools = bridge.toolNames
                return ScriptRunResult.Completed("""{"status":"completed","output":"ok"}""")
            }
        }

        val result = DesktopJavaScriptExecutorIntegration(sandbox = recording).dispatch(context(script("return 1;")))

        assertEquals("ok", result.artifacts.single().textContent)
        assertEquals(30_000L, seenLimits!!.totalTimeMillis)
        assertEquals(30_000L, seenLimits!!.guestTimeMillis)
        assertEquals(emptyList(), seenTools)
    }

    @Test
    fun aDispatchWithAnotherExecutorIsRefused() {
        assertFailsWith<IllegalStateException> {
            runBlocking { integration().dispatch(context(TaskExecutor.TestRunner("./gradlew test"))) }
        }
        assertFailsWith<IllegalArgumentException> {
            runBlocking { integration().dispatch(context(script("return 1;", language = ScriptLanguage.Python))) }
        }
    }

    @Test
    fun reconcileReportsTheRecordedRunCompleted() = runBlocking<Unit> {
        val step = context(script("return 1;"))

        val result = integration().reconcile(step)

        assertEquals(TaskRunStatus.Completed, result.status)
        assertEquals(1f, result.progress)
        assertEquals("Local JavaScript completed", result.progressMessage)
    }
}
