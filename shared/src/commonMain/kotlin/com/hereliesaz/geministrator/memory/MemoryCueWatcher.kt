package com.hereliesaz.geministrator.memory

/*
 * Recall triggers read from an agent's own thinking and output.
 *
 * Memory offers cues as #tags. An agent follows one to its summaries by:
 *  - Explicit: writing the #tag (`#gradle-cache`).
 *  - Phrase: "Let me see what I remember about …" — for agents whose thinking is not visible.
 *  - Echo: using a just-offered tag's word within [MemoryAttentionPolicy.echoWindowTokens].
 *  - Doubling: using a word twice within [MemoryAttentionPolicy.doublingWindowTokens].
 *
 * How many memories a word is found in never stops it. Doubling is implicit, so what it recalls still
 * passes the dial; grammar words ("that", "with") name no topic and are not read as one.
 *
 * All of it reads any script. A language written without spaces has no words to compare, so there a repeated run counts as the word
 * used twice ([MemoryWords]).
 */

internal sealed interface MemoryRecallTrigger {
    /** The tag or topic to recall. */
    val subject: String

    /** Asked for on purpose: not held back by the dial. */
    val deliberate: Boolean

    data class Explicit(override val subject: String) : MemoryRecallTrigger {
        override val deliberate = true
    }

    data class Phrase(override val subject: String) : MemoryRecallTrigger {
        override val deliberate = true
    }

    /** Following a cue memory itself just offered; the dial already let the cue through. */
    data class Echo(override val subject: String) : MemoryRecallTrigger {
        override val deliberate = true
    }

    data class Doubled(override val subject: String) : MemoryRecallTrigger {
        override val deliberate = false
    }
}

/** One agent's trigger state: where in its token stream cues were offered and words were used. */
internal class MemoryCueWatcher(private val policy: MemoryAttentionPolicy = MemoryAttentionPolicy()) {
    private var position = 0L
    private val offered = LinkedHashMap<String, Long>()
    private val recent = ArrayDeque<Pair<String, Long>>()
    private val lastDoubled = HashMap<String, Long>()

    /** Records cues just offered to the agent, at the current position. */
    fun offered(tags: Collection<String>) {
        tags.forEach { offered[normalizeTag(it)] = position }
        while (offered.size > MAX_OFFERED) offered.remove(offered.keys.first())
    }

    /**
     * Reads one chunk of thinking or output and returns its triggers, deliberate ones first, one per
     * subject. No word is held back for being common.
     */
    fun read(text: String): List<MemoryRecallTrigger> {
        val triggers = LinkedHashMap<String, MemoryRecallTrigger>()
        HASHTAG.findAll(text).forEach { match ->
            val tag = normalizeTag(match.groupValues[1])
            if (tag.isNotEmpty()) triggers.getOrPut(tag) { MemoryRecallTrigger.Explicit(tag) }
        }
        REMEMBER_PHRASE.findAll(text).forEach { match ->
            val topic = match.groupValues[1].trim().trimEnd(',', ';', ':', '，', '、', '；', '：', '،', '؛').lowercase()
            if (topic.length >= 2) triggers.getOrPut(topic) { MemoryRecallTrigger.Phrase(topic) }
        }

        val lowered = text.lowercase()
        val words = MemoryWords.of(lowered, WORD)
        // Echo: an offered tag's words, used soon after the tag was offered.
        offered.entries.toList().forEach { (tag, at) ->
            if (position - at > policy.echoWindowTokens) return@forEach
            val reach = (policy.echoWindowTokens - (position - at)).toInt().coerceAtLeast(0)
            val window = words.take(reach)
            val hit = when {
                window.isEmpty() -> false
                MemoryWords.hasUnspaced(tag) -> lowered.substring(0, window.last().end).contains(tag)
                ' ' !in tag -> window.any { stem(it.text) == stem(tag) }
                else -> window.joinToString(" ") { it.text }.contains(tag)
            }
            if (hit && tag !in triggers) triggers[tag] = MemoryRecallTrigger.Echo(tag)
        }
        // Doubling: a content word used twice within the window (this chunk or the recent ones).
        fun doubled(key: String, at: Long) {
            if (key in triggers) return
            val fired = lastDoubled[key]
            if (fired != null && at - fired < policy.doublingWindowTokens * REFIRE_WINDOWS) return
            lastDoubled[key] = at
            triggers[key] = MemoryRecallTrigger.Doubled(key)
        }
        // Pieces that repeat side by side are one repeated run: where it starts and ends here, and where its last piece stood before.
        var runStart = -1
        var runEnd = -1
        var runBefore = -1L
        var runAt = -1L
        fun endRun() {
            if (runStart >= 0) topicOf(lowered.substring(runStart, runEnd))?.let { doubled(it, runAt) }
            runStart = -1
        }
        words.forEachIndexed { i, word ->
            val at = position + i
            if (!word.piece && (word.text.length < MIN_DOUBLED_LENGTH || word.text in STOPWORDS || !word.text.first().isLetter())) return@forEachIndexed
            val key = if (word.piece) word.text else stem(word.text)
            // Pieces overlap: one that shares characters with the earlier is not a second use.
            val apart = if (word.piece) word.text.characterCount() else 1
            val earlier = recent.lastOrNull { (w, p) -> w == key && at - p >= apart && at - p <= policy.doublingWindowTokens }?.second
            recent.addLast(key to at)
            if (!word.piece) {
                if (earlier != null) doubled(key, at)
                return@forEachIndexed
            }
            val goesOn = runStart >= 0 && earlier == runBefore + 1 && at == runAt + 1 && word.start < runEnd
            if (!goesOn) endRun()
            if (earlier == null) return@forEachIndexed
            if (!goesOn) runStart = word.start
            runEnd = word.end
            runBefore = earlier
            runAt = at
        }
        endRun()
        while (recent.isNotEmpty() && position + words.size - recent.first().second > policy.doublingWindowTokens) recent.removeFirst()
        position += words.size.coerceAtLeast(1)
        return triggers.values.sortedBy { if (it.deliberate) 0 else 1 }
    }

