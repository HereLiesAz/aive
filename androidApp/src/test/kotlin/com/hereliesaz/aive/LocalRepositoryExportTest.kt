package com.hereliesaz.aive

import kotlin.test.Test
import kotlin.test.assertEquals

class LocalRepositoryExportTest {
    @Test
    fun onlyKnownFilesTheBranchDroppedAreRemoved() {
        val known = setOf("README.md", "src/old.kt", "src/kept.kt", "../outside")
        assertEquals(listOf("src/old.kt"), goneFromBranch(known, setOf("README.md", "src/kept.kt", "src/new.kt")))
        assertEquals(emptyList(), goneFromBranch(emptySet(), setOf("README.md")))
    }
}
