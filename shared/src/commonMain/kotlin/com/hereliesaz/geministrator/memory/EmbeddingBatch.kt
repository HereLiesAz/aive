package com.hereliesaz.geministrator.memory

import kotlin.math.sqrt

/**
 * The tokenized texts of one embedding call as the model takes them, and the model's answer as one vector for each text.
 *
 * [encodings] are the texts' token ids, special tokens included. The model reads [MOST_TOKENS] at once and fails on more, so a longer text is
 * read whole in several rows, each between the text's own first and last token, and its vector is theirs, each weighing as many tokens as it
 * holds. The rows are padded to the longest.
 */
class EmbeddingBatch(encodings: List<LongArray>) {
    private val rowsOfText: List<List<LongArray>> = encodings.map(::rowsOf)
    private val rows: List<LongArray> = rowsOfText.flatten()

    /** The number of tokens in each row, padding included. */
    private val width: Int = rows.maxOf { it.size }

    /** The shape of every input: rows by tokens. */
    val shape: LongArray = longArrayOf(rows.size.toLong(), width.toLong())

    private val ids = LongArray(rows.size * width).also { all ->
        rows.forEachIndexed { row, tokens -> tokens.copyInto(all, row * width) }
    }

    init {
        require(encodings.none { it.isEmpty() }) { "Embedding tokenizer returned no tokens" }
    }

    /** The values of the model's input [name]. */
    fun input(name: String): LongArray = when (name) {
        "input_ids" -> ids
        "attention_mask" -> LongArray(ids.size) { if (it % width < rows[it / width].size) 1L else 0L }
        "token_type_ids" -> LongArray(ids.size)
        else -> error("Unsupported memory embedding model input $name")
    }

    /**
     * One L2-normalized vector for each text, from the model's output [values] of shape [outputShape]: a vector for each row, or one for each
     * token, which are averaged over the row's own tokens.
     */
    fun vectors(values: FloatArray, outputShape: LongArray): List<List<Float>> {
        val perToken = outputShape.size == 3
        require((perToken || outputShape.size == 2) && outputShape[0].toInt() == rows.size && (!perToken || outputShape[1].toInt() == width)) {
            "Unexpected embedding output shape ${outputShape.contentToString()}"
        }
        val dimension = outputShape.last().toInt()
        var row = 0
        return rowsOfText.map { ofText ->
            val sum = FloatArray(dimension)
            for (tokens in ofText) {
                val vector = FloatArray(dimension)
                if (perToken) {
                    for (token in tokens.indices) for (i in vector.indices) vector[i] += values[(row * width + token) * dimension + i]
                } else {
                    values.copyInto(vector, 0, row * dimension, (row + 1) * dimension)
                }
                normalize(vector)
                for (i in sum.indices) sum[i] += vector[i] * tokens.size
                row++
            }
            normalize(sum)
            sum.asList()
        }
    }

    companion object {
        /** The model's own bound (`max_position_embeddings`). */
        const val MOST_TOKENS: Int = 512

        /** What the tokenizer must be told: left alone, it cuts a text at 512 tokens and what follows is never read. */
        val TOKENIZER_OPTIONS: Map<String, String> = mapOf("truncation" to "false", "padding" to "false")

        private fun rowsOf(tokens: LongArray): List<LongArray> {
            if (tokens.size <= MOST_TOKENS) return listOf(tokens)
            val room = MOST_TOKENS - 2
            return (1 until tokens.size - 1 step room).map { from ->
                val until = minOf(from + room, tokens.size - 1)
                longArrayOf(tokens.first()) + tokens.copyOfRange(from, until) + tokens.last()
            }
        }

        private fun normalize(vector: FloatArray) {
            val norm = sqrt(vector.sumOf { (it * it).toDouble() }).toFloat()
            if (norm != 0f) for (i in vector.indices) vector[i] /= norm
        }
    }
}
