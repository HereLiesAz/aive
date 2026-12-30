package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.MEMORY_PROTOCOL
import com.hereliesaz.geministrator.memory.MemorySourceKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The host plugins' hooks, on made-up transcripts and a project folder in a temp folder. */
class HostHooksTest {
    private val dir: File = Files.createTempDirectory("aive-hooks").toFile().canonicalFile
    private val project = File(dir, "project").apply { mkdirs() }
    private val transcript = File(dir, "s1.jsonl")
    private val seeds = TestSeeds()
    private val places = GitBankPlaces(seeds, File(dir, "home"))

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun hook(event: String, vararg more: Pair<String, String>, session: String = "s1", now: Long = System.currentTimeMillis(), host: String = "claude"): String {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val input = JsonObject((mapOf("session_id" to session, "transcript_path" to transcript.path, "cwd" to project.path) + more).mapValues { JsonPrimitive(it.value) })
        val code = runBlocking {
            HostHooks(seeds, places, { project.path }) { now }.run(listOf(host, event), ByteArrayInputStream(input.toString().toByteArray()), PrintStream(out, true), PrintStream(err, true))
        }
        assertEquals(MemoryExit.OK, code)
        assertEquals("", err.toString())
        return out.toString().trim()
    }

    private fun user(text: String) = """{"type":"user","timestamp":"2027-01-15T08:00:00.000Z","message":{"role":"user","content":${JsonPrimitive(text)}}}"""
    private fun agent(text: String) = """{"type":"assistant","timestamp":"2027-01-15T08:00:01.000Z","message":{"role":"assistant","content":[{"type":"text","text":${JsonPrimitive(text)}}]}}"""
    private fun say(vararg lines: String, to: File = transcript) = to.appendText(lines.joinToString("") { it + "\n" })

    private fun banked(run: String, session: String): Boolean = runBlocking {
        HeadlessMemoryEngine(places.of(project).banksDir, readOnly = true).use { it.alreadyBanked(run, session) }
    }

    private fun chats() = places.of(project).state.entries.keys.count { it.startsWith("chats/") && it.endsWith(".jsonl.sealed") }

    @Test
    fun aSessionIsBankedAtItsEndAndOnlyItsNewPartIfItGoesOn() {
        say(user("Plan the pelican survey of the Lisbon lighthouse."), agent("The keeper Ines signs the pelican ledger."))
        hook("start")
        hook("end")
        assertTrue(banked("claude:s1", "s1"))
        hook("end")
        assertEquals(1, chats(), "nothing new, nothing banked")

        say(user("And the herons?"), agent("Herons are counted in March."))
        // A line the host has not finished writing is left for the next time.
        transcript.appendText("{\"type\":\"assistant\"")
        hook("end")
        assertTrue(banked("claude:s1", "s1#2"))
        assertEquals(2, chats())
    }

    @Test
    fun aSubagentIsARunThatContinuesTheSession() {
        val sub = File(dir, "agent-7.jsonl")
        say(user("Plan the pelican survey."), agent("I asked a helper."))
        say(user("Count the pelicans of October."), agent("There were forty pelicans."), to = sub)
        hook("agent", "agent_id" to "7", "agent_transcript_path" to sub.path)
        hook("end")
        assertTrue(banked("claude:s1/7", "s1/7"))
        val parents = runBlocking {
            com.hereliesaz.geministrator.memory.MemoryLineage(FileSettings(File(places.of(project).banksDir, HeadlessMemoryEngine.INDEX_FILE), readOnly = true)).parentsOf("claude:s1/7")
        }
        assertEquals(listOf("claude:s1"), parents)
    }

    @Test
    fun aBareRemindMeBanksTheSessionSoFarAndNothingElseDoes() {
        say(user("Plan the pelican survey."), agent("The survey starts in October."))
        hook("stop", "last_assistant_message" to "You can write /remindme if you like.")
        assertEquals(0, chats())
        hook("stop", "last_assistant_message" to "Done.\n/remindme\n")
        assertTrue(banked("claude:s1", "s1"))

        say(user("Another thing: the tide table."), agent("Noted."))
        val answer = Json.parseToJsonElement(hook("prompt", "prompt" to "/aive:remindme")).jsonObject
        assertEquals("block", answer.getValue("decision").jsonPrimitive.content)
        assertTrue(banked("claude:s1", "s1#2"))
    }

    @Test
    fun aPromptGetsCuesOfAnEarlierSessionAndIsToldOnceWhatTheyAre() {
        say(
            user("Help me plan the pelican migration survey for the harbour lighthouse in Lisbon."),
            agent("Decision: the Lisbon harbour pelican survey starts on the first Saturday of October, and the lighthouse keeper Ines signs the ledger each evening."),
        )
        hook("end")
        val asked = "When does the pelican survey at the harbour lighthouse start?"
        fun added(answer: String) = Json.parseToJsonElement(answer).jsonObject.getValue("hookSpecificOutput").jsonObject.getValue("additionalContext").jsonPrimitive.content
        val first = added(hook("prompt", "prompt" to asked, "transcript_path" to File(dir, "s2.jsonl").path, session = "s2"))
        assertTrue(first.startsWith(MEMORY_PROTOCOL))
        assertTrue(first.contains("\n⟦memory⟧ "), first)
        val second = added(hook("prompt", "prompt" to asked, "transcript_path" to File(dir, "s2.jsonl").path, session = "s2"))
        assertFalse(second.contains(MEMORY_PROTOCOL))
    }

