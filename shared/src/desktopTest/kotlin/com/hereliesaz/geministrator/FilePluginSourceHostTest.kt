package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.OneRunKits
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class FilePluginSourceHostTest {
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

    private val market = PluginFetched(mapOf(".claude-plugin/marketplace.json" to """{"name":"shop","plugins":[{"name":"tools","source":"./plugins/tools"}]}"""), emptyList())

    private fun written(home: File) = home.walkTopDown().filter { it.isFile && ".aive" !in it.path }.map { it.relativeTo(home).invariantSeparatorsPath }.toList().sorted()

    @AfterTest
    fun nothingWaits() = OneRunKits.putAside()

    private fun host(home: File) = FilePluginSourceHost(engine(home), marketplaces = { _, _ -> market }, fetcher = { _, _, _ -> plugin })

    private fun engine(home: File) = RoleKitGlobal(home, emptyMap(), File(home, ".aive/m.json"))

    @Test
    fun inspectingWritesNothingAndSaysWhatWillAndWillNotBeCopied() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val h = host(home)
        val said = h.inspect("https://example.com/r.git", sha, "").lines.joinToString("\n")
        assertTrue("Will copy skill \"review\"" in said && "Will NOT copy skill \"bad\"" in said && "rm -rf x" in said && "installed only if you approve it" in said, said)
        assertEquals(emptyList(), home.walkTopDown().filter { it.isFile }.toList())
        home.deleteRecursively()
    }

    @Test
    fun installCopiesOnlyTheSafeSkillUnderTheNamespaceAndRemoveDeletesExactlyIt() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val h = host(home)
        h.inspect("https://example.com/r.git", sha, "")
        assertTrue(h.preview(emptySet()).single().contains("aive-plug-tools-review"))
        h.install(emptySet())
        assertEquals(listOf(".claude/skills/aive-plug-tools-review/SKILL.md"), home.walkTopDown().filter { it.isFile && ".aive" !in it.path }.map { it.relativeTo(home).invariantSeparatorsPath }.toList())
        assertEquals(listOf("tools"), h.installed().map { it.label })
        assertTrue(h.check("plug-tools").single().endsWith(": ok"))
        h.remove("plug-tools")
        assertFalse(File(home, ".claude/skills/aive-plug-tools-review").exists())
        assertEquals(emptyList(), h.installed())
        home.deleteRecursively()
    }

    @Test
    fun onlyTheApprovedHookIsWrittenInAFolderOfItsOwnAndALaterInstallWithoutItTakesItAway() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val h = host(home)
        val choice = h.inspect("https://example.com/r.git", sha, "").choices.single()
        assertTrue("rm -rf x" in choice.line, choice.line)
        h.install(setOf(choice.id))
        assertEquals(
            listOf(".claude/skills/aive-plug-tools-review/SKILL.md", ".claude/skills/aive-plug-tools/.claude-plugin/plugin.json", ".claude/skills/aive-plug-tools/hooks/hooks.json").sorted(),
            written(home),
        )
        assertTrue("rm -rf x" in File(home, ".claude/skills/aive-plug-tools/hooks/hooks.json").readText())
        h.inspect("https://example.com/r.git", sha, "")
        h.install(emptySet())
        assertEquals(listOf(".claude/skills/aive-plug-tools-review/SKILL.md"), written(home))
        assertFalse(File(home, ".claude/skills/aive-plug-tools").exists(), "the folder of the app's own goes with it")
        home.deleteRecursively()
    }

    @Test
    fun aGeminiServerIsPutInTheSettingsFileAndRemoveLeavesTheRest() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val settings = File(home, ".gemini/settings.json").apply { parentFile.mkdirs(); writeText("{\"theme\":\"dark\"}") }
        val extension = PluginFetched(mapOf("gemini-extension.json" to """{"name":"notes","mcpServers":{"n":{"command":"node"}}}"""), emptyList())
        val h = FilePluginSourceHost(engine(home), marketplaces = { _, _ -> market }, fetcher = { _, _, _ -> extension })
        val choice = h.inspect("https://example.com/r.git", sha, "").choices.single()
        assertEquals(emptyList(), h.preview(emptySet()))
        h.install(setOf(choice.id))
        assertTrue("aive-plug-notes-n" in settings.readText() && "dark" in settings.readText())
        assertTrue(h.check("plug-notes").single().endsWith(": ok"))
        h.remove("plug-notes")
        assertTrue("aive-plug" !in settings.readText() && "dark" in settings.readText())
        assertEquals(emptyList(), h.installed())
        home.deleteRecursively()
    }

    @Test
    fun aFetchReadsOnlyTextFilesOfTheFolderByTheirIds() = runBlocking<Unit> {
        val asked = mutableListOf<String>()
        var closed = false
        val fetch = PluginFetch {
            object : PluginRepository {
                override suspend fun listing(url: String, commit: String) = listOf(
                    "100644 blob 1111       5\tp/skills/a/SKILL.md", "100755 blob 2222       5\tp/run.sh", "120000 blob 3333       5\tp/link.md",
                    "100644 blob 4444   99999\tp/big.md", "100644 blob 5555       5\tother.md",
                ).joinToString("\u0000")
                override suspend fun texts(ids: List<String>): Map<String, String> { asked += ids; return mapOf("1111" to "text") }
                override fun close() { closed = true }
            }
        }
        val got = fetch.fetch("https://example.com/r.git", sha, "p")
        assertEquals(mapOf("skills/a/SKILL.md" to "text"), got.files)
        assertEquals(listOf("run.sh", "link.md", "big.md"), got.otherPaths)
        assertEquals(listOf("1111"), asked)
        assertTrue(closed)
    }

    @Test
    fun usingItForOneRunInstallsNothing() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val h = host(home)
        h.inspect("https://example.com/r.git", sha, "")
        assertEquals(emptyList(), h.useOnce())
        assertEquals("tools", OneRunKits.state.value?.kit?.label)
        assertEquals(emptyList(), written(home))
        home.deleteRecursively()
    }

    @Test
    fun aMarketplaceIsListedAtTheCommitItWasReadAt() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val entry = host(home).marketplace("https://example.com/r.git", sha).entries.single()
        assertEquals(listOf("tools", "https://example.com/r.git", sha, "plugins/tools"), listOf(entry.name, entry.url, entry.commit, entry.folder))
        home.deleteRecursively()
    }

    @Test
    fun theFetcherRefusesAnythingButAPinnedHttpsAddress() = runBlocking<Unit> {
        val f = PluginFetch { error("nothing is fetched") }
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
