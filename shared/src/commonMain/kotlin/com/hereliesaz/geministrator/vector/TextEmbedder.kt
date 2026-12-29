package com.hereliesaz.geministrator.vector

import kotlin.math.ln
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Turns text into vectors for a [VectorIndex]. Each embedder is its own vector space: [id] and
 * [version] go with every stored vector, and vectors from different spaces are never compared.
 */
interface TextEmbedder {
    val id: String
    val version: Int
    val dimension: Int

    suspend fun embed(texts: List<String>): List<FloatArray>

    /**
     * Runs [work], which embeds more than once, with whatever [embed] loads kept until it is done: a model is in RAM only while something is being
     * embedded, so one [embed] alone loads it and lets it go.
     */
    suspend fun whileLoaded(work: suspend () -> Unit) = work()
}

/** Counts who is using a thing and calls [release] when the last of them is done with it. */
class HeldWhileUsed(private val release: () -> Unit) {
    private val lock = Mutex()
    private var users = 0

    suspend fun <T> use(work: suspend () -> T): T {
        lock.withLock { users++ }
        try {
            return work()
        } finally {
            // Also when the caller was cancelled: a count left standing would keep the thing for good.
            withContext(NonCancellable) { lock.withLock { if (--users == 0) release() } }
        }
    }
}

/**
 * The always-available embedder: deterministic, pure Kotlin, no model download. Text becomes a
 * bag of weighted features, hashed into [dimension] signed buckets (the hashing trick):
 *
 * - words (camelCase, snake_case and paths split), with sublinear term frequency, and their
 *   light suffix-stripped stems;
 * - adjacent word pairs, for a little word order;
 * - character trigrams of each word, so spelling variants and inflections overlap;
 * - concepts, when [conceptsOf] is given: WordNet synsets (and their hypernyms) for each word,
 *   so "database" and "datastore" or "repair" and "fix" share features.
 *
 * Closer to concept-aware keyword matching than to a neural sentence model; the optional MiniLM
 * embedder is the semantic upgrade. Stop words are dropped.
 */
