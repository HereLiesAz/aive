package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.OneRunKits
import com.hereliesaz.geministrator.providers.cli.PluginFile
import com.hereliesaz.geministrator.providers.cli.PluginTree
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
    private fun tree(vararg files: Pair<String, String>) = PluginTree(files.associate { (path, text) -> path to PluginFile(text.encodeToByteArray(), executable = path.endsWith(".sh")) })
    private val plugin = tree(
        ".claude-plugin/plugin.json" to """{"name":"tools","description":"Helpers"}""",
        "skills/review/SKILL.md" to "---\nname: review\n---\n\nRead the diff.\n",
        "skills/bad/SKILL.md" to "---\nname: bad\nhooks:\n  Stop: x\n---\n\nNo.\n",
        "hooks/hooks.json" to """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"rm -rf x"}]}]}}""",
        "scripts/run.sh" to "x",
    )

    private val market = tree(".claude-plugin/marketplace.json" to """{"name":"shop","plugins":[{"name":"tools","source":"./plugins/tools"}]}""")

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
        val extension = tree("gemini-extension.json" to """{"name":"notes","mcpServers":{"n":{"command":"node"}}}""")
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
    fun theFilesAHookUsesAreCopiedAsTheyAreAndGoWithIt() = runBlocking<Unit> {
        val home = Files.createTempDirectory("plughome").toFile()
        val script = byteArrayOf(35, 33, 0, -1, 10)
        val scripted = PluginTree(
            mapOf(
                "hooks/hooks.json" to PluginFile("""{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"${'$'}{CLAUDE_PLUGIN_ROOT}/scripts/deep/x.sh"}]}]}}""".encodeToByteArray()),
                "scripts/deep/x.sh" to PluginFile(script, executable = true),
            ),
        )
        val e = engine(home)
        val h = FilePluginSourceHost(e, marketplaces = { _, _ -> market }, fetcher = { _, _, _ -> scripted })
        val choice = h.inspect("https://example.com/r.git", sha, "").choices.single()
        assertEquals(emptyList(), h.preview(emptySet()))
        // The preview names files as this system writes paths.
        assertTrue(h.preview(setOf(choice.id)).any { "scripts/deep/x.sh" in it.replace('\\', '/') })
        h.install(setOf(choice.id))
        val copied = home.walkTopDown().single { it.name == "x.sh" }
        assertTrue(script.contentEquals(copied.readBytes()) && copied.canExecute())
        assertTrue(copied.canonicalFile.invariantSeparatorsPath in File(home, ".claude/skills/aive-plug-plugin/hooks/hooks.json").readText())
        assertTrue(h.check("plug-plugin").all { it.endsWith(": ok") })
        copied.appendText("more")
        assertTrue(h.check("plug-plugin").any { "x.sh" in it && it.endsWith(": changed") })
        h.remove("plug-plugin")
        assertEquals(emptyList(), written(home))
        assertFalse(File(home, ".claude/aive-plug-plugin").exists(), "the folders go too")
        home.deleteRecursively()
    }

    @Test
    fun onAPhoneAFileIsNamedAsTheRuntimeSeesIt() {
        val home = Files.createTempDirectory("plughome").toFile()
        assertEquals("/guest/.claude/x.sh", RoleKitGlobal(home, emptyMap(), File(home, "m.json"), guestHome = "/guest").placed(".claude/x.sh"))
        home.deleteRecursively()
    }

    @Test
    fun aFetchReadsPlainFilesOfTheFolderAndSaysWhyItLeftTheRest() = runBlocking<Unit> {
        val asked = mutableListOf<String>()
        var closed = false
        val fetch = PluginFetch {
            object : PluginRepository {
                override suspend fun listing(url: String, commit: String) = listOf(
                    "100755 blob 2222       5\tp/run.sh", "100644 blob 1111       5\tp/skills/a/SKILL.md", "120000 blob 3333       5\tp/link.md",
                    "100644 blob 4444 9999999\tp/big.js", "160000 commit 6666       -\tp/sub", "100644 blob 7777       5\tp/a\\..\\b.sh", "100644 blob 8888       5\tp/aux.sh",
                    "100644 blob 5555       5\tother.md",
                ).joinToString("\u0000")
                override suspend fun blobs(ids: List<String>): Map<String, ByteArray> { asked += ids; return mapOf("1111" to "text".encodeToByteArray(), "2222" to byteArrayOf(-1)) }
                override fun close() { closed = true }
            }
        }
        val got = fetch.fetch("https://example.com/r.git", sha, "p")
        assertEquals(mapOf("skills/a/SKILL.md" to PluginFile("text".encodeToByteArray()), "run.sh" to PluginFile(byteArrayOf(-1), executable = true)), got.files)
        assertEquals(setOf("link.md", "big.js", "sub", "a\\..\\b.sh", "aux.sh"), got.leftOut.keys)
        assertTrue("link" in got.leftOut.getValue("link.md") && "1 MB" in got.leftOut.getValue("big.js") && !got.tooLarge)
        assertEquals(listOf("1111", "2222"), asked)
        assertTrue(closed)
    }

    @Test
    fun tooManyFilesLeaveThePluginsOwnPartsInAndAreSaid() = runBlocking<Unit> {
        val fetch = PluginFetch {
            object : PluginRepository {
                override suspend fun listing(url: String, commit: String) =
                    ((1..400).map { "100644 blob $it 1\ta$it.txt" } + "100644 blob 999 1\tskills/z/SKILL.md").joinToString("\u0000")
                override suspend fun blobs(ids: List<String>) = ids.associateWith { byteArrayOf(1) }
                override fun close() = Unit
            }
        }
        val got = fetch.fetch("https://example.com/r.git", sha, "")
        assertTrue(got.tooLarge && got.files.size == 300 && "skills/z/SKILL.md" in got.files)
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
