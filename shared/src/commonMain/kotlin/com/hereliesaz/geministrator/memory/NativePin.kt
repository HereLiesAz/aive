package com.hereliesaz.geministrator.memory

/*
 * Pin on touch across the boundary (rust/crates/aive-memory/src/pin.rs; docs/Memory-Web.md): while a finger, pointer or focus ring is on a note or a
 * bridge card, the notes around it keep their places when a new layout arrives, and ease to it after the release. Pure Rust; one call per
 * layout, never per node.
 */

/** A hold: where the frozen notes were, when it was released (null while it lasts), and the ease's length. */
internal data class PinState(val frozen: Map<String, WebPoint>, val releasedAtEpochMillis: Long?, val settleMillis: Long)

/** What a hold makes of a new layout: every note's place, whether it moved any note off the layout, and whether it is over. */
internal data class PinOutcome(val positions: Map<String, WebPoint>, val moved: Boolean, val settled: Boolean)

/** Freezes the notes of [current] within [radius] of ([centerX], [centerY]). */
internal expect fun pinHoldNatively(centerX: Float, centerY: Float, radius: Float, settleMillis: Long, current: Map<String, WebPoint>): PinState

/** Where the notes of [incoming] stand at [nowEpochMillis] under [pin], in its order. */
internal expect fun pinResolveNatively(pin: PinState, incoming: Map<String, WebPoint>, nowEpochMillis: Long): PinOutcome
