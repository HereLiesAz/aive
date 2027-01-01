package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.BuiltInRoles
import com.hereliesaz.geministrator.workflow.improvement.PlaceLines
import com.hereliesaz.geministrator.workflow.improvement.confidenceFromEcho
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TakenUpTest {
    private val engineer = BuiltInRoles.ImplementationEngineer
    private val qa = BuiltInRoles.QaEngineer

    @Test
    fun theBetterFedRoleIsAskedAndATieAsksNeitherMore() {
        assertEquals(qa.id, mostResonant(listOf(engineer, qa), mapOf(qa.id to 7_000)))
        assertEquals(engineer.id, mostResonant(listOf(engineer, qa), mapOf(qa.id to 100)))
        assertNull(mostResonant(listOf(engineer, qa), emptyMap()))
        assertNull(mostResonant(listOf(engineer), mapOf(engineer.id to 9_000)))
    }

    @Test
    fun differentModelsAtOnePlaceRaiseAConfidenceAndOneModelDoesNot() {
        val apart = PlaceLines("p", listOf("a", "b"))
        val repeated = PlaceLines("p", listOf("a", "a"))
        assertEquals(60, confidenceFromEcho(listOf(4_000)))
        assertEquals(60, confidenceFromEcho(listOf(4_000), listOf(repeated)))
        assertEquals(100, confidenceFromEcho(listOf(4_000), listOf(apart)))
        assertNull(confidenceFromEcho(emptyList(), listOf(apart)))
    }
}
