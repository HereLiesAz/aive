package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The shipped creatures.json against the mapping in CreatureRigMapping and the breed catalog. */
class CreatureRegistryFileTest {
    private val files = File("src/commonMain/composeResources/files")
    private val registry = CreatureRegistry.parse(File(files, "creatures.json").readText())

    @Test
    fun everySlugTheMappingCanReturnIsARow() {
        val reachable = buildSet {
            addAll(CreatureRigMapping.GENERIC_SLUGS)
            addAll(CreatureRigMapping.bySlugKind.values)
            addAll(CreatureRigMapping.KIND_FALLBACKS.values)
            addAll(CreatureRigMapping.NAMED_ONLY_SLUGS)
            add(CreatureRigMapping.PROGRAMMATIC_RIG)
        }
        reachable.forEach { assertTrue(registry[it] != null, "mapping slug $it is not in the registry") }
    }

    @Test
    fun everyBreedIsARowAndAgreesWithTheCatalog() {
        val catalog = BreedCatalog.parse(File(files, "breeds.json").readText())
        assertTrue(catalog.breeds.isNotEmpty())
        catalog.breeds.forEach { breed ->
            val row = registry[breed.id] ?: error("breed ${breed.id} is not in the registry")
            assertEquals(breed.name, row.name, "${breed.id} name")
            assertEquals(breed.genus, row.genus, "${breed.id} genus")
            assertEquals(breed.rarity, row.rarity, "${breed.id} rarity")
            assertEquals(breed.source, row.source, "${breed.id} source")
            assertEquals(breed.lottery, row.lottery, "${breed.id} lottery")
            assertEquals(breed.starter, row.starter, "${breed.id} starter")
            assertEquals(breed.pairsWith, row.pairsWith, "${breed.id} pairsWith")
        }
    }

    @Test
    fun everyRowHasARigFileAndSlugsAreUnique() {
        val rigs = File(files, "rigs").listFiles { f -> f.name.endsWith(".rig.json") }.orEmpty()
            .map { it.name.removeSuffix(".rig.json") }.toSet()
        assertEquals(rigs, registry.slugs.toSet(), "rows and rig files")
        assertEquals(registry.slugs.size, registry.slugs.toSet().size)
    }

    @Test
    fun roleKindsAreRealKindsAndMatchTheMapping() {
        val kinds = NodeCreatureRoleKind.entries.map { it.name }.toSet()
        registry.entries.flatMap { it.roleKinds }.forEach { assertTrue(it in kinds, "unknown role kind $it") }
        CreatureRigMapping.bySlugKind.forEach { (kind, slug) ->
            assertTrue(kind.name in registry[slug]!!.roleKinds, "$slug should list ${kind.name}")
        }
        CreatureRigMapping.KIND_FALLBACKS.forEach { (kind, slug) ->
            assertTrue(kind.name in registry[slug]!!.roleKinds, "$slug should list ${kind.name}")
        }
        assertEquals(listOf("AutomatedProcess"), registry[CreatureRigMapping.PROGRAMMATIC_RIG]!!.roleKinds)
        CreatureRigMapping.GENERIC_SLUGS.forEach { assertEquals(listOf("Generic"), registry[it]!!.roleKinds) }
        assertEquals(CreatureRigMapping.GENERIC_SLUGS.toSet(), registry.byRole("Generic").map { it.slug }.toSet())
    }
}
