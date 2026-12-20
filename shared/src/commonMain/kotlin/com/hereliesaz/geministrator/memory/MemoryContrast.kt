package com.hereliesaz.geministrator.memory

/**
 * Deterministic, non-judging contrast detection.
 *
 * A memory's **frame** is what it is about: its subject and the question or predicate it answers
 * ("I chose _ for the database"). Its **filler** is what it says in that slot ("Postgres"). Two
 * memories with the same frame and different fillers are a **contrast**: they are not similar
 * (condensing them would pick a filler), and neither is ranked as right. Detecting one is a text
 * diff, nothing more: align the two token sequences (longest common subsequence), and read a
 * contrast when the shared part carries content and an aligned slot holds different content words on
 * both sides, at least one of which looks like a filler (an entity, value, identifier or choice).
 *
 * It is surface alignment only: no parser, no roles beyond "the shared part" and "the slot".
 * Spelling variants of one name are folded first through [MemoryAliases] (an entity alias table), so
 * "Postgres" and "PostgreSQL" are the same filler. When WordNet is loaded ([MemoryLanguageResources]),
 * it refines a slot in two ways (see [MemoryContrastLexicon]): words that share a synset are one
 * filler said two ways ("begin" / "start"), not a contrast; and two different words under one parent
 * concept ("Monday" / "Tuesday", "red" / "blue") are fillers of one slot, so the slot contrasts even
 * when neither word otherwise looks like a filler. Without WordNet the detector behaves as before.
 */
internal object MemoryContrast {
    /** A filler slot: the aligned gap where the two texts say different things. */
    data class Slot(val left: List<String>, val right: List<String>)

    data class Contrast(
        /** Normalized frame: the shared tokens with `_` where a slot differs. Stable across pairs. */
        val frameKey: String,
        /** The frame as readable text (original casing of the left text, `_` for slots). */
        val frameText: String,
        /** Leading shared tokens before the first slot (approximate subject). Empty if none. */
        val subject: String,
        val slots: List<Slot>,
        /** Left filler (normalized slot words joined), one per slot, joined by " | ". */
        val leftFiller: String,
        val rightFiller: String,
        /** Fillers as written in each text. */
        val leftFillerText: String,
        val rightFillerText: String,
    )

    /** The contrast between [left] and [right], or null when they share no frame or differ in no filler. */
    fun between(
        left: String,
        right: String,
        wordNet: WordNetLexicon? = MemoryLanguageResources.loadedOrNull()?.wordNet,
    ): Contrast? {
        val lexicon = wordNet?.let(::MemoryContrastLexicon)
        // The alignment is quadratic in the token counts, so very long texts are compared on their start.
        val a = tokens(left).take(MAX_ALIGNED_TOKENS)
        val b = tokens(right).take(MAX_ALIGNED_TOKENS)
        if (a.isEmpty() || b.isEmpty()) return null
        val lcs = align(a.map { it.norm }, b.map { it.norm })
        val sharedContent = lcs.count { (i, _) -> a[i].content }
        val contentA = a.count { it.content }
        val contentB = b.count { it.content }
        if (sharedContent == 0 || sharedContent * 2 < minOf(contentA, contentB)) return null

        // Gaps between consecutive aligned pairs (and before the first / after the last) are slots.
        val slots = mutableListOf<Pair<List<Token>, List<Token>>>()
        val frame = mutableListOf<String>()
        val frameText = mutableListOf<String>()
        var pi = 0
        var pj = 0
        fun gap(toI: Int, toJ: Int) {
            val ga = a.subList(pi, toI)
            val gb = b.subList(pj, toJ)
            if (ga.isNotEmpty() || gb.isNotEmpty()) {
                slots += ga to gb
                frame += "_"
                frameText += "_"
            }
        }
        lcs.forEach { (i, j) ->
            gap(i, j)
            frame += a[i].norm
            frameText += a[i].raw
            pi = i + 1
            pj = j + 1
        }
        gap(a.size, b.size)

        // A slot is a filler contrast when both sides say something with content and the words differ
        // and at least one side's words look like a filler. A polarity slot (negation on one side only)
        // is also a contrast: same frame, opposite filler.
        val contrasting = slots.filter { (ga, gb) ->
            val ca = ga.filter { it.content }
            val cb = gb.filter { it.content }
            val substitution = ca.isNotEmpty() && cb.isNotEmpty() &&
                ca.map { it.norm }.toSet() != cb.map { it.norm }.toSet() &&
                lexicon?.sameWords(ca.map { it.norm }, cb.map { it.norm }) != true &&
                (ca.any { it.filler } || cb.any { it.filler } || lexicon?.siblings(ca.map { it.norm }, cb.map { it.norm }) == true)
            val polarity = ga.any { it.negation } != gb.any { it.negation }
            substitution || polarity
        }
        if (contrasting.isEmpty()) return null

        val firstSlot = frame.indexOf("_")
        val subject = frameText.take(if (firstSlot < 0) frameText.size else firstSlot).joinToString(" ")
        fun filler(side: List<List<Token>>, raw: Boolean) =
            side.joinToString(" | ") { slot -> slot.joinToString(" ") { if (raw) it.raw else it.norm } }
        return Contrast(
            frameKey = frame.joinToString(" "),
            frameText = frameText.joinToString(" "),
            subject = subject,
            slots = contrasting.map { (ga, gb) -> Slot(ga.map { it.norm }, gb.map { it.norm }) },
            leftFiller = filler(contrasting.map { it.first }, raw = false),
            rightFiller = filler(contrasting.map { it.second }, raw = false),
            leftFillerText = filler(contrasting.map { it.first }, raw = true),
            rightFillerText = filler(contrasting.map { it.second }, raw = true),
        )
    }

