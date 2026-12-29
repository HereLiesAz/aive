package com.hereliesaz.geministrator.memory

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Texts longer than the model reads at once are embedded whole ([EmbeddingBatch]). */
class EmbeddingBatchTest {
    private fun tokens(count: Int) = LongArray(count) { if (it == 0) 101L else if (it == count - 1) 102L else 1_000L + it }

    @Test
    fun shortTextsArePaddedToTheLongestAndPaddingCountsForNothing() {
        val batch = EmbeddingBatch(listOf(tokens(3), tokens(5)))

        assertContentEquals(longArrayOf(2, 5), batch.shape)
        assertContentEquals(longArrayOf(101, 1_001, 102, 0, 0, 101, 1_001, 1_002, 1_003, 102), batch.input("input_ids"))
        assertContentEquals(longArrayOf(1, 1, 1, 0, 0, 1, 1, 1, 1, 1), batch.input("attention_mask"))
        // Every real token says (3, 4); the padding of the first row says something else, which must not be heard.
        val values = FloatArray(20) { if (it in 6..9) 99f else if (it % 2 == 0) 3f else 4f }
        batch.vectors(values, longArrayOf(2, 5, 2)).forEach { vector ->
            assertTrue(abs(vector[0] - 0.6f) < 1e-6f && abs(vector[1] - 0.8f) < 1e-6f, "$vector")
        }
    }

    @Test
    fun aTextLongerThanTheModelReadsAtOnceIsReadWholeInRowsThatFit() {
        val long = tokens(1_100)
        val batch = EmbeddingBatch(listOf(long, tokens(4)))

        assertContentEquals(longArrayOf(4, EmbeddingBatch.MOST_TOKENS.toLong()), batch.shape)
        val ids = batch.input("input_ids")
        val mask = batch.input("attention_mask")
        val rows = (0 until 3).map { row -> (0 until 512).map { row * 512 + it }.filter { mask[it] == 1L }.map { ids[it] } }
        assertTrue(rows.all { it.first() == 101L && it.last() == 102L })
        assertEquals(long.toList().drop(1).dropLast(1), rows.flatMap { it.drop(1).dropLast(1) })
    }

    @Test
    fun aLongTextsVectorIsItsRowsEachWeighingItsTokens() {
        // Rows of 512 and 90 tokens: the first points one way, the second the other.
        val batch = EmbeddingBatch(listOf(tokens(600)))
        val vector = batch.vectors(floatArrayOf(2f, 0f, 0f, 5f), longArrayOf(2, 2)).single()

        val norm = sqrt(512f * 512f + 90f * 90f)
        assertTrue(abs(vector[0] - 512f / norm) < 1e-6f && abs(vector[1] - 90f / norm) < 1e-6f, "$vector")
    }

    @Test
    fun anAnswerOfAnotherShapeIsRefused() {
        val batch = EmbeddingBatch(listOf(tokens(3)))
        assertFailsWith<IllegalArgumentException> { batch.vectors(FloatArray(4), longArrayOf(2, 2)) }
        assertFailsWith<IllegalArgumentException> { EmbeddingBatch(listOf(LongArray(0))) }
    }
}
