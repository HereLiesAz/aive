package com.hereliesaz.geministrator.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The bridge fold: a later memory that says both sides of a contrasting pair folds the pair with it,
 * in its own words, by the ordinary weighted fold. No clerk is asked and nothing picks a side.
 */
class MemoryBridgeFoldTest {
    // ---- the bridge definition ----------------------------------------------------------------------

    private val penFrame = "the pen is _"

    @Test
    fun aMemoryBridgesAPairWhenItIsAboutTheFrameAndSaysBothFillersInAnyWording() {
        val terms = assertNotNull(MemoryContrast.bridgeTerms(penFrame, "blue", "black"))
        assertTrue(MemoryContrast.bridges(terms, "The pen is black, not blue."))
        assertTrue(MemoryContrast.bridges(terms, "The pen was thought to be blue, but the pen is actually black."))
        assertTrue(MemoryContrast.bridges(terms, "Maybe the pen is blue, maybe it is black."), "a memory that says neither is settled still says both")
        // One side only: that is an agreeing memory, not a bridge.
        assertFalse(MemoryContrast.bridges(terms, "The pen is black."))
        assertFalse(MemoryContrast.bridges(terms, "The pen is blue."))
        // Both fillers but another subject.
        assertFalse(MemoryContrast.bridges(terms, "The marker is blue and the folder is black."))
    }

    @Test
    fun fillersAreFoldedThroughTheAliasTableLikeTheContrastStep() {
        val terms = assertNotNull(MemoryContrast.bridgeTerms("i chose _ for the database", "postgresql", "mysql"))
        assertTrue(MemoryContrast.bridges(terms, "I chose Postgres, not MySQL, for the database."))
        assertTrue(MemoryContrast.bridges(terms, "We moved from MySQL to psql; the database I chose is PostgreSQL."))
    }

    @Test
    fun aPolarityContrastHasNoFillerWordsToLookForSoItIsNotBridged() {
        // "enabled" against "not enabled": the slot holds content on one side only.
        assertNull(MemoryContrast.bridgeTerms("the cache is _ enabled in release builds", "", "not"))
        assertNull(MemoryContrast.bridgeTerms("", "blue", "black"))
    }

    // ---- folding -------------------------------------------------------------------------------------

    private val policy = MemoryConsolidationPolicy(
        maxSimilarPerKind = MemoryConsolidationPolicy().maxSimilarPerKind + (MemoryNodeKind.Context to 2),
    )

    private val orders = "The billing service stores orders in Postgres. It runs in the staging cluster behind the gateway."
    private val ordersMySql = orders.replace("Postgres", "MySQL")

    @Test
    fun aLaterMemoryThatSaysBothSidesFoldsTheContrastIntoOneCurrentMemoryInItsOwnWords() = runBlocking<Unit> {
        val bridge = "The billing service stores orders in Postgres, not MySQL, and runs in the staging cluster."
        val store = bank(Spec("a", orders, 1L), Spec("b", ordersMySql, 2L), Spec("m", bridge, 5L))
        val clerk = Clerk()

        val results = drain(MemoryConsolidator(store, clerk, policy))

        val snapshot = store.read()
        assertTrue(clerk.packets.isEmpty(), "no clerk is asked: the wording is the bridge's own")
        assertTrue(results.none { it is MemoryConsolidationResult.Declined })
        val version = snapshot.nodes.single { it.id.value.startsWith("bridge:") }
        assertEquals(bridge, version.text, "the version is the agent's words, unchanged where they fit")
        assertEquals(MemoryNodeKind.Context, version.kind)
        // The ordinary engine edges: every source becomes history, linked from the version.
        val supersedes = snapshot.edges.filter { it.relation == MemoryRelationKind.Supersedes && it.from == version.id }
        assertEquals(setOf("a", "b", "m"), supersedes.map { it.to.value }.toSet())
        assertTrue(supersedes.all { it.metadata["basis"] == "condensation" })
        assertEquals(
            setOf("a", "b", "m"),
            snapshot.edges.filter { it.relation == MemoryRelationKind.CondensedFrom && it.from == version.id }.map { it.to.value }.toSet(),
        )
        assertEquals(setOf("e-a", "e-b", "e-m"), version.sourceEpisodeIds.map { it.value }.toSet(), "provenance to every source episode")
        // Nothing is deleted, the divergence marker stays on the history, and nothing wrote a deliberation.
        assertEquals(setOf("a", "b", "m"), snapshot.historyOf(version.id).filter { it.kind == MemoryNodeKind.Context }.map { it.id.value }.toSet())
        assertTrue(snapshot.edges.any { it.relation == MemoryRelationKind.Diverges && setOf(it.from.value, it.to.value) == setOf("a", "b") })
        assertTrue(snapshot.nodes.none { it.kind == MemoryNodeKind.Deliberation })
        // Recall returns the one current memory, not a divergence unit.
        val hits = GraphMemoryTool(store).grip(MemoryQuery("billing service orders", resolution = MemoryResolution.Context)).hits
        assertEquals(listOf(version.id), hits.map { it.node.id })
        assertTrue(hits.single().conflicts.isEmpty())
    }

