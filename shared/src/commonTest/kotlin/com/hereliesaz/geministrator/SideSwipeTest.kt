package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

class SideSwipeTest {
    private val t = 100f

    @Test
    fun `a short sweep is no swipe`() {
        assertEquals(SwipeSide.None, SideSwipe.side(99f, 0f, t))
        assertEquals(SwipeSide.None, SideSwipe.side(-99f, 0f, t))
    }

    @Test
    fun `a long sideways sweep reads as its side`() {
        assertEquals(SwipeSide.Left, SideSwipe.side(-100f, 0f, t))
        assertEquals(SwipeSide.Right, SideSwipe.side(250f, 20f, t))
    }

    @Test
    fun `a steep sweep is a scroll, not a swipe`() {
        assertEquals(SwipeSide.None, SideSwipe.side(120f, 120f, t))
        assertEquals(SwipeSide.None, SideSwipe.side(-0f, 900f, t))
        assertEquals(SwipeSide.Right, SideSwipe.side(150f, 99f, t), "150 is more than 1.5 times 99")
    }

    @Test
    fun `left dismisses, right goes back when there is a parent and dismisses when there is none`() {
        assertEquals(WindowSwipe.Dismiss, SideSwipe.action(SwipeSide.Left, hasParent = true))
        assertEquals(WindowSwipe.Dismiss, SideSwipe.action(SwipeSide.Left, hasParent = false))
        assertEquals(WindowSwipe.Back, SideSwipe.action(SwipeSide.Right, hasParent = true))
        assertEquals(WindowSwipe.Dismiss, SideSwipe.action(SwipeSide.Right, hasParent = false))
        assertEquals(WindowSwipe.None, SideSwipe.action(SwipeSide.None, hasParent = true))
    }

    @Test
    fun `the window trails the finger and never fades past forty percent`() {
        assertEquals(60f, SideSwipe.follow(100f), absoluteTolerance = 1e-3f)
        assertEquals(1f, SideSwipe.fade(0f, t))
        assertEquals(.4f, SideSwipe.fade(10_000f, t), absoluteTolerance = 1e-3f)
    }
}
