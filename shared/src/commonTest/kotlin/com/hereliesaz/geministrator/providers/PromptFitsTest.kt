package com.hereliesaz.geministrator.providers

import kotlin.test.Test
import kotlin.test.assertFailsWith

class PromptFitsTest {
    @Test
    fun aPromptThatFillsTheContextWithItsAnswerIsRunAndOneTokenMoreIsRefused() {
        requirePromptFits(promptTokens = 32_000, maxNewTokens = 768, contextTokens = 32_768)
        assertFailsWith<OnDeviceRuntimeUnavailableException> {
            requirePromptFits(promptTokens = 32_001, maxNewTokens = 768, contextTokens = 32_768)
        }
    }

    @Test
    fun aModelThatDoesNotSayItsContextRefusesNothing() {
        requirePromptFits(promptTokens = 1_000_000, maxNewTokens = 768, contextTokens = null)
    }
}