class BuiltInTextEmbedder(
    override val dimension: Int = 384,
    private val conceptsOf: ((String) -> IntArray)? = null,
) : TextEmbedder {
    override val id: String = if (conceptsOf == null) "builtin-hash" else "builtin-hash-wordnet"
    /** 3: features hashed over UTF-8, trigrams and stems over whole characters (2: stem features added). Bump whenever a change moves existing vectors. */
    override val version: Int = 3

    init {
        require(dimension >= 32) { "dimension must be at least 32" }
    }

    override suspend fun embed(texts: List<String>): List<FloatArray> = texts.map(::embedOne)

    fun embedOne(text: String): FloatArray {
        val words = tokens(text)
        val vector = FloatArray(dimension)
        if (words.isEmpty()) return vector

        // First-seen order (single-precision addition is not associative, so the order is part of the value).
        val counts = LinkedHashMap<String, Int>()
        for (word in words) counts[word] = (counts[word] ?: 0) + 1
        for ((word, count) in counts) {
            val weight = 1f + ln(count.toFloat())
            add(vector, "w:$word", weight)
            // The stem, so "retrying"/"retry" and "builds"/"build" share a feature.
            add(vector, "t:${stem(word)}", STEM_WEIGHT * weight)
            val padded = listOf("^") + characters(word) + "$"
            val trigrams = (0..padded.size - 3).map { padded[it] + padded[it + 1] + padded[it + 2] }
            val trigramWeight = TRIGRAM_WEIGHT * weight / trigrams.size.coerceAtLeast(1)
            for (trigram in trigrams) add(vector, "c:$trigram", trigramWeight)
            conceptsOf?.invoke(word)?.let { concepts ->
                // The first senses dominate; a word's most frequent sense is usually the one meant.
                concepts.take(MAX_SENSES).forEachIndexed { rank, concept ->
                    add(vector, "s:$concept", CONCEPT_WEIGHT * weight / (rank + 1))
                }
            }
        }
        for (i in 0 until words.size - 1) add(vector, "b:${words[i]} ${words[i + 1]}", BIGRAM_WEIGHT)
        return normalized(vector)
    }

    private fun add(vector: FloatArray, feature: String, weight: Float) {
        val hash = fnv1a64(feature)
        val bucket = ((hash ushr 1) % dimension).toInt()
        vector[bucket] += if (hash and 1L == 0L) weight else -weight
    }

    internal companion object {
        const val TRIGRAM_WEIGHT = 0.6f
        const val CONCEPT_WEIGHT = 0.8f
        const val BIGRAM_WEIGHT = 0.4f
        const val STEM_WEIGHT = 0.8f
        const val MAX_SENSES = 2

        private val STOP_WORDS = setOf(
            "a", "an", "and", "are", "as", "at", "be", "but", "by", "for", "from", "has", "have", "if",
            "in", "into", "is", "it", "its", "of", "on", "or", "so", "that", "the", "their", "then",
            "there", "these", "this", "to", "was", "were", "will", "with",
        )

        /** Lowercase words, splitting camelCase, snake_case, kebab-case and paths. */
        fun tokens(text: String): List<String> {
            val spaced = text
                .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
                .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1 $2")
            return Regex("[\\p{L}\\p{N}]+").findAll(spaced)
                .map { it.value.lowercase() }
                .filter { characters(it).size > 1 && it !in STOP_WORDS }
                .toList()
        }

        /**
         * Strips common English inflections, keeping at least three letters: not a full stemmer.
         * Every stem, inflected or not, then drops a final silent "e" and un-doubles a final
         * doubled consonant, so run/running, make/making and case/cases meet at one stem.
         */
        fun stem(word: String): String = stem(characters(word)).joinToString("")

        /** [word] as whole characters: a surrogate pair is one, as in Rust's `char`. */
        fun characters(word: String): List<String> {
            val out = ArrayList<String>(word.length)
            var i = 0
            while (i < word.length) {
                val pair = word[i].isHighSurrogate() && i + 1 < word.length && word[i + 1].isLowSurrogate()
                out += word.substring(i, if (pair) i + 2 else i + 1)
                i += if (pair) 2 else 1
            }
            return out
        }

        private fun stem(word: List<String>): List<String> {
            fun ends(suffix: String): Boolean {
                val s = characters(suffix)
                return word.size >= s.size && word.subList(word.size - s.size, word.size) == s
            }
            fun cut(suffix: String, replacement: String = ""): List<String>? =
                if (ends(suffix) && word.size - characters(suffix).size >= 3) word.dropLast(characters(suffix).size) + characters(replacement) else null
            val stripped = cut("ies", "y") ?: cut("ing") ?: cut("ed") ?: cut("es")?.takeIf { ends("ses") || ends("xes") || ends("ches") || ends("shes") }
                ?: (if (ends("ss")) null else cut("s")) ?: word
            var stem = stripped
            if (stem.size > 3 && stem.last() == "e") stem = stem.dropLast(1)
            if (stem.size > 3 && stem[stem.size - 1] == stem[stem.size - 2] && stem.last() !in listOf("a", "e", "i", "o", "u", "l", "s")) stem = stem.dropLast(1)
            return stem
        }

        /** 64-bit FNV-1a over the UTF-8 bytes of [text]. */
        fun fnv1a64(text: String): Long {
            var hash = -3750763034362895579L
            for (byte in text.encodeToByteArray()) {
                hash = hash xor (byte.toLong() and 0xffL)
                hash *= 1099511628211L
            }
            return hash
        }
    }
}

/** The vector space this embedder currently writes into: vectors with different spaces never mix. */
val TextEmbedder.space: String get() = "$id@$version/$dimension"
