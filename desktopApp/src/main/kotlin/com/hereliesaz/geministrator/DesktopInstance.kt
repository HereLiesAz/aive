package com.hereliesaz.geministrator

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * One desktop app per user and data folder (docs/Remote-API.md, "Opening the app again"). The first copy holds a lock on `desktop.lock`,
 * which the operating system drops when the process ends, however it ends. A later copy makes the empty file `desktop.show` beside it and
 * ends; the first copy takes the file away and shows its window. The file is never read, so it can mean nothing else.
 *
 * Nothing else in the app may open `desktop.lock`: on POSIX, closing any other handle on it in this process drops the lock.
 */
internal class DesktopInstance(private val folder: File = File(System.getProperty("user.home"), ".aive")) {
    sealed interface Start {
        /** This copy has the lock and may open the data. */
        data object First : Start

        /** Another copy has the data open and was asked to show its window. This one must end. */
        data object AlreadyOpen : Start

        /** No lock can be had here (a read-only folder, a file system without locks), which says nothing about another copy. */
        data class NoLock(val reason: String) : Start
    }

    private val lockFile = File(folder, "desktop.lock")
    private val showFile = File(folder, "desktop.show")
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    /**
     * Takes the lock, or asks the copy that has it to show its window. Waits up to [waitMillis] for that copy to answer: one that was just
     * ending drops the lock instead, and this copy starts in its place. One that is still starting finds the file once it is up.
     */
    fun start(waitMillis: Long = ANSWER_MILLIS): Start {
        val opened = try {
            openLockFile()
        } catch (failure: IOException) {
            return noLock(failure)
        }
        try {
            if (take(opened)) return Start.First
            askToShow()
            val until = System.nanoTime() + waitMillis * 1_000_000
            while (showFile.exists() && System.nanoTime() < until) {
                Thread.sleep(ANSWER_LOOK_MILLIS)
                if (take(opened)) return Start.First
            }
        } catch (failure: IOException) {
            opened.close()
            return noLock(failure)
        }
        opened.close()
        return Start.AlreadyOpen
    }

    /** True once for each time another copy asked for the window. */
    fun askedToShow(): Boolean = lock != null && showFile.delete()

    /** The process ending does this too. */
    fun release() {
        lock = null
        channel?.close()
        channel = null
    }

    private fun openLockFile(): FileChannel {
        folder.mkdirs()
        runCatching { Files.setPosixFilePermissions(folder.toPath(), PosixFilePermissions.fromString("rwx------")) }
        createOwnerOnly(lockFile)
        return FileChannel.open(lockFile.toPath(), StandardOpenOption.WRITE)
    }

    private fun take(opened: FileChannel): Boolean {
        val taken = try {
            opened.tryLock()
        } catch (_: OverlappingFileLockException) {
            null // Held in this same process.
        } ?: return false
        channel = opened
        lock = taken
        // Left by a copy that asked just before the last holder ended; this start shows a window anyway.
        showFile.delete()
        return true
    }

    /** Another copy is known to be open here, so a failure to ask it is no reason to start a second one. */
    private fun askToShow() {
        try {
            createOwnerOnly(showFile)
        } catch (failure: IOException) {
            System.err.println("The Aive is already open, and could not be asked to show its window: ${failure.message}")
        }
    }

    private fun createOwnerOnly(file: File) {
        // Where there are no POSIX permissions, the user's own profile folder guards it.
        if (file.createNewFile()) {
            runCatching { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) }
        }
    }

    private fun noLock(failure: IOException) = Start.NoLock(failure.message ?: failure::class.java.simpleName)

    companion object {
        /** How often the open copy looks for `desktop.show`. */
        const val SHOW_LOOK_MILLIS = 500L
        private const val ANSWER_MILLIS = 10_000L
        private const val ANSWER_LOOK_MILLIS = 100L
    }
}
