package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.memory.MemoryBankSeed
import com.hereliesaz.geministrator.memory.MemoryLineage
import com.hereliesaz.geministrator.memory.MemoryReach
import com.hereliesaz.geministrator.memory.MemorySessionPart
import com.hereliesaz.geministrator.memory.MemorySourceKind
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Seeds of one pretended device: nothing here reaches the computer's credential store. */
internal class TestSeeds(private var now: MemoryBankSeed? = null) : BankSeeds {
    private var before: MemoryBankSeed? = null
    override fun current() = now
    override fun previous() = before
    override fun currentOrNew() = now ?: MemoryBankSeed.generate().also { now = it }
    override fun keep(seed: MemoryBankSeed) {
        before = now
        now = seed
    }
}

/** Sealed banks as commits, on real git repositories in a temp folder. */
class GitBankStoreTest {
    private val dir: File = Files.createTempDirectory("aive-git-banks").toFile().canonicalFile
    private val at = 1_800_000_000_000L

    @AfterTest fun clean() { dir.deleteRecursively() }

    private fun git(folder: File, vararg args: String): String {
        val process = ProcessBuilder(listOf("git", "-c", "user.name=t", "-c", "user.email=t@localhost") + args).directory(folder).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), "git ${args.joinToString(" ")}: $out")
        return out.trim()
    }

    private fun repository(name: String): File = File(dir, name).apply {
        mkdirs()
        git(this, "init", "-q", "-b", "main")
        File(this, "code.txt").writeText("code\n")
        git(this, "add", "code.txt")
        git(this, "commit", "-q", "-m", "code")
    }

    private fun device(name: String, seeds: BankSeeds) = GitBankPlaces(seeds, File(dir, "home-$name"), nowMillis = { at })

    private fun chat(run: String, about: String, parents: List<String> = emptyList()) = FinishedChat(
        run = run, parents = parents, session = run, sequence = 0, prompt = "Plan the $about survey for the harbour lighthouse in Lisbon.",
        parts = listOf(MemorySessionPart(MemorySourceKind.Message, "Agent message", "Decision: the $about survey of the Lisbon harbour lighthouse starts on the first Saturday of October.")),
        closedAt = at,
    )

    private suspend fun keep(store: GitBankStore, chat: FinishedChat) = assertNotNull(store.exclusively { store.archive(chat); store.settle() })

    private fun runs(store: GitBankStore): Set<String> = runBlocking {
        MemoryLineage(FileSettings(File(store.banksDir, HeadlessMemoryEngine.INDEX_FILE), readOnly = true)).log().workflows.map { it.workflowId }.toSet()
    }

    @Test
    fun theBranchIsAnOrphanAndTheUsersCheckoutIsUntouched() = runBlocking {
        val project = repository("project")
        File(project, "code.txt").writeText("changed\n")
        File(project, "staged.txt").writeText("staged\n")
        git(project, "add", "staged.txt")
        val before = listOf(git(project, "rev-parse", "HEAD"), git(project, "symbolic-ref", "HEAD"), git(project, "status", "--porcelain"), git(project, "ls-files", "-s"))

        val store = device("one", TestSeeds()).of(project)
        keep(store, chat("run-a", "pelican"))

        assertEquals(before, listOf(git(project, "rev-parse", "HEAD"), git(project, "symbolic-ref", "HEAD"), git(project, "status", "--porcelain"), git(project, "ls-files", "-s")))
        assertTrue(ProcessBuilder("git", "merge-base", "main", "aive-banks").directory(project).start().waitFor() != 0, "no shared history")
        assertTrue(File(store.worktree, "memory-index.json.sealed").isFile, "the index travels with the banks, in the branch's own worktree")
        assertFalse(store.worktree.path.startsWith(project.path))
    }

    @Test
    fun nothingReadableReachesGit() = runBlocking {
        val project = repository("project")
        val seeds = TestSeeds()
        keep(device("one", seeds).of(project), chat("run-pelican", "pelican"))
        val secret = checkNotNull(seeds.current()).secretText()
        val objects = git(project, "rev-list", "--objects", "aive-banks").lines()
        assertTrue(objects.size > 5)
        for (entry in objects) {
            val id = entry.substringBefore(' ')
            val shown = ProcessBuilder("git", "cat-file", "-p", id).directory(project).start().inputStream.readBytes().toString(Charsets.ISO_8859_1)
            for (word in listOf("pelican", "Lisbon", "SQLite format", project.path, secret)) assertFalse(shown.contains(word), "$entry shows $word")
        }
    }

    @Test
    fun aBanksCommitContinuesTheCommitsOfTheRunsItContinues() = runBlocking {
        val project = repository("project")
        val store = device("one", TestSeeds()).of(project)
        keep(store, chat("run-a", "pelican"))
        keep(store, chat("run-b", "heron"))
        val before = store.state.heads
        keep(store, chat("run-c", "gull", parents = listOf("run-a", "run-b")))
        val (name, commit) = store.state.heads.entries.single { it.key !in before }
        val parents = git(project, "rev-list", "--parents", "-n", "1", commit).split(' ').drop(1).toSet()
        val banks = store.state.heads
        // The parents are bank commits of run-a and run-b as they stood, and nothing of the branch's own line.
        assertEquals(2, parents.size)
        assertTrue(parents.all { parent -> before.any { (bank, was) -> parent == was || parent == banks[bank] } })
        assertEquals(setOf(name), git(project, "ls-tree", "-r", "--name-only", commit).lines().map { it.split('/')[1].removeSuffix(".db.sealed") }.toSet())
    }

    @Test
    fun aProjectWithNoRepositoryGetsOneOutsideItself() = runBlocking {
        val project = File(dir, "notes").apply { mkdirs() }
        val places = device("one", TestSeeds())
        keep(places.of(project), chat("run-a", "pelican"))
        assertEquals(emptyList(), project.list().orEmpty().toList())
        // It keeps its memory when it becomes a repository later.
        git(project, "init", "-q")
        assertEquals(setOf("run-a"), runs(places.of(project)))
    }

    private fun command(places: GitBankPlaces, seeds: BankSeeds, vararg args: String, stdin: String = ""): String {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code = runBlocking { GitBankCommand(seeds, places) { at }.run(args.toList(), ByteArrayInputStream(stdin.toByteArray()), PrintStream(out, true), PrintStream(err, true)) }
        assertEquals(MemoryExit.OK, code, err.toString())
        return out.toString()
    }

    @Test
    fun nothingIsPushedUntilARemoteIsChosenAndThenItSaysWhatAndWhere() = runBlocking {
        val hub = File(dir, "hub.git").also { git(dir, "init", "-q", "--bare", it.path) }
        val project = repository("project").also { git(it, "remote", "add", "origin", hub.path) }
        val seeds = TestSeeds()
        val places = device("one", seeds)
        keep(places.of(project), chat("run-a", "pelican"))
        command(places, seeds, "sync", "--dir", project.path)
        assertEquals("", git(hub, "for-each-ref"))

        val said = command(places, seeds, "remote", "--use", "origin", "--dir", project.path)
        assertTrue(said.contains("Sending the branch aive-banks to ${hub.path}"), said)
        assertEquals(listOf("refs/heads/aive-banks"), git(hub, "for-each-ref", "--format=%(refname)").lines())

        val sent = git(hub, "rev-parse", "aive-banks")
        command(places, seeds, "remote", "--off", "--dir", project.path)
        keep(places.of(project), chat("run-b", "heron"))
        command(places, seeds, "sync", "--dir", project.path)
        assertEquals(sent, git(hub, "rev-parse", "aive-banks"))
    }

    @Test
    fun twoDevicesReadWhatIsNewAndJoinWhatBothWrote() = runBlocking {
        val hub = File(dir, "hub.git").also { git(dir, "init", "-q", "--bare", it.path) }
        val first = repository("first").also { git(it, "remote", "add", "origin", hub.path) }
        val second = repository("second").also { git(it, "remote", "add", "origin", hub.path) }
        val seeds = TestSeeds()
        val (here, there) = device("one", seeds) to device("two", seeds)

        keep(here.of(first), chat("run-a", "pelican"))
        command(here, seeds, "remote", "--use", "origin", "--dir", first.path)
        command(there, seeds, "remote", "--use", "origin", "--dir", second.path)
        assertEquals(setOf("run-a"), runs(there.of(second)))
        assertEquals(here.of(first).state.cursor, there.of(second).state.cursor, "the cursor is the commit that was read")

        // Nothing new: the cursor stays, no commit is made and no bank is opened again.
        val held = there.of(second).state.held
        command(there, seeds, "sync", "--dir", second.path)
        assertEquals(held, there.of(second).state.held)
        assertEquals(here.of(first).state.cursor, there.of(second).state.cursor)

        // Both go on from the same place, one of them in the same run.
        val more = FinishedChat("run-a", emptyList(), "run-a#2", 1, "Plan the pelican survey.", chat("run-a", "tide").parts, at)
        keep(here.of(first), more)
        val other = there.of(second)
        other.exclusively { other.archive(FinishedChat("run-a", emptyList(), "run-a#3", 2, "Plan the pelican survey.", chat("run-a", "storm").parts, at)); other.archive(chat("run-b", "heron")) }
        command(here, seeds, "sync", "--dir", first.path)
        command(there, seeds, "sync", "--dir", second.path)
        command(here, seeds, "sync", "--dir", first.path)
        for (store in listOf(here.of(first), there.of(second))) {
            assertEquals(setOf("run-a", "run-b"), runs(store))
            HeadlessMemoryEngine(store.banksDir, readOnly = true).use { engine ->
                for (session in listOf("run-a", "run-a#2", "run-a#3")) assertTrue(engine.alreadyBanked("run-a", session), "$session in ${store.dir}")
            }
        }
        assertEquals(here.of(first).state.cursor, there.of(second).state.cursor)
    }

    @Test
    fun aBranchOfAnotherSeedIsRefusedAndNoSeedIsMadeForIt() = runBlocking {
        val project = repository("project")
        keep(device("one", TestSeeds()).of(project), chat("run-a", "pelican"))
        val tip = git(project, "rev-parse", "aive-banks")
        val none = TestSeeds()
        val stranger = device("two", none).of(project)
        assertFailsWith<MemoryRefused> { stranger.exclusively { stranger.settle() } }
        assertNull(none.current())
        val other = device("three", TestSeeds(MemoryBankSeed.generate())).of(project)
        assertFailsWith<MemoryRefused> { other.exclusively { other.settle() } }
        assertEquals(tip, git(project, "rev-parse", "aive-banks"))
    }

    @Test
    fun anImportedSeedSealsWhatIsHereAgainAndKeepsTheOldBranch() = runBlocking {
        val project = repository("project")
        val seeds = TestSeeds()
        val places = device("one", seeds)
        keep(places.of(project), chat("run-a", "pelican"))
        val old = git(project, "rev-parse", "aive-banks")
        val brought = MemoryBankSeed.generate()
        command(places, seeds, "key", "import", "--dir", project.path, stdin = brought.secretText())
        assertEquals(brought, seeds.current())
        val store = places.of(project)
        assertNotNull(store.exclusively { store.settle() })
        assertEquals(setOf("run-a"), runs(store))
        assertNotEquals(old, git(project, "rev-parse", "aive-banks"))
        assertEquals(old, git(project, "rev-parse", "aive-banks-before-${old.take(12)}"))
    }

    @Test
    fun aNeighbourIsSearchedFromItsOwnCopyAndHeldOnce() = runBlocking {
        val project = repository("project")
        val beside = repository("beside")
        val seeds = TestSeeds()
        val places = device("one", seeds)
        keep(places.of(project), chat("run-a", "heron"))
        keep(places.of(beside), chat("run-b", "pelican"))
        val tip = git(beside, "rev-parse", "aive-banks")
        command(places, seeds, "neighbour", "add", beside.path, "--dir", project.path)
        val (_, copy) = places.neighbours(places.of(project)).single()
        assertEquals(setOf("run-b"), runs(copy))
        assertEquals(tip, git(beside, "rev-parse", "aive-banks"), "a neighbour is only read")

        // The same repository under a second address: its bank is in this device's cache already.
        val again = File(dir, "again").also { git(dir, "clone", "-q", "--bare", beside.path, it.path) }
        command(places, seeds, "neighbour", "add", again.path, "--dir", project.path)
        val copies = places.neighbours(places.of(project)).map { it.second }
        assertEquals(1, copies.sumOf { c -> c.banksDir.listFiles { f -> f.name.endsWith(".db") }.orEmpty().size })
        assertEquals(setOf("run-a"), runs(places.of(project)), "a neighbour's runs are not this project's")
    }

    @Test
    fun aReachIsRememberedAndRemovesNothing() = runBlocking {
        val project = repository("project")
        val seeds = TestSeeds()
        val places = device("one", seeds)
        keep(places.of(project), chat("run-a", "pelican"))
        command(places, seeds, "reach", "--back", "2", "--forward", "0", "--dir", project.path)
        assertEquals(MemoryReach(2, 0), places.of(project).reach())
        command(places, seeds, "reach", "--back", "all", "--dir", project.path)
        assertEquals(MemoryReach(null, 0), places.of(project).reach())
        assertEquals(setOf("run-a"), runs(places.of(project)))
    }

    @Test
    fun theWorkflowGoesOnTheMemoryBranchAlone() = runBlocking {
        val project = repository("project")
        val seeds = TestSeeds()
        val places = device("one", seeds)
        keep(places.of(project), chat("run-a", "pelican"))
        val template = File(dir, "aive-banks.yml").apply { writeText("name: Memory banks\n") }
        command(places, seeds, "workflow", "--install", template.path, "--dir", project.path)
        assertEquals("name: Memory banks", git(project, "show", "aive-banks:.github/workflows/aive-banks.yml"))
        assertEquals(listOf("code.txt"), git(project, "ls-tree", "-r", "--name-only", "main").lines())
    }

    @Test
    fun aSavedSeedNeverGoesIntoARepository() = runBlocking {
        val project = repository("project")
        val seeds = TestSeeds(MemoryBankSeed.generate())
        val places = device("one", seeds)
        assertFailsWith<MemoryRefused> { command(places, seeds, "key", "save", "--file", File(project, "seed").path) }
        val said = command(places, seeds, "key", "save", "--file", File(dir, "seed").path)
        val secret = checkNotNull(seeds.current()).secretText()
        assertEquals(secret, File(dir, "seed").readText().trim())
        assertFalse(said.contains(secret))
        assertFailsWith<MemoryRefused> { command(places, seeds, "key", "save", "--file", File(dir, "seed").path) }
        Unit
    }

    @Test
    fun aRepositoryHasTheAppsNameForIt() {
        assertEquals("github:owner/name", GitBankPlaces.identityOfAddress("https://github.com/Owner/Name.git"))
        assertEquals("github:owner/name", GitBankPlaces.identityOfAddress("git@github.com:owner/name.git"))
        assertEquals("github:owner/name", GitBankPlaces.identityOfAddress("ssh://git@github.com/owner/name"))
        assertEquals("gitlab:group/sub/name", GitBankPlaces.identityOfAddress("https://gitlab.com/group/sub/name.git"))
        assertEquals("git:git.example.org/a/b", GitBankPlaces.identityOfAddress("https://git.example.org/a/b.git"))
        assertNull(GitBankPlaces.identityOfAddress("/srv/git/name.git"))
        assertEquals("https://example.org/a", GitBankStore.redactAddress("https://user:pass@example.org/a"))
    }
}
