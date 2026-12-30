package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.RepositoryRef
import com.hereliesaz.geministrator.domain.RepositorySource
import com.hereliesaz.geministrator.hostbridge.ChangeRefusal
import com.hereliesaz.geministrator.hostbridge.ChangeSubmission
import com.hereliesaz.geministrator.hostbridge.ChangeValidator
import com.hereliesaz.geministrator.hostbridge.SubmittedFile
import com.hereliesaz.geministrator.hostbridge.ValidatedChange
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The wrapper against a real git repository: the app applies a joined session's change in a worktree of its own, on its own branch, with hooks off. */
class SessionRepoWorkspacesTest {
    private fun git(dir: File, vararg a: String): String =
        ProcessBuilder(listOf("git") + a).directory(dir).redirectErrorStream(true).start().let { p -> p.inputStream.bufferedReader().readText().also { p.waitFor() } }

    private fun repo(): File = Files.createTempDirectory("session-ws").toFile().canonicalFile.also {
        git(it, "init", "-q", "-b", "trunk")
        File(it, "src").mkdirs()
        File(it, "src/A.kt").writeText("one\ntwo\nthree\n")
        File(it, "README.md").writeText("# app\n")
        git(it, "add", "-A"); git(it, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "base")
    }

    private fun refOf(dir: File) = RepositoryRef(owner = "me", name = "app", source = RepositorySource.Local, localPath = dir.path)
    private fun workspaces() = SessionRepoWorkspaces(tempRoot = Files.createTempDirectory("session-ws-tmp").toFile())

    private fun files(vararg f: Pair<String, String>, message: String = "") =
        ChangeValidator.validate(ChangeSubmission(null, f.map { SubmittedFile(it.first, it.second) }, message), null)

    private fun patch(text: String) = ChangeValidator.validate(ChangeSubmission(text, emptyList(), "edit"), null)

    private val editA = "diff --git a/src/A.kt b/src/A.kt\n--- a/src/A.kt\n+++ b/src/A.kt\n@@ -1,3 +1,3 @@\n one\n-two\n+TWO\n three\n"

    @Test
    fun aFileChangeIsCommittedOnTheAppsOwnBranchAndTheCheckoutIsUntouched() = runTest {
        val dir = repo()
        val headBefore = git(dir, "rev-parse", "HEAD").trim()
        val w = workspaces()
        val opened = w.open("offer-1", refOf(dir), "Fix the bug", null)
        assertTrue(opened.branch.startsWith("aive/cli-session-fixthebug-"), opened.branch)
        assertEquals(headBefore, opened.base)
        val applied = w.apply("offer-1", files("src/B.kt" to "fun b() {}\n", "README.md" to "# app v2\n", message = "add b"))
        assertEquals(setOf("src/B.kt", "README.md"), applied.paths.toSet())
        val done = assertNotNull(w.finish("offer-1"))
        assertEquals(opened.branch, done.branch)
        assertTrue("+fun b() {}" in done.patch && "+# app v2" in done.patch)
        // The branch holds the commit, with the fixed identity and no hook run; the person's checkout and index never moved.
        assertEquals("Aive", git(dir, "log", "-1", "--format=%an", opened.branch).trim())
        assertTrue("Aive-Provider: external-session" in git(dir, "log", "-1", "--format=%B", opened.branch))
        assertEquals(headBefore, git(dir, "rev-parse", "HEAD").trim())
        assertEquals("", git(dir, "status", "--porcelain").trim())
        assertEquals("# app\n", File(dir, "README.md").readText())
        assertFalse(File(dir, "src/B.kt").exists())
        assertEquals("", git(dir, "worktree", "list", "--porcelain").lines().filter { it.startsWith("worktree ") && "aive-session" in it }.joinToString())
        dir.deleteRecursively()
    }

