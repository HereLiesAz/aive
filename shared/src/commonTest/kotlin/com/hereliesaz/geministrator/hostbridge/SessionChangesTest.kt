package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.ArtifactKind
import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A joined session never writes the repository: it submits a change, and the app applies it in a worktree of its own. */
class SessionChangesTest {
    /** Stands in for the app's worktree machinery; the real one is tested against a real git repository on the desktop. */
    private class FakeWorkspaces : SessionWorkspaces {
        val opened = mutableListOf<String>()
        val startedFrom = mutableListOf<String?>()
        val applied = mutableListOf<ValidatedChange>()
        val finished = mutableListOf<String>()
        val discarded = mutableListOf<String>()
        var failApply: String? = null
        var commits = 0
        override suspend fun open(offerId: String, repository: RepositoryRef?, label: String, upstreamCommit: String?): WorkspaceOpened {
            startedFrom += upstreamCommit
            if (repository == null) throw IllegalStateException("needs a linked Local repository")
            opened += offerId
            return WorkspaceOpened("aive/cli-session-$label", "base123")
        }
        override suspend fun apply(offerId: String, change: ValidatedChange): AppliedChange {
            failApply?.let { throw ChangeRefusal(it) }
            applied += change
            commits++
            return AppliedChange("commit$commits", change.paths)
        }
        val tree = mutableMapOf("README.md" to "# app\n", "src/A.kt" to "fun a() = 0\n")
        override suspend fun read(offerId: String, path: String, maxChars: Int, maxEntries: Int): WorkspaceRead {
            if (path.isEmpty()) return WorkspaceRead(true, "", listOf("README.md", "src/"), false)
            if (path == "src") return WorkspaceRead(true, "", listOf("A.kt"), false)
            val text = tree[path] ?: throw ChangeRefusal("There is no such file or folder in the working copy")
            return WorkspaceRead(false, text.take(maxChars), emptyList(), text.length > maxChars)
        }
        override suspend fun finish(offerId: String): FinishedWorkspace? { finished += offerId; return if (commits > 0) FinishedWorkspace("aive/cli-session-step", "base123", "commit$commits", "diff --git a/a b/a\n") else null }
        override suspend fun discard(offerId: String) { discarded += offerId }
        override suspend fun discardAll() { discarded += "*" }
    }

    private var t = 1_000_000L
    private var n = 0
    private val space = FakeWorkspaces()
    private val repo = RepositoryRef(source = RepositorySource.Local, owner = "me", name = "app", localPath = "/work/app")

    private fun engine(withChanges: Boolean = true) = HostBridgeEngine(
        HostServices(roles = { listOf(HostRoleView("dev", "Developer", "writes", true, true, true)) }, changes = if (withChanges) space else null),
        { t }, { "id${++n}" }, { "key-${++n}-0123456789abcdefghijklmnop" },
    )

    private fun body(vararg p: Pair<String, String>) = buildJsonObject { p.forEach { (k, v) -> put(k, v) } }
    private fun JsonObject.s(key: String) = this[key]!!.jsonPrimitive.content
    private suspend fun codeOf(block: suspend () -> Unit): ControlErrorCode = assertFailsWith<ControlException> { block() }.code

    private fun request(write: Boolean = true, plan: String = "Approved plan: edit src/A.kt") = AgentTaskRequest(
        taskRunId = TaskRunId("run-1"), objective = "Fix the bug", roleInstructions = "be careful", acceptanceCriteria = emptyList(),
        requiredCapabilities = if (write) setOf(AgentCapability.RepositoryWrite) else emptySet(), repository = repo,
        orchestrationContext = com.hereliesaz.geministrator.providers.AgentOrchestrationContext(roleId = com.hereliesaz.geministrator.domain.RoleDefinitionId("dev"), taskName = "Fix"),
        promptContext = com.hereliesaz.geministrator.providers.PromptContext(
            dynamicContext = listOf(com.hereliesaz.geministrator.providers.PromptContextBlock(com.hereliesaz.geministrator.workflow.APPROVED_PLAN_CONTEXT_LABEL, plan)),
        ),
    )

