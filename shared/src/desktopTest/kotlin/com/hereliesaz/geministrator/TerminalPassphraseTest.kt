package com.hereliesaz.geministrator

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The desk key is kept nowhere: the keeper's terminal passphrase makes it, and the file only checks it. */
class TerminalPassphraseTest {
    private val dir: File = Files.createTempDirectory("aive-passphrase").toFile()
    private val file = File(dir, DesktopControlApi.DESK_CHECK_FILE)

    // Few rounds: the real number is a cost to a guesser, and here only to the test.
    private fun lock() = TerminalPassphrase(file, rounds = 1_000)

    @AfterTest
    fun clear() {
        dir.deleteRecursively()
    }

    @Test
    fun nothingOpensUntilOneIsSet() {
        assertFalse(lock().isSet)
        assertNull(lock().unlock(""))
        assertFalse(lock().set("short"), "under ${TerminalPassphrase.MIN_LENGTH} characters is refused")
        assertFalse(file.exists())
    }

    @Test
    fun theFileHoldsNeitherThePassphraseNorTheKey() {
        assertTrue(lock().set("  the crows know my name "))
        val key = assertNotNull(lock().unlock("the crows know my name"))
        val kept = file.readText()
        assertFalse("crows" in kept)
        assertFalse(key in kept)
        assertTrue(lock().opens(key))
        assertFalse(lock().opens(kept.substringAfterLast(':')), "what the file holds is not the key")
        assertNull(lock().unlock("the crows know my nam"))
    }

    @Test
    fun aNewPassphraseEndsTheOldKey() {
        assertTrue(lock().set("first passphrase"))
        val first = assertNotNull(lock().unlock("first passphrase"))
        assertTrue(lock().set("second passphrase"))
        assertFalse(lock().opens(first))
        assertNull(lock().unlock("first passphrase"))
    }

    // The same line is read by `desk_key.rs`; this one was made by neither.
    @Test
    fun theSharedVectorOpens() {
        file.writeText("aive-desk-check-1:1000:ABEiM0RVZneImaq7zN3u/w==:8dM28EysTSzrxQiDouTWDEeKkbm0X/8xjZZ628yTyI8=")
        assertEquals("znbJ3C85Sna0J8whd2tRNEJ0TAJ6T6VqpsLtno2S8rI", lock().unlock("the crows know my name é"))
        assertTrue(lock().opens("znbJ3C85Sna0J8whd2tRNEJ0TAJ6T6VqpsLtno2S8rI"))
    }

    @Test
    fun anEarlierKeyFileIsRemovedWhenTheServerStarts() {
        val earlier = File(dir, "desk-token")
        earlier.writeText("left behind by an earlier build")
        val api = DesktopControlApi(dir = dir, port = 0, preferencesNode = { error("tests never use preferences") }, deskEnabled = true)
        api.start()
        try {
            assertFalse(earlier.exists())
        } finally {
            api.stop()
        }
    }
}
