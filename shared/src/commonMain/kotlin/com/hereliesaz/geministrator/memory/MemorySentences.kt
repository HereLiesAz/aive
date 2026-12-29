package com.hereliesaz.geministrator.memory

/**
 * Sentence split that never breaks inside URLs, paths, versions, decimals, dotted identifiers or
 * after common abbreviations; breaks at `.`/`!`/`?` runs followed by whitespace, and at line ends
 * that close a sentence.
 */
internal fun memorySentences(text: String): List<String> {
    val protected = BooleanArray(text.length)
    PROTECTED_SPANS.findAll(text).forEach { match -> for (k in match.range) protected[k] = true }
    val out = mutableListOf<String>()
    var start = 0
    var k = 0
    while (k < text.length) {
        val c = text[k]
        if ((c == '.' || c == '!' || c == '?') && !protected[k]) {
            var end = k + 1
            while (end < text.length && (text[end] == '.' || text[end] == '!' || text[end] == '?' || text[end] == '"' || text[end] == '\'' || text[end] == ')')) end++
            val followedBySpace = end >= text.length || text[end].isWhitespace()
            val word = text.substring(start, k).takeLastWhile { it.isLetter() || it == '.' }.lowercase()
            if (followedBySpace && word.trimEnd('.') !in SENTENCE_ABBREVIATIONS && !(word.length == 1 && word[0].isLetter())) {
                text.substring(start, end).trim().takeIf(String::isNotEmpty)?.let(out::add)
                start = end
            }
            k = end
            continue
        }
        if (c == '\n' && k + 1 < text.length && text[k + 1] == '\n') {
            text.substring(start, k).trim().takeIf(String::isNotEmpty)?.let(out::add)
            start = k + 1
        }
        k++
    }
    text.substring(start).trim().takeIf(String::isNotEmpty)?.let(out::add)
    return out
}

private val PROTECTED_SPANS = Regex(
    "https?://\\S*[\\w/=#&%-]|`[^`\\n]*`|(?:[\\w.@-]+/)+[\\w.@-]*[\\w@-]|\\bv?\\d+(?:\\.\\d+)+\\b|\\b\\d+\\.\\d+\\b|" +
        "[A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+(?:\\(\\))?|\\b[\\w-]+\\.[a-z]{1,5}\\b(?=\\s|$|[,;:)])|\\b(?:e\\.g|i\\.e|etc|vs|cf)\\.",
)
private val SENTENCE_ABBREVIATIONS = setOf(
    "e.g", "i.e", "etc", "vs", "approx", "cf", "fig", "no", "mr", "mrs", "ms", "dr", "st", "jr", "sr", "inc", "ltd", "al", "eg", "ie", "esp", "incl", "min", "max", "sec", "ref",
)