    @Test
    fun aBridgeThatSaysNeitherIsSettledIsFoldedAsItSaysIt() = runBlocking<Unit> {
        val bridge = "The billing service stores orders in Postgres or MySQL; it runs in the staging cluster."
        val store = bank(Spec("a", orders, 1L), Spec("b", ordersMySql, 2L), Spec("m", bridge, 5L))

        drain(MemoryConsolidator(store, Clerk(), policy))

        val version = store.read().nodes.single { it.id.value.startsWith("bridge:") }
        assertEquals(bridge, version.text, "the layer never picks a side")
        assertTrue("Postgres" in version.text && "MySQL" in version.text)
    }

    @Test
    fun aMemoryThatAgreesWithOneSideIsNotABridge() = runBlocking<Unit> {
        val store = bank(Spec("a", orders, 1L), Spec("b", ordersMySql, 2L), Spec("m", orders, 5L))
        val clerk = Clerk()

        drain(MemoryConsolidator(store, clerk, policy))

        assertTrue(clerk.packets.none { it.packetKey.startsWith("bridge-") })
        val snapshot = store.read()
        assertTrue(snapshot.nodes.none { it.id.value.startsWith("bridge:") })
        // The side that disagrees is still current and still marked.
        assertTrue(snapshot.edges.none { it.relation == MemoryRelationKind.Supersedes && it.to.value == "b" })
        assertTrue(snapshot.edges.any { it.relation == MemoryRelationKind.Diverges && "b" in setOf(it.from.value, it.to.value) })
    }

    @Test
    fun aMemoryFromAnEarlierEpisodeThanBothSidesIsNotABridge() = runBlocking<Unit> {
        val said = "The billing service stores orders in Postgres, not MySQL, and runs in the staging cluster."
        val store = bank(Spec("a", orders, 1L), Spec("m", said, 2L), Spec("b", ordersMySql, 3L))

        drain(MemoryConsolidator(store, Clerk(), policy))

        val snapshot = store.read()
        assertTrue(snapshot.edges.none { it.relation == MemoryRelationKind.Supersedes && it.to.value == "a" }, "m is older than b, so it bridges nothing for a")
        assertTrue(snapshot.edges.any { it.relation == MemoryRelationKind.Diverges && "a" in setOf(it.from.value, it.to.value) })
    }