    @Test
    fun aSessionReadsTheStepsWorkingCopyIncludingItsOwnEarlierChangesAndNeverTheCheckout() = runTest {
        val dir = repo()
        val w = workspaces()
        w.open("offer-r", refOf(dir), "read", null)
        val top = w.read("offer-r", "", 60_000, 200)
        assertTrue(top.isFolder && "src/" in top.entries && "README.md" in top.entries && ".git" !in top.entries, top.entries.toString())
        assertEquals(listOf("A.kt"), w.read("offer-r", "src", 60_000, 200).entries)
        assertEquals("one\ntwo\nthree\n", w.read("offer-r", "src/A.kt", 60_000, 200).text)
        // An edit the session already sent is what the next read shows; the person's own file is unchanged.
        w.apply("offer-r", patch(editA))
        assertTrue("TWO" in w.read("offer-r", "src/A.kt", 60_000, 200).text)
        assertEquals("one\ntwo\nthree\n", File(dir, "src/A.kt").readText())
        // Long text is cut and says so; a missing path and a step with no working copy are refused.
        val cut = w.read("offer-r", "src/A.kt", 5, 200)
        assertEquals(5, cut.text.length)
        assertTrue(cut.truncated)
        assertFailsWith<ChangeRefusal> { w.read("offer-r", "nope.txt", 60_000, 200) }
        assertFailsWith<ChangeRefusal> { w.read("offer-missing", "README.md", 60_000, 200) }
        w.discard("offer-r")
        dir.deleteRecursively()
    }

    @Test
    fun aPatchIsAppliedAndASecondChangeBuildsOnTheFirst() = runTest {
        val dir = repo()
        val w = workspaces()
        val opened = w.open("o", refOf(dir), "step", null)
        w.apply("o", patch(editA))
        w.apply("o", files("src/A.kt" to "one\nTWO\nthree\nfour\n"))
        val done = assertNotNull(w.finish("o"))
        assertEquals("one\nTWO\nthree\nfour\n", git(dir, "show", "${opened.branch}:src/A.kt").let { it })
        assertEquals(2, git(dir, "rev-list", "--count", "${opened.base}..${opened.branch}").trim().toInt())
        assertTrue("+four" in done.patch)
        dir.deleteRecursively()
    }

    @Test
    fun aPatchThatDoesNotApplyIsRefusedAndLeavesTheWorktreeAsItWas() = runTest {
        val dir = repo()
        val w = workspaces()
        w.open("o", refOf(dir), "step", null)
        val stale = "--- a/src/A.kt\n+++ b/src/A.kt\n@@ -1,3 +1,3 @@\n one\n-NOT THERE\n+x\n three\n"
        val failure = assertFailsWith<ChangeRefusal> { w.apply("o", patch(stale)) }
        assertTrue("does not apply" in failure.reason)
        // A good change after the failed one applies cleanly: nothing half-applied was left behind.
        w.apply("o", patch(editA))
        assertNotNull(w.finish("o"))
        dir.deleteRecursively()
    }

    @Test
    fun aChangeThatMakesNoDifferenceIsRefused() = runTest {
        val dir = repo()
        val w = workspaces()
        w.open("o", refOf(dir), "step", null)
        assertTrue("no difference" in assertFailsWith<ChangeRefusal> { w.apply("o", files("README.md" to "# app\n")) }.reason)
        assertNull(w.finish("o"), "nothing was committed, so there is no change to show")
        dir.deleteRecursively()
    }

    @Test
    fun aPathThroughASymbolicLinkOrOntoOneIsRefusedWhateverTheValidatorSaid() = runTest {
        val dir = repo()
        val outside = Files.createTempDirectory("outside").toFile()
        Files.createSymbolicLink(File(dir, "src/link").toPath(), outside.toPath())
        git(dir, "add", "-A"); git(dir, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "link")
        val w = workspaces()
        // The repository tracks a link that leaves the tree, so a worktree is refused outright.
        assertFailsWith<IllegalStateException> { w.open("o", refOf(dir), "step", null) }
        git(dir, "rm", "-q", "-f", "src/link"); git(dir, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "unlink")
        // A relative link to its own folder stays inside the tree; an absolute one into the source repository would leave the worktree.
        Files.createSymbolicLink(File(dir, "src/inner").toPath(), java.nio.file.Paths.get("."))
        git(dir, "add", "-A"); git(dir, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "inner link")
        val ws = workspaces()
        ws.open("p", refOf(dir), "step", null)
        assertTrue("symbolic link" in assertFailsWith<ChangeRefusal> { ws.apply("p", files("src/inner/new.kt" to "x")) }.reason)
        assertTrue(outside.listFiles().isNullOrEmpty())
        ws.discard("p")
        dir.deleteRecursively()
    }

