package com.hereliesaz.geministrator

import java.io.File
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** The checks around a desktop CLI run: where a link really leads, a diff too long to show whole, and a child that keeps stdout open. */
class CliGuardTest {
    @Test
    fun aChainOfLinksThatLeavesTheWorktreeIsCaught() {
        if (System.getProperty("os.name") != "Linux") return
        val base = createTempDirectory("aive-links-").toFile()
        try {
            val tree = File(base, "tree").apply { mkdirs() }
            File(base, "outside").writeText("secret")
            fun link(name: String, target: String) = Files.createSymbolicLink(File(tree, name).toPath(), java.nio.file.Paths.get(target))
            link("d", ".")
            link("x", "d/../outside")
            link("loop", "loop")
            File(tree, "sub").mkdirs()
            File(tree, "sub/real").writeText("in")
            link("in", "sub/real")
            link("through", "d/sub/real")
            link("dangling", "sub/not-yet")
            assertEquals("x", escapingSymlink(tree, listOf("d", "x")))
            assertEquals("loop", escapingSymlink(tree, listOf("loop")))
            assertNull(escapingSymlink(tree, listOf("d", "in", "through", "dangling", "sub/real", "absent")))
        } finally {
            base.deleteRecursively()
        }
    }

    @Test
    fun aCutDiffSaysSoAndKeepsItsBeginning() {
        val whole = labelledDiff(BoundedOutput("diff --git a b", 14), 100)
        assertFalse(whole.cut)
        assertEquals("diff --git a b", whole.text)
        val long = labelledDiff(BoundedOutput("first" + "x".repeat(100), 105), 10)
        assertTrue(long.cut)
        assertTrue(long.text.lineSequence().first().startsWith("# This diff is cut (the rest is missing)"))
        assertTrue(long.text.substringAfter('\n').startsWith("first"))
        val tailOnly = labelledDiff(BoundedOutput("tail", 1_000), 100)
        assertTrue(tailOnly.cut)
        assertTrue("its beginning is missing" in tailOnly.text)
    }

    @Test
    fun aChildHoldingStdoutOpenDoesNotHoldTheRun() {
        if (System.getProperty("os.name") != "Linux") return
        val directory = createTempDirectory("aive-held-").toFile()
        try {
            val lines = mutableListOf<String>()
            val result = runBlocking {
                withTimeout(25_000) {
                    ProcessCliRunner().run(listOf("sh", "-c", "echo hi; sleep 40 & exit 0"), directory, System.getenv(), null, 60_000) { lines += it }
                }
            }
            assertEquals(0, result.exitCode)
            assertEquals(listOf("hi"), lines)
        } finally {
            directory.deleteRecursively()
        }
    }
}