    @Test
    fun aSessionThatWasKilledIsBankedByALaterOne() {
        say(user("Plan the pelican survey."), agent("It starts in October."))
        hook("start")
        hook("sync", session = "s2")
        assertEquals(0, chats(), "it may still be running")
        hook("sync", session = "s2", now = System.currentTimeMillis() + 13L * 60 * 60 * 1_000)
        assertTrue(banked("claude:s1", "s1"))
    }

    @Test
    fun aTranscriptBecomesAChatWithItsThoughtsAndActions() {
        val chat = ClaudeTranscript.read(
            listOf(
                """{"type":"system","content":"bookkeeping"}""",
                """{"type":"user","isMeta":true,"message":{"role":"user","content":"a note of the host"}}""",
                user("List the files."),
                """{"type":"attachment","attachment":{"type":"hook_additional_context","content":["Intro\n\n⟦memory⟧ #pelican\n- the ledger"]}}""",
                """{"type":"assistant","message":{"role":"assistant","content":[{"type":"thinking","thinking":"I will look."},{"type":"tool_use","id":"t1","name":"Bash","input":{"command":"ls"}}]}}""",
                """{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"t1","content":[{"type":"text","text":"code.txt"}]}]}}""",
                agent("/remindme"),
                "not json",
                user("Thanks."),
            ).joinToString("\n"),
        )
        assertEquals("List the files.", chat.prompt)
        assertEquals(listOf("Host note", "Recollection", "Agent thinking", "Action", "User message"), chat.parts.map { it.label })
        assertEquals("⟦memory⟧ #pelican\n- the ledger", chat.parts[1].text)
        assertEquals(MemorySourceKind.Action, chat.parts[3].kind)
        assertTrue(chat.parts[3].text.startsWith("ACTION claude-code:Bash ok ") && chat.parts[3].text.endsWith("code.txt"))
        assertEquals(chat.parts.size + 1, chat.partsWithPrompt.size)
    }

    @Test
    fun codexKeepsItsSessionsUnderItsOwnNameAndItsSubagentsGetNoCues() {
        val sub = File(dir, "rollout-7.jsonl")
        say(codexUser("Plan the pelican survey."), codexAgent("The pelican survey starts in October."))
        say("""{"type":"session_meta","payload":{"id":"7","parent_thread_id":"s1"}}""", codexUser("Count the pelicans."), codexAgent("Forty."), to = sub)
        hook("start", host = "codex")
        assertEquals("", hook("prompt", "prompt" to "Count the pelicans.", "agent_id" to "7", "transcript_path" to sub.path, host = "codex"))
        hook("agent", "agent_id" to "7", "agent_transcript_path" to sub.path, host = "codex")
        hook("stop", "last_assistant_message" to "/remindme", host = "codex")
        assertTrue(banked("codex:s1", "s1"), "the session's own transcript is still the one that is banked")
        assertTrue(banked("codex:s1/7", "s1/7"))
        assertFalse(banked("claude:s1", "s1"))
    }

    @Test
    fun geminiBanksItsSubagentsFromTheirFolderAndAnswersWithItsOwnEventName() {
        val sub = File(dir, "g1/helper.jsonl").apply { parentFile.mkdirs() }
        say(
            gemini("u1", "user", "Help me plan the pelican migration survey for the harbour lighthouse in Lisbon."),
            gemini("a1", "gemini", "Decision: the Lisbon harbour pelican survey starts on the first Saturday of October, and the lighthouse keeper Ines signs the ledger each evening."),
        )
        say(gemini("u2", "user", "Count the pelicans."), gemini("a2", "gemini", "Forty."), to = sub)
        hook("stop", "prompt_response" to "Done.\n/remindme", session = "g1", host = "gemini")
        assertTrue(banked("gemini:g1", "g1"))
        assertTrue(banked("gemini:g1/helper", "g1/helper"))
        hook("end", session = "g1", host = "gemini")

        val other = File(dir, "g2.jsonl").path
        fun ask() = Json.parseToJsonElement(hook("prompt", "prompt" to "When does the pelican survey at the harbour lighthouse start?", "transcript_path" to other, session = "g2", host = "gemini"))
            .jsonObject.getValue("hookSpecificOutput").jsonObject
        val first = ask()
        assertEquals("BeforeAgent", first.getValue("hookEventName").jsonPrimitive.content)
        assertTrue(first.getValue("additionalContext").jsonPrimitive.content.startsWith(MEMORY_PROTOCOL))
        assertFalse(ask().getValue("additionalContext").jsonPrimitive.content.contains(MEMORY_PROTOCOL))
        hook("compact", "transcript_path" to other, session = "g2", host = "gemini")
        assertTrue(ask().getValue("additionalContext").jsonPrimitive.content.startsWith(MEMORY_PROTOCOL), "the host cut its context down")
    }

    @Test
    fun aSessionOfOneHostThatWasKilledIsBankedByAnother() {
        say(codexUser("Plan the pelican survey."), codexAgent("It starts in October."))
        hook("start", host = "codex")
        hook("sync", now = System.currentTimeMillis() + 13L * 60 * 60 * 1_000)
        assertTrue(banked("codex:s1", "s1"))
    }

    private fun codexUser(text: String) = """{"type":"event_msg","payload":{"type":"user_message","message":${JsonPrimitive(text)}}}"""
    private fun codexAgent(text: String) = """{"type":"response_item","payload":{"type":"message","role":"assistant","content":[{"type":"output_text","text":${JsonPrimitive(text)}}]}}"""
    private fun gemini(id: String, type: String, text: String) = """{"id":"$id","timestamp":"2027-01-15T08:00:00.000Z","type":"$type","content":[{"text":${JsonPrimitive(text)}}]}"""
}
