package com.hereliesaz.geministrator.orchestration

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Receives the words a model answered with that the call itself does not return: a planning or review call returns them only as parsed, and
 * one that failed or moved on to another model returns nothing of them. Installed for one call with `withContext`, like [LaunchProgress],
 * so calls that share a runtime cannot take each other's replies.
 */
class ModelReply : AbstractCoroutineContextElement(Key) {
    /** One reply; [cutOff] when the model was stopped before it had finished. */
    data class Reply(val text: String, val cutOff: Boolean)

    private val received = mutableListOf<Reply>()

    /** Every reply of the call, in order; when it asked more than once, the last is the one it was answered from. */
    val replies: List<Reply> get() = received.toList()

    internal fun add(reply: Reply) {
        received += reply
    }

    companion object Key : CoroutineContext.Key<ModelReply>
}

/** A failed generation that had already produced part of its answer. The part is never a result, but the model did say it. */
interface CutOffReply {
    val partialText: String?
}

/** The part of an answer this failure carries ([CutOffReply]), on it or on its cause chain; null when it carries none. */
fun Throwable.cutOffReply(): String? =
    generateSequence(this) { it.cause }.take(8).firstNotNullOfOrNull { (it as? CutOffReply)?.partialText?.takeIf(String::isNotBlank) }

/** Hands [text] to the enclosing [ModelReply], if any. */
suspend fun reportModelReply(text: String) {
    coroutineContext[ModelReply]?.add(ModelReply.Reply(text, cutOff = false))
}

/** Hands what [failure] kept of a reply that was cut off to the enclosing [ModelReply], if any. */
suspend fun reportCutOffReply(failure: Throwable) {
    val text = failure.cutOffReply() ?: return
    coroutineContext[ModelReply]?.add(ModelReply.Reply(text, cutOff = true))
}
