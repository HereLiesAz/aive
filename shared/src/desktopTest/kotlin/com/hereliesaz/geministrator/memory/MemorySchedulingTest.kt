package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals

/** Small, urgent work goes ahead of the long: the keeper's own memories before the backlog, the older first. */
class MemorySchedulingTest {
    private fun entry(id: String, priority: MemoryQueuePriority, created: Long) = MemoryQueueEntry(
        id = MemoryQueueId(id), sequence = created, episodeId = MemoryEpisodeId("e-$id"), stage = MemoryConsolidationStage.entries.first(),
        priority = priority, createdAtEpochMillis = created,
    )

    @Test
    fun theKeepersOwnMemoriesComeBeforeAnOlderBacklog() {
        val backlog = "a" to entry("old", MemoryQueuePriority.Normal, created = 1L)
        val deliberate = "b" to entry("new", MemoryQueuePriority.Next, created = 99L)
        assertEquals("b", mostUrgent(backlog, deliberate).first)
        assertEquals("b", mostUrgent(deliberate, backlog).first)
    }

    @Test
    fun ofTheSamePriorityTheOlderGoesFirstAcrossBanks() {
        val older = "a" to entry("x", MemoryQueuePriority.Normal, created = 5L)
        val newer = "b" to entry("y", MemoryQueuePriority.Normal, created = 9L)
        assertEquals("a", mostUrgent(newer, older).first)
        assertEquals("a", mostUrgent(older, newer).first)
        assertEquals("a", mostUrgent(null, older).first)
    }
}
