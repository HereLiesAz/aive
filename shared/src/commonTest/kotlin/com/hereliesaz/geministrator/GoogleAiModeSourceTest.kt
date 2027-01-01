package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Gemini in Google Search is a Source only where the platform has a browser view, and on by default there. */
class GoogleAiModeSourceTest {
    @Test
    fun itIsListedOnlyWhereTheBrowserViewExistsAndThereIsAKeylessDefault() {
        ProviderCatalog.googleAiModeAvailable = false
        try {
            assertNull(ProviderCatalog.entries.firstOrNull { it.id == ProviderCatalog.GOOGLE_AI_MODE_ID })
            ProviderCatalog.googleAiModeAvailable = true
            val entry = assertNotNull(ProviderCatalog.entry(ProviderCatalog.GOOGLE_AI_MODE_ID))
            assertTrue(entry.keyOptional)
            // Not built in, so it is not offered as a free first Source; the keyless defaults connect it all the same.
            assertFalse(ProviderCatalog.builtInEntries.any { it.id == entry.id })
            assertTrue(keylessSources().any { it.id == entry.id })
            assertFalse(ProviderCatalog.firstRunFreeEntries().any { it.id == entry.id })
            assertEquals("google-ai-mode", entry.id)
        } finally {
            ProviderCatalog.googleAiModeAvailable = false
        }
    }
}
