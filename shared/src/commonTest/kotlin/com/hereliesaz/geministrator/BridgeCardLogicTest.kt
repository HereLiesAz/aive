package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.BridgeGap
import com.hereliesaz.geministrator.memory.BridgeKind
import com.hereliesaz.geministrator.memory.BridgeSide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BridgeCardLogicTest {
    private fun gap(id: String, owners: List<String> = emptyList(), a: List<String> = listOf("a1", "a2"), b: List<String> = listOf("b1")) = BridgeGap(
        id = id, kind = if (owners.isEmpty()) BridgeKind.ClusterGap else BridgeKind.StalledHandoff,
        a = BridgeSide(a, a.first(), listOf("retries")), b = BridgeSide(b, b.first(), listOf("pricing")),
        onlyA = emptyList(), onlyB = emptyList(), shared = emptyList(), owners = owners, linkWeight = .5f,
    )

    @Test
    fun a_dismissed_gap_has_no_card_and_the_others_do() {
        val gaps = listOf(gap("g1"), gap("g2"))
        assertEquals(listOf("g2"), visibleBridges(gaps, setOf("g1")).map { it.id })
    }

    @Test
    fun a_dismissal_is_forgotten_once_its_gap_has_closed() {
        assertEquals(setOf("g2"), stillDismissed(setOf("g1", "g2"), listOf(gap("g2"))))
        assertTrue(stillDismissed(setOf("g1"), emptyList()).isEmpty())
    }

    @Test
    fun a_stalled_handoff_offers_its_own_two_specialists_and_a_cluster_gap_the_runs() {
        val run = listOf("q" to "Queen", "c" to "Coder", "p" to "Planner", "r" to "Reviewer", "x" to "Extra")
        assertEquals(listOf("p" to "Planner", "z" to "z"), bridgeOwnerChoices(gap("g", owners = listOf("p", "z")), run))
        assertEquals(run.take(4), bridgeOwnerChoices(gap("g"), run))
        assertTrue(bridgeOwnerChoices(gap("g"), emptyList()).isEmpty())
    }

    @Test
    fun the_card_stands_at_the_middle_of_the_placed_notes() {
        val at = mapOf("a1" to SpatialPoint(0f, 0f, 0f), "b1" to SpatialPoint(4f, 2f, 0f), "elsewhere" to SpatialPoint(99f, 99f, 99f))
        assertEquals(SpatialPoint(2f, 1f, 0f), bridgeAnchor(gap("g", a = listOf("a1", "a2")), at))
        assertNull(bridgeAnchor(gap("g"), emptyMap()))
        assertNotNull(bridgeAnchor(gap("g"), mapOf("a2" to SpatialPoint(1f, 1f, 1f))))
    }

    @Test
    fun an_emitted_card_is_a_json_object_with_its_whole_schema_and_anchor() {
        val json = kotlinx.serialization.json.Json.parseToJsonElement(
            bridgeCardPayload(gap("g", owners = listOf("p", "c")), SpatialPoint(1f, 2f, 3f), listOf("p" to "Planner")),
        ).let { it as kotlinx.serialization.json.JsonObject }
        assertEquals("g", (json.getValue("id") as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("StalledHandoff", (json.getValue("gapKind") as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals(2, (json.getValue("a") as kotlinx.serialization.json.JsonObject).getValue("nodeIds").let { it as kotlinx.serialization.json.JsonArray }.size)
        assertEquals(2.0, (json.getValue("anchorY") as kotlinx.serialization.json.JsonPrimitive).content.toDouble())
    }

    @Test
    fun every_record_kind_is_one_the_journal_accepts() {
        val allowed = Regex("[a-z0-9_.-]+")
        (BridgeWidget.entries.map { it.kind } + BRIDGE_CARD_SHOWN).forEach { assertTrue(allowed.matches(it), it) }
        assertTrue(bridgeWidgetPayload("g", "gone").startsWith("{"))
    }
}
