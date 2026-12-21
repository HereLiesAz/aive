package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

/** The light itself is Rust's (`aive_core::lights`, tested in rust/crates/aive-core/src/lights.rs); what stays here is the path a pulse is placed along. */
class SpatialLightsTest {
    @Test
    fun aPointAlongALineIsByLength() {
        val line = listOf(SpatialPoint(0f, 0f, 0f), SpatialPoint(4f, 0f, 0f))
        assertEquals(SpatialPoint(2f, 0f, 0f), pointAlong(line, .5f))
        assertEquals(SpatialPoint(4f, 0f, 0f), pointAlong(line, 9f)) // clamped
        val bent = listOf(SpatialPoint(0f, 0f, 0f), SpatialPoint(2f, 0f, 0f), SpatialPoint(2f, 6f, 0f)) // lengths 2 and 6
        assertEquals(SpatialPoint(2f, 2f, 0f), pointAlong(bent, .5f)) // 4 of 8 along: 2 along the first leg, 2 up the second
        assertEquals(SpatialPoint(1f, 1f, 1f), pointAlong(listOf(SpatialPoint(1f, 1f, 1f)), .5f))
        assertEquals(SpatialPoint.Origin, pointAlong(emptyList(), .5f))
    }
}
