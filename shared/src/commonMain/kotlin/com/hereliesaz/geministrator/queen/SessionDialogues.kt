package com.hereliesaz.geministrator.queen

import com.hereliesaz.geministrator.hostbridge.SessionAnswer
import com.hereliesaz.geministrator.hostbridge.SessionConversations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * One conversation per joined session id. A session asks a question and reads the answer later, because the collective may take
 * minutes and a session's calls must stay short. The dialogue is an ordinary stored conversation, so the same session id continues it
 * after a rejoin or a restart of the app, whether it joins from this computer or another one. Advisory only.
 */
internal class SessionDialogues(
    /** The stored conversation of a session id, made on first use. */
    private val conversationFor: suspend (sessionId: String) -> String,
    /** The stored conversation of a session id, or null when it has none. */
    private val conversationOf: suspend (sessionId: String) -> CollectiveConversation?,
    private val advise: suspend (question: String, conversationId: String, askedBy: String) -> Unit,
    /** Runs the question apart from the call that asked it. */
    private val launch: (block: suspend () -> Unit) -> Unit,
) : SessionConversations {
    private class Open(val question: String, val failed: Boolean)

    private val mutex = Mutex()
    private val open = mutableMapOf<String, Open>()

    /** Starts [question]; false when this session's earlier question is still being considered. */
    override suspend fun ask(sessionId: String, askedBy: String, question: String): Boolean {
        mutex.withLock {
            if (open[sessionId]?.failed == false) return false
            open[sessionId] = Open(question, failed = false)
        }
        launch {
            var done = false
            try {
                advise(question, conversationFor(sessionId), askedBy)
                done = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Reported as failed below; the session may ask again.
            } finally {
                withContext(NonCancellable) {
                    mutex.withLock {
                        open.remove(sessionId)
                        if (!done) open[sessionId] = Open(question, failed = true)
                    }
                }
            }
        }
        return true
    }

    /** Where this session's latest question stands; only its own questions are ever shown to it. */
    override suspend fun latest(sessionId: String): SessionAnswer {
        val pending = mutex.withLock { open[sessionId] }
        val conversation = conversationOf(sessionId)
        if (pending != null) {
            return SessionAnswer(if (pending.failed) SessionAnswer.State.Failed else SessionAnswer.State.Considering, conversation?.id, pending.question)
        }
        val turn = conversation?.turns?.lastOrNull { it.askedBy != null } ?: return SessionAnswer(SessionAnswer.State.None, conversation?.id)
        val state = if (turn.result.answer == null) SessionAnswer.State.NoAnswer else SessionAnswer.State.Answered
        return SessionAnswer(state, conversation?.id, turn.question, turn.result.answer, turn.result.unavailable)
    }
}
