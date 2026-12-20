package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.providers.ActionGate
import com.hereliesaz.geministrator.providers.ActionRecord
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The action-frame fold (HABITS_AS_MEMORY.md section 10): repeated actions of one frame whose arguments vary fold into one memory
 * whose varying arguments are slots, through the real consolidation pipeline, beside the contrast and bridge machinery.
 */
class ActionFoldTest {
    private val operation = ActionRecord.operationOf("mcp-github01", "search_issues")

    private fun action(
        query: String,
        limit: Int = 5,
        isError: Boolean = false,
        gate: ActionGate = ActionGate.McpConsentRun,
        effect: Boolean = false,
        result: String = "3 issues found for $query",
        op: String = operation,
    ) = ActionRecord(
        operation = op,
        args = buildJsonObject {
            put("repo", "hereliesaz/aive")
            put("query", query)
            put("limit", limit)
        },
        resultText = result, isError = isError, gate = gate, effectHint = effect, startedAt = 1L, finishedAt = 2L,
    )

    private suspend fun session(layer: AgentMemoryLayer, id: String, at: Long, vararg records: ActionRecord, kind: MemorySourceKind = MemorySourceKind.Action) {
        layer.queue.enqueueSession(
            MemorySessionEnvelope(
                sourceSessionId = id,
                projectId = "aive",
                userPrompt = "Triage the flaky tests.",
                parts = records.map { MemorySessionPart(kind, "Action", ActionFrameText.render(it)) },
                closedAtEpochMillis = at,
            ),
        )
    }

    private suspend fun drain(layer: AgentMemoryLayer, at: Long = 10_000L) {
        var guard = 0
        while (layer.consolidateOne(at) != MemoryConsolidationResult.Idle) check(++guard < 600) { "consolidation did not settle" }
    }

    private fun layer(store: InMemoryMemoryStore) = AgentMemoryLayer.createWithMicroAgents(store, ProgrammaticMemoryClerks.all { 1_000L })

    private fun MemorySnapshot.current(kind: MemoryNodeKind): List<MemoryNode> {
        val superseded = edges.filter { it.relation == MemoryRelationKind.Supersedes }.mapTo(hashSetOf()) { it.to }
        return nodes.filter { it.kind == kind && it.id !in superseded }
    }

    private fun MemorySnapshot.folds(): List<MemoryNode> = nodes.filter { it.id.value.startsWith(ActionFold.ID_PREFIX) }

    // ---- the fold, through the real pipeline ----------------------------------------------------------------------------------------

    @Test
    fun repeatedActionsWithVaryingArgumentsFoldIntoOneMemoryWhoseVaryingArgumentsAreSlots() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        session(layer, "s1", 100L, action("flaky test", limit = 5))
        session(layer, "s2", 200L, action("slow build", limit = 10))
        session(layer, "s3", 300L, action("login crash", limit = 5))

        drain(layer)

