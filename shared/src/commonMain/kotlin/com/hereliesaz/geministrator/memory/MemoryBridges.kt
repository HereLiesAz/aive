package com.hereliesaz.geministrator.memory

/*
 * Bridge gaps (rust/crates/aive-memory/src/bridge.rs; docs/Memory-Web.md): where two dense clusters of the Memory Web have nothing between them
 * yet, or two specialists keep handing the same work back and forth. Detection is Rust's, pure, and crosses once per change of the web with the
 * graph the hive already holds (`webBridgesNatively`), never per node. A card is drawn across each gap (`BridgeCards.kt`); it is temporary.
 */

/** What a gap is: two clusters with no link above the threshold, or a handoff that went round without the work moving. */
internal enum class BridgeKind { ClusterGap, StalledHandoff }

/** One side of a gap: its notes (sorted), the heaviest of them ([hub], the bridge's end) and its key terms, commonest first. */
internal data class BridgeSide(val nodeIds: List<String>, val hub: String, val terms: List<String>)

/** One gap and the content of its card: the terms each side has that the other does not, and the specialists who may own the handoff. */
internal data class BridgeGap(
    val id: String,
    val kind: BridgeKind,
    val a: BridgeSide,
    val b: BridgeSide,
    val onlyA: List<String>,
    val onlyB: List<String>,
    val shared: List<String>,
    /** A stalled handoff's two specialists; empty for a cluster gap (the host offers the run's own). */
    val owners: List<String>,
    /** What the synthesised link weighs: above the threshold, so the gap closes and the card dissolves. */
    val linkWeight: Float,
)

/** Two specialists' handoff as the run has it, and the notes each side touched; stalled when it went round enough times with no progress. */
internal data class HandoffSignal(
    val first: String,
    val second: String,
    val roundTrips: Int,
    val progressed: Boolean,
    val firstNotes: List<String>,
    val secondNotes: List<String>,
)

/** The gaps in [graph] (the graph the world draws) and the stalled [handoffs], at most a few, in the order to draw their cards. One crossing. */
internal expect fun webBridgesNatively(graph: WebGraph, handoffs: List<HandoffSignal>): List<BridgeGap>
