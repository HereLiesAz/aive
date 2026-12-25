package com.hereliesaz.geministrator.hostbridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a joined session may hand The Aive to write: every refusal the wrapper makes before anything is applied. */
class ChangeSubmissionTest {
    private fun files(vararg f: Pair<String, String>, plan: String? = null, limits: ChangeLimits = ChangeLimits()): ValidatedChange =
        ChangeValidator.validate(ChangeSubmission(null, f.map { SubmittedFile(it.first, it.second) }, ""), plan, limits)

    private fun patch(text: String, plan: String? = null): ValidatedChange = ChangeValidator.validate(ChangeSubmission(text, emptyList(), ""), plan)

    private fun refused(block: () -> Unit): String = assertFailsWith<ChangeRefusal> { block() }.reason

    private val simple = """
        diff --git a/src/A.kt b/src/A.kt
        index 111..222 100644
        --- a/src/A.kt
        +++ b/src/A.kt
        @@ -1,2 +1,2 @@
         keep
        -old
        +new
    """.trimIndent() + "\n"

    @Test
    fun aPlainFileAndAPlainPatchAreAccepted() {
        val f = files("src/A.kt" to "fun a() {}\n", "docs/readme.md" to "hi")
        assertEquals(listOf("src/A.kt", "docs/readme.md"), f.paths)
        val p = patch(simple)
        assertEquals(listOf("src/A.kt"), p.paths)
    }

    @Test
    fun aPathThatLeavesTheWorkingCopyIsRefused() {
        for (bad in listOf("../outside.txt", "a/../../b", "/etc/passwd", "~/x", "a\\b.txt", "C:/x", "a//b", "./a", "", "a/./b", "x:y", "a?b")) {
            refused { files(bad to "x") }
        }
        refused { files(("a/" + "b".repeat(400)) to "x") }
        refused { patch(simple.replace("src/A.kt", "../A.kt")) }
    }

    @Test
    fun gitsOwnFolderAndGitControlFilesAreNeverAccepted() {
        for (bad in listOf(".git/config", "sub/.git/hooks/pre-commit", ".GIT/x", "a/.git", ".gitattributes", "sub/.gitmodules", ".GitModules", "git~1/x", ".git./x")) {
            refused { files(bad to "x", plan = "the plan names $bad") }
        }
    }

    @Test
    fun hooksAndBuildPipelinesNeedThePlanToListThem() {
        val hooks = listOf(".github/workflows/ci.yml", ".githooks/pre-commit", ".husky/pre-push", ".gitlab-ci.yml", "Jenkinsfile", ".circleci/config.yml", ".pre-commit-config.yaml")
        for (path in hooks) {
            assertTrue("hook or build pipeline" in refused { files(path to "x") }, path)
            assertTrue("hook or build pipeline" in refused { files(path to "x", plan = "Edit src/A.kt only") }, path)
            for (prose in listOf("Step 2: change $path to run the tests", "Do not touch $path", "May change: sub/$path", "May change: $path.bak")) {
                assertTrue("hook or build pipeline" in refused { files(path to "x", plan = prose) }, prose)
            }
            assertEquals(listOf(path), files(path to "x", plan = "Step 2: run the tests\n- May change: src/A.kt, `$path`").paths)
        }
    }

    @Test
    fun linksSubmodulesRenamesModeChangesAndBinaryAreRefusedInAPatch() {
        val header = "diff --git a/x b/x\n"
        refused { patch(header + "new file mode 120000\nindex 0..1\n--- /dev/null\n+++ b/x\n@@ -0,0 +1 @@\n+target\n") }
        refused { patch(header + "new file mode 160000\n--- /dev/null\n+++ b/x\n@@ -0,0 +1 @@\n+Subproject commit abc\n") }
        refused { patch(header + "new file mode 100755\n--- /dev/null\n+++ b/x\n@@ -0,0 +1 @@\n+#!/bin/sh\n") }
        refused { patch("diff --git a/a b/b\nsimilarity index 100%\nrename from a\nrename to b\n") }
        refused { patch(header + "old mode 100644\nnew mode 100755\n") }
        refused { patch(header + "Binary files a/x and b/x differ\n") }
        refused { patch(header + "GIT binary patch\nliteral 3\nabc\n") }
        refused { patch("--- a/one\n+++ b/two\n@@ -1 +1 @@\n-a\n+b\n") }
        refused { patch("--- \"a/\\303.txt\"\n+++ \"b/\\303.txt\"\n@@ -1 +1 @@\n-a\n+b\n") }
        refused { patch("--- x\n+++ y\n@@ -1 +1 @@\n-a\n+b\n") }
    }

