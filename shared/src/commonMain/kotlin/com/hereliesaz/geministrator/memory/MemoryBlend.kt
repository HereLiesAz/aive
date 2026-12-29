package com.hereliesaz.geministrator.memory

/**
 * How a summary is made of the text it summarizes. Every part (a sentence, a paragraph) gets a share of the room and says as much of itself
 * as its share holds, so two sentences summarized together both appear. A part's weight sets how large its share is, never whether it
 * appears; parts are left out only when the room cannot hold a few words of each. The native core's `consolidate/blend.rs` does the same.
 */
internal object MemoryBlend {
    /** The least room a part is given: a few words. A shorter part needs only its own length. */
    const val MIN_SHARE = 24

    /**
     * The room each part gets out of [limit], by its place in [lengths] (0: no room for it). Joined with a separator of [separator]
     * characters the shares fit the limit. A part that needs less than its share leaves the rest to the others.
     */
    fun shares(lengths: List<Int>, weights: List<Double>, limit: Int, separator: Int): IntArray {
        val out = IntArray(lengths.size)
        val order = lengths.indices.sortedWith(compareByDescending<Int> { weights[it] }.thenBy { it })
        val held = mutableListOf<Int>()
        var needed = 0
        order.forEach { i ->
            val floor = minOf(lengths[i], MIN_SHARE)
            val extra = floor + if (held.isEmpty()) 0 else separator
            if (needed + extra <= limit) {
                needed += extra
                held += i
                out[i] = floor
            }
        }
        val first = order.firstOrNull() ?: return out
        if (held.isEmpty()) {
            out[first] = limit
            return out
        }
        // What the floors leave is given out by weight, round after round, until it is spent or every part is whole.
        var spare = limit - needed
        var open = held.filter { out[it] < lengths[it] }
        while (spare > 0 && open.isNotEmpty()) {
            val total = open.sumOf { weights[it].coerceAtLeast(0.0) + 0.01 }
            val round = spare
            open.forEach { i ->
                val part = (round * (weights[i].coerceAtLeast(0.0) + 0.01) / total).toInt()
                val given = minOf(part.coerceAtLeast(1), lengths[i] - out[i], spare)
                out[i] += given
                spare -= given
            }
            open = open.filter { out[it] < lengths[it] }
        }
        return out
    }

    /** One sentence in at most [limit] characters: whole, without its small words, or as far as the room goes, cut at a word. */
    fun shorten(sentence: String, limit: Int): String {
        val text = sentence.trim()
        if (text.length <= limit) return text
        val terse = text.replace(FUNCTION_WORDS, "").replace(SPACES, " ").trim()
        if (terse.length <= limit) return terse
        val head = terse.take(limit)
        return head.substringBeforeLast(' ', "").ifEmpty { head }.trim()
    }

    /** The parts that have room, each said in its share by [say], joined; with which parts they were. */
    fun blend(parts: List<String>, weights: List<Double>, limit: Int, separator: String, say: (String, Int) -> String): Pair<String, List<Int>> {
        val shares = shares(parts.map(String::length), weights, limit, separator.length)
        val said = parts.indices.filter { shares[it] > 0 }.map { it to say(parts[it], shares[it]) }.filter { it.second.isNotEmpty() }
        return said.joinToString(separator) { it.second } to said.map { it.first }
    }

    /** [text] in at most [limit] characters, with something of every sentence in it; with the sentences there was no room for. */
    fun condense(text: String, limit: Int, weight: (String) -> Double): Pair<String, List<String>> {
        val sentences = memorySentences(text).map(String::trim).filter(String::isNotEmpty)
        if (text.length <= limit || sentences.isEmpty()) return shorten(text, limit) to emptyList()
        val (said, used) = blend(sentences, sentences.map(weight), limit, " ", ::shorten)
        return said to sentences.filterIndexed { i, _ -> i !in used }
    }

    private val FUNCTION_WORDS = Regex("\\b(the|a|an|of|that|which|very|just|really)\\s+", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("\\s+")
}
