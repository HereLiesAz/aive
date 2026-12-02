package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

/** A wheel and two fingers are both scrolls; what each does is the keeper's choice of hand. */
class PointerSchemeTest {
    @Test
    fun aMouseWheelAlwaysZooms() {
        assertEquals(SpatialScrollMove.Zoom(2f), scrollMove(PointerScheme.Mouse, 5f, 2f, shift = true, ctrl = false))
    }

    @Test
    fun aTrackpadOrbitsPansAndZoomsByTheKeysHeld() {
        // Two fingers move the view the way the fingers go: the scroll's own sign is reversed.
        assertEquals(SpatialScrollMove.Orbit(-3f, -1f), scrollMove(PointerScheme.Trackpad, 3f, 1f, shift = false, ctrl = false))
        assertEquals(SpatialScrollMove.Pan(-3f, -1f), scrollMove(PointerScheme.Trackpad, 3f, 1f, shift = true, ctrl = false))
        assertEquals(SpatialScrollMove.Zoom(1f), scrollMove(PointerScheme.Trackpad, 3f, 1f, shift = false, ctrl = true))
    }
}
