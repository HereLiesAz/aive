package com.hereliesaz.geministrator

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertTrue

class LicencesTest {
    @Test
    fun theAppCarriesEveryLicenceFile() = runTest {
        LicenceFile.entries.forEach { assertTrue(it.read().isNotBlank(), it.file) }
        assertTrue("WordNet" in LicenceFile.ThirdParty.read())
    }
}
