package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CreatureRegistryParseTest {
    private val sample = """
        {"creatures": [
          {"slug": "a", "name": "A", "genus": "G", "roleKinds": ["Researcher", "DataScientist"],
           "rarity": "Common", "source": "both", "starter": true, "pairsWith": ["b"]},
          {"slug": "b", "name": "B", "roleKinds": ["Researcher"]},
          {"slug": "neuron", "name": "Neuron", "roleKinds": ["AutomatedProcess"], "source": "none"}
        ]}
    """.trimIndent()

    @Test
    fun parsesRowsAndLooksThemUp() {
        val registry = CreatureRegistry.parse(sample)
        assertEquals(listOf("a", "b", "neuron"), registry.slugs)
        assertEquals("G", registry["a"]?.genus)
        assertEquals(true, registry["a"]?.starter)
        assertNull(registry["b"]?.genus)
        assertEquals("none", registry["b"]?.source)
        assertNull(registry["missing"])
    }

    @Test
    fun byRoleListsEveryCreatureOfAKind() {
        val registry = CreatureRegistry.parse(sample)
        assertEquals(listOf("a", "b"), registry.byRole("Researcher").map { it.slug })
        assertEquals(listOf("a"), registry.byRole("DataScientist").map { it.slug })
        assertEquals(emptyList(), registry.byRole("Antagonist").map { it.slug })
    }

    @Test
    fun duplicateSlugsAreRejected() {
        val text = """{"creatures": [{"slug": "a", "name": "A"}, {"slug": "a", "name": "A2"}]}"""
        assertFailsWith<IllegalArgumentException> { CreatureRegistry.parse(text) }
    }

    @Test
    fun pairsWithMustResolve() {
        val text = """{"creatures": [{"slug": "a", "name": "A", "pairsWith": ["nope"]}]}"""
        assertFailsWith<IllegalArgumentException> { CreatureRegistry.parse(text) }
    }
}
