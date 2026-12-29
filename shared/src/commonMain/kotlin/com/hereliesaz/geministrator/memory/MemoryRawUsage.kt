package com.hereliesaz.geministrator.memory

/** What is held, shown to the keeper: the characters and the episodes of raw history. Nothing here ever shrinks the bank; it only counts. */
data class MemoryRawUsage(val characters: Long = 0, val episodes: Int = 0)

/** An episode's prompt is also the text of a chunk (its own, or its session's first episode's), so it is counted there and not again. */
internal fun MemoryEpisode.rawCharacters(): Long =
    if (chunks.isEmpty()) userPrompt.length.toLong() else chunks.sumOf { it.text.length.toLong() }

internal fun Collection<MemorySnapshot>.rawUsage(): MemoryRawUsage {
    val episodes = flatMap { it.episodes }
    return MemoryRawUsage(episodes.sumOf { it.rawCharacters() }, episodes.size)
}
