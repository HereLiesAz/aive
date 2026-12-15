package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.sources_tab_available
import com.hereliesaz.geministrator.resources.sources_tab_disabled
import com.hereliesaz.geministrator.resources.sources_tab_enabled
import com.hereliesaz.geministrator.resources.Res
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
        assertEquals(
            listOf(Res.string.sources_tab_enabled, Res.string.sources_tab_disabled, Res.string.sources_tab_available),
            SourceTab.entries.map { it.title },
        )
    }
}
