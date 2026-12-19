package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.ProviderCatalog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A role's Source list says what the `external-session` Source is in plain words, so it can be chosen without a tool call. */
class ExternalSessionPickerTest {
    @Test
    fun theSourceHasAPlainNameAndDescriptionNotItsId() {
        assertEquals(ProviderCatalog.EXTERNAL_SESSION_ID, ExternalSessionAgentProvider.PROVIDER_ID)
        val entry = assertNotNull(ProviderCatalog.entry("external-session"))
        assertEquals("external-session", entry.id)
        assertNotEquals(entry.id, entry.displayName)
        assertTrue("Claude Code" in entry.displayName)
        assertNotNull(entry.descriptionRes, "the words are a string resource, so they can be translated")
        assertTrue("never touches your files" in entry.description)
        assertTrue(entry.keyOptional, "there is no key to enter")
    }

    @Test
    fun itIsNotAConnectableSourceAndNoLookalikeIsInvented() {
        assertFalse(ProviderCatalog.entries.any { it.id == "external-session" }, "it takes no key, so the Sources screen does not offer to connect it")
        assertNull(ProviderCatalog.entry("external-session-2"))
        assertNull(ProviderCatalog.entry("nothing"))
    }

    private fun assertNotEquals(a: String, b: String) = assertFalse(a == b, "$a should not equal $b")
}
