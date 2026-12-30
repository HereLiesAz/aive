package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.remote.RemoteRelayPairing
import java.util.concurrent.CopyOnWriteArrayList
import java.util.prefs.AbstractPreferences
import java.util.prefs.Preferences
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** No network, keychain or preferences file: the link, the secret store and the preferences are held in memory. */
class DesktopRelayHostTest {
    private class MemoryPreferences : AbstractPreferences(null, "") {
        private val values = mutableMapOf<String, String>()
        override fun putSpi(key: String, value: String) { values[key] = value }
        override fun getSpi(key: String): String? = values[key]
        override fun removeSpi(key: String) { values.remove(key) }
        override fun removeNodeSpi() = Unit
        override fun keysSpi(): Array<String> = values.keys.toTypedArray()
        override fun childrenNamesSpi(): Array<String> = emptyArray()
        override fun childSpi(name: String): AbstractPreferences = error("no child nodes here")
        override fun syncSpi() = Unit
        override fun flushSpi() = Unit
    }

    private class MemoryKeep(var stored: StoredSecret = StoredSecret.Absent) : RelayPairingKeep {
        @Volatile var reads = 0
        override fun read(): StoredSecret = stored.also { reads++ }
        override fun write(pairing: String): String? {
            stored = StoredSecret.Found(pairing)
            return null
        }
        override fun clear() { stored = StoredSecret.Absent }
    }

    private val hosts = mutableListOf<DesktopRelayHost>()
    private val held = CopyOnWriteArrayList<String>()
    private val deleted = CopyOnWriteArrayList<String>()

    private fun host(keep: RelayPairingKeep, preferences: Preferences = MemoryPreferences()) = DesktopRelayHost(
        textApi = { _, _ -> null },
        keep = keep,
        preferencesNode = { preferences },
        holdLink = { pairing, _, _, onStatus ->
            held += pairing.room
            onStatus("Connected")
            awaitCancellation()
        },
        deleteRoom = { deleted += it.room },
    ).also { hosts += it }

    @AfterTest
    fun stopAll() = hosts.forEach { it.stop() }

    private suspend fun DesktopRelayHost.shows(wanted: (DesktopRelayState) -> Boolean) = withTimeout(10_000) { state.first(wanted) }

    @Test
    fun itIsOffAndReadsNoSecretUntilTheKeeperTurnsItOn() = runBlocking {
        val keep = MemoryKeep()
        val host = host(keep)
        host.resumeIfEnabled()
        delay(100)
        assertFalse(host.state.value.enabled)
        assertNull(host.state.value.pairingCode)
        assertEquals(0, keep.reads)
        assertEquals(emptyList<String>(), held.toList())
    }

    @Test
    fun turnedOnItShowsACodeAndTheNextStartReopensTheSamePairing() = runBlocking {
        val keep = MemoryKeep()
        val preferences = MemoryPreferences()
        val first = host(keep, preferences)
        first.turnOn()
        val on = first.shows { it.status == "Connected" }
        assertNotNull(on.pairingCode)
        first.stop()

        val second = host(keep, preferences)
        second.resumeIfEnabled()
        assertEquals(on.pairingCode, second.shows { it.status == "Connected" }.pairingCode)
        assertEquals(1, held.distinct().size)
    }

    @Test
    fun pairingAgainReplacesTheRoomAndTurningOffForgetsIt() = runBlocking {
        val keep = MemoryKeep()
        val host = host(keep)
        host.turnOn()
        val old = host.shows { it.status == "Connected" }.pairingCode
        host.pairAgain()
        val fresh = host.shows { it.status == "Connected" && it.pairingCode != old }.pairingCode
        assertNotEquals(old, fresh)
        host.turnOff()
        host.shows { !it.enabled }
        withTimeout(10_000) { while (deleted.size < 2) delay(10) }
        assertEquals(held.toList(), deleted.toList())
        assertEquals(StoredSecret.Absent, keep.stored)
    }

    @Test
    fun aStoreThatDoesNotAnswerKeepsItOffAndSaysSo() = runBlocking {
        val keep = MemoryKeep(StoredSecret.Unreadable)
        val host = host(keep)
        host.turnOn()
        val shown = host.shows { it.problem != null }
        assertFalse(shown.enabled)
        assertEquals(StoredSecret.Unreadable, keep.stored)
    }

    @Test
    fun aSetupFileMovesThePairingToAnotherRelayOnlyWhenConfirmed() = runBlocking {
        val mine = RemoteRelayPairing.generate("https://one.example")
        val theirs = RemoteRelayPairing.generate("https://two.example").toStorage()
        val keep = MemoryKeep(StoredSecret.Found(mine.toStorage()))
        val host = host(keep)
        assertEquals("https://two.example", host.relayChangeOf(theirs))
        host.importPairing(theirs)
        host.importPairing(theirs, replaceExisting = true)
        host.shows { it.relayUrl == "https://two.example" }
        withTimeout(10_000) { while (keep.stored != StoredSecret.Found(theirs)) delay(10) }
        assertNull(host.relayChangeOf(theirs))
        assertFalse(host.state.value.enabled)
    }
}