    companion object {
        private const val MAX_OFFERED = 64
        private const val MIN_DOUBLED_LENGTH = 4
        private const val REFIRE_WINDOWS = 4

        /** Latin letters are spelled out: `\w` is every script's on Android and ASCII on the desktop, and unspaced text has a letter before its `#`. */
        private val HASHTAG = Regex("(?<![A-Za-z0-9_#＃&/])[#＃](\\p{L}[\\p{L}\\p{M}\\p{N}_-]{1,48})")
        private val REMEMBER_PHRASE = Regex(
            "\\b(?:let me see what i remember about|let me recall|what do i remember about|what i remember about)\\s+([^.?!。？！।؟\\n]{2,80})",
            RegexOption.IGNORE_CASE,
        )
        private val WORD = Regex("\\p{L}[\\p{L}\\p{M}\\p{N}_-]*")
        private val STOPWORDS = setOf(
            "that", "this", "with", "from", "have", "will", "would", "should", "could", "there", "their", "they", "them",
            "then", "than", "what", "when", "where", "which", "while", "about", "into", "also", "just", "only", "very",
            "some", "more", "most", "other", "such", "need", "needs", "make", "made", "like", "want", "know", "think",
            "look", "here", "were", "been", "being", "does", "done", "each", "your", "ours", "mine", "it's", "let's",
            // Russian, Arabic, Hindi.
            "если", "чтобы", "когда", "также", "только", "может", "нужно", "можно", "будет", "этот", "этого", "который", "которые", "потому",
            "التي", "الذي", "هذا", "هذه", "ذلك", "يمكن", "عندما", "إلى", "على", "नहीं", "लेकिन", "क्योंकि", "अगर",
        )

        /** Repeated runs that name no topic, in the languages written without spaces. */
        private val GRAMMAR_RUNS = setOf(
            "我们", "可以", "这个", "那个", "需要", "应该", "因为", "所以", "如果", "但是", "一个", "没有", "什么", "现在", "然后", "已经", "可能", "他们", "自己", "不是",
            "我們", "這個", "那個", "應該", "因為", "沒有", "什麼", "現在", "然後", "已經",
            "그리고", "그런데", "하지만", "합니다", "입니다", "있습니다", "해야", "있는", "하는", "것을", "것이", "이것",
        )

        private const val KOREAN_PARTICLES = "은는이가을를의에도로와과"

        /**
         * What a repeated run is about: without the grammar at its ends (kana endings, a Chinese or Korean particle). Null when nothing is
         * left that names a topic.
         */
        private fun topicOf(run: String): String? {
            var topic = run.trim { it in '\u3040'..'\u309F' || it == '的' || it == '了' }
            if (topic.length > 2 && topic.last() in KOREAN_PARTICLES) topic = topic.dropLast(1)
            return topic.takeIf { it.characterCount() >= 2 && it !in GRAMMAR_RUNS }
        }

        /** "#gradle-cache" and "Gradle Cache" are one tag: lowercase, words separated by spaces. */
        fun normalizeTag(tag: String): String = tag.trim().removePrefix("#").removePrefix("＃").lowercase().replace(Regex("[-_\\s]+"), " ").trim()

        /** A tag as an agent writes it: "#gradle-cache". */
        fun hashtag(tag: String): String = "#" + normalizeTag(tag).replace(' ', '-')

        private fun stem(word: String): String = if (word.length > 4 && word.endsWith("s") && !word.endsWith("ss")) word.dropLast(1) else word
    }
}