    private suspend fun joined(e: HostBridgeEngine): String {
        val j = e.sessionJoin(body("sessionId" to "sess-1", "host" to "Codex", "hostKind" to "codex", "role" to "dev"))
        e.answer(j.s("requestId"), true)
        return j.s("sessionKey")
    }

    @Test
    fun aStepStartsFromTheWorkItBuildsOn() = runTest {
        val e = engine()
        ExternalSessionAgentProvider(e.board, space).start(request().copy(upstreamCommit = "abcdef1234"))
        ExternalSessionAgentProvider(e.board, space).start(request())
        assertEquals(listOf("abcdef1234", null), space.startedFrom)
    }

    @Test
    fun aRoleThatWritesARepositoryCanJoinAndItsStepCarriesTheWrapperInstructions() = runTest {
        val e = engine()
        val key = joined(e)
        val provider = ExternalSessionAgentProvider(e.board, space)
        provider.start(request())
        assertEquals(1, space.opened.size)
        val task = e.sessionNextTask("sess-1", body("sessionKey" to key))["task"]!!.jsonObject
        val repository = task["repository"]!!.jsonObject
        assertEquals("base123", repository.s("baseCommit"))
        assertTrue("aive_session_submit_change" in repository.s("howToChange") && "do not write" in repository.s("howToChange"))
        assertTrue("never write a repository" in task.s("rules"))
    }

    @Test
    fun aStepThatWritesNeedsTheAppsWorktreeOrItFailsWithAPlainReason() = runTest {
        val e = engine(withChanges = false)
        val reason = assertFailsWith<IllegalStateException> { ExternalSessionAgentProvider(e.board, null).start(request()) }.message.orEmpty()
        assertTrue("no way to apply" in reason)
        // A step that writes nothing needs none.
        ExternalSessionAgentProvider(e.board, null).start(request(write = false))
        assertEquals(ControlErrorCode.Unavailable, codeOf { e.sessionSubmitChange("sess-1", body("sessionKey" to "k", "patch" to "x")) })
    }

