package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A failing packet must not hold the queue forever, and an answer in another shape is an error, not nothing. */
class MemoryConsolidationRecoveryTest {
    private val policy = MemoryConsolidationPolicy(
        maxAttempts = 3,
    )

    @Test
    fun permanentFailureParksAfterMaxAttemptsAndUnblocksTheQueue() = runBlocking {
        val broken = episode("broken", chunk = "always fails")
        val healthy = episode("healthy", chunk = "fine")
        val store = rustMemoryStore()
        store.commit(
            0,
            MemoryStoreMutation(
                episodesToAdd = listOf(broken, healthy),
                queueUpserts = listOf(queued("q-broken", 1, broken.id), queued("q-healthy", 2, healthy.id)),
            ),
        )
        val manager = object : MemoryManagerAgent {
            override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
                check(packet.episodeId != broken.id) { "model output unusable" }
                return MemoryMutationBatch()
            }
        }
        val consolidator = MemoryConsolidator(store, manager, policy)

        repeat(3) { assertIs<MemoryConsolidationResult.Failed>(consolidator.processNext(10L)) }
        // Parked: the next call reaches the healthy entry instead of retrying the broken one.
        var result = consolidator.processNext(10L)
        while (result !is MemoryConsolidationResult.Idle) {
            assertTrue(result !is MemoryConsolidationResult.Failed, "healthy entry failed: $result")
            result = consolidator.processNext(10L)
        }

