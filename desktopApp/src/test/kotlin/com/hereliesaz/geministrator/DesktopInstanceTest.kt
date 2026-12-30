package com.hereliesaz.geministrator

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Holds the lock in a process of its own until it is killed. */
internal object DesktopInstanceHolder {
    @JvmStatic
    fun main(args: Array<String>) {
        println(DesktopInstance(File(args.single())).start())
        Thread.sleep(60_000)
    }
}

class DesktopInstanceTest {
    private val folder: File = Files.createTempDirectory("instance").toFile().resolve("data")

    @Test
    fun aSecondCopyAsksTheFirstForItsWindowAndEnds() {
        val first = DesktopInstance(folder)
        assertEquals(DesktopInstance.Start.First, first.start())
        assertFalse(first.askedToShow())

        val second = DesktopInstance(folder)
        assertEquals(DesktopInstance.Start.AlreadyOpen, second.start(waitMillis = 0))
        assertFalse(second.askedToShow(), "a copy without the lock takes no request")

        assertTrue(first.askedToShow())
        assertFalse(first.askedToShow(), "one request shows the window once")
        first.release()
    }

    @Test
    fun aSecondCopyStartsWhenTheFirstWasJustEnding() {
        val first = DesktopInstance(folder)
        first.start()
        val ending = thread {
            // Never answers: it ends once it was asked.
            while (!File(folder, "desktop.show").exists()) Thread.sleep(10)
            first.release()
        }
        val second = DesktopInstance(folder)
        assertEquals(DesktopInstance.Start.First, second.start())
        ending.join()
        assertFalse(second.askedToShow(), "its own request is not left for itself")
        second.release()
    }

    @Test
    fun anotherProcessHoldsTheLockAndACrashLeavesNone() {
        val holder = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path,
            "-cp", System.getProperty("java.class.path"),
            "com.hereliesaz.geministrator.DesktopInstanceHolder", folder.path,
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            assertEquals("First", holder.inputStream.bufferedReader().readLine())
            assertEquals(DesktopInstance.Start.AlreadyOpen, DesktopInstance(folder).start(waitMillis = 0))
        } finally {
            holder.destroyForcibly()
        }
        assertTrue(holder.waitFor(30, TimeUnit.SECONDS))

        val next = DesktopInstance(folder)
        assertEquals(DesktopInstance.Start.First, next.start())
        assertFalse(next.askedToShow(), "a request left from before the crash is dropped")
        next.release()
    }

    @Test
    fun aFolderThatCannotHoldALockIsNotAnotherCopy() {
        // A file stands where the folder should be, which fails for every user, root too.
        folder.writeText("")
        val instance = DesktopInstance(folder)
        assertIs<DesktopInstance.Start.NoLock>(instance.start())
        assertFalse(instance.askedToShow())
    }

    @Test
    fun bothFilesAreForTheirOwnerAloneAndEmpty() {
        val first = DesktopInstance(folder)
        first.start()
        DesktopInstance(folder).start(waitMillis = 0)
        for (name in listOf("desktop.lock", "desktop.show")) {
            val file = File(folder, name)
            assertEquals(0L, file.length(), name)
            if ("posix" in file.toPath().fileSystem.supportedFileAttributeViews()) {
                assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())), name)
            }
        }
        first.release()
    }
}
