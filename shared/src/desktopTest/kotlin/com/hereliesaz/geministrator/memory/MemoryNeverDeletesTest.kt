package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.memory.procedural.ProcedureStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Memory is never deleted or overwritten: nothing in the public surface of the memory layer can remove or replace a record. The owner's
 * design has no memory wipe, no forgetting and no retention; these tests keep that true by naming what the public API must not offer.
 */
class MemoryNeverDeletesTest {
    private val forbidden = Regex("(?i)(forget|clear|wipe|purge|erase|delete|retention|truncate|replace|overwrite|remove|evict|prune)")

    private fun names(type: Class<*>): List<String> =
        type.methods.map { it.name }.filterNot { it in setOf("equals", "hashCode", "toString", "getClass", "notify", "notifyAll", "wait") }.distinct().sorted()

    @Test
    fun theControllersPublicApiOffersNothingThatDeletesOrOverwrites() {
        val offending = names(MemoryLayerController::class.java).filter { forbidden.containsMatchIn(it) }
        assertEquals(emptyList(), offending, "memory controller API that removes or replaces: $offending")
    }

    @Test
    fun theStoreInterfacesOfferOnlyReadsAndAppendingCommits() {
        assertEquals(emptyList(), names(MemoryStore::class.java).filter { forbidden.containsMatchIn(it) })
        // The procedural catalog is add-only as well; its one cap (oldest execution receipts) is reported, not hidden.
        assertEquals(emptyList(), names(ProcedureStore::class.java).filter { forbidden.containsMatchIn(it) })
        assertEquals(emptyList(), names(MemoryLineage::class.java).filter { forbidden.containsMatchIn(it) })
    }

    @Test
    fun theKnownStoresAreAddOnlyToo() {
        listOf(InMemoryMemoryStore::class.java, SettingsMemoryStore::class.java, SqlMemoryStore::class.java, LineageMemoryStore::class.java, MemoryBanks::class.java)
            .forEach { type ->
                val offending = names(type).filter { forbidden.containsMatchIn(it) }
                assertTrue(offending.isEmpty(), "${type.simpleName} has $offending")
            }
    }
}
