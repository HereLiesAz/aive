package com.hereliesaz.geministrator.scheduling

import com.hereliesaz.geministrator.vector.TextEmbedder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Embedding requests that arrive while one is being worked on go into one batch behind it, not one run each (docs/architecture/SCHEDULING.md).
 * Every caller waits for its turn at [gate]; whoever gets the turn takes every request waiting at that moment (the most urgent first, up to
 * [maxTexts] texts) and embeds them together, and the others are handed their share. A request is only ever embedded once, and one that was
 * cancelled while waiting is dropped without being embedded. The model is loaded and warmed once per batch instead of once per caller.
 */
class BatchingTextEmbedder(
    private val inner: TextEmbedder,
    /** Orders the callers: one batch at a time, the most urgent first. The model's own processor lane is taken by [inner], not here. */
    private val gate: PriorityGate = PriorityGate(),
    private val maxTexts: Int = DEFAULT_MAX_TEXTS,
) : TextEmbedder {
    override val id: String get() = inner.id
    override val version: Int get() = inner.version
    override val dimension: Int get() = inner.dimension

    override suspend fun whileLoaded(work: suspend () -> Unit) = inner.whileLoaded(work)

    private class Request(val texts: List<String>, val workClass: WorkClass, val result: CompletableDeferred<List<FloatArray>> = CompletableDeferred()) {
        var cancelled = false
    }

    private val lock = Mutex()
    private val pending = ArrayList<Request>()

    /** How many batches have been embedded, and how many requests they held (for tests and the status line). */
    var batches: Int = 0
        private set
    var requests: Int = 0
        private set

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        if (texts.isEmpty()) return emptyList()
        val mine = Request(texts, currentWorkClass())
        lock.withLock { pending += mine }
        try {
            while (!mine.result.isCompleted) {
                gate.withPermit { if (!mine.result.isCompleted) runBatch() }
            }
            return mine.result.await()
        } catch (cancelled: CancellationException) {
            mine.cancelled = true
            throw cancelled
        }
    }

    /** Takes the waiting requests, the most urgent first, up to the size limit, and embeds them together. */
    private suspend fun runBatch() {
        val batch = lock.withLock {
            val taken = ArrayList<Request>()
            var size = 0
            for (request in pending.filter { !it.cancelled }.sortedBy { it.workClass.ordinal }) {
                if (taken.isNotEmpty() && size + request.texts.size > maxTexts) break
                taken += request
                size += request.texts.size
            }
            pending.removeAll(taken.toSet())
            pending.removeAll { it.cancelled }
            taken
        }
        if (batch.isEmpty()) return
        batches++
        requests += batch.size
        try {
            val vectors = inner.embed(batch.flatMap { it.texts })
            var at = 0
            for (request in batch) {
                request.result.complete(vectors.subList(at, at + request.texts.size))
                at += request.texts.size
            }
        } catch (failure: CancellationException) {
            // This caller's turn was cancelled; the others go back in the line and are embedded by whoever takes the next turn.
            lock.withLock { pending.addAll(0, batch.filter { !it.result.isCompleted && !it.cancelled }) }
            throw failure
        } catch (failure: Throwable) {
            batch.forEach { it.result.completeExceptionally(failure) }
        }
    }

    companion object {
        const val DEFAULT_MAX_TEXTS: Int = 256
    }
}
