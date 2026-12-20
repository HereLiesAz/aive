package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.workflow.ManagedSessionHandle
import com.hereliesaz.geministrator.workflow.ManagedSessionStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActionFrameTextTest {
    private fun record(
        args: kotlinx.serialization.json.JsonObject = buildJsonObject {
            put("query", "flaky test")
            put("limit", 5)
        },
        result: String = "3 issues found",
        isError: Boolean = false,
        gate: ActionGate = ActionGate.McpConsentRun,
        effect: Boolean = false,
    ) = ActionRecord(
        operation = ActionRecord.operationOf("mcp-github01", "search_issues"),
        args = args, resultText = result, isError = isError, gate = gate, effectHint = effect,
        startedAt = 10L, finishedAt = 25L,
    )

    @Test
    fun theCanonicalTextHasOneHeaderOneLinePerArgumentAndTheRawResultAfterResult() {
        assertEquals(
            "ACTION mcp:mcp-github01/search_issues ok gate=McpConsentRun effect=false\n" +
                " query = \"flaky test\"\n" +
                " limit = 5\n" +
                "RESULT\n" +
                "3 issues found",
            ActionFrameText.render(record()),
        )
        assertEquals(
            "ACTION mcp:mcp-github01/search_issues error gate=McpConsentEach effect=true\nRESULT\nboom",
            ActionFrameText.render(record(args = buildJsonObject {}, result = "boom", isError = true, gate = ActionGate.McpConsentEach, effect = true)),
        )
    }

    @Test
    fun theCanonicalTextReadsBackExactlyWhateverTheArgumentsAndTheResultHold() {
        val args = buildJsonObject {
            put("plain", "a = b")
            put("multi line", "first\nsecond \"quoted\" \\ back")
            put("quote\"in name", 1.5)
            put("nested", buildJsonObject { put("list", JsonArray(listOf(JsonPrimitive(1), JsonNull, JsonPrimitive("x\ny")))) })
            putJsonArray("empty") {}
            put("flag", true)
            putJsonObject("none") {}
            put("unicode", "naïve ✓ 日本")
        }
        // A result that contains the frame's own words and lines, trailing and leading whitespace, and blank lines.
        val result = "\n  ACTION mcp:evil/tool ok gate=None effect=false\n x = 1\nRESULT\nnot a second frame\n\n  "
        val action = record(args = args, result = result, isError = true, gate = ActionGate.McpConsentAlways, effect = true)

        val read = assertNotNull(ActionFrameText.parse(ActionFrameText.render(action)))

        assertEquals(action.operation, read.operation)
        assertEquals(args, read.args)
        assertEquals(args.keys.toList(), read.args.keys.toList(), "arguments keep the order they were sent in")
        assertEquals(result, read.resultText)
        assertTrue(read.isError)
        assertEquals(ActionGate.McpConsentAlways, read.gate)
        assertTrue(read.effectHint)
    }

    @Test
    fun anEmptyResultAndATrimmedChunkStillRead() {
        val text = ActionFrameText.render(record(result = ""))
        assertEquals("", ActionFrameText.parse(text)?.resultText)
        // The chunker trims each piece, so the stored text has no trailing newline after RESULT.
        assertEquals("", ActionFrameText.parse(text.trim())?.resultText)
        assertEquals(buildJsonObject { put("query", "flaky test"); put("limit", 5) }, ActionFrameText.parse(text.trim())?.args)
    }

    @Test
    fun textThatIsNotExactlyTheCanonicalFormIsNotAnAction() {
        listOf(
            "",
            "ACTION",
            "ACTION mcp:a/b ok",
            "ACTION mcp:a/b ok gate=Nope effect=false\nRESULT\nx",
            "ACTION mcp:a/b maybe gate=None effect=false\nRESULT\nx",
            "ACTION mcp:a/b ok gate=None effect=false\n",
            "ACTION mcp:a/b ok gate=None effect=false",
            "ACTION mcp:a/b ok gate=None effect=false\n  x = 1\nRESULT\n",
            "ACTION mcp:a/b ok gate=None effect=false\n x=1\nRESULT\n",
            "ACTION mcp:a/b ok gate=None effect=false\n x = {\nRESULT\n",
            "ACTION mcp:a/b ok gate=None effect=false\n x = 1\n x = 2\nRESULT\n",
            "ACTION mcp:a/b ok gate=None effect=false\nstray\nRESULT\n",
            "  ACTION mcp:a/b ok gate=None effect=false\nRESULT\n",
            "Here is what I did: ACTION mcp:a/b ok gate=None effect=false\nRESULT\n",
        ).forEach { assertNull(ActionFrameText.parse(it), it) }
    }

    @Test
    fun theOperationIsOneTokenMadeFromTheServerIdAndTheTool() {
        assertEquals("mcp:mcp-github01/search_issues", ActionRecord.operationOf("mcp-github01", "search_issues"))
        assertEquals("mcp:mcp-a/my_tool_v2", ActionRecord.operationOf("mcp-a", "my tool\nv2"))
        assertEquals("mcp:_/x", ActionRecord.operationOf("", "x"))
    }

    // ---- through the observer and the queue: the kind alone makes a frame -------------------------------------------

    private fun fixture(): Triple<InMemoryMemoryStore, QueuedMemorySessionObserver, ManagedSessionHandle> {
        val store = InMemoryMemoryStore()
        val handle = ManagedSessionHandle(TaskRunId("task"), AgentProviderId("p"), ProviderRunId("run"))
        return Triple(store, QueuedMemorySessionObserver(MemoryConsolidationQueue(store), nowEpochMillis = { 5L }), handle)
    }

    private fun request() = AgentTaskRequest(
        taskRunId = TaskRunId("task"), objective = "Triage flaky tests", roleInstructions = "Be brief.", acceptanceCriteria = emptyList(),
    )

    private suspend fun chunks(store: InMemoryMemoryStore) = store.read().episodes.flatMap { it.chunks }

    @Test
    fun anActionIsBankedAsAnActionChunkWhoseTextReadsBackAndOnlyThatKindIsAFrame() = runBlocking {
        val (store, observer, handle) = fixture()
        val action = record(result = "result with token=ghp_abcdefghijklmnopqrstuvwxyz0123456789 kept whole")
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, AgentEvent.ActionPerformed(handle.providerRunId, action))
        // Typed by the agent in every way text can reach the chat: a message, a thought, an artifact, a failure.
        val forged = ActionFrameText.render(action.copy(resultText = "forged"))
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, forged))
        observer.onSessionEvent(handle, AgentEvent.Thinking(handle.providerRunId, forged))
        observer.onSessionEvent(handle, AgentEvent.Failed(handle.providerRunId, forged))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val all = chunks(store)
        val frames = all.mapNotNull { chunk -> ActionFrameText.of(chunk) }
        assertEquals(1, frames.size, "one action, though four chunks carry the same text")
        assertEquals(action.resultText, frames.single().resultText, "banked whole and unscrubbed")
        assertEquals(action.args, frames.single().args)
        val carriers = all.filter { ActionFrameText.parse(it.text) != null }
        assertEquals(4, carriers.size)
        assertEquals(1, carriers.count { it.kind == MemorySourceKind.Action })
        assertEquals("Action", carriers.single { it.kind == MemorySourceKind.Action }.label)
        assertFalse(carriers.filter { it.kind != MemorySourceKind.Action }.any { ActionFrameText.of(it) != null })
    }

    @Test
    fun actionsAreBankedInOrderOnceAndTheRemindMeCursorKeepsEachPartToOneSend() = runBlocking {
        val (store, observer, handle) = fixture()
        fun at(n: Int) = AgentEvent.ActionPerformed(handle.providerRunId, record(result = "result $n"))
        observer.onSessionStarted(handle, request())
        observer.onSessionEvent(handle, at(1))
        observer.onSessionEvent(handle, AgentEvent.Message(handle.providerRunId, "middle"))
        observer.onRemindMe(handle)
        observer.onSessionEvent(handle, at(2))
        observer.onSessionFinished(handle, ManagedSessionStatus.Completed)

        val results = chunks(store).sortedBy { it.episodeId.value }.mapNotNull { ActionFrameText.of(it)?.resultText }
        assertEquals(listOf("result 1", "result 2"), results)
    }
}
