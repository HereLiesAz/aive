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

/** The desk key is kept only locked: the keeper's terminal passphrase opens it, and the file alone opens nothing. */
class TerminalPassphraseTest {
    private val dir: File = Files.createTempDirectory("aive-passphrase").toFile()
    private val file = File(dir, DesktopControlApi.DESK_TOKEN_FILE)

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
        assertFalse(lock().opens(kept), "the file is not the key")
        assertNull(lock().unlock("the crows know my nam"))
    }

    @Test
    fun aNewPassphraseMakesANewKey() {
        assertTrue(lock().set("first passphrase"))
        val first = assertNotNull(lock().unlock("first passphrase"))
        assertTrue(lock().set("second passphrase"))
        assertFalse(lock().opens(first))
        assertNull(lock().unlock("first passphrase"))
    }

    // The same line is read by `desk_key.rs`; this one was made by neither.
    @Test
    fun theSharedVectorOpens() {
        file.writeText(
            "aive-desk-1:1000:ABEiM0RVZneImaq7zN3u/w==:AQIDBAUGBwgJCgsM:" +
                "j7t7qdLIqk4FnApCa480EXaLvILYZ5jJjyHiU2JOW79rGCVJwn5SccRpIVUTIUiAxk8m6aeKUq6WGQ==:FIDeNGT4naLxFoPnne7gfg49sYKlExFWhOXJzlq3pzs=",
        )
        assertEquals("desk-key-ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456", lock().unlock("the crows know my name é"))
        assertTrue(lock().opens("desk-key-ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456"))
    }

    @Test
    fun aPlainKeyFileIsRemovedWhenTheServerStarts() {
        file.writeText("left behind in the open by an earlier build")
        val api = DesktopControlApi(dir = dir, port = 0, preferencesNode = { error("tests never use preferences") }, deskEnabled = true)
        api.start()
        try {
            assertFalse(file.exists())
        } finally {
            api.stop()
        }
    }
}