    @Test
    fun aChangeThatTouchesWhatItDidNotNameOrGitsControlFilesIsRefused() = runTest {
        val dir = repo()
        val w = workspaces()
        w.open("o", refOf(dir), "step", null)
        // A validated change is trusted only for the paths it names: a hand-made one that names one path and writes another is refused.
        val sneaky = ValidatedChange(null, listOf(SubmittedFile("src/new.kt", "x")), listOf("src/other.kt"), "")
        assertTrue("did not name" in assertFailsWith<ChangeRefusal> { w.apply("o", sneaky) }.reason)
        val control = ValidatedChange(null, listOf(SubmittedFile(".gitattributes", "* filter=x")), listOf(".gitattributes"), "")
        assertTrue("controls how Git behaves" in assertFailsWith<ChangeRefusal> { w.apply("o", control) }.reason)
        assertNull(w.finish("o"))
        dir.deleteRecursively()
    }

    @Test
    fun aHookInTheRepositoryNeverRunsWhenTheAppCommits() = runTest {
        val dir = repo()
        val marker = File(dir, "hook-ran")
        val hook = File(dir, ".git/hooks/pre-commit")
        hook.writeText("#!/bin/sh\ntouch '${marker.path}'\nexit 1\n"); hook.setExecutable(true)
        val w = workspaces()
        w.open("o", refOf(dir), "step", null)
        w.apply("o", files("src/B.kt" to "x\n"))
        assertNotNull(w.finish("o"))
        assertFalse(marker.exists(), "hooks are off for the app's own commits")
        dir.deleteRecursively()
    }

    @Test
    fun discardingDeletesTheBranchAndTheWorktreeEvenWhenItHoldsACommit() = runTest {
        val dir = repo()
        val w = workspaces()
        val opened = w.open("o", refOf(dir), "step", null)
        w.apply("o", files("src/B.kt" to "x\n"))
        assertTrue(w.isOpen("o"))
        w.discard("o")
        assertFalse(w.isOpen("o"))
        assertEquals("", git(dir, "branch", "--list", opened.branch).trim())
        assertFalse(git(dir, "worktree", "list").contains("aive-session"))
        w.discard("o") // twice is harmless
        dir.deleteRecursively()
    }

    @Test
    fun finishingWithNothingCommittedRemovesTheBranchAndDiscardAllRemovesEverything() = runTest {
        val dir = repo()
        val w = workspaces()
        val a = w.open("a", refOf(dir), "one", null)
        val b = w.open("b", refOf(dir), "two", null)
        w.apply("b", files("x.txt" to "x\n"))
        assertNull(w.finish("a"))
        assertEquals("", git(dir, "branch", "--list", a.branch).trim())
        w.discardAll()
        assertEquals("", git(dir, "branch", "--list", b.branch).trim())
        assertFalse(w.isOpen("b"))
        dir.deleteRecursively()
    }

    @Test
    fun aStepGoesOnFromTheWorkItBuildsOnAndNeverFromOlderWork() = runTest {
        val dir = repo()
        val w = workspaces()
        w.open("first", refOf(dir), "one", null)
        w.apply("first", files("src/B.kt" to "one\n"))
        val first = assertNotNull(w.finish("first"))
        val second = w.open("second", refOf(dir), "two", first.head)
        assertEquals(first.head, second.base)
        w.apply("second", files("src/C.kt" to "two\n"))
        val done = assertNotNull(w.finish("second"))
        assertTrue("+two" in done.patch)
        assertFalse("+one" in done.patch, "the diff shows this step's work only")
        assertEquals("one", git(dir, "show", "${done.branch}:src/B.kt").trim())
        assertTrue("not in the linked repository" in assertFailsWith<IllegalStateException> { w.open("gone", refOf(dir), "x", "0123456789abcdef0123456789abcdef01234567") }.message.orEmpty())
        assertFailsWith<IllegalStateException> { w.open("odd", refOf(dir), "x", "--help") }
        dir.deleteRecursively()
    }

    @Test
    fun aRepositoryThatIsNotLocalOrHasNoCommitsCannotBeWorkedIn() = runTest {
        val w = workspaces()
        assertTrue("Local" in assertFailsWith<IllegalStateException> { w.open("o", null, "x", null) }.message.orEmpty())
        assertTrue("Local" in assertFailsWith<IllegalStateException> { w.open("o", RepositoryRef("me", "app"), "x", null) }.message.orEmpty())
        val empty = Files.createTempDirectory("empty-repo").toFile().also { git(it, "init", "-q") }
        assertTrue("no commits" in assertFailsWith<IllegalStateException> { w.open("o", refOf(empty), "x", null) }.message.orEmpty())
        empty.deleteRecursively()
    }
}