    @Test
    fun aBridgeLongerThanTheBudgetIsFittedLikeAnyRewriteAndStillSaysBothSides() = runBlocking<Unit> {
        // Three one-line memories: the bridge is longer than the budget their sizes leave, so it is fitted (clauses by weight).
        val bridge = "I chose Postgres, not MySQL, for the database."
        val store = bank(
            Spec("a", "I chose Postgres for the database.", 1L),
            Spec("b", "I chose MySQL for the database.", 2L),
            Spec("m", bridge, 5L),
        )

        drain(MemoryConsolidator(store, Clerk(), policy))

        val version = store.read().nodes.single { it.id.value.startsWith("bridge:") }
        assertTrue(version.text.length < bridge.length, version.text)
        assertTrue("Postgres" in version.text && "MySQL" in version.text && "not" in version.text, version.text)
    }

    @Test
    fun aBridgeWhoseFittedVersionWouldDropASideKeepsTheContrastMarkedInsteadOfPickingOne() = runBlocking<Unit> {
        // Fitted to the budget the sizes leave, this bridge keeps either its negation or its first side, never both sides.
        val store = bank(
            Spec("a", "I chose Postgres for the database.", 1L),
            Spec("b", "I chose MySQL for the database.", 2L),
            Spec("m", "I chose Postgres for the database, not MySQL.", 5L),
        )

        val results = drain(MemoryConsolidator(store, Clerk(), policy))

        assertTrue(results.any { it is MemoryConsolidationResult.Declined })
        val snapshot = store.read()
        assertTrue(snapshot.edges.none { it.relation == MemoryRelationKind.Supersedes })
        assertTrue(snapshot.nodes.none { it.id.value.startsWith("bridge:") })
        assertTrue(snapshot.declinedCondensations.isNotEmpty(), "the cluster is not offered again")
        val hit = GraphMemoryTool(store).grip(MemoryQuery("Postgres database", resolution = MemoryResolution.Context)).hits.first { it.node.id.value == "a" }
        assertTrue(hit.conflicts.isNotEmpty(), "still a divergence unit")
    }

    // ---- the pen: from two memories to 'The pen is black.' ----------------------------------------------

    @Test
    fun theOwnersPenEndsAsAShortMemoryWhileEveryEarlierVersionStaysInHistory() = runBlocking<Unit> {
        // Memory A says the pen is blue, memory B says black. The contrast step marked them (here by hand: telling blue from
        // black needs WordNet, which the common tests do not load).
        val a = "The pen on the desk is blue. It was bought last spring at the stationery shop."
        val b = a.replace("blue", "black")
        // Later the agent noticed, went and looked, and said so; that session was banked as the third memory.
        val m = "The pen on the desk, bought last spring, was blue but is black."
        val store = bank(Spec("a", a, 1L), Spec("b", b, 2L), Spec("m", m, 5L))
        val marker = store.read()
        assertTrue(
            store.commit(
                marker.revision,
                MemoryStoreMutation(
                    edgesToAdd = listOf(
                        MemoryEdge(
                            MemoryEdgeId("diverges:a|b"), MemoryNodeId("a"), MemoryNodeId("b"), MemoryRelationKind.Diverges, createdAtEpochMillis = 3L,
                            metadata = mapOf(
                                "basis" to "contrast",
                                MemoryVariantRegister.FRAME_KEY to "the pen on the desk is _ it was bought last spring at the stationery shop",
                                "fromFiller" to "blue",
                                "toFiller" to "black",
                            ),
                        ),
                    ),
                ),
            ),
        )
        val clerk = Clerk(texts = listOf("The pen is black, was blue.", "The pen is black."))
        val consolidator = MemoryConsolidator(store, clerk, policy)

        // 1. Banked and consolidated: the three fold into one, in the agent's words.
        drain(consolidator, now = 50L)
        val first = store.read().currentContext().single()
        assertEquals(m, first.text)
        assertTrue(first.id.value.startsWith("bridge:"))

        // 2. More sessions say the pen is black. Each fold is the ordinary one, and a memory never grows.
        bankMore(store, listOf(Spec("n1", "The pen is black.", 60L), Spec("n2", "The pen is black.", 61L)), similarTo = listOf(first.id.value))
        drain(consolidator, now = 70L)
        val second = store.read().currentContext().single()
        assertEquals("The pen is black, was blue.", second.text)
        assertTrue(second.text.length < first.text.length)

        // 3. And again: it ages to the short memory.
        bankMore(store, listOf(Spec("n3", "The pen is black.", 80L), Spec("n4", "The pen is black.", 81L)), similarTo = listOf(second.id.value))
        drain(consolidator, now = 90L)
        val snapshot = store.read()
        val last = snapshot.currentContext().single()
        assertEquals("The pen is black.", last.text)
        assertTrue(last.text.length < second.text.length)
        assertTrue(clerk.packets.none { it.packetKey.startsWith("bridge-") }, "only the first fold was the engine's own")

        // Nothing was deleted: every earlier version and every source is in the history of the last one.
        assertEquals(
            setOf("a", "b", "m", first.id.value, "n1", "n2", second.id.value, "n3", "n4"),
            snapshot.historyOf(last.id).filter { it.kind == MemoryNodeKind.Context }.map { it.id.value }.toSet(),
        )
        assertTrue(listOf("a", "b", "m", first.id.value, second.id.value).all { id -> snapshot.nodes.any { it.id.value == id } })
        // Recall returns only the current memory, with no divergence unit left.
        val hits = GraphMemoryTool(store).grip(MemoryQuery("pen black", resolution = MemoryResolution.Context)).hits
        assertEquals(listOf(last.id), hits.map { it.node.id })
        assertTrue(hits.single().conflicts.isEmpty())
    }

