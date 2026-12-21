package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatSpacingTest {
    @Test fun blankLinesSplitParagraphsAndDrawNothing() =
        assertEquals(listOf("One.", "Two.", "Three."), ChatSpacing.paragraphsOf("One.\n\nTwo.  \n   \nThree.\n"))

    @Test fun anEmptyMessageHasNoParagraphs() = assertTrue(ChatSpacing.paragraphsOf("  \n\n").isEmpty())

    @Test fun oneLineStaysOne() = assertEquals(listOf("Just this"), ChatSpacing.paragraphsOf("Just this"))

    @Test fun spacingIsGenerous() {
        assertTrue(ChatSpacing.MARGIN.value >= 16f)
        assertTrue(ChatSpacing.PARAGRAPH_GAP.value >= 12f)
        assertTrue(ChatSpacing.ENTRY_PADDING.value >= 16f)
    }
}
