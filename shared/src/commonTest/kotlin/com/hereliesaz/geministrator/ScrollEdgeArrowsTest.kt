package com.hereliesaz.geministrator

import androidx.compose.ui.unit.dp
import kotlin.test.assertTrue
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

    @Test
    fun `the chevron lies wholly inside the cleared band`() {
        // Half the chevron's height plus half its stroke, under 3dp, either side of its centre.
        assertTrue(ARROW_CENTRE + 3.dp <= ARROW_CLEAR)
        assertTrue(ARROW_CLEAR < ARROW_FADE_END)
    }
}