    fun contrasts(
        left: String,
        right: String,
        wordNet: WordNetLexicon? = MemoryLanguageResources.loadedOrNull()?.wordNet,
    ): Boolean = between(left, right, wordNet) != null

    /**
     * What a memory must say to **bridge** a contrast: the content words of its frame (at least half of
     * them) and the content words of each side's filler, slot by slot. A bridge is a later memory that is
     * about the same frame and states both fillers in any wording ("black, not blue", "was thought to be blue but is
     * black", "maybe blue, maybe black"). Deciding that is a word check against what the contrast step
     * already recorded; it never reads which filler is right.
     */
    internal data class BridgeTerms(val frame: Set<String>, val slots: List<Pair<Set<String>, Set<String>>>)

    /**
     * The terms a bridge of the contrast recorded as ([frameKey], [leftFiller], [rightFiller]) (the
     * strings [Contrast] carries and the divergence marker stores) must state, or null when the contrast
     * cannot be bridged by words: a slot that holds content on one side only (a polarity contrast such as
     * "enabled" against "not enabled") has no filler word to look for.
     */
    internal fun bridgeTerms(frameKey: String, leftFiller: String, rightFiller: String): BridgeTerms? {
        val frame = frameKey.split(' ').filter { it.isNotBlank() && it != "_" && isContentWord(it) }.toSet()
        if (frame.isEmpty()) return null
        val left = leftFiller.split(SLOT_SEPARATOR)
        val right = rightFiller.split(SLOT_SEPARATOR)
        if (left.size != right.size) return null
        val slots = left.indices.map { fillerWords(left[it]) to fillerWords(right[it]) }
        if (slots.isEmpty() || slots.any { (l, r) -> l.isEmpty() || r.isEmpty() }) return null
        return BridgeTerms(frame, slots)
    }

    /** True when [text] is about the frame of [terms] and states the words of both of its fillers. */
    internal fun bridges(terms: BridgeTerms, text: String): Boolean {
        val words = wordsOf(text)
        return aboutFrame(terms, words) && terms.slots.all { (l, r) -> words.containsAll(l) && words.containsAll(r) }
    }

    /** True when [text] is about the frame of [terms] and states at least one side of it (the filler of A or of B). */
    internal fun statesSide(terms: BridgeTerms, text: String): Boolean {
        val words = wordsOf(text)
        return aboutFrame(terms, words) && terms.slots.any { (l, r) -> words.containsAll(l) || words.containsAll(r) }
    }