    @Test
    fun aMalformedOrTruncatedPatchIsRefusedAndAnEmptyOneToo() {
        refused { patch("not a diff at all\n") }
        refused { patch("") }
        refused { patch("--- a/x\n+++ b/x\n@@ -1,3 +1,3 @@\n a\n-b\n") }
        refused { patch("--- a/x\n+++ b/x\n@@ nonsense @@\n a\n") }
        refused { patch("--- a/x\n+++ b/x\n@@ -1 +1 @@\n-a\n+b\nrubbish after the hunk\n") }
    }

    @Test
    fun aRemovedLineThatLooksLikeAHeaderIsNotMistakenForOne() {
        // "-- comment" removed from a file shows as "--- comment" inside a hunk; it is content, not a path.
        val p = patch("--- a/q.sql\n+++ b/q.sql\n@@ -1,2 +1,1 @@\n--- comment\n keep\n")
        assertEquals(listOf("q.sql"), p.paths)
    }

    @Test
    fun deletingAndCreatingFilesUseDevNull() {
        val p = patch("--- /dev/null\n+++ b/new.txt\n@@ -0,0 +1 @@\n+hi\n--- a/gone.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-bye\n")
        assertEquals(listOf("new.txt", "gone.txt"), p.paths)
    }

    @Test
    fun sizesAreBounded() {
        val small = ChangeLimits(maxFiles = 2, maxPatchChars = 500, maxFileChars = 50, maxTotalChars = 80)
        files("a" to "x", "b" to "y", limits = small)
        refused { files("a" to "x", "b" to "y", "c" to "z", limits = small) }
        refused { files("a" to "x".repeat(51), limits = small) }
        refused { files("a" to "x".repeat(45), "b" to "y".repeat(45), limits = small) }
        refused { ChangeValidator.validate(ChangeSubmission("--- a/x\n+++ b/x\n" + "@@ -1 +1 @@\n-a\n+" + "b".repeat(600) + "\n", emptyList(), ""), null, small) }
        refused { files("a" to "x", "A" to "y") } // the same file twice, whatever the case
    }

    @Test
    fun binaryContentIsRefused() {
        refused { files("a.bin" to "ab\u0000cd") }
        refused { patch("--- a/x\n+++ b/x\n@@ -1 +1 @@\n-a\n+b\u0000\n") }
    }

    @Test
    fun aKeyInSubmittedCodeIsRefusedAndOrdinaryCodeIsNeverRewritten() {
        refused { files("config.txt" to "token = sk-abcdefghijklmnopqrstuvwxyz0123456789\n") }
        refused { files("a.env" to "PASSWORD=x\npassword=hunter2hunter2\n") }
        refused { patch("--- a/c.txt\n+++ b/c.txt\n@@ -1 +1 @@\n-x\n+key ghp_abcdefghijklmnopqrstuvwxyz0123456789\n") }
        val code = "val token = request.header(name)\nval key = env(\"API_TOKEN\")\nthis.token = token\nfun f(password: String) = 1\n"
        assertEquals(code, files("A.kt" to code).files.single().content)
        // A key already in the file is context, not something this change adds.
        val kept = "--- a/c.txt\n+++ b/c.txt\n@@ -1,2 +1,2 @@\n token = ghp_abcdefghijklmnopqrstuvwxyz0123456789\n-a\n+b\n"
        assertEquals(kept, patch(kept).patch)
    }

    @Test
    fun theToolArgumentsAreParsedStrictly() {
        val ok = ChangeValidator.parse(buildJsonObject { put("sessionKey", "k"); put("taskId", "t"); put("patch", "x"); put("message", "  fix   it ") })
        assertEquals("x", ok.patch)
        assertEquals("fix it", ok.message)
        val withFiles = ChangeValidator.parse(buildJsonObject {
            put("files", JsonArray(listOf(buildJsonObject { put("path", "a.txt"); put("content", "hi") })))
        })
        assertEquals(listOf(SubmittedFile("a.txt", "hi")), withFiles.files)
        refused { ChangeValidator.parse(buildJsonObject { put("patch", "x"); put("files", JsonArray(emptyList())) }) }
        refused { ChangeValidator.parse(buildJsonObject { put("sessionKey", "k") }) }
        refused { ChangeValidator.parse(buildJsonObject { put("patch", "x"); put("command", "rm -rf /") }) }
        refused { ChangeValidator.parse(buildJsonObject { put("files", JsonArray(listOf(JsonPrimitive("a.txt")))) }) }
        refused { ChangeValidator.parse(buildJsonObject { put("files", JsonArray(listOf(buildJsonObject { put("path", "a") }))) }) }
    }
}