        val snapshot = store.read()
        val fold = snapshot.folds().single()
        assertEquals(MemoryNodeKind.Context, fold.kind)
        assertEquals(
            "ACTION $operation ok gate=McpConsentRun effect=false\n limit = _\n query = _\n repo = \"hereliesaz/aive\"",
            fold.text,
            "the constants stay as they are, the arguments that vary are slots, and the results (evidence) stay with the sources",
        )
        assertEquals("limit,query", fold.metadata[ActionFold.SLOTS])
        // The three calls are history of the version, each linked and superseded; nothing is deleted.
        val sources = snapshot.edges.filter { it.relation == MemoryRelationKind.CondensedFrom && it.from == fold.id }.map { it.to }
        assertEquals(3, sources.size)
        assertEquals(sources.toSet(), snapshot.edges.filter { it.relation == MemoryRelationKind.Supersedes && it.from == fold.id }.map { it.to }.toSet())
        assertEquals(setOf("e-s1", "e-s2", "e-s3").size, fold.sourceEpisodeIds.size)
        assertTrue(sources.all { id -> snapshot.nodes.any { it.id == id } })
        // Varying arguments are slots, not a contrast: no divergence marker between the calls.
        assertTrue(snapshot.edges.none { it.relation == MemoryRelationKind.Diverges && (it.from in sources || it.to in sources) })
        // The values each slot took are the variant register's: one variant per value, attested by the call that stated it and by the version.
        val variants = snapshot.nodes.filter { it.kind == MemoryNodeKind.Variant }.map { it.text }.toSet()
        assertEquals(
            setOf("query = \"flaky test\"", "query = \"slow build\"", "query = \"login crash\"", "limit = 5", "limit = 10"),
            variants,
        )
        val tenAttestors = snapshot.edges.filter { it.relation == MemoryRelationKind.Attests && snapshot.nodes.single { n -> n.id == it.to }.text == "limit = 10" }.map { it.from }
        assertTrue(fold.id in tenAttestors && tenAttestors.size == 2, "the call that said 10 and the version: $tenAttestors")
        // It is a current memory like any other: recall by its operation returns it alone, not the three calls.
        val hits = layer.tool.grip(MemoryQuery("search_issues", resolution = MemoryResolution.Context)).hits
        assertEquals(listOf(fold.id), hits.filter { it.node.kind == MemoryNodeKind.Context && "ACTION" in it.node.text }.map { it.node.id })
    }

    @Test
    fun aLaterCallFoldsIntoTheVersionAndOpensTheSlotsItDiffersIn() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        session(layer, "s1", 100L, action("flaky test", limit = 5))
        session(layer, "s2", 200L, action("flaky test", limit = 5, result = "again"))
        drain(layer)
        val first = store.read().folds().single()
        assertTrue("query = \"flaky test\"" in first.text && "limit = 5" in first.text, "identical values are constants: ${first.text}")

        session(layer, "s3", 300L, action("slow build", limit = 5))
        drain(layer)

        val snapshot = store.read()
        val second = snapshot.current(MemoryNodeKind.Context).single { it.id.value.startsWith(ActionFold.ID_PREFIX) }
        assertFalse(second.id == first.id)
        assertEquals("limit = 5", second.text.lines().single { it.startsWith(" limit") }.trim())
        assertEquals("query = _", second.text.lines().single { it.startsWith(" query") }.trim(), "the slot the later call opened")
        assertTrue(snapshot.edges.any { it.relation == MemoryRelationKind.Supersedes && it.from == second.id && it.to == first.id }, "the earlier version is history")
        // The value the earlier version held as a constant is in the register for the opened slot, attested by it and by the new version.
        val flaky = snapshot.nodes.single { it.kind == MemoryNodeKind.Variant && it.text == "query = \"flaky test\"" }
        val attestors = snapshot.edges.filter { it.relation == MemoryRelationKind.Attests && it.to == flaky.id }.map { it.from }
        assertTrue(first.id in attestors && second.id in attestors, "$attestors")
    }

    @Test
    fun repeatsWeighAndNothingIsDeduplicatedOrForgotten() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        // The same call, same values, three sessions: no argument varies and the three still fold, as one memory that happened three times.
        session(layer, "s1", 100L, action("flaky test"))
        session(layer, "s2", 200L, action("flaky test"))
        session(layer, "s3", 300L, action("flaky test"))
        drain(layer)

        val snapshot = store.read()
        val fold = snapshot.folds().single()
        assertEquals("3", fold.metadata[MEMORY_OCCURRENCES], "a repeat is counted, never dropped")
        assertEquals(3, snapshot.episodes.count { e -> e.chunks.any { it.kind == MemorySourceKind.Action } }, "every banked chat stays whole")
        val sources = snapshot.edges.filter { it.relation == MemoryRelationKind.CondensedFrom && it.from == fold.id }
        assertEquals(3, sources.size)
        assertTrue(fold.text.contains("limit = 5"), "nothing varied, so nothing is a slot: ${fold.text}")
        assertNull(fold.metadata[ActionFold.SLOTS]?.takeIf { it.isNotEmpty() })
        // No forgetting: the same bank, run again, only ever gains records.
        val before = snapshot.nodes.map { it.id }.toSet()
        session(layer, "s4", 400L, action("slow build"))
        drain(layer)
        assertTrue(store.read().nodes.map { it.id }.containsAll(before))
    }

    @Test
    fun theSameValuesThatRanAndFailedStayADivergenceAndNeverFold() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        session(layer, "s1", 100L, action("flaky test"))
        session(layer, "s2", 200L, action("flaky test", isError = true, result = "rate limited"))
        drain(layer)

        val snapshot = store.read()
        assertTrue(snapshot.folds().isEmpty(), "ok and error are two frames: a failure is not blurred into the successes")
        val marker = snapshot.edges.single { it.relation == MemoryRelationKind.Diverges && "ACTION" in snapshot.nodes.single { n -> n.id == it.from }.text }
        assertEquals(setOf("ok", "error"), setOf(marker.metadata["fromFiller"], marker.metadata["toFiller"]))
        assertTrue(snapshot.current(MemoryNodeKind.Context).count { "ACTION" in it.text } == 2, "both sides stay current, held apart")
        // And the register notes the one slot they differ in, the outcome.
        assertEquals(setOf("ok", "error"), snapshot.nodes.filter { it.kind == MemoryNodeKind.Variant }.map { it.text }.toSet())
    }

    @Test
    fun differentValuesThatRanAndFailedAreOnlyVariationNotAContrast() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        session(layer, "s1", 100L, action("flaky test"))
        session(layer, "s2", 200L, action("slow build", isError = true, result = "rate limited"))
        drain(layer)

        val snapshot = store.read()
        assertTrue(snapshot.folds().isEmpty())
        assertTrue(snapshot.edges.none { it.relation == MemoryRelationKind.Diverges && "ACTION" in snapshot.nodes.single { n -> n.id == it.from }.text })
    }

    @Test
    fun theGateAndTheDeclaredEffectAreFactsThatBecomeSlotsNotPartOfTheFrame() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        session(layer, "s1", 100L, action("flaky test", gate = ActionGate.McpConsentEach, effect = true))
        session(layer, "s2", 200L, action("flaky test", gate = ActionGate.McpConsentAlways, effect = false))
        drain(layer)

        val fold = store.read().folds().single()
        assertTrue(fold.text.startsWith("ACTION $operation ok gate=_ effect=_\n"), fold.text)
        assertEquals("effect,gate", fold.metadata[ActionFold.SLOTS])
    }

    @Test
    fun anotherOperationOrAnotherSetOfArgumentNamesIsAnotherFrame() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        session(layer, "s1", 100L, action("flaky test"))
        session(layer, "s2", 200L, action("slow build", op = ActionRecord.operationOf("mcp-github01", "list_issues")))
        session(
            layer, "s3", 300L,
            ActionRecord(operation, buildJsonObject { put("query", "x") }, "r", false, ActionGate.None, false, 1L, 2L),
        )
        drain(layer)
        assertTrue(store.read().folds().isEmpty())
    }

    @Test
    fun theSameWordsTypedAsAMessageAreNotAnActionAndNeverFold() = runBlocking<Unit> {
        val store = InMemoryMemoryStore()
        val layer = layer(store)
        session(layer, "s1", 100L, action("flaky test"), kind = MemorySourceKind.Message)
        session(layer, "s2", 200L, action("slow build"), kind = MemorySourceKind.Message)
        drain(layer)
        assertTrue(store.read().folds().isEmpty(), "only a part whose kind is Action is read as an action")
    }

    // ---- the pieces, on arguments of every kind -----------------------------------------------------------------------------------

    private fun step(args: Map<String, JsonElement?>, isError: Boolean = false, gate: String = "None", effect: String = "false") =
        ActionFold.Step(operation, isError, gate, effect, args)

    private fun randomValue(random: Random): JsonElement = when (random.nextInt(8)) {
        0 -> JsonPrimitive(random.nextInt(-3, 4))
        1 -> JsonPrimitive(random.nextBoolean())
        2 -> JsonNull
        3 -> JsonPrimitive("w" + random.nextInt(3))
        4 -> JsonPrimitive("free text, with \"quotes\"\nand a line break ${random.nextInt(2)}")
        5 -> JsonArray(listOf(JsonPrimitive(random.nextInt(2)), JsonPrimitive("x")))
        6 -> buildJsonObject { put("k", random.nextInt(2)) }
        else -> JsonPrimitive(random.nextDouble().toString().take(4))
    }

    @Test
    fun propertyAnArgumentIsASlotExactlyWhenItsValuesVaryAndTheFoldIsStableAndLossless() {
        val random = Random(20261220)
        repeat(400) { round ->
            val names = listOf("a", "b c", "d_e", "f.g", "h").shuffled(random).take(random.nextInt(0, 5))
            val members = (0 until random.nextInt(2, 7)).map { step(names.associateWith { randomValue(random) }.let { LinkedHashMap<String, JsonElement?>(it) }) }
            val folded = assertNotNull(ActionFold.fold(members), "round $round")
            // A slot exactly where the members disagree; a constant (with the shared value) where they agree.
            names.forEach { name ->
                val values = members.map { it.args.getValue(name) }
                if (values.all { it == values[0] }) assertEquals(values[0], folded.args[name], "round $round $name") else assertNull(folded.args[name], "round $round $name")
            }
            // Order does not matter, and folding in two stages is folding at once.
            assertEquals(folded, ActionFold.fold(members.shuffled(random)), "round $round")
            val split = random.nextInt(1, members.size)
            val twoStage = ActionFold.fold(listOfNotNull(ActionFold.fold(members.take(split)), ActionFold.fold(members.drop(split))))
            assertEquals(folded, twoStage, "round $round")
            // The text reads back as the step it was made from, and every member's value is one the register would hold.
            assertEquals(folded, ActionFold.readFolded(ActionFold.render(folded)), "round $round: ${ActionFold.render(folded)}")
            folded.slots.filter { it != ActionFold.GATE && it != ActionFold.EFFECT }.forEach { slot ->
                members.forEach { assertNotNull(it.valueOf(slot), "round $round $slot") }
            }
            // A frame that differs never folds with this one.
            assertNull(ActionFold.fold(members + step(names.associateWith { JsonPrimitive(1) } + ("zz" to JsonPrimitive(1)))))
            assertNull(ActionFold.fold(members + step(members.first().args, isError = true)))
        }
    }

    @Test
    fun propertyTheCanonicalActionTextReadsAsAStepWithNoSlotsWhateverItsArguments() {
        val random = Random(7)
        repeat(200) {
            val args = buildJsonObject { listOf("q", "n o", "x-y", "z").take(random.nextInt(0, 5)).forEach { put(it, randomValue(random)) } }
            val record = ActionRecord(operation, args, "result\n\nRESULT\nwith lines", random.nextBoolean(), ActionGate.entries.random(random), random.nextBoolean(), 1L, 2L)
            val text = ActionFrameText.render(record)
            val parsed = assertNotNull(ActionFrameText.parse(text))
            val read = ActionFold.raw(parsed)
            assertTrue(read.slots.isEmpty())
            assertEquals(record.operation, read.operation)
            assertEquals(record.args.keys, read.args.keys)
            // A folded form is never mistaken for a raw action, nor a raw action for a folded one.
            assertNull(ActionFold.readFolded(text))
            assertNull(ActionFrameText.parse(ActionFold.render(read)))
        }
    }

    @Test
    fun contrastIsOnlyTheSameValuesRanAndFailedAndAFoldedMemoryHasNoneOfItsOwn() {
        val ok = step(mapOf("q" to JsonPrimitive("x")))
        val failed = ok.copy(isError = true)
        val contrast = assertNotNull(ActionFold.contrast(ok, failed))
        assertEquals("ok", contrast.leftFiller)
        assertEquals("error", contrast.rightFiller)
        assertNull(ActionFold.contrast(ok, ok))
        assertNull(ActionFold.contrast(ok, failed.copy(args = mapOf("q" to JsonPrimitive("y")))))
        assertNull(ActionFold.contrast(ok.copy(args = mapOf("q" to null)), failed.copy(args = mapOf("q" to null))))
        // Words, so a later memory that says both can bridge it like any contrast.
        assertNotNull(MemoryContrast.bridgeTerms(contrast.frameKey, contrast.leftFiller, contrast.rightFiller))
    }

    @Test
    fun aFoldedTextOnlyReadsBackExactlyAndTheEngineIdIsRequiredToTrustIt() {
        assertNull(ActionFold.readFolded("ACTION $operation ok gate=Bogus effect=false"))
        assertNull(ActionFold.readFolded("ACTION $operation ok gate=None effect=maybe"))
        assertNull(ActionFold.readFolded("not an action"))
        assertNull(ActionFold.readFolded("ACTION $operation ok gate=None effect=false\n a = 1\n a = 2"))
        val node = MemoryNode(
            MemoryNodeId("typed"), MemoryNodeKind.Context, "ACTION $operation ok gate=_ effect=_\n q = _",
            sourceEpisodeIds = setOf(MemoryEpisodeId("e")), createdAtEpochMillis = 1L, metadata = mapOf("semanticSource" to ActionFold.SOURCE),
        )
        assertTrue(ActionFold.stepsOf(MemorySnapshot(nodes = listOf(node))).isEmpty(), "a memory that only says so is not a fold the engine wrote")
        assertTrue(ActionFold.stepsOf(MemorySnapshot(nodes = listOf(node.copy(id = MemoryNodeId(ActionFold.ID_PREFIX + "x"))))).isNotEmpty())
    }
}