    @Test
    fun aValidChangeIsAppliedByTheAppAndCommittedOnItsBranch() = runTest {
        val e = engine()
        val key = joined(e)
        ExternalSessionAgentProvider(e.board, space).start(request())
        e.sessionNextTask("sess-1", body("sessionKey" to key))
        val answer = e.sessionSubmitChange("sess-1", buildJsonObject {
            put("sessionKey", key)
            put("files", JsonArray(listOf(buildJsonObject { put("path", "src/A.kt"); put("content", "fun a() = 1\n") })))
            put("message", "fix a")
        })
        assertTrue(answer["applied"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("commit1", answer.s("commit"))
        assertTrue("Nothing is merged or pushed" in answer.s("note"))
        assertEquals(listOf("src/A.kt"), space.applied.single().paths)
    }

    @Test
    fun aRefusedChangeAppliesNothingAndSaysWhy() = runTest {
        val e = engine()
        val key = joined(e)
        ExternalSessionAgentProvider(e.board, space).start(request())
        e.sessionNextTask("sess-1", body("sessionKey" to key))
        fun send(path: String) = buildJsonObject {
            put("sessionKey", key); put("files", JsonArray(listOf(buildJsonObject { put("path", path); put("content", "x") })))
        }
        for (bad in listOf("../x", ".git/config", ".gitmodules", ".github/workflows/ci.yml")) {
            val failure = assertFailsWith<ControlException> { e.sessionSubmitChange("sess-1", send(bad)) }
            assertEquals(ControlErrorCode.InvalidArgument, failure.code)
            assertTrue(failure.message.startsWith("Not applied"), failure.message)
        }
        assertTrue(space.applied.isEmpty())
        // The approved plan can list a pipeline file, and then it is accepted.
        val e2 = engine()
        val key2 = joined(e2)
        ExternalSessionAgentProvider(e2.board, space).start(request(plan = "Approved plan: add a workflow.\nMay change: .github/workflows/ci.yml"))
        e2.sessionNextTask("sess-1", body("sessionKey" to key2))
        e2.sessionSubmitChange("sess-1", send(".github/workflows/ci.yml").let { JsonObject(it + ("sessionKey" to kotlinx.serialization.json.JsonPrimitive(key2))) })
        assertEquals(1, space.applied.size)
    }

    @Test
    fun theDraftedPlanListsPipelineFilesFirstAndWholeAndOnlyFromMayChangeLines() = runTest {
        val provider = ExternalSessionAgentProvider(engine().board, space)
        val path = ".github/workflows/ci.yml"
        // Past the objective's excerpt, so the line has to be carried over on its own.
        val asked = request().copy(objective = "Add the check. ".repeat(40) + "\nMay change: $path")
        val plan = provider.draftPlan(asked)
        assertEquals("May change: $path", plan.lines()[1])
        assertEquals(listOf(path), ChangeValidator.validate(ChangeSubmission(null, listOf(SubmittedFile(path, "x")), ""), plan).paths)

        val mentioned = provider.draftPlan(request().copy(objective = "Fix the bug. Do not touch $path"))
        assertTrue("May change: $path" !in mentioned)
        assertFailsWith<ChangeRefusal> { ChangeValidator.validate(ChangeSubmission(null, listOf(SubmittedFile(path, "x")), ""), mentioned) }
    }

    @Test
    fun aChangeThatDoesNotApplyIsAConflictAndOnlyAnAllowedSessionWithAStepMaySend() = runTest {
        val e = engine()
        val j = e.sessionJoin(body("sessionId" to "sess-1", "host" to "Codex", "role" to "dev"))
        val key = j.s("sessionKey")
        val one = buildJsonObject { put("sessionKey", key); put("patch", "--- a/a\n+++ b/a\n@@ -1 +1 @@\n-a\n+b\n") }
        // Not allowed yet.
        assertEquals(ControlErrorCode.Conflict, codeOf { e.sessionSubmitChange("sess-1", one) })
        e.answer(j.s("requestId"), true)
        // Allowed, but holding no step.
        assertEquals(ControlErrorCode.Conflict, codeOf { e.sessionSubmitChange("sess-1", one) })
        ExternalSessionAgentProvider(e.board, space).start(request())
        e.sessionNextTask("sess-1", body("sessionKey" to key))
        space.failApply = "does not apply"
        assertEquals(ControlErrorCode.Conflict, codeOf { e.sessionSubmitChange("sess-1", one) })
        assertEquals(ControlErrorCode.Forbidden, codeOf { e.sessionSubmitChange("sess-1", JsonObject(one + ("sessionKey" to kotlinx.serialization.json.JsonPrimitive("wrong")))) })
    }

    @Test
    fun aSessionWithNoCopyReadsAFileAndAFolderOfTheStepsWorkingCopy() = runTest {
        val e = engine()
        val j = e.sessionJoin(body("sessionId" to "sess-1", "host" to "Codex", "role" to "dev"))
        val key = j.s("sessionKey")
        fun read(path: String?) = buildJsonObject { put("sessionKey", key); if (path != null) put("path", path) }
        // Not allowed yet, then allowed but holding no step: nothing is read.
        assertEquals(ControlErrorCode.Conflict, codeOf { e.sessionReadFile("sess-1", read("README.md")) })
        e.answer(j.s("requestId"), true)
        assertEquals(ControlErrorCode.Conflict, codeOf { e.sessionReadFile("sess-1", read("README.md")) })
        ExternalSessionAgentProvider(e.board, space).start(request())
        e.sessionNextTask("sess-1", body("sessionKey" to key))
        val file = e.sessionReadFile("sess-1", read("src/A.kt"))
        assertEquals("file", file.s("type"))
        assertEquals("fun a() = 0\n", file.s("content"))
        assertEquals("base123", file.s("baseCommit"))
        assertTrue(file["untrusted"]!!.jsonPrimitive.content.toBoolean())
        val top = e.sessionReadFile("sess-1", read(null))
        assertEquals("folder", top.s("type"))
        assertEquals(listOf("README.md", "src/"), top["entries"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("folder", e.sessionReadFile("sess-1", read("src/")).s("type"))
        // Paths that leave the copy, Git's own files and missing files are refused with a plain reason, and a wrong key is Forbidden.
        for (bad in listOf("../x", ".git/config", "/etc/passwd", ".gitmodules", "nope.txt")) {
            val failure = assertFailsWith<ControlException> { e.sessionReadFile("sess-1", read(bad)) }
            assertEquals(ControlErrorCode.InvalidArgument, failure.code, bad)
            assertTrue(failure.message.startsWith("Not read"), failure.message)
        }
        assertEquals(ControlErrorCode.Forbidden, codeOf { e.sessionReadFile("sess-1", buildJsonObject { put("sessionKey", "wrong"); put("path", "README.md") }) })
        // A step that writes nothing has no working copy to read; and with no wrapper the tool is unavailable.
        assertEquals(ControlErrorCode.Unavailable, codeOf { engine(withChanges = false).sessionReadFile("sess-1", read("README.md")) })
        assertTrue(space.applied.isEmpty())
    }

    @Test
    fun aStepAcceptsOnlyAFewSubmissions() = runTest {
        val e = HostBridgeEngine(
            HostServices(roles = { listOf(HostRoleView("dev", "Developer", "writes", true, true, true)) }, changes = space),
            { t }, { "id${++n}" }, { "key-${++n}-0123456789abcdefghijklmnop" }, changeLimits = ChangeLimits(maxSubmissions = 2),
        )
        val key = joined(e)
        ExternalSessionAgentProvider(e.board, space).start(request())
        e.sessionNextTask("sess-1", body("sessionKey" to key))
        val one = buildJsonObject { put("sessionKey", key); put("files", JsonArray(listOf(buildJsonObject { put("path", "a.txt"); put("content", "x") }))) }
        e.sessionSubmitChange("sess-1", one); e.sessionSubmitChange("sess-1", one)
        assertEquals(ControlErrorCode.Conflict, codeOf { e.sessionSubmitChange("sess-1", one) })
    }

    @Test
    fun theStepsChangeComesBackAsACodeChangeFromOutsideAndAFailedStepDiscardsTheBranch() = runTest {
        val e = engine()
        val key = joined(e)
        val provider = ExternalSessionAgentProvider(e.board, space, pollMillis = 1)
        val handle = provider.start(request())
        e.sessionNextTask("sess-1", body("sessionKey" to key))
        e.sessionSubmitChange("sess-1", buildJsonObject { put("sessionKey", key); put("files", JsonArray(listOf(buildJsonObject { put("path", "a.txt"); put("content", "x") }))) })
        e.sessionSubmitResult("sess-1", buildJsonObject { put("sessionKey", key); put("taskId", handle.providerRunId.value); put("status", "completed"); put("summary", "done") })
        val events = provider.observe(handle.providerRunId).toList()
        val change = events.filterIsInstance<AgentEvent.ArtifactProduced>().map { it.artifact }.single { it.kind == ArtifactKind.CodeChange }
        assertEquals("external-session-worktree", change.metadata["mode"])
        assertEquals("aive/cli-session-step", change.metadata["branch"])
        assertEquals("ExternalContent", change.metadata[com.hereliesaz.geministrator.domain.CONTEXT_PROVENANCE_METADATA_KEY])
        assertTrue(events.last() is AgentEvent.Completed)
        assertEquals(listOf(handle.providerRunId.value), space.finished)

        // A step that fails throws its worktree and branch away.
        val handle2 = provider.start(request())
        e.sessionNextTask("sess-1", body("sessionKey" to key))
        e.sessionSubmitResult("sess-1", buildJsonObject { put("sessionKey", key); put("taskId", handle2.providerRunId.value); put("status", "failed"); put("summary", "could not") })
        assertTrue(provider.observe(handle2.providerRunId).toList().last() is AgentEvent.Failed)
        assertTrue(handle2.providerRunId.value in space.discarded)
        assertFalse(handle2.providerRunId.value in space.finished)
    }

    @Test
    fun cancellingAStepRemovesItsWorktree() = runTest {
        val e = engine()
        val provider = ExternalSessionAgentProvider(e.board, space)
        val handle = provider.start(request())
        provider.cancel(handle.providerRunId)
        assertTrue(handle.providerRunId.value in space.discarded)
        assertNull(space.finished.firstOrNull())
        assertNotNull(e.board.offerState(handle.providerRunId.value))
    }
}
