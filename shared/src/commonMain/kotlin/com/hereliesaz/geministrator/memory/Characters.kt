package com.hereliesaz.geministrator.memory

/*
 * Lengths, cuts and order by character (Unicode code point), as the native core counts and sorts: a Kotlin String counts an emoji as two and
 * sorts it before U+E000 to U+FFFF.
 */

/** How many characters the text has. */
internal fun String.characterCount(): Int = count { !it.isLowSurrogate() }

/** The start of the text, at most [most] characters long; no character is cut in two. */
internal fun String.takeCharacters(most: Int): String {
    var end = 0
    var taken = 0
    while (end < length && taken < most) {
        end += if (this[end].isHighSurrogate() && end + 1 < length && this[end + 1].isLowSurrogate()) 2 else 1
        taken++
    }
    return substring(0, end)
}

/** Orders texts by character, as Rust orders a `str`. */
internal val CHARACTER_ORDER: Comparator<String> = Comparator { a, b ->
    val at = (0 until minOf(a.length, b.length)).firstOrNull { a[it] != b[it] }
    when {
        at == null -> a.length.compareTo(b.length)
        // Half of a pair stands for a character above every one that is written alone.
        a[at].isSurrogate() != b[at].isSurrogate() -> if (a[at].isSurrogate()) 1 else -1
        else -> a[at].compareTo(b[at])
    }
}
