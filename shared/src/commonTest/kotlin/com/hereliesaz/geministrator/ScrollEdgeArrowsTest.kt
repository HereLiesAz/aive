package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

class ScrollEdgeArrowsTest {
    @Test
    fun `content that fits shows no arrow`() = assertEquals(ScrollArrows(false, false), ScrollArrows.of(false, false))

    @Test
    fun `at the top only the bottom arrow shows`() = assertEquals(ScrollArrows(up = false, down = true), ScrollArrows.of(false, true))

    @Test
    fun `at the end only the top arrow shows`() = assertEquals(ScrollArrows(up = true, down = false), ScrollArrows.of(true, false))

    @Test
    fun `in the middle both show`() = assertEquals(ScrollArrows(true, true), ScrollArrows.of(true, true))
}
