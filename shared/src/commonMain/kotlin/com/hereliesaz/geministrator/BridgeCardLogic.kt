package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.BridgeGap
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** The gaps to draw a card for: every one the keeper has not dismissed. */
internal fun visibleBridges(gaps: List<BridgeGap>, dismissed: Set<String>): List<BridgeGap> = gaps.filter { it.id !in dismissed }

/** A dismissal lasts while its gap does: once the gap has closed, a later gap with the same ends is a new one and is shown. */
internal fun stillDismissed(dismissed: Set<String>, gaps: List<BridgeGap>): Set<String> {
    val live = gaps.mapTo(HashSet()) { it.id }
    return dismissed.filterTo(HashSet()) { it in live }
}

/**
 * The specialists who may own [gap]'s handoff, as (id, label) pairs: a stalled handoff's own two, else the run's [specialists] (at most
 * [limit]), each once, in order. Empty when the run has none.
 */
internal fun bridgeOwnerChoices(gap: BridgeGap, specialists: List<Pair<String, String>>, limit: Int = 4): List<Pair<String, String>> {
    val labels = specialists.toMap()
    val ids = gap.owners.ifEmpty { specialists.map { it.first } }
    return ids.distinct().take(limit).map { it to (labels[it] ?: it) }
}

/** Where the card stands: the middle of every note of both sides that is placed in the world; null when none is. */
internal fun bridgeAnchor(gap: BridgeGap, positions: Map<String, SpatialPoint>): SpatialPoint? {
    val placed = (gap.a.nodeIds + gap.b.nodeIds).mapNotNull { positions[it] }.filter { it.finite() }
    if (placed.isEmpty()) return null
    val n = placed.size.toFloat()
    return SpatialPoint(placed.sumOf { it.x.toDouble() }.toFloat() / n, placed.sumOf { it.y.toDouble() }.toFloat() / n, placed.sumOf { it.z.toDouble() }.toFloat() / n)
}

/** What a widget of a card can change; the journal's record kind is `bridge.widget.<name>`. */
internal enum class BridgeWidget(val kind: String) {
    Synthesize("bridge.widget.synthesize"), Owner("bridge.widget.owner"), Dismiss("bridge.widget.dismiss"), Dissolved("bridge.widget.dissolved"),
}

/** The record kind of an emitted card. */
internal const val BRIDGE_CARD_SHOWN = "bridge.card.shown"

private fun sideJson(side: com.hereliesaz.geministrator.memory.BridgeSide) = buildJsonObject {
    put("hub", side.hub)
    putJsonArray("nodeIds") { side.nodeIds.forEach { add(it) } }
    putJsonArray("terms") { side.terms.forEach { add(it) } }
}

/**
 * The payload of an emitted card for the run journal: the whole schema of the gap (both sides, the terms only one side has, who may own the
 * handoff, the weight a bridge link would carry) and the owners offered, with where the card stands in the world; enough to draw it again.
 */
internal fun bridgeCardPayload(gap: BridgeGap, anchor: SpatialPoint, choices: List<Pair<String, String>>): String = buildJsonObject {
    put("id", gap.id)
    put("gapKind", gap.kind.name)
    put("a", sideJson(gap.a))
    put("b", sideJson(gap.b))
    putJsonArray("onlyA") { gap.onlyA.forEach { add(it) } }
    putJsonArray("onlyB") { gap.onlyB.forEach { add(it) } }
    putJsonArray("shared") { gap.shared.forEach { add(it) } }
    putJsonArray("owners") { gap.owners.forEach { add(it) } }
    putJsonArray("ownerChoices") { choices.forEach { add(it.first) } }
    put("linkWeight", gap.linkWeight.toDouble())
    put("anchorX", anchor.x.toDouble())
    put("anchorY", anchor.y.toDouble())
    put("anchorZ", anchor.z.toDouble())
}.toString()

/** The payload of a widget change: the card it is on and what the widget became. */
internal fun bridgeWidgetPayload(cardId: String, value: String): String = buildJsonObject {
    put("id", cardId)
    put("value", value)
}.toString()
