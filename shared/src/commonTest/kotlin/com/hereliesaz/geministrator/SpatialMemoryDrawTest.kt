package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.memory.WebGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialMemoryDrawTest {
    private fun spore(id: String, weight: Float, x: Float) = SpatialSpore(id, WebGroup.Phrase, "note", weight, SpatialPoint(x, 0f, 0f))
    private fun link(id: String, from: String, to: String, weight: Float) = SpatialAssociation(id, from, to, "near", weight, emptyList())

    /** Ten spores in a row, the strongest farthest from the origin: weight rises with x. */
    private val row = (0 until 10).map { spore("s$it", weight = 1f + it, x = it.toFloat()) }

    @Test
    fun withoutAFocusTheStrongestAreDrawnAsBefore() {
        val drawn = drawnMemory(row, emptyList(), focus = null, maxSpores = 4)

        assertEquals(listOf("s9", "s8", "s7", "s6"), drawn.spores.map { it.id })
    }

    @Test
    fun underTheBudgetEverythingIsDrawnWhateverTheFocus() {
        val drawn = drawnMemory(row, emptyList(), focus = SpatialPoint(0f, 0f, 0f), maxSpores = 10)

        assertEquals(10, drawn.spores.size)
    }

    @Test
    fun aFocusGivesMostOfTheBudgetToWhatLiesNearIt() {
        // Budget 5: 3/5 of it, three spores, goes to the nearest the origin; the other two are the strongest anywhere.
        val drawn = drawnMemory(row, emptyList(), focus = SpatialPoint(0f, 0f, 0f), maxSpores = 5)

        val ids = drawn.spores.map { it.id }.toSet()
        assertEquals(setOf("s0", "s1", "s2", "s9", "s8"), ids)
    }

    @Test
    fun theStrongestAcrossTheNetworkStillFillTheRestSoItsShapeHolds() {
        val drawn = drawnMemory(row, emptyList(), focus = SpatialPoint(0f, 0f, 0f), maxSpores = 5)

        assertTrue("s9" in drawn.spores.map { it.id })
    }

    @Test
    fun linksAreKeptOnlyWhenBothEndsAreDrawnStrongestFirstAndWithinTheirBudget() {
        val links = listOf(
            link("a", "s0", "s1", 0.2f), // both ends near the focus: kept
            link("b", "s0", "s5", 0.9f), // s5 is not drawn: dropped
            link("c", "s1", "s2", 0.8f),
            link("d", "s8", "s9", 0.1f),
        )

        val drawn = drawnMemory(row, links, focus = SpatialPoint(0f, 0f, 0f), maxSpores = 5, maxAssociations = 2)

        assertEquals(listOf("c", "a"), drawn.associations.map { it.id })
    }

    @Test
    fun theSameInputDrawsTheSameWorld() {
        val first = drawnMemory(row, emptyList(), SpatialPoint(3f, 0f, 0f), maxSpores = 5)
        val second = drawnMemory(row.reversed(), emptyList(), SpatialPoint(3f, 0f, 0f), maxSpores = 5)

        assertEquals(first.spores.map { it.id }, second.spores.map { it.id })
    }
}
