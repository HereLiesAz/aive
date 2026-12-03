package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class UnreachableSourcesTest {
    @Test
    fun `a Source the platform cannot call is not listed, and stays in the catalog`() {
        val before = ProviderCatalog.unreachableIds
        try {
            ProviderCatalog.unreachableIds = setOf(ProviderCatalog.KILO_ID, ProviderCatalog.BLOCKRUN_ID)
            val listed = ProviderCatalog.listed().map { it.id }
            assertTrue(ProviderCatalog.KILO_ID !in listed && ProviderCatalog.BLOCKRUN_ID !in listed)
            assertTrue(ProviderCatalog.LLM7_ID in listed)
            // Still known, so a link stored earlier or a role that names it does not break.
            assertNotNull(ProviderCatalog.entry(ProviderCatalog.KILO_ID))
        } finally {
            ProviderCatalog.unreachableIds = before
        }
        assertTrue(ProviderCatalog.KILO_ID in ProviderCatalog.listed().map { it.id })
    }
}