        val queue = store.read().queue.associateBy { it.id.value }
        assertEquals(MemoryQueueStatus.Failed, queue.getValue("q-broken").status)
        assertEquals(3, queue.getValue("q-broken").attempt)
        assertEquals("model output unusable", queue.getValue("q-broken").lastError)
        assertEquals(MemoryQueueStatus.Complete, queue.getValue("q-healthy").status)
    }

    @Test
    fun similarMemoriesBecomeOneLinkedToThemAndNoClerkIsAsked() = runBlocking {
        val source = episode("source")
        val nodes = listOf("The connection pool is shared.", "The connection pool is shared.", "The connection pool is shared by the gateway.").mapIndexed { index, text ->
            MemoryNode(MemoryNodeId("c-${index + 1}"), MemoryNodeKind.Context, text, sourceEpisodeIds = setOf(source.id), createdAtEpochMillis = index + 1L)
        }
        val store = rustMemoryStore()
        store.commit(
            0,
            MemoryStoreMutation(
                episodesToAdd = listOf(source),
                nodesToAdd = nodes,
                edgesToAdd = nodes.zipWithNext().mapIndexed { index, (from, to) ->
                    MemoryEdge(MemoryEdgeId("similar-$index"), from.id, to.id, MemoryRelationKind.SimilarTo, 1f, createdAtEpochMillis = 5L)
                },
                queueUpserts = listOf(queued("q-consolidate", 1, source.id).copy(stage = MemoryConsolidationStage.Consolidation)),
            ),
        )
        val noClerk = object : MemoryManagerAgent {
            override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch = error("consolidation asks no clerk")
        }

        assertIs<MemoryConsolidationResult.Completed>(MemoryConsolidator(store, noClerk, policy).processNext(10L))

        val snapshot = store.read()
        val one = snapshot.nodes.single { it.id.value.startsWith("consolidated:") }
        assertTrue("connection pool" in one.text && "gateway" in one.text, one.text)
        val members = snapshot.edges.filter { it.relation == MemoryRelationKind.ConsolidatedFrom && it.from == one.id }.map { it.to.value }
        assertEquals(setOf("c-1", "c-2", "c-3"), members.toSet())
        assertTrue(snapshot.nodes.map { it.id }.containsAll(nodes.map { it.id }), "what it was made from is kept")
    }

    @Test
    fun structuredAgentRejectsOtherSchemas() = runBlocking {
        fun agent(answer: String) = StructuredMemoryMicroAgent(
            role = MemoryMicroAgentRole.Sectioner,
            model = MemoryMicroAgentModelSpec("portable-memory"),
            runtime = FixedRuntime(answer),
            nowEpochMillis = { 1L },
        )
        val packet = MemoryWorkPacket(
            queueId = MemoryQueueId("q"),
            episodeId = MemoryEpisodeId("e"),
            stage = MemoryConsolidationStage.Sectioning,
            packetKey = "s0",
            items = listOf(MemoryWorkItem("chunk", "chunk", "remember this")),
            instruction = "section",
        )
        // JSON in another shape used to decode to an empty proposal and silently drop the packet.
        val otherShape = """{"mutations":[{"op":"segment","target_ref":"chunk","payload":{}}]}"""
        val failure = assertFailsWith<IllegalArgumentException> {
            agent(otherShape).process(packet)
        }
        assertTrue("mutations" in failure.message.orEmpty())
    }

    /** A phrase or a summary is made of the chat's own words: a clerk that writes others, or leaves a memory out, is not followed. */
    @Test
    fun aHostedClerkIsFollowedOnlyInTheChatsOwnWords(): Unit = runBlocking {
        suspend fun answer(role: MemoryMicroAgentRole, stage: MemoryConsolidationStage, answer: String, vararg texts: String) =
            StructuredMemoryMicroAgent(
                role = role,
                model = MemoryMicroAgentModelSpec("portable-memory"),
                runtime = FixedRuntime(answer),
                nowEpochMillis = { 1L },
            ).process(
                MemoryWorkPacket(
                    queueId = MemoryQueueId("q"),
                    episodeId = MemoryEpisodeId("e"),
                    stage = stage,
                    packetKey = "s0",
                    items = texts.mapIndexed { i, text -> MemoryWorkItem("n${i + 1}", "node:Context", text) },
                    instruction = "write",
                ),
            ).nodesToAdd

        val texts = arrayOf(
            "The gateway drops idle connections after thirty seconds without any traffic from a client.",
            "The connection pool opens them again when the next request for the service comes in.",
        )
        fun summary(text: String, sources: String) = """{"nodes":[{"key":"a","kind":"Summary","text":"$text","sourceIds":[$sources]}]}"""
        val summaries = MemoryMicroAgentRole.SummarySynthesizer to MemoryConsolidationStage.Summaries

        val followed = answer(summaries.first, summaries.second, summary("The gateway drops idle connections; the pool opens them again.", "\"n1\",\"n2\""), *texts)
        assertEquals("The gateway drops idle connections; the pool opens them again.", followed.single().text)

        val foreign = answer(summaries.first, summaries.second, summary("A flaky proxy was fixed.", "\"n1\",\"n2\""), *texts)
        assertTrue(foreign.isNotEmpty() && foreign.none { "flaky" in it.text } && foreign.any { "gateway" in it.text }, "$foreign")

        val partial = answer(summaries.first, summaries.second, summary("The gateway drops idle connections.", "\"n1\""), *texts)
        assertTrue(partial.any { "pool" in it.text }, "$partial")

        val phrase = """{"nodes":[{"key":"a","kind":"Phrase","text":"restart the server","sourceIds":["n1"]}]}"""
        val phrases = answer(MemoryMicroAgentRole.PhraseSynthesizer, MemoryConsolidationStage.Phrases, phrase, *texts)
        assertTrue(phrases.none { "restart" in it.text }, "$phrases")

        val chinese = """{"nodes":[{"key":"a","kind":"Phrase","text":"数据库连接","sourceIds":["n1"]}]}"""
        val kept = answer(MemoryMicroAgentRole.PhraseSynthesizer, MemoryConsolidationStage.Phrases, chinese, "网关会关闭数据库连接")
        assertEquals("数据库连接", kept.single().text)
    }

    @Test
    fun aHostedClerkTagsInTheChatsWordsAndClaimsNoSourceOutsideItsPacket(): Unit = runBlocking {
        fun agent(answer: String) = StructuredMemoryMicroAgent(
            role = MemoryMicroAgentRole.NounTagger,
            model = MemoryMicroAgentModelSpec("portable-memory"),
            runtime = FixedRuntime(answer),
            nowEpochMillis = { 1L },
        )
        val packet = MemoryWorkPacket(
            queueId = MemoryQueueId("q"),
            episodeId = MemoryEpisodeId("e"),
            stage = MemoryConsolidationStage.Tags,
            packetKey = "t0",
            items = listOf(MemoryWorkItem("n1", "node:Context", "Deploy through the production workflow.", mapOf("sourceEpisodeIds" to "older"))),
            instruction = "tag",
        )
        val tagged = agent(
            """{"nodes":[{"key":"a","kind":"NounTag","text":"production workflow","sourceIds":["n1"]},""" +
                """{"key":"b","kind":"NounTag","text":"deployment","sourceIds":["n1"]}],""" +
                """"links":[{"from":"a","to":"n1","relation":"Indexes"},{"from":"b","to":"n1","relation":"Indexes"}]}""",
        ).process(packet)
        // "deployment" is not a word of the chat, so it is no tag of it and neither is its link.
        assertEquals(listOf("production workflow"), tagged.nodesToAdd.map { it.text })
        assertEquals(setOf("e", "older"), tagged.nodesToAdd.single().sourceEpisodeIds.map { it.value }.toSet())
        assertEquals(listOf("n1"), tagged.edgesToAdd.map { it.to.value })

        val elsewhere = """{"nodes":[{"key":"a","kind":"NounTag","text":"workflow","sourceIds":["not-in-packet"]}]}"""
        assertFailsWith<IllegalArgumentException> { agent(elsewhere).process(packet) }
    }

    private fun queued(id: String, sequence: Long, episodeId: MemoryEpisodeId) = MemoryQueueEntry(
        id = MemoryQueueId(id),
        sequence = sequence,
        episodeId = episodeId,
        createdAtEpochMillis = sequence,
    )

    private fun episode(id: String, chunk: String? = null): MemoryEpisode {
        val episodeId = MemoryEpisodeId(id)
        return MemoryEpisode(
            id = episodeId,
            sourceSessionId = "session-$id",
            userPrompt = "prompt-$id",
            chunks = listOfNotNull(
                chunk?.let {
                    MemorySourceChunk(
                        id = MemoryChunkId("$id:chunk:0:0"),
                        episodeId = episodeId,
                        ordinal = 0,
                        kind = MemorySourceKind.UserPrompt,
                        label = "User prompt",
                        text = it,
                    )
                },
            ),
            createdAtEpochMillis = 1L,
        )
    }

    private class FixedRuntime(private val answer: String) : MemoryGenerativeInferenceRuntime {
        override val platform = MemoryMicroAgentPlatform.entries.first()
        override val computePreference = MemoryComputePreference.AUTO
        override val capabilityDetector = object : HardwareCapabilityDetector {
            override suspend fun discover(): List<MemoryComputeDevice> = listOf(
                MemoryComputeDevice("CPUExecutionProvider", "CPU", MemoryComputeDeviceType.CPU),
            )
        }

        override suspend fun isAvailable(model: MemoryMicroAgentModelSpec, artifact: MemoryMicroAgentArtifact) = true

        override suspend fun generate(request: MemoryGenerativeInferenceRequest) = MemoryGenerativeInferenceResult(answer)
    }
}
