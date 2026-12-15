package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BisociationSeedPackTest {
    private val rows = "shifting_the_burden\tMECHANISM_BRIDGE\t\t\nlimits_to_growth\tMECHANISM_BRIDGE\t\t\n"
    private val definitions = "shifting_the_burden\tA symptomatic remedy erodes the lasting fix.\nlimits_to_growth\tGrowth meets a limit it created.\n"
    private val devices = "chiasmus\tChiasmus\tAn ABBA reversal.\nanaphora\tAnaphora\tRepeating the opening words.\n"

    @Test fun aWellFormedPackParses() {
        val pack = assertNotNull(BisociationSeedPack.parse(rows, definitions, devices))
        assertEquals(listOf("shifting_the_burden", "limits_to_growth"), pack.archetypes)
        assertEquals(listOf("chiasmus", "anaphora"), pack.devices.map { it.id })
    }

    @Test fun aMalformedFileGivesNoPackAtAll() {
        assertNull(BisociationSeedPack.parse(rows, "limits_to_growth\tonly one defined.\n", devices))
        assertNull(BisociationSeedPack.parse(rows, definitions, "chiasmus\tonly two fields\n"))
        assertNull(BisociationSeedPack.parse("x\tNOT_A_ROLE\t\t\n", definitions, devices))
    }

    @Test fun mechanismsNeedTwoMatchedWordsAndStayWithinTheAllowedHubs() {
        val vocabulary = mapOf(
            "shifting_the_burden" to listOf("quick fix", "dependence", "symptom"),
            "limits_to_growth" to listOf("saturation", "ceiling"),
        )
        val note = "The quick fix treated the symptom and left a growing dependence."
        assertEquals(listOf("shifting_the_burden"), BisociationMechanisms.suggest(note, vocabulary))
        assertTrue(BisociationMechanisms.suggest("a quick fix only", vocabulary).isEmpty())
        assertTrue(BisociationMechanisms.suggest(note, vocabulary, only = setOf("limits_to_growth")).isEmpty())
        assertTrue(BisociationMechanisms.suggest(note, emptyMap()).isEmpty())
    }
}