    // ---- subject: the vector's and the words' associations, together -------------------------------------

    private val customerA = "The billing service stores all of its customer orders in Postgres."
    private val customerB = customerA.replace("Postgres", "MySQL")

    private suspend fun bridgeFolded(bridge: String, weight: Float?): Boolean {
        val store = bank(Spec("a", customerA, 1L), Spec("b", customerB, 2L), Spec("m", bridge, 5L), weight = weight)
        drain(MemoryConsolidator(store, Clerk(), policy))
        return store.read().nodes.any { it.id.value.startsWith("bridge:") }
    }

    @Test
    fun theVectorAloneCanMakeAMemoryAboutTheSubject() = runBlocking<Unit> {
        // It says both fillers and no word of the frame, but the linker found it very similar.
        assertTrue(bridgeFolded("Postgres, not MySQL.", weight = 0.95f))
    }

    @Test
    fun theWordsAloneCanMakeAMemoryAboutTheSubjectWhereNoVectorExists() = runBlocking<Unit> {
        assertTrue(bridgeFolded("Billing service stores customer orders: Postgres, not MySQL.", weight = null))
    }

    @Test
    fun theTwoTogetherLiftACaseNeitherClearsAlone() = runBlocking<Unit> {
        val bridge = "Billing service orders: Postgres, not MySQL." // 3 of the frame's 5 words: 0.6
        assertFalse(bridgeFolded(bridge, weight = null), "words alone: 0.6")
        assertFalse(bridgeFolded("Postgres, not MySQL.", weight = 0.6f), "vector alone: 0.6")
        assertTrue(bridgeFolded(bridge, weight = 0.6f), "together: 1 - 0.4 x 0.4 = 0.84")
    }

    @Test
    fun aMemoryThatMentionsBothFillersWithNeitherSignalIsNoBridge() = runBlocking<Unit> {
        assertFalse(bridgeFolded("Postgres, not MySQL.", weight = null))
    }

    // ---- the newest member carries the result --------------------------------------------------------------

