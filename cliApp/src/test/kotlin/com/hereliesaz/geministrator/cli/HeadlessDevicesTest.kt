package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.remote.RemoteRelayPairing
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

class HeadlessDevicesTest {
    private class Pairings : RelayPairingStore {
        var kept: RemoteRelayPairing? = null
        override fun read() = kept
        override fun write(pairing: RemoteRelayPairing) {
            kept = pairing
        }
        override fun clear() {
            kept = null
        }
    }

    private fun asked(vararg pairs: Pair<String, JsonPrimitive>) = JsonObject(mapOf(*pairs))

    @Test
    fun remoteAccessIsKeptAndItsRoomDeletedWhenItGoes() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("aive-devices-").toFile()
        try {
            val pairings = Pairings()
            val deleted = mutableListOf<String>()
            val devices = HeadlessDevices(directory, emptyMap(), pairings = { pairings }, deleteRoom = { deleted += it.room })
            assertEquals(false, devices.remoteOn)
            devices.change(asked("remote" to JsonPrimitive(true)), null)
            assertTrue(HeadlessDevices(directory, emptyMap(), pairings = { pairings }).remoteOn)
            val first = checkNotNull(pairings.kept)
            devices.change(asked("newCode" to JsonPrimitive(true)), null)
            devices.change(asked("remote" to JsonPrimitive(false)), null)
            assertNull(pairings.kept)
            assertEquals(2, deleted.size)
            assertEquals(first.room, deleted.first())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun aDeviceIsPairedOnlyInAPoolKeptHere() = runBlocking<Unit> {
        val directory = Files.createTempDirectory("aive-devices-").toFile()
        try {
            val devices = HeadlessDevices(directory, emptyMap(), pairings = { Pairings() })
            val pair = JsonObject(mapOf("pair" to asked("node" to JsonPrimitive("desk"), "code" to JsonPrimitive("ab12"))))
            assertFailsWith<IllegalArgumentException> { devices.change(pair, null) }
            FileSettings(File(directory, "devices.json"), readOnly = false).apply {
                putString("AIVE_COMPUTE_RELAY_URL", "wss://relay.example.com")
                putString("AIVE_COMPUTE_POOL", "home")
            }
            devices.change(pair, null)
            assertEquals(mapOf("desk" to "AB12"), devices.storedPool()?.pairedNodes)
            assertEquals(1, devices.view(null, null).getValue("paired").jsonArray.size)
            devices.change(asked("unpair" to JsonPrimitive("desk")), null)
            assertEquals(emptyMap(), devices.storedPool()?.pairedNodes)
            assertFailsWith<IllegalArgumentException> {
                HeadlessDevices(directory, mapOf("AIVE_COMPUTE" to "1")).change(asked("leave" to JsonPrimitive(true)), null)
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
