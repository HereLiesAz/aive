package com.hereliesaz.geministrator

import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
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
    fun theFileKeepsOnlyItsNewestEntriesWithinTheCap() {
        val file = file()
        repeat(200) { DesktopCrashLog.record(file, "t", RuntimeException("failure number $it ".repeat(40))) }
        assertTrue(file.length() <= DesktopCrashLog.MAX_BYTES + DesktopCrashLog.MAX_ENTRY_CHARS)
        assertTrue("failure number 199" in file.readText())
    }
}
