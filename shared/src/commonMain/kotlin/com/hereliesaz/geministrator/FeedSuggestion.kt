package com.hereliesaz.geministrator

/**
 * The suggestion shown in an empty feed: one of [options], chosen by [seed] so a given hive keeps its suggestion while it is on screen and
 * another one is likely to get another. `String.hashCode` is specified the same on every platform, so the choice is too. Null when there is
 * nothing to suggest. The keeper can send it with the arrow beside it, or tap the line and type over it.
 */
internal fun feedSuggestion(seed: String, options: List<String>): String? =
    if (options.isEmpty()) null else options[(seed.hashCode() and Int.MAX_VALUE) % options.size]
