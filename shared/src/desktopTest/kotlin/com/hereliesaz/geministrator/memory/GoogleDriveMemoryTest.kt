package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.GoogleDrive
import com.hereliesaz.geministrator.GoogleDriveMemoryBackupDestination
import com.hereliesaz.geministrator.GoogleDriveMemorySyncFile
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Backups and sync through the app's Drive folder, with the real sealing and the real merge, against a stand-in for Drive. */
class GoogleDriveMemoryTest {
    private class Held(val name: String, var content: String, var version: Int)

    private class FakeDrive(private val refusedToken: String? = null) {
        val files = linkedMapOf<String, Held>()
        var writes = 0
        private var made = 0
        private val uploads = mutableMapOf<String, String>()

        val client = HttpClient(
            MockEngine { request ->
                val path = request.url.encodedPath
                val json = headersOf(HttpHeaders.ContentType, "application/json")
                if (request.headers[HttpHeaders.Authorization] == "Bearer $refusedToken") {
                    return@MockEngine respond("""{"error":{"message":"expired"}}""", HttpStatusCode.Unauthorized, json)
                }
                fun session(id: String) = respond("", HttpStatusCode.OK, headersOf(HttpHeaders.Location, "$API/session/$id"))
                when {
                    request.method == HttpMethod.Get && path == "/drive/v3/files" -> {
                        val listed = files.entries.joinToString(",") { (id, file) ->
                            """{"id":"$id","name":"${file.name}","modifiedTime":"2027-01-01T00:00:${file.version.toString().padStart(2, '0')}Z"}"""
                        }
                        respond("""{"files":[$listed]}""", HttpStatusCode.OK, json)
                    }
                    request.method == HttpMethod.Get && path.startsWith("/drive/v3/files/") ->
                        respond(files.getValue(path.substringAfterLast('/')).content, HttpStatusCode.OK)
                    request.method == HttpMethod.Post && path == "/upload/drive/v3/files" -> {
                        val named = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
                        val id = "f${++made}"
                        uploads[id] = named.getValue("name").jsonPrimitive.content
                        session(id)
                    }
                    request.method == HttpMethod.Patch -> session(path.substringAfterLast('/'))
                    request.method == HttpMethod.Put && path.startsWith("/session/") -> {
                        val id = path.substringAfterLast('/')
                        val content = request.body.toByteArray().decodeToString()
                        val held = files[id]
                        writes++
                        if (held == null) {
                            files[id] = Held(uploads.getValue(id), content, writes)
                        } else {
                            held.content = content
                            held.version = writes
                        }
                        respond("{}", HttpStatusCode.OK, json)
                    }
                    else -> respond("""{"error":{"message":"Not Found"}}""", HttpStatusCode.NotFound, json)
                }
            },
        )

        fun drive(token: suspend (String?) -> String = { "t" }) = GoogleDrive(client, token, API)

        fun names() = files.values.map { it.name }.sorted()
    }

    private class Device(vararg sessions: Pair<String, String>) {
        val store = rustMemoryStore(allowExternalReferences = true)
        val memory = MemoryLayerController(
            banks = rustMemoryBanks(mapOf("wf-a" to store)),
            settingsStore = MemoryLayerSettingsStore(MapSettings()),
            engineProvider = object : MemoryEngineProvider {},
            scope = CoroutineScope(Dispatchers.Unconfined),
            nowEpochMillis = { 1_000L },
        ).also { it.drainHeld = true }

        init {
            runBlocking {
                sessions.forEach { (id, prompt) ->
                    MemoryConsolidationQueue(store).enqueueSession(
                        MemorySessionEnvelope(id, workflowRunId = "wf-a", userPrompt = prompt, parts = emptyList(), closedAtEpochMillis = 1L),
                    )
                }
            }
        }

        suspend fun sessions(): List<String> = store.read().episodes.map { it.sourceSessionId }.sorted()
    }

    private val passphrase = "a long enough passphrase"

    @Test
    fun eachDeviceWritesItsOwnBackupAndARestoreBringsInEveryOne(): Unit = runBlocking {
        val fake = FakeDrive()
        val first = Device("a1" to "The staging host is zebra-17.")
        val second = Device("b1" to "Deploys run from main.")
        val firstPlace = GoogleDriveMemoryBackupDestination(fake.drive(), "aaaa")
        val secondPlace = GoogleDriveMemoryBackupDestination(fake.drive(), "bbbb")

        assertEquals(
            MemoryBackupOutcome.Saved("Google Drive/backup-aaaa.aive-memory", 1),
            MemoryBackup.backUp(first.memory, firstPlace, passphrase, 5_000L),
        )
        MemoryBackup.backUp(second.memory, secondPlace, passphrase, 6_000L)
        MemoryBackup.backUp(first.memory, firstPlace, passphrase, 7_000L)
        // The second time the first device wrote over its own file.
        assertEquals(listOf("backup-aaaa.aive-memory", "backup-bbbb.aive-memory"), fake.names())
        assertTrue(fake.files.values.none { "zebra-17" in it.content })

        val fresh = Device()
        val place = GoogleDriveMemoryBackupDestination(fake.drive(), "cccc")
        assertEquals(MemoryBackupOutcome.Failed(MemoryBackupFailure.WrongPassphrase), MemoryBackup.restore(fresh.memory, place, "not it"))
        assertEquals(emptyList(), fresh.sessions())
        assertEquals(MemoryBackupOutcome.Restored(1), MemoryBackup.restore(fresh.memory, place, passphrase))
        assertEquals(listOf("a1", "b1"), fresh.sessions())
    }

    @Test
    fun twoDevicesSyncThroughAFileEachAndThenWriteNothing(): Unit = runBlocking {
        val fake = FakeDrive()
        val first = Device("a1" to "The staging host is zebra-17.")
        val second = Device("b1" to "Deploys run from main.")
        suspend fun Device.sync(id: String, words: String = passphrase) =
            MemorySync.sync(memory, GoogleDriveMemorySyncFile(fake.drive(), id), words, 5_000L)

        assertEquals(MemorySyncOutcome.Synced(sent = true), first.sync("aaaa"))
        assertEquals(MemorySyncOutcome.Synced(sent = true), second.sync("bbbb"))
        assertEquals(MemorySyncOutcome.Synced(sent = false), first.sync("aaaa"))
        assertEquals(MemorySyncOutcome.Synced(sent = false), second.sync("bbbb"))
        assertEquals(2, fake.writes)
        assertEquals(listOf("sync-aaaa.aive-memory", "sync-bbbb.aive-memory"), fake.names())
        assertEquals(listOf("a1", "b1"), first.sessions())
        assertEquals(listOf("a1", "b1"), second.sessions())

        val third = Device()
        assertEquals(MemorySyncOutcome.Failed(MemoryBackupFailure.WrongPassphrase), third.sync("cccc", "not it"))
        assertEquals(2, fake.writes)
        assertNull(third.store.read().episodes.firstOrNull())
    }

    @Test
    fun aTurnedDownTokenIsReplacedOnce(): Unit = runBlocking {
        val fake = FakeDrive(refusedToken = "old")
        val refusals = mutableListOf<String>()
        val drive = fake.drive { refused ->
            if (refused == null) "old" else "new".also { refusals += refused }
        }

        assertEquals(emptyList(), drive.list())
        assertEquals(listOf("old"), refusals)
    }

    private companion object {
        const val API = "https://drive.test"
    }
}
