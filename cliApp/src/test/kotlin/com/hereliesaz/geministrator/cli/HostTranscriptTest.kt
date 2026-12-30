package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.MemorySourceKind
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** The readers of Codex's and Gemini CLI's own records, on made-up lines of the shapes their sources write. */
class HostTranscriptTest {
    private fun codex(vararg lines: String) = CodexTranscript.read(lines.joinToString("\n"))
    private fun item(payload: String) = """{"timestamp":"2027-01-15T08:00:00.000Z","type":"response_item","payload":$payload}"""
    private fun said(role: String, text: String) = item("""{"type":"message","role":"$role","content":[{"type":"input_text","text":"$text"}]}""")

    @Test
    fun aCodexRolloutBecomesAChatWithTheUsersOwnWordsOnce() {
        val chat = codex(
            """{"type":"session_meta","payload":{"id":"s1"}}""",
            said("user", "<environment_context>a folder</environment_context>"),
            """{"type":"event_msg","payload":{"type":"user_message","message":"List the files."}}""",
            said("user", "List the files."),
            said("developer", "Intro\\n\\n⟦memory⟧ #pelican\\n- the ledger"),
            item("""{"type":"reasoning","summary":[{"type":"summary_text","text":"I will look."}],"encrypted_content":"x"}"""),
            item("""{"type":"function_call","name":"exec_command","arguments":"{\"cmd\":\"ls\"}","call_id":"c1"}"""),
            item("""{"type":"function_call_output","call_id":"c1","output":"Wall time: 0.1 seconds\nProcess exited with code 2\nOutput:\nno such folder"}"""),
            item("""{"type":"custom_tool_call","name":"apply_patch","input":"*** Begin Patch","call_id":"c2"}"""),
            item("""{"type":"message","role":"assistant","content":[{"type":"output_text","text":"There is none."}]}"""),
            """{"type":"event_msg","payload":{"type":"agent_message","message":"There is none."}}""",
            """{"type":"event_msg","payload":{"type":"item_completed","item":{"type":"UserMessage","id":"m2","content":[{"type":"text","text":"Thanks."}]}}}""",
            "not json",
        )
        assertEquals("List the files.", chat.prompt)
        assertEquals(listOf("Host note", "Recollection", "Agent thinking", "Action", "Tool call", "Agent message", "User message"), chat.parts.map { it.label })
        assertEquals("⟦memory⟧ #pelican\n- the ledger", chat.parts[1].text)
        assertEquals(MemorySourceKind.Action, chat.parts[3].kind)
        assertTrue(chat.parts[3].text.startsWith("ACTION codex:exec_command error "), chat.parts[3].text)
        assertEquals("""apply_patch {"input":"*** Begin Patch"}""", chat.parts[4].text)
    }

    @Test
    fun aCodexSubagentStartsAtItsOwnHistoryWithItsParentsTask() {
        val chat = codex(
            """{"ordinal":0,"type":"session_meta","payload":{"id":"7","parent_thread_id":"s1","subagent_history_start_ordinal":2}}""",
            """{"ordinal":1,"type":"event_msg","payload":{"type":"user_message","message":"What the parent was asked."}}""",
            """{"ordinal":2,"type":"response_item","payload":{"type":"agent_message","author":"root","recipient":"counter","content":[{"type":"input_text","text":"Count the pelicans."}]}}""",
            """{"ordinal":3,"type":"response_item","payload":{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Forty."}]}}""",
        )
        assertEquals("Count the pelicans.", chat.prompt)
        assertEquals(listOf("Forty."), chat.parts.map { it.text })
    }

    @Test
    fun aCodexForkNamesTheSessionItCameFrom() {
        val line = Json.parseToJsonElement("""{"type":"session_meta","payload":{"id":"s2","forked_from_id":"s1"}}""").jsonObject
        assertEquals("s1", CodexTranscript.forkedFrom(line))
    }

    @Test
    fun aGeminiMessageCountsAsItWasLastWritten() {
        val chat = GeminiTranscript.read(
            listOf(
                """{"sessionId":"g1","projectHash":"x","startTime":"2027-01-15T08:00:00.000Z","kind":"main"}""",
                """{"id":"u1","timestamp":"2027-01-15T08:00:00.000Z","type":"user","content":[{"text":"List the files."},{"text":"<hook_context>Intro\n\n⟦memory⟧ #pelican\n- 3 &lt; 4</hook_context>"}]}""",
                """{"id":"a1","timestamp":"2027-01-15T08:00:01.000Z","type":"gemini","content":"","toolCalls":[{"id":"t1","name":"run_shell_command","args":{"command":"ls"},"status":"executing"}]}""",
                """{"id":"i1","timestamp":"2027-01-15T08:00:01.000Z","type":"info","content":"Update available"}""",
                """{"id":"a1","timestamp":"2027-01-15T08:00:02.000Z","type":"gemini","content":"One file.","thoughts":[{"subject":"Looking","description":"I will look."}],"toolCalls":[{"id":"t1","name":"run_shell_command","args":{"command":"ls"},"status":"success","result":[{"functionResponse":{"id":"t1","name":"run_shell_command","response":{"output":"code.txt"}}}]}]}""",
                """{"${'$'}rewindTo":"u1"}""",
                """{"id":"u2","timestamp":"2027-01-15T08:00:03.000Z","type":"user","content":[{"text":"Explain the long file text"}],"displayContent":[{"text":"Explain @code.txt"}]}""",
            ).joinToString("\n"),
        )
        assertEquals("List the files.", chat.prompt)
        assertEquals(listOf("Recollection", "Agent thinking", "Agent message", "Action", "User message"), chat.parts.map { it.label })
        assertEquals("⟦memory⟧ #pelican\n- 3 < 4", chat.parts[0].text)
        assertTrue(chat.parts[3].text.startsWith("ACTION gemini:run_shell_command ok ") && chat.parts[3].text.endsWith("code.txt"), chat.parts[3].text)
        assertEquals("Explain @code.txt", chat.parts[4].text)
    }

    @Test
    fun geminisSubagentsAreInAFolderNamedAfterTheSession() {
        val chats = Files.createTempDirectory("aive-gemini").toFile()
        try {
            val sub = File(chats, "g1/helper.jsonl").apply { parentFile.mkdirs(); writeText("") }
            assertEquals(listOf(sub), GeminiTranscript.agentsOf("g1", File(chats, "session-1.jsonl")))
            assertEquals(emptyList(), GeminiTranscript.agentsOf("g2", File(chats, "session-2.jsonl")))
        } finally {
            chats.deleteRecursively()
        }
    }
}