    /** About the frame: at least half of its content words, the same share the contrast step asks of the shared part. */
    private fun aboutFrame(terms: BridgeTerms, words: Set<String>): Boolean = terms.frame.count { it in words } * 2 >= terms.frame.size

    /**
     * True when the newer memory [newer] settles its contrast with [older]: the newest wording carries the
     * result, so the older one folds into it (and becomes history). Every contrasting slot must be one of
     *
     * - both sides hold content and [newer] also states the older side's words (it names the filler it
     *   replaces, as a bridge does);
     * - only the older side holds content and it is negated ("black, not blue"): [newer] restates what is
     *   left;
     * - only the newer side holds content and the older memory already states those words elsewhere:
     *   [newer] adds a polarity to a filler the older one named ("black" then "black, not blue").
     *
     * A newer memory that does not mention the older filler settles nothing: the pair stays side by side,
     * and a polarity change alone ("enabled" then "not enabled") settles nothing either. Memories without a
     * contrast are not settled here (they agree and fold by the ordinary rule).
     */
    internal fun settles(older: String, newer: String, wordNet: WordNetLexicon? = MemoryLanguageResources.loadedOrNull()?.wordNet): Boolean {
        val contrast = between(older, newer, wordNet) ?: return false
        val newerWords = wordsOf(newer)
        val olderWords = wordsOf(older)
        return contrast.slots.all { slot ->
            val left = slot.left.filter(::isContentWord)
            val right = slot.right.filter(::isContentWord)
            when {
                left.isNotEmpty() && right.isNotEmpty() -> newerWords.containsAll(left)
                left.isNotEmpty() -> slot.left.any { it in NEGATIONS } && slot.right.none { it in NEGATIONS }
                right.isNotEmpty() -> olderWords.containsAll(right)
                else -> false
            }
        }
    }

    /** True when [text] states every content word of both fillers (the filler half of [bridges]; subject is judged separately). */
    internal fun statesFillers(terms: BridgeTerms, text: String): Boolean {
        val words = wordsOf(text)
        return terms.slots.all { (l, r) -> words.containsAll(l) && words.containsAll(r) }
    }

    /** The share (0..1) of the frame's content words that [text] states: the word half of 'about the subject'. */
    internal fun frameShare(terms: BridgeTerms, text: String): Double {
        val words = wordsOf(text)
        return terms.frame.count { it in words }.toDouble() / terms.frame.size
    }

    /** The normalized words of [text] (aliases folded), a quoted filler also by its own words. */
    private fun wordsOf(text: String): Set<String> = buildSet {
        tokens(text).forEach { token ->
            add(token.norm)
            if (' ' in token.norm) addAll(token.norm.split(' ').filter(String::isNotBlank))
        }
    }

    private fun fillerWords(filler: String): Set<String> = filler.split(' ').filter { it.isNotBlank() && isContentWord(it) }.toSet()

    private fun isContentWord(norm: String): Boolean = norm !in FUNCTION_WORDS && norm !in NEGATIONS

    private const val SLOT_SEPARATOR = " | "

    /** True when any two of [texts] contrast. */
    fun anyContrast(texts: List<String>, wordNet: WordNetLexicon? = MemoryLanguageResources.loadedOrNull()?.wordNet): Boolean {
        for (i in texts.indices) for (j in i + 1 until texts.size) if (contrasts(texts[i], texts[j], wordNet)) return true
        return false
    }

    internal data class Token(
        val raw: String,
        val norm: String,
        val content: Boolean,
        val filler: Boolean,
        val negation: Boolean,
    )