    @Test
    fun theWholePenChainWithNegationEndsAtAShortMemoryAndEveryEarlierVersionStays() = runBlocking<Unit> {
        val a = "The pen on the desk is blue. It was bought last spring at the stationery shop."
        val b = a.replace("blue", "black")
        val m = "The pen on the desk, bought last spring, was blue but is black."
        val store = bank(Spec("a", a, 1L), Spec("b", b, 2L), Spec("m", m, 5L))
        val marker = store.read()
        assertTrue(
            store.commit(
                marker.revision,
                MemoryStoreMutation(
                    edgesToAdd = listOf(
                        MemoryEdge(
                            MemoryEdgeId("diverges:a|b"), MemoryNodeId("a"), MemoryNodeId("b"), MemoryRelationKind.Diverges, createdAtEpochMillis = 3L,
                            metadata = mapOf(
                                "basis" to "contrast",
                                MemoryVariantRegister.FRAME_KEY to "the pen on the desk is _ it was bought last spring at the stationery shop",
                                "fromFiller" to "blue",
                                "toFiller" to "black",
                            ),
                        ),
                    ),
                ),
            ),
        )
        val clerk = Clerk(texts = listOf("The pen is black."))
        val consolidator = MemoryConsolidator(store, clerk, policy)
        drain(consolidator, now = 50L)
        val v1 = store.read().currentContext().single()
        assertEquals(m, v1.text)

        var at = 60L
        suspend fun say(text: String, ids: List<String>, current: MemoryNode): MemoryNode {
            bankMore(store, ids.map { Spec(it, text, at++) }, similarTo = listOf(current.id.value))
            drain(consolidator, now = at + 100)
            at += 20
            return store.read().currentContext().single()
        }
        // 'The pen is black, not blue.' folds with the version though one states a negation and the other does not.
        val v2 = say("The pen is black, not blue.", listOf("n1", "n2"), v1)
        assertEquals("The pen is black, not blue.", v2.text)
        val v3 = say("The pen is only black.", listOf("o1", "o2"), v2)
        assertEquals("The pen is only black.", v3.text)
        val v4 = say("The pen is black.", listOf("p1", "p2"), v3)

        val snapshot = store.read()
        assertEquals("The pen is black.", v4.text)
        assertTrue(v4.text.length < v3.text.length && v3.text.length < v2.text.length && v2.text.length < v1.text.length)
        assertEquals(
            setOf("a", "b", "m", v1.id.value, "n1", "n2", v2.id.value, "o1", "o2", v3.id.value, "p1", "p2"),
            snapshot.historyOf(v4.id).filter { it.kind == MemoryNodeKind.Context }.map { it.id.value }.toSet(),
        )
        assertTrue(snapshot.nodes.none { it.kind == MemoryNodeKind.Deliberation })
    }

    @Test
    fun twoMemoriesOfOneFrameWhereTheNewestDoesNotMentionTheOlderFillerStaySeparateAndMarked() = runBlocking<Unit> {
        val postgres = "The billing service stores orders in Postgres. It runs in the staging cluster behind the gateway."
        val store = bank(
            Spec("a", postgres, 1L),
            Spec("b", postgres.replace("Postgres", "MySQL"), 2L),
            Spec("c", postgres.replace("Postgres", "MySQL"), 3L),
        )
        val clerk = Clerk()

        drain(MemoryConsolidator(store, clerk, policy))

        val snapshot = store.read()
        assertTrue(clerk.packets.none { packet -> packet.items.any { it.id == "a" } }, "the older memory is in no fold")
        assertTrue(snapshot.edges.none { it.relation == MemoryRelationKind.Supersedes && it.to.value == "a" })
        assertTrue(snapshot.edges.any { it.relation == MemoryRelationKind.Diverges && "a" in setOf(it.from.value, it.to.value) })
    }

    // ---- banks an older release wrote ------------------------------------------------------------------

