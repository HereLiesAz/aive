package com.hereliesaz.geministrator

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopCrashLogTest {
    private fun file(): File = Files.createTempDirectory("crash").toFile().resolve("sub/crash.log")

    @Test
    fun anUncaughtFailureIsWrittenWithItsStackAndTheFileIsCreated() {
        val file = file()
        DesktopCrashLog.record(file, "worker-1", IllegalStateException("the store broke"), Instant.parse("2026-12-15T00:00:00Z"))
        val text = file.readText()
        assertTrue("thread=worker-1" in text && "the store broke" in text && "IllegalStateException" in text)
    }

    @Test
    fun withNoEarlierHandlerTheStackStillReachesTheConsole() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        try {
            Thread.setDefaultUncaughtExceptionHandler(null)
            val bytes = ByteArrayOutputStream()
            DesktopCrashLog.install(file(), PrintStream(bytes, true))
            Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), IllegalStateException("the store broke"))
            val printed = bytes.toString()
            assertTrue("Exception in thread" in printed && "the store broke" in printed, printed)
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test
    fun theLogIsReadableByItsOwnerAlone() {
        val file = file()
        DesktopCrashLog.record(file, "t", RuntimeException("boom"))
        if ("posix" !in file.toPath().fileSystem.supportedFileAttributeViews()) return
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
    }

    @Test
    fun theFileKeepsOnlyItsNewestEntriesWithinTheCap() {
        val file = file()
        repeat(200) { DesktopCrashLog.record(file, "t", RuntimeException("failure number $it ".repeat(40))) }
        assertTrue(file.length() <= DesktopCrashLog.MAX_BYTES + DesktopCrashLog.MAX_ENTRY_CHARS)
        assertTrue("failure number 199" in file.readText())
    }

    @Test
    fun theHomeFolderIsHiddenInBothSeparatorStyles() {
        assertEquals("at ~/proj/A.kt and ~/proj/B.kt", DesktopCrashLog.redactPaths("at /home/ann/proj/A.kt and /home/ann/proj/B.kt", "/home/ann"))
        assertEquals("at ~\\proj\\A.kt", DesktopCrashLog.redactPaths("at C:\\Users\\ann\\proj\\A.kt", "C:\\Users\\ann"))
        assertEquals("nothing to hide", DesktopCrashLog.redactPaths("nothing to hide", "/"))
        assertEquals("nothing to hide", DesktopCrashLog.redactPaths("nothing to hide", ""))
    }

    @Test
    fun aRecordedFailureHasNoHomeFolderOrKeyInIt() {
        val file = file()
        val home = System.getProperty("user.home")
        DesktopCrashLog.record(file, "t", RuntimeException("opened $home/secret-notes with sk-abcdefghijklmnopqrstuvwxyz0123"))
        val text = file.readText()
        assertFalse(home.length > 1 && home in text)
        assertFalse("sk-abcdefghijklmnopqrstuvwxyz0123" in text)
    }

    @Test
    fun readReturnsNullWithoutALogAndTheTextWithOne() {
        val file = file()
        assertNull(DesktopCrashLog.read(file))
        DesktopCrashLog.record(file, "t", RuntimeException("boom"))
        assertTrue("boom" in DesktopCrashLog.read(file).orEmpty())
    }

    @Test
    fun clearRemovesTheLogAndIsHarmlessWithoutOne() {
        val file = file()
        assertTrue(DesktopCrashLog.clear(file))
        DesktopCrashLog.record(file, "t", RuntimeException("boom"))
        assertTrue(DesktopCrashLog.clear(file))
        assertFalse(file.exists())
        assertNull(DesktopCrashLog.read(file))
    }
}