    internal fun tokens(text: String): List<Token> {
        val result = mutableListOf<Token>()
        var sentenceStart = true
        TOKEN.findAll(text).forEach { match ->
            if (match.value.length == 1 && match.value[0] in ".!?;") {
                sentenceStart = true
                return@forEach
            }
            val raw = match.value.trim('\'', '"', '`')
            if (raw.isBlank()) return@forEach
            val lower = raw.lowercase()
            val norm = MemoryAliases.canonical(lower)
            val negation = lower in NEGATIONS
            val function = lower in FUNCTION_WORDS || negation
            val quoted = match.value.length > raw.length && match.value.first() in "'\"`"
            val identifier = raw.any(Char::isDigit) || raw.contains('_') || raw.contains('.') || raw.contains('/') ||
                (raw.drop(1).any(Char::isUpperCase) && raw.any(Char::isLowerCase))
            // A capitalized word is a name unless it only starts a sentence; "We", "The" are function words anyway.
            val name = raw.first().isUpperCase() && (!sentenceStart || raw.length > 1 && raw.drop(1).any(Char::isUpperCase) || lower !in COMMON_SENTENCE_STARTERS)
            val filler = !function && (quoted || identifier || name || lower in VALUE_WORDS || norm != lower)
            result += Token(raw = raw, norm = norm, content = !function, filler = filler, negation = negation)
            sentenceStart = false
        }
        return result
    }

    /** Longest common subsequence of [a] and [b] as index pairs, in order (classic dynamic programming). */
    private fun align(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
        val n = a.size
        val m = b.size
        val table = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            table[i][j] = if (a[i] == b[j]) table[i + 1][j + 1] + 1 else maxOf(table[i + 1][j], table[i][j + 1])
        }
        val pairs = mutableListOf<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> { pairs += i to j; i++; j++ }
                table[i + 1][j] >= table[i][j + 1] -> i++
                else -> j++
            }
        }
        return pairs
    }

    internal const val MAX_ALIGNED_TOKENS = 512

    private val TOKEN = Regex("\"[^\"]{1,80}\"|`[^`]{1,80}`|[A-Za-z0-9_][A-Za-z0-9_./+#'-]*[A-Za-z0-9_+#]|[A-Za-z0-9]|[.!?;]")

    private val NEGATIONS = setOf("not", "never", "no", "none", "cannot", "can't", "don't", "doesn't", "isn't", "won't", "without", "nor")

    /** Words that carry structure, not content: they can be shared but never make a slot a contrast. */
    private val FUNCTION_WORDS = setOf(
        "a", "an", "the", "of", "to", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was", "were",
        "be", "been", "being", "by", "as", "it", "its", "that", "this", "these", "those", "from", "into", "than",
        "then", "so", "do", "does", "did", "has", "have", "had", "will", "would", "can", "could", "should", "may",
        "might", "must", "we", "you", "i", "they", "he", "she", "them", "our", "your", "their", "my", "me", "us",
        "if", "but", "also", "just", "only", "very", "any", "all", "each", "some", "more", "most", "other", "such",
        "about", "over", "under", "after", "before", "when", "where", "which", "who", "what", "why", "how", "there",
        "here", "now", "still", "yet", "via", "per", "out", "up", "down", "off", "instead", "again", "too",
    )

    /** Sentence-initial capitals that are ordinary words, not names. Other sentence-initial capitals count as names. */
    private val COMMON_SENTENCE_STARTERS = setOf(
        "use", "used", "using", "chose", "choose", "set", "fixed", "fix", "added", "add", "removed", "remove",
        "switched", "moved", "changed", "decided", "build", "built", "run", "ran", "test", "tests", "keep", "kept",
        "please", "next", "then", "first", "finally", "yes", "ok", "okay", "memory", "after", "before",
    )

    /** Lowercase words that are values or choices rather than topic words. */
    private val VALUE_WORDS = setOf(
        "true", "false", "on", "off", "enabled", "disabled", "yes", "no", "always", "never", "required", "optional",
        "allowed", "forbidden", "public", "private", "sync", "async", "tabs", "spaces", "debug", "release",
        "dark", "light", "left", "right", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
    )
}

/**
 * WordNet as contrast detection uses it: synonymy and sibling concepts, over the most frequent senses
 * only, so a rare sense neither folds nor splits a pair. Words are looked up by their base forms
 * (morphy) as nouns and verbs; adjectives and adverbs carry no synsets in the packed resource.
 */
