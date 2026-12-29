package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MemoryTemporalProgrammaticTest {
    @Test
    fun temporalIndexRollsOlderBucketsUpWithoutLosingEpisodeProvenance() {
        val quarterHour = MemoryTemporalLevel.FifteenMinutes.durationMillis
        val episodes = (0 until (14 * 24 * 4)).map { index ->
            episode(
                id = "episode-$index",
                timestamp = index.toLong() * quarterHour,
                projectId = "project",
            )
        }

        val index = MemoryTemporalIndex.build(episodes)
        val byLevel = index.buckets.groupBy(MemoryTemporalBucket::level)

        assertTrue(byLevel[MemoryTemporalLevel.FifteenMinutes].orEmpty().size <= 8)
        assertTrue(byLevel[MemoryTemporalLevel.OneHour].orEmpty().size <= 6)
        assertTrue(byLevel[MemoryTemporalLevel.SixHours].orEmpty().size <= 3)
        assertTrue(byLevel[MemoryTemporalLevel.TwelveHours].orEmpty().size <= 2)
        assertTrue(byLevel[MemoryTemporalLevel.Day].orEmpty().size <= 7)
        assertTrue(byLevel[MemoryTemporalLevel.Week].orEmpty().isNotEmpty())

        val represented = index.buckets.flatMap { it.episodeIds }
        assertEquals(episodes.size, represented.size)
        assertEquals(episodes.mapTo(linkedSetOf(), MemoryEpisode::id), represented.toSet())
    }

    @Test
    fun sparseLongHistoryRollsByOrderedParentGroupsWithoutLosingEpisodes() {
        val spacing = 8L * MemoryTemporalLevel.Day.durationMillis
        val episodes = (0 until 512).map { index ->
            episode(
                id = "sparse-$index",
                timestamp = index.toLong() * spacing,
                projectId = "project",
            )
        }

        val index = MemoryTemporalIndex.build(episodes)
        val represented = index.buckets.flatMap { it.episodeIds }

        assertEquals(episodes.size, represented.size)
        assertEquals(episodes.mapTo(linkedSetOf(), MemoryEpisode::id), represented.toSet())
        assertTrue(index.buckets.count { it.level == MemoryTemporalLevel.FifteenMinutes } <= 8)
        assertTrue(index.buckets.count { it.level == MemoryTemporalLevel.OneHour } <= 6)
        assertTrue(index.buckets.count { it.level == MemoryTemporalLevel.SixHours } <= 3)
        assertTrue(index.buckets.count { it.level == MemoryTemporalLevel.TwelveHours } <= 2)
        assertTrue(index.buckets.count { it.level == MemoryTemporalLevel.Day } <= 7)
        assertTrue(index.buckets.any { it.level == MemoryTemporalLevel.Week })
    }

    @Test
    fun eightQuarterHourBucketsRemainGranularAndNinthRollsOldestWindowUp() {
        val quarterHour = MemoryTemporalLevel.FifteenMinutes.durationMillis
        val eight = (0 until 8).map { index -> episode("e$index", index.toLong() * quarterHour, "project") }
        val eightIndex = MemoryTemporalIndex.build(eight)
        assertEquals(8, eightIndex.buckets.count { it.level == MemoryTemporalLevel.FifteenMinutes })
        assertEquals(0, eightIndex.buckets.count { it.level == MemoryTemporalLevel.OneHour })

        val nine = eight + episode("e8", 8L * quarterHour, "project")
        val nineIndex = MemoryTemporalIndex.build(nine)
        assertTrue(nineIndex.buckets.count { it.level == MemoryTemporalLevel.FifteenMinutes } <= 8)
        assertTrue(nineIndex.buckets.any { it.level == MemoryTemporalLevel.OneHour })
        assertEquals(9, nineIndex.buckets.sumOf { it.episodeIds.size })
    }

    private fun episode(
        id: String,
        timestamp: Long,
        projectId: String? = null,
        taskRunId: String? = null,
    ) = MemoryEpisode(
        id = MemoryEpisodeId(id),
        sourceSessionId = "session-$id",
        projectId = projectId,
        taskRunId = taskRunId,
        userPrompt = "prompt-$id",
        chunks = emptyList(),
        createdAtEpochMillis = timestamp,
    )
}
