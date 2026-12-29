package com.hereliesaz.geministrator.orchestration

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Receives the words a model answered a planning or review call with, which the call itself returns only as parsed. Installed for one
 * call with `withContext`, like [LaunchProgress], so calls that share a runtime cannot take each other's reply. When a call asks more
 * than one model, the last reply is the one it was answered from.
 */
class ModelReply : AbstractCoroutineContextElement(Key) {
    var text: String? = null

    companion object Key : CoroutineContext.Key<ModelReply>
}

/** Hands [text] to the enclosing [ModelReply], if any. */
suspend fun reportModelReply(text: String) {
    coroutineContext[ModelReply]?.text = text
}