internal class MemoryContrastLexicon(private val wordNet: WordNetLexicon) {
    private fun senses(word: String, limit: Int): List<Int> =
        listOf(WordNetLexicon.Pos.Noun, WordNetLexicon.Pos.Verb).flatMap { pos ->
            wordNet.baseForms(word, pos).flatMap { wordNet.senses(it, pos).take(limit).asIterable() }
        }.distinct()

    /** True when [a] and [b] share a synset among their [SYNONYM_SENSES] most frequent senses. */
    fun synonyms(a: String, b: String): Boolean =
        a == b || senses(a, SYNONYM_SENSES).toSet().let { left -> left.isNotEmpty() && senses(b, SYNONYM_SENSES).any { it in left } }

    /**
     * True when each side's content words pair one to one with the other side's, identical or
     * synonymous: the slot says the same thing in other words.
     */
    fun sameWords(left: List<String>, right: List<String>): Boolean {
        if (left.size != right.size) return false
        val remaining = right.toMutableList()
        return left.all { word -> remaining.firstOrNull { synonyms(word, it) }?.also { remaining.remove(it) } != null }
    }

    /**
     * True when some word of [left] and some word of [right] are different concepts under one parent:
     * their most frequent senses are not synonyms, sit in the same lexicographer file, and reach a
     * common hypernym within [SIBLING_DEPTH] levels.
     */
    fun siblings(left: List<String>, right: List<String>): Boolean =
        left.any { a -> right.any { b -> a != b && !synonyms(a, b) && siblingSenses(a, b) } }

    private fun siblingSenses(a: String, b: String): Boolean {
        val first = senses(a, 1)
        val second = senses(b, 1)
        return first.any { x ->
            second.any { y ->
                if (x == y || wordNet.posOf(x) != wordNet.posOf(y) || wordNet.lexname(x) != wordNet.lexname(y)) return@any false
                val above = ancestors(x)
                val other = ancestors(y)
                // One under the other ("dog" / "canine") is a generalization, not two alternatives.
                y !in above && x !in other && above.any { it in other }
            }
        }
    }

    private fun ancestors(synset: Int): Set<Int> {
        val found = HashSet<Int>()
        var frontier = wordNet.hypernyms(synset).toList()
        repeat(SIBLING_DEPTH) {
            found += frontier
            frontier = frontier.flatMap { wordNet.hypernyms(it).asIterable() }.filter { it !in found }
        }
        return found
    }

    private companion object {
        const val SYNONYM_SENSES = 3
        const val SIBLING_DEPTH = 2
    }
}

/**
 * Entity alias table: spellings of one name fold to one canonical key before contrast detection, so
 * "Postgres" vs "PostgreSQL" is the same filler, not a contrast. Deliberately small and explicit;
 * extend it with names this codebase actually meets. Folding is case-insensitive and exact (no fuzzy
 * matching), so it can never merge two different names.
 */
internal object MemoryAliases {
    private val groups: List<Set<String>> = listOf(
        setOf("postgresql", "postgres", "psql", "pgsql"),
        setOf("mysql", "my-sql"),
        setOf("sqlite", "sqlite3"),
        setOf("mongodb", "mongo"),
        setOf("javascript", "js", "ecmascript"),
        setOf("typescript", "ts"),
        setOf("python", "py", "python3"),
        setOf("kubernetes", "k8s"),
        setOf("github", "gh"),
        setOf("macos", "osx", "os-x"),
        setOf("windows", "win32"),
        setOf("webassembly", "wasm"),
        setOf("nodejs", "node.js"),
        setOf("dotnet", ".net"),
        setOf("redis", "redis-server"),
        setOf("ok", "okay"),
    )

    private val canonicalOf: Map<String, String> = buildMap {
        groups.forEach { group ->
            val canonical = group.first()
            group.forEach { put(it, canonical) }
        }
    }

    fun canonical(lowercaseWord: String): String = canonicalOf[lowercaseWord] ?: lowercaseWord

    /** Every spelling in [lowercaseWord]'s group, itself included; just the word when it has none. */
    fun group(lowercaseWord: String): Set<String> = groups.firstOrNull { lowercaseWord in it } ?: setOf(lowercaseWord)
}
