package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals

class CliPromptLabelTest {
    @Test
    fun aLabelCannotCloseItsBracketAndABlankOneHasAName() {
        assertEquals("a b c", CliPrompt.safeLabel("a[b]c"))
        assertEquals("unlabelled", CliPrompt.safeLabel("   "))
    }
}