    @Test
    fun banksThatHoldDeliberationsAndTheirAbsorbedVersionsStillRead() = runBlocking<Unit> {
        val c1 = MemoryNode(MemoryNodeId("c1"), MemoryNodeKind.Context, "I chose Postgres for the database.", sourceEpisodeIds = setOf(MemoryEpisodeId("e-c1")), createdAtEpochMillis = 1L)
        val c2 = MemoryNode(MemoryNodeId("c2"), MemoryNodeKind.Context, "I chose MySQL for the database.", sourceEpisodeIds = setOf(MemoryEpisodeId("e-c2")), createdAtEpochMillis = 2L)
        val deliberation = MemoryNode(
            MemoryNodeId("deliberation:d"), MemoryNodeKind.Deliberation, "The deploy manifest names Postgres.",
            sourceEpisodeIds = setOf(MemoryEpisodeId("e-d")), createdAtEpochMillis = 3L, metadata = mapOf("cites" to "c1,c2", "chosen" to "c1"),
        )
        val version = MemoryNode(
            MemoryNodeId("resolved:deliberation:d"), MemoryNodeKind.Context, "I chose Postgres for the database.",
            sourceEpisodeIds = setOf(MemoryEpisodeId("e-c1"), MemoryEpisodeId("e-d")), createdAtEpochMillis = 4L,
            metadata = mapOf(RESOLVES_DELIBERATION to "deliberation:d", NOT_CHOSEN to "c2"),
        )
        fun edge(id: String, from: MemoryNode, to: MemoryNode, relation: MemoryRelationKind, metadata: Map<String, String> = emptyMap()) =
            MemoryEdge(MemoryEdgeId(id), from.id, to.id, relation, createdAtEpochMillis = 4L, metadata = metadata)
        val store = InMemoryMemoryStore()
        assertTrue(
            store.commit(
                0,
                MemoryStoreMutation(
                    episodesToAdd = listOf("c1", "c2", "d").map {
                        MemoryEpisode(MemoryEpisodeId("e-$it"), "s-$it", projectId = "project", userPrompt = "p", chunks = emptyList(), createdAtEpochMillis = 1L)
                    },
                    nodesToAdd = listOf(c1, c2, deliberation, version),
                    edgesToAdd = listOf(
                        edge("diverges:c1|c2", c1, c2, MemoryRelationKind.Diverges),
                        edge("d:c1", deliberation, c1, MemoryRelationKind.Deliberates),
                        edge("d:c2", deliberation, c2, MemoryRelationKind.Deliberates),
                        edge("v:cf:c1", version, c1, MemoryRelationKind.CondensedFrom),
                        edge("v:cf:d", version, deliberation, MemoryRelationKind.CondensedFrom),
                        edge("v:s:c1", version, c1, MemoryRelationKind.Supersedes, mapOf("basis" to "deliberation")),
                        edge("v:s:c2", version, c2, MemoryRelationKind.Supersedes, mapOf("basis" to "deliberation")),
                    ),
                ),
            ),
        )

        val hit = GraphMemoryTool(store).grip(MemoryQuery("Postgres database", resolution = MemoryResolution.Context)).hits.single()

        assertEquals(version.id, hit.node.id)
        assertTrue(hit.conflicts.isEmpty())
        val resolution = assertNotNull(hit.resolution)
        assertEquals(listOf("c2"), resolution.notChosen.map { it.id.value })
        assertEquals("deliberation:d", resolution.deliberation.id.value)
        assertEquals(setOf("c1", "c2", "deliberation:d"), store.read().historyOf(version.id).map { it.id.value }.toSet())
        assertFalse(MemoryValidTime.endsValidity(edge("v:s:c2", version, c2, MemoryRelationKind.Supersedes, mapOf("basis" to "deliberation"))))
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private class Spec(val id: String, val text: String, val at: Long)

    private fun episode(spec: Spec) = MemoryEpisode(
        id = MemoryEpisodeId("e-${spec.id}"),
        sourceSessionId = "session-${spec.id}",
        projectId = "project",
        userPrompt = "prompt",
        chunks = emptyList(),
        createdAtEpochMillis = spec.at,
    )

    private fun node(spec: Spec) = MemoryNode(
        MemoryNodeId(spec.id), MemoryNodeKind.Context, spec.text,
        sourceEpisodeIds = setOf(MemoryEpisodeId("e-${spec.id}")), createdAtEpochMillis = spec.at,
    )

    /** Memories each from their own episode, all similar to each other and to [similarTo], queued at the condensation stage. */
    private suspend fun bankMore(store: InMemoryMemoryStore, specs: List<Spec>, similarTo: List<String> = emptyList(), weight: Float? = 0.95f) {
        val snapshot = store.read()
        val nodes = specs.map(::node)
        val everyone = similarTo.map(::MemoryNodeId) + nodes.map { it.id }
        val edges = if (weight == null) emptyList() else everyone.flatMapIndexed { i, from ->
            everyone.drop(i + 1).filter { from in nodes.map { n -> n.id } || it in nodes.map { n -> n.id } }
                .map { to -> MemoryEdge(MemoryEdgeId("sim-${from.value}-${to.value}"), from, to, MemoryRelationKind.SimilarTo, weight, 5L) }
        }
        val episodes = specs.map(::episode)
        val first = snapshot.queue.size + 1L
        assertTrue(
            store.commit(
                snapshot.revision,
                MemoryStoreMutation(
                    episodesToAdd = episodes,
                    nodesToAdd = nodes,
                    edgesToAdd = edges,
                    queueUpserts = episodes.mapIndexed { index, episode ->
                        MemoryQueueEntry(MemoryQueueId("q-${first + index}"), first + index, episode.id, stage = MemoryConsolidationStage.Condensation, createdAtEpochMillis = 1L)
                    },
                ),
            ),
        )
    }

    private suspend fun bank(vararg specs: Spec, weight: Float? = 0.95f): InMemoryMemoryStore = InMemoryMemoryStore().also { bankMore(it, specs.toList(), weight = weight) }

    /** The Context memories nothing supersedes. */
    private fun MemorySnapshot.currentContext(): List<MemoryNode> {
        val superseded = edges.filter { it.relation == MemoryRelationKind.Supersedes }.mapTo(hashSetOf()) { it.to }
        return nodes.filter { it.kind == MemoryNodeKind.Context && it.id !in superseded }
    }

    /** A clerk that writes the next of [texts] (else the first member's text), and records every packet it is offered. */
    private class Clerk(private val texts: List<String> = emptyList()) : MemoryManagerAgent {
        val packets = mutableListOf<MemoryWorkPacket>()

        override suspend fun process(packet: MemoryWorkPacket): MemoryMutationBatch {
            packets += packet
            val generalized = MemoryNode(
                id = MemoryNodeId("g-${packet.packetKey}"),
                kind = MemoryNodeKind.Context,
                text = texts.getOrNull(packets.size - 1) ?: packet.items.first().text,
                sourceEpisodeIds = packet.items.flatMapTo(linkedSetOf()) { item ->
                    item.metadata["sourceEpisodeIds"].orEmpty().split(',').filter(String::isNotBlank).map(::MemoryEpisodeId)
                },
                createdAtEpochMillis = 10L,
            )
            val edges = packet.items.map { item ->
                MemoryEdge(MemoryEdgeId("${generalized.id.value}-${item.id}"), generalized.id, MemoryNodeId(item.id), MemoryRelationKind.CondensedFrom, createdAtEpochMillis = 10L)
            }
            return MemoryMutationBatch(nodesToAdd = listOf(generalized), edgesToAdd = edges)
        }
    }

    private suspend fun drain(consolidator: MemoryConsolidator, now: Long = 10L): List<MemoryConsolidationResult> {
        val results = mutableListOf<MemoryConsolidationResult>()
        repeat(80) {
            val result = consolidator.processNext(now)
            if (result is MemoryConsolidationResult.Idle) return results
            assertTrue(result !is MemoryConsolidationResult.Failed, "consolidation failed: $result")
            results += result
        }
        error("consolidation did not finish")
    }
}
