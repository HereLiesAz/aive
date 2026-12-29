package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Valid time is kept apart from ingest time and has no end. */
class MemoryValidTimeTest {
    @Test
    fun validFromDefaultsToCreatedAt() {
        val node = MemoryNode(MemoryNodeId("n"), MemoryNodeKind.Context, "The pool is shared.", createdAtEpochMillis = 42L)
        assertEquals(42L, node.validFromEpochMillis)
        val dated = node.copy(validFromEpochMillis = 7L)
        assertEquals(7L, dated.validFromEpochMillis)
        assertEquals(42L, dated.createdAtEpochMillis)
    }

    @Test
    fun legacyRowsLoadWithValidFromAtCreatedAt() {
        val json = MemoryPersistence.defaultJson
        // Rows written before valid time existed: no validFromEpochMillis, no occurredAtEpochMillis.
        val node = json.decodeFromString(
            MemoryNode.serializer(),
            """{"id":{"value":"legacy"},"kind":"Context","text":"The pool is shared.","createdAtEpochMillis":1234}""",
        )
        assertEquals(1234L, node.validFromEpochMillis)
        val episode = json.decodeFromString(
            MemoryEpisode.serializer(),
            """{"id":{"value":"e"},"sourceSessionId":"s","userPrompt":"p","chunks":[],"createdAtEpochMillis":5}""",
        )
        assertNull(episode.occurredAtEpochMillis)
        val dated = node.copy(validFromEpochMillis = 99L)
        assertEquals(dated, json.decodeFromString(MemoryNode.serializer(), json.encodeToString(MemoryNode.serializer(), dated)))
    }

    @Test
    fun extractionTakesTheSourceTimeWhenTheSourceCarriesOne() = runBlocking {
        val store = rustMemoryStore()
        val entry = MemoryConsolidationQueue(store).enqueueBank(
            MemoryBankRequest(
                sourceSessionId = "commit-hook",
                text = "Switched the build to Gradle 9.",
                bankedAtEpochMillis = 900L,
                occurredAtEpochMillis = 500L,
            ),
        )
        val dated = store.read().episodes.single { it.id == entry.episodeId }
        assertEquals(500L, dated.occurredAtEpochMillis)
        assertEquals(900L, dated.createdAtEpochMillis)
        val undated = episode("undated", createdAt = 950L)

        val snapshot = MemorySnapshot(episodes = listOf(dated, undated))
        val stamped = MemoryValidTime.stampExtracted(
            rustMemoryStore(snapshot),
            listOf(context("from-dated", "Gradle 9 builds it.", dated.id, 1000L), context("from-undated", "Something else.", undated.id, 1000L)),
        ).associateBy { it.id.value }

        assertEquals(500L, stamped.getValue("from-dated").validFromEpochMillis)
        assertEquals(1000L, stamped.getValue("from-dated").createdAtEpochMillis)
        assertEquals(1000L, stamped.getValue("from-undated").validFromEpochMillis)
    }

    @Test
    fun aMemoryIsRecalledAsOfAnyTimeFromWhenItBecameTrueAndALaterOneDoesNotEndIt() = runBlocking {
        val source = episode("source", createdAt = 1L)
        val nodes = listOf(100L, 200L).mapIndexed { offset, validFrom ->
            context("c-${offset + 1}", "The connection pool is shared.", source.id, createdAt = offset + 1L, validFrom = validFrom)
        }
        val tool = NativeBackedMemoryTool(rustMemoryStore(MemorySnapshot(episodes = listOf(source), nodes = nodes)))
        suspend fun recalled(at: Long?) = tool
            .grip(MemoryQuery("connection pool", MemoryResolution.Context, validAtEpochMillis = at))
            .hits.map { it.node.id.value }.toSet()

        assertEquals(emptySet<String>(), recalled(50L), "nothing was true yet")
        assertEquals(setOf("c-1"), recalled(150L), "c-2 was not yet true")
        assertEquals(setOf("c-1", "c-2"), recalled(400L))
        assertEquals(setOf("c-1", "c-2"), recalled(null))
    }

    @Test
    fun temporalIndexBucketsByValidTimeWhenAsked() {
        val hour = MemoryTemporalLevel.OneHour.durationMillis
        val late = episode("late", createdAt = 0L).copy(occurredAtEpochMillis = hour)
        val undated = episode("undated", createdAt = 0L)

        val ingest = MemoryTemporalIndex.build(listOf(late, undated))
        assertEquals(1, ingest.buckets.size)
        assertEquals(0L, ingest.bucketsForEpisode(late.id).single().startEpochMillis)

        val valid = MemoryTemporalIndex.build(listOf(late, undated), MemoryTimeAxis.Valid)
        assertEquals(hour, valid.bucketsForEpisode(late.id).single().startEpochMillis)
        assertEquals(0L, valid.bucketsForEpisode(undated.id).single().startEpochMillis)
        assertTrue(valid.buckets.all { it.level == MemoryTemporalLevel.FifteenMinutes })
    }

    private fun context(id: String, text: String, episodeId: MemoryEpisodeId, createdAt: Long, validFrom: Long = createdAt) = MemoryNode(
        id = MemoryNodeId(id),
        kind = MemoryNodeKind.Context,
        text = text,
        sourceEpisodeIds = setOf(episodeId),
        createdAtEpochMillis = createdAt,
        validFromEpochMillis = validFrom,
    )

    private fun episode(id: String, createdAt: Long) = MemoryEpisode(
        id = MemoryEpisodeId(id),
        sourceSessionId = "session-$id",
        userPrompt = "prompt-$id",
        chunks = emptyList(),
        createdAtEpochMillis = createdAt,
    )

    @Test
    fun episodesAroundAreThoseInTheSameFinestBucket() {
        val quarter = MemoryTemporalLevel.FifteenMinutes.durationMillis
        val a = episode("a", createdAt = 0L)
        val b = episode("b", createdAt = quarter / 2)
        val far = episode("far", createdAt = 10 * quarter)
        val index = MemoryTemporalIndex.build(listOf(a, b, far))
        val around = index.bucketsForEpisode(a.id).minByOrNull { it.endEpochMillisExclusive - it.startEpochMillis }!!.episodeIds - a.id
        assertEquals(setOf(b.id), around)
    }
}
