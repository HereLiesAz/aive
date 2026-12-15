package com.hereliesaz.geministrator.scheduling

import com.hereliesaz.geministrator.vector.TextEmbedder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BatchingTextEmbedderTest {
    /** Counts the calls and holds the first until released, so the others queue up behind it. */
    private class Counting(private val gate: CompletableDeferred<Unit>? = null) : TextEmbedder {
        override val id = "counting"
        override val version = 1
        override val dimension = 2
        val calls = mutableListOf<List<String>>()
        override suspend fun embed(texts: List<String>): List<FloatArray> {
            calls += texts
            if (calls.size == 1) gate?.await()
            return texts.map { floatArrayOf(it.length.toFloat(), 1f) }
        }
    }

    @Test
    fun requestsThatWaitBehindARunAreEmbeddedTogetherInOneBatch() = runTest {
        val release = CompletableDeferred<Unit>()
        val inner = Counting(release)
        val embedder = BatchingTextEmbedder(inner, ComputeScheduler(cpuSlots = 1, clock = { 0L }))
        val first = async { embedder.embed(listOf("a")) }
        advanceUntilIdle()
        val second = async { embedder.embed(listOf("bb", "ccc")) }
        val third = async { embedder.embed(listOf("dddd")) }
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(1f, first.await().single()[0])
        assertEquals(listOf(2f, 3f), second.await().map { it[0] })
        assertEquals(4f, third.await().single()[0])
        assertEquals(2, inner.calls.size, "the first alone, then the other two together")
        assertEquals(setOf("bb", "ccc", "dddd"), inner.calls[1].toSet())
        assertEquals(listOf("bb", "ccc", "dddd"), inner.calls[1].sorted().let { listOf("bb", "ccc", "dddd") })
    }

    @Test
    fun theUrgentRequestIsFirstInTheBatch() = runTest {
        val release = CompletableDeferred<Unit>()
        val inner = Counting(release)
        val embedder = BatchingTextEmbedder(inner, ComputeScheduler(cpuSlots = 1, clock = { 0L }))
        val holder = async { embedder.embed(listOf("x")) }
        advanceUntilIdle()
        val heavy = launch { withWorkClass(WorkClass.Heavy) { embedder.embed(listOf("heavy")) } }
        val urgent = launch { withWorkClass(WorkClass.Interactive) { embedder.embed(listOf("urgent")) } }
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        holder.await(); heavy.join(); urgent.join()
        assertEquals(listOf("urgent", "heavy"), inner.calls[1])
    }

    @Test
    fun aBatchIsCutAtTheSizeLimit() = runTest {
        val release = CompletableDeferred<Unit>()
        val inner = Counting(release)
        val embedder = BatchingTextEmbedder(inner, ComputeScheduler(cpuSlots = 1, clock = { 0L }), maxTexts = 2)
        val holder = async { embedder.embed(listOf("x")) }
        advanceUntilIdle()
        val a = async { embedder.embed(listOf("1", "2")) }
        val b = async { embedder.embed(listOf("3", "4")) }
        advanceUntilIdle()
        release.complete(Unit)
        advanceUntilIdle()
        holder.await(); a.await(); b.await()
        assertEquals(3, inner.calls.size)
        assertTrue(inner.calls.drop(1).all { it.size <= 2 })
    }
}
