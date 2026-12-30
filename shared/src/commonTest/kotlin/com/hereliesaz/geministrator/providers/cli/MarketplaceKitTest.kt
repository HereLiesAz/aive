package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MarketplaceKitTest {
    private val address = "https://example.com/market.git"
    private val here = "a".repeat(40)
    private val pin = "b".repeat(40)

    private fun read(json: String, path: String = ".claude-plugin/marketplace.json") = MarketplaceKit.read(mapOf(path to json), address, here)

    @Test
    fun aPluginInTheSameRepositoryIsAtTheMarketplacesOwnCommit() {
        val found = read("""{"name":"m","metadata":{"pluginRoot":"./plugins"},"plugins":[{"name":"a","description":"One","source":"./x/a"},{"name":"b","source":"b"},{"name":"top","source":"./"}]}""")
        assertEquals("m", found.name)
        assertEquals(listOf("x/a", "plugins/b", ""), found.entries.map { it.folder })
        assertTrue(found.entries.all { it.url == address && it.commit == here && it.why == null })
    }

    @Test
    fun aPluginElsewhereKeepsItsPinAndOneWithoutAPinSaysNone() {
        val found = read(
            """{"name":"m","plugins":[
                {"name":"g","source":{"source":"github","repo":"o/r","sha":"$pin"}},
                {"name":"u","source":{"source":"url","url":"https://example.com/u.git","ref":"main"}},
                {"name":"s","source":{"source":"git-subdir","url":"o/r","path":"tools/s","sha":"$pin"}}]}""",
        ).entries
        assertEquals(listOf("https://github.com/o/r.git", "https://example.com/u.git", "https://github.com/o/r.git"), found.map { it.url })
        assertEquals(listOf(pin, "", pin), found.map { it.commit })
        assertEquals("tools/s", found[2].folder)
    }

    @Test
    fun codexsOwnFormAndPlaceAreRead() {
        val entry = read("""{"name":"m","plugins":[{"name":"x","source":{"source":"local","path":"./plugins/x"}}]}""", ".agents/plugins/marketplace.json").entries.single()
        assertEquals(listOf(address, here, "plugins/x"), listOf(entry.url, entry.commit, entry.folder))
    }

    @Test
    fun whatCannotBeFetchedFromGitOrLeavesTheRepositorySaysWhy() {
        val found = read(
            """{"name":"m","plugins":[{"name":"n","source":{"source":"npm","package":"p"}},{"name":"up","source":"./../x"},
                {"name":"ssh","source":{"source":"url","url":"git@example.com:x.git"}},{"name":"none"}]}""",
        ).entries
        assertEquals(4, found.size)
        found.forEach { assertNotNull(it.why, it.name) }
    }

    @Test
    fun aRepositoryWithNoListOrABrokenOneSaysSo() {
        assertNotNull(MarketplaceKit.read(emptyMap(), address, here).problem)
        assertNotNull(read("{not json").problem)
        assertNotNull(read("""{"name":"m"}""").problem)
    }
}
