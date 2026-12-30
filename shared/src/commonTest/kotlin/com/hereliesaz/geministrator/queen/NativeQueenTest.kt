package com.hereliesaz.geministrator.queen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class NativeQueenTest {
    @Test
    fun halfOfASplitCharacterIsReplacedBeforeItCrosses() {
        val whole = "a😀b"
        assertSame(whole, whole.wellFormed())
        assertEquals("a\uFFFD", "a😀".take(2).wellFormed())
        assertEquals("\uFFFDb", "😀b".drop(1).wellFormed())
        assertEquals("a \uFFFD", queenText("a 😀".take(3), 40))
    }
}
