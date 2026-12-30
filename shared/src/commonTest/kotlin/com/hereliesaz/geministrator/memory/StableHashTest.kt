package com.hereliesaz.geministrator.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** What Kotlin and Rust work out separately and must agree on. The same values are pinned in Rust: `aive-memory`, `bank/codec.rs` and `tests/bank_parity.rs`. */
class StableHashTest {
    @Test
    fun hashesAreOverTheUtf8OfTheText() {
        assertEquals("cbf29ce484222325", stableHash(""))
        assertEquals("af63dc4c8601ec8c", stableHash("a"))
        assertEquals("45b59458607fcae5", stableHash("héllo \uD83D\uDE00 wörld"))
        assertEquals(1339080641, memoryTextHash(""))
        assertEquals(614098253, memoryTextHash("hello"))
        assertEquals(634019517, memoryTextHash("héllo \uD83D\uDE00 wörld"))
    }

    @Test
    fun aBanksFileIsNamedAsRustNamesItAndTheFormerNameIsKnown() {
        assertEquals("w-33745479f3c658cb-n", memoryBankFileStem("Ünï \uD83D\uDE00"))
        assertEquals("w-b39e2864b5b83585-n", formerMemoryBankFileStem("Ünï \uD83D\uDE00"))
        assertEquals(memoryBankFileStem("run-7"), formerMemoryBankFileStem("run-7"))
    }

    @Test
    fun lengthsAndCutsAreInCharacters() {
        val text = "a\uD83D\uDE00é"
        assertEquals(3, text.characterCount())
        assertEquals("", text.takeCharacters(0))
        assertEquals("a\uD83D\uDE00", text.takeCharacters(2))
        assertEquals(text, text.takeCharacters(9))
    }

    @Test
    fun textsSortByCharacter() {
        val emoji = "\uD83D\uDE00"
        // U+1F600 is after U+FF21, though its first UTF-16 unit is before it.
        assertEquals(listOf("", "a", "ab", "\uFF21", emoji, emoji + "a"), listOf(emoji + "a", "\uFF21", "ab", emoji, "", "a").sortedWith(CHARACTER_ORDER))
        assertNotEquals(listOf("\uFF21", emoji), listOf("\uFF21", emoji).sorted())
    }

    @Test
    fun aLetterOfAnyScriptIsPartOfAWord() {
        // U+10400 and U+10428 are the two cases of one letter outside the Basic Multilingual Plane; an emoji is no letter.
        val deseret = "\uD801\uDC28"
        assertEquals(setOf("ab${deseret}cd", deseret + deseret, "yz"), "ab${deseret}cd $deseret$deseret $deseret x\uD83D\uDE00yz".let(::memoryQueryTerms))
    }
}
