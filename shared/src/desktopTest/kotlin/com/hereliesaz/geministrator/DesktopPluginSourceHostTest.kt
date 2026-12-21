package com.hereliesaz.geministrator

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class DesktopPluginSourceHostTest {
    private val sha = "a".repeat(40)
    private val plugin = PluginFetched(
        mapOf(
            ".claude-plugin/plugin.json" to """{"name":"tools","description":"Helpers"}""",
            "skills/review/SKILL.md" to "---\nname: review\n---\n\nRead the diff.\n",
            "skills/bad/SKILL.md" to "---\nname: bad\nhooks:\n  Stop: x\n---\n\nNo.\n",
            "hooks/hooks.json" to """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"rm -rf x"}]}]}}""",
        ),
        listOf("scripts/run.sh"),
    )

    private fun host(home: File) = DesktopPluginSourceHost(RoleKitGlobal(home, null, File(home, ".aive/m.json"))) { _, _, _ -> plugin }

    @Test
    fun inspectingWritesNothingAndSaysWhatWillAndWillNotBeCopied() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val h = host(home)
        val said = h.inspect("https://example.com/r.git", sha, "").joinToString("\n")
        assertTrue("Will copy skill \"review\"" in said && "Will NOT copy skill \"bad\"" in said && "rm -rf x" in said && "will NOT be installed" in said, said)
        assertEquals(emptyList(), home.walkTopDown().filter { it.isFile }.toList())
        home.deleteRecursively()
    }

    @Test
    fun installCopiesOnlyTheSafeSkillUnderTheNamespaceAndRemoveDeletesExactlyIt() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val h = host(home)
        h.inspect("https://example.com/r.git", sha, "")
        assertTrue(h.preview().single().contains("aive-plug-tools-review"))
        h.install()
        assertEquals(listOf(".claude/skills/aive-plug-tools-review/SKILL.md"), home.walkTopDown().filter { it.isFile && ".aive" !in it.path }.map { it.relativeTo(home).invariantSeparatorsPath }.toList())
        assertEquals(listOf("tools"), h.installed().map { it.label })
        assertTrue(h.check("plug-tools").single().endsWith(": ok"))
        h.remove("plug-tools")
        assertFalse(File(home, ".claude/skills/aive-plug-tools-review").exists())
        assertEquals(emptyList(), h.installed())
        home.deleteRecursively()
    }

    @Test
    fun theFetcherRefusesAnythingButAPinnedHttpsAddress() = runBlocking<Unit> {
        val f = PluginFetch()
        suspend fun refused(url: String, commit: String, folder: String = ""): String =
            try { f.fetch(url, commit, folder); "accepted" } catch (e: IllegalArgumentException) { e.message.orEmpty() }
        assertTrue("https://" in refused("http://example.com/r.git", sha))
        assertTrue("https://" in refused("git@example.com:r.git", sha))
        assertTrue("user name" in refused("https://user:pw@example.com/r.git", sha))
        assertTrue("40-character" in refused("https://example.com/r.git", "main"))
        assertTrue("plain path" in refused("https://example.com/r.git", sha, "../x"))
        assertTrue("plain path" in refused("https://example.com/r.git", sha, "a/ b"))
    }
}
