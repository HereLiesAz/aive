package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals

/** The Sources are shown in three groups: on, kept but off, and not yet set up. */
class SourceTabsTest {
    @Test
    fun aSourceIsEnabledSavedOrAvailableByWhetherItIsLinkedAndOn() {
        assertEquals(SourceTab.Enabled, sourceTab(linked = true, enabled = true))
        assertEquals(SourceTab.Disabled, sourceTab(linked = true, enabled = false))
        assertEquals(SourceTab.Available, sourceTab(linked = false, enabled = true))
        assertEquals(SourceTab.Available, sourceTab(linked = false, enabled = false))
    }

    @Test
    fun theTabsAreNamedAsTheKeeperAskedAndInThatOrder() {
        assertEquals(listOf("Enabled", "Disabled", "Available"), SourceTab.entries.map { it.title })
    }
}
