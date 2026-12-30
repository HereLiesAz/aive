package com.hereliesaz.geministrator.memory

/** A word of a text, or a piece of a run that is written without spaces, and where it stands. */
internal class MemoryWord(val text: String, val start: Int, val end: Int, val piece: Boolean)

/**
 * Where words are, in any script. Most scripts part them with spaces. Chinese, Japanese, Korean (whose particles are joined to the noun),
 * Thai, Lao, Khmer and Burmese do not, so a run in one of those is read as overlapping pieces: two characters where a character is a
 * syllable or more, four where it is a letter.
 */
internal object MemoryWords {
    private const val SYLLABLES = 2
    private const val LETTERS = 4

    /** How long the pieces of a run in [c]'s script are; 0 for a script that parts its words with spaces. */
    private fun pieceLength(c: Char): Int = when (c) {
        in '\u3005'..'\u3007', in '\u3040'..'\u30FF', in '\u31F0'..'\u31FF', in '\u3400'..'\u4DBF', in '\u4E00'..'\u9FFF',
        in '\uF900'..'\uFAFF', in '\uD840'..'\uD888', in '\uAC00'..'\uD7A3' -> SYLLABLES
        in '\u0E00'..'\u0EFF', in '\u1000'..'\u109F', in '\u1780'..'\u17FF' -> LETTERS
        else -> 0
    }

    /** Whether [text] has a character of a script that does not part its words with spaces. */
    fun hasUnspaced(text: String): Boolean = text.any { pieceLength(it) > 0 }

    /** Whether the bank's word index may hold no word that is [text]'s: it parts words at vowel signs, and does not part an unspaced run. */
    fun mayMissIndex(text: String): Boolean = text.any {
        pieceLength(it) > 0 || it.category == CharCategory.NON_SPACING_MARK || it.category == CharCategory.COMBINING_SPACING_MARK
    }

    /** The words of each run that [run] finds in [text], in order. */
    fun of(text: String, run: Regex): List<MemoryWord> = run.findAll(text).flatMap { match ->
        val out = mutableListOf<MemoryWord>()
        // Characters, not halves of one.
        val starts = match.range.filter { !text[it].isLowSurrogate() } + (match.range.last + 1)
        var from = 0
        while (from < starts.size - 1) {
            val length = pieceLength(text[starts[from]])
            var to = from + 1
            while (to < starts.size - 1 && pieceLength(text[starts[to]]) == length) to++
            if (length == 0 || to - from < length) {
                out += MemoryWord(text.substring(starts[from], starts[to]), starts[from], starts[to], piece = false)
            } else {
                for (at in from..to - length) {
                    out += MemoryWord(text.substring(starts[at], starts[at + length]), starts[at], starts[at + length], piece = true)
                }
            }
            from = to
        }
        out
    }.toList()
}
