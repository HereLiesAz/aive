package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.hostbridge.SessionAnswer
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A joined session has one conversation of its own, whichever door it comes through and however often it rejoins. */
class SessionDialoguesTest {
    private val settings = MapSettings()
    private val waiting = mutableListOf<suspend () -> Unit>()
    private var fails = false

    private fun dialogues(): SessionDialogues {
        val store = CollectiveConversationStore(settings) { 1L }
        val aliases = ConversationAliasStore(settings)
        return SessionDialogues(
            conversationFor = { id -> aliases.resolve("session", id) ?: store.create().id.also { aliases.bind("session", id, it) } },
            conversationOf = { id -> aliases.resolve("session", id)?.let { store.get(it) } },
            advise = { question, id, askedBy ->
                if (fails) error("no route")
                store.append(id, question, CollectiveAnswer("Answer to $question", emptyList(), emptyList()), askedBy = askedBy)
            },
            launch = { waiting += it },
        )
    }

    private suspend fun finish() { waiting.toList().also { waiting.clear() }.forEach { it() } }

    @Test
    fun theSameSessionContinuesItsOwnConversationAfterARestart() = runTest {
        val first = dialogues()
        assertEquals(SessionAnswer.State.None, first.latest("laptop").state)
        assertTrue(first.ask("laptop", "Codex", "one"))
        assertEquals(SessionAnswer.State.Considering, first.latest("laptop").state)
        assertFalse(first.ask("laptop", "Codex", "two"), "one question at a time")
        finish()
        val answered = first.latest("laptop")
        assertEquals("Answer to one", answered.answer)

        val restarted = dialogues()
        assertTrue(restarted.ask("laptop", "Codex (from 10.0.0.2)", "two"))
        finish()
        assertEquals(answered.conversationId, restarted.latest("laptop").conversationId)
        val stored = requireNotNull(CollectiveConversationStore(settings) { 1L }.get(requireNotNull(answered.conversationId)))
        assertEquals(listOf("one", "two"), stored.turns.map { it.question })
        assertTrue("Another program (Codex): one" in stored.context())
        assertFalse("Keeper:" in stored.context(), "a program's words are never shown as the Keeper's")
        assertEquals(PROGRAM_QUESTION_LABEL + " (retained transcript)", stored.historicalMemoryRequests(5L).first().label)
    }

    @Test
    fun anotherSessionSeesNothingOfIt() = runTest {
        val d = dialogues()
        d.ask("one", "A", "private")
        finish()
        assertEquals(SessionAnswer.State.None, d.latest("two").state)
        assertNull(d.latest("two").question)
    }

    @Test
    fun aFailedQuestionSaysSoAndCanBeAskedAgain() = runTest {
        val d = dialogues()
        fails = true
        d.ask("one", "A", "q")
        finish()
        assertEquals(SessionAnswer.State.Failed, d.latest("one").state)
        fails = false
        assertTrue(d.ask("one", "A", "q"))
        finish()
        assertEquals(SessionAnswer.State.Answered, d.latest("one").state)
    }
}
