package com.hereliesaz.geministrator.memory

/** What a chat's word that is in a tag scores: a little under an exact tag search, as recall scores it. */
internal const val KEYWORD_RELEVANCE = 0.9f

/**
 * The words a tag is found by: its own text and each word of it, in lower case, and nothing else. The bank looks them up in its word index
 * ([MemoryStore.tagsByWords]), so no table of tags is held for the cues.
 */
internal object MemoryTagWords {
    val TAG_KINDS: Set<MemoryNodeKind> = setOf(MemoryNodeKind.NounTag, MemoryNodeKind.VerbTag)

    private val WORD_BREAK = Regex("[^\\p{L}\\p{N}_-]+")

    fun tokens(text: String): List<String> = text.lowercase().split(WORD_BREAK).filter(String::isNotEmpty)

    /** What the tag [text] is found by. */
    fun of(text: String): List<String> {
        val words = tokens(text)
        return if (words.isEmpty()) emptyList() else words.filter { it.characterCount() > 1 } + words.joinToString(" ")
    }

    /** What [text] asks for: its words (minus [dropWord], the stopword/common-word filter) and every adjacent 2- and 3-word phrase, as-is. */
    inline fun asked(text: String, dropWord: (String) -> Boolean): List<String> {
        val words = tokens(text)
        val phrases = (2..3).flatMap { n -> words.windowed(n).map { it.joinToString(" ") } }
        return (words.filterNot(dropWord) + phrases).distinct()
    }
}
