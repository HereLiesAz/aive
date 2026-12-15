package com.hereliesaz.geministrator

import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The catalog keeps its English beside a resource for it (search and tests read the English); the two must say the same. */
class ProviderCatalogResourcesTest {
    @Test
    fun everyResourceSaysWhatItsEnglishSays() = runBlocking {
        val entries = ProviderCatalog.builtInEntries
        assertTrue(entries.any { it.descriptionRes != null })
        for (entry in entries) {
            entry.descriptionRes?.let { assertEquals(entry.description, getString(it), "description of ${entry.id}") }
            entry.credentialLabelRes?.let { assertEquals(entry.credentialLabel, getString(it), "credential label of ${entry.id}") }
        }
    }

    @Test
    fun theRepositoryServicesSayTheSame() = runBlocking {
        for (entry in RepositoryServiceCatalog.entries) {
            entry.descriptionRes?.let { assertEquals(entry.description, getString(it), "description of ${entry.id}") }
            entry.credentialLabelRes?.let { assertEquals(entry.credentialLabel, getString(it), "credential label of ${entry.id}") }
        }
    }
}
