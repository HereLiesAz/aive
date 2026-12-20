package com.hereliesaz.geministrator.memory

/** What is held, shown to the keeper: the characters and the episodes of raw history. Nothing here ever shrinks the bank; it only counts. */
data class MemoryRawUsage(val characters: Long = 0, val episodes: Int = 0)

internal fun MemoryEpisode.rawCharacters(): Long = userPrompt.length.toLong() + chunks.sumOf { it.text.length.toLong() }

internal fun Collection<MemorySnapshot>.rawUsage(): MemoryRawUsage {
    val episodes = flatMap { it.episodes }
    return MemoryRawUsage(episodes.sumOf { it.rawCharacters() }, episodes.size)
}
