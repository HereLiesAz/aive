package com.hereliesaz.geministrator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hereliesaz.geministrator.memory.MemoryBackupDestination
import com.hereliesaz.geministrator.memory.MemoryBackupDestinationKind
import com.hereliesaz.geministrator.memory.MemorySyncFile
import com.hereliesaz.geministrator.memory.SyncedMemory
import com.hereliesaz.geministrator.net.boundedBodyText
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.put
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/*
 * The app's hidden folder in the keeper's Google Drive, as a second place for sealed memory backups and synced memory beside the private
 * GitHub repository (docs/Google-Drive.md). Only sealed text goes there. Drive has no "write only if the file is unchanged", so devices do not
 * share one file: each writes its own and reads everyone's. Which file is whose is decided in Rust (rust/crates/aive-rules/src/google.rs).
 */

/** A file in the app's folder, as Drive lists it. */
data class DriveFile(val id: String, val name: String, val modified: String)

/** The sync files there: the one this device writes, and the rest. */
internal data class DriveSyncFiles(val own: DriveFile?, val others: List<DriveFile>)

internal expect fun googleSyncFilesNatively(files: List<DriveFile>, device: String): DriveSyncFiles

internal expect fun googleBackupFilesNatively(files: List<DriveFile>): List<DriveFile>

internal expect fun googleSyncFileNameNatively(device: String): String

internal expect fun googleBackupFileNameNatively(device: String): String

/** The app's folder in one Drive, read and written through Drive's REST API with tokens from [token]. */
class GoogleDrive(
    client: HttpClient,
    private val token: suspend (refused: String?) -> String,
    private val apiUrl: String = "https://www.googleapis.com",
) {
    // The token is never carried to wherever a redirect points.
    private val client = client.config { followRedirects = false }

    /** Every file in the app's folder. */
    suspend fun list(): List<DriveFile> {
        val files = mutableListOf<DriveFile>()
        var page: String? = null
        var pages = 0
        do {
            val from = page
            val reply = authorized { bearer ->
                client.get("$apiUrl/drive/v3/files") {
                    header(HttpHeaders.Authorization, "Bearer $bearer")
                    parameter("spaces", SPACE)
                    parameter("fields", "nextPageToken,files(id,name,modifiedTime)")
                    parameter("pageSize", PAGE_SIZE)
                    from?.let { parameter("pageToken", it) }
                }
            }
            val listing = Json.parseToJsonElement(checked(reply, "list the app's folder in Drive", MAX_REPLY_BYTES)).jsonObject
            files += driveFiles(listing["files"] as? JsonArray)
            page = listing["nextPageToken"]?.jsonPrimitive?.contentOrNull
            pages++
        } while (page != null && pages < MAX_PAGES)
        return files
    }

    suspend fun read(file: DriveFile): String {
        val reply = authorized { bearer ->
            client.get("$apiUrl/drive/v3/files/${file.id.encodeURLPathPart()}") {
                header(HttpHeaders.Authorization, "Bearer $bearer")
                parameter("alt", "media")
            }
        }
        return checked(reply, "read ${file.name}", MAX_READ_BYTES)
    }

    /**
     * Writes [content] into [over], or into a new file [name] in the app's folder. A resumable upload in one piece: Drive's simpler
     * uploads stop at 5 MB, and sealed memory can be larger.
     */
    suspend fun write(name: String, content: String, over: DriveFile?) {
        val bytes = content.encodeToByteArray()
        // What is written must be something [read] can take back.
        if (bytes.size > MAX_READ_BYTES) throw GoogleDriveException("$name is larger than can be read back, so it was not sent")
        val started = authorized { bearer ->
            val address = "$apiUrl/upload/drive/v3/files" + over?.let { "/" + it.id.encodeURLPathPart() }.orEmpty()
            client.request(address) {
                method = if (over == null) HttpMethod.Post else HttpMethod.Patch
                header(HttpHeaders.Authorization, "Bearer $bearer")
                header("X-Upload-Content-Type", "application/octet-stream")
                header("X-Upload-Content-Length", bytes.size)
                parameter("uploadType", "resumable")
                contentType(ContentType.Application.Json)
                setBody(if (over == null) metadataOfNew(name).toString() else "{}")
            }
        }
        checked(started, "start saving $name", MAX_REPLY_BYTES)
        // The session address takes the file; one that is not Drive's own is not given the token.
        val session = started.headers[HttpHeaders.Location]?.takeIf { it.startsWith("$apiUrl/") }
            ?: throw GoogleDriveException("Drive gave no place to send $name")
        val sent = authorized { bearer ->
            client.put(session) {
                header(HttpHeaders.Authorization, "Bearer $bearer")
                contentType(ContentType.Application.OctetStream)
                setBody(bytes)
            }
        }
        checked(sent, "save $name", MAX_REPLY_BYTES)
    }

    private fun metadataOfNew(name: String): JsonObject = buildJsonObject {
        put("name", name)
        putJsonArray("parents") { add(SPACE) }
    }

    /** Sends with a token, and once more with a new one when Drive turns the first down. */
    private suspend fun authorized(send: suspend (String) -> HttpResponse): HttpResponse {
        val first = token(null)
        val reply = send(first)
        return if (reply.status.value == 401) send(token(first)) else reply
    }

    private suspend fun checked(response: HttpResponse, doing: String, maxBytes: Int): String {
        val text = response.boundedBodyText(maxBytes)
        if (response.status.value !in 200..299) {
            val said = runCatching {
                Json.parseToJsonElement(text).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            throw GoogleDriveException("Could not $doing: HTTP ${response.status.value}" + said?.let { ", $it" }.orEmpty())
        }
        return text
    }

    private fun driveFiles(listed: JsonArray?): List<DriveFile> = listed.orEmpty().mapNotNull { element ->
        val file = element as? JsonObject ?: return@mapNotNull null
        fun text(key: String) = (file[key] as? JsonPrimitive)?.contentOrNull
        DriveFile(
            id = text("id") ?: return@mapNotNull null,
            name = text("name") ?: return@mapNotNull null,
            modified = text("modifiedTime").orEmpty(),
        )
    }

    private companion object {
        /** Drive's name for an app's own hidden folder, both as a space to list and as a parent. */
        const val SPACE = "appDataFolder"
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 20
        const val MAX_REPLY_BYTES = 4 * 1024 * 1024
        const val MAX_READ_BYTES = 64 * 1024 * 1024
    }
}

/**
 * The sealed memory backup, kept in the app's Drive folder: one file for each device, which that device writes over. Restoring brings in
 * every device's, so a new or emptied device that backs up cannot take the place of another's.
 */
class GoogleDriveMemoryBackupDestination(private val drive: GoogleDrive, private val device: String) : MemoryBackupDestination {
    override val kind: MemoryBackupDestinationKind = MemoryBackupDestinationKind.GoogleDrive

    override suspend fun save(suggestedName: String, sealed: String): String {
        val name = googleBackupFileNameNatively(device)
        drive.write(name, sealed, backups().firstOrNull { it.name == name })
        return "Google Drive/$name"
    }

    override suspend fun load(): String? = backups().firstOrNull()?.let { drive.read(it) }

    override suspend fun loadAll(): List<String> = backups().map { drive.read(it) }

    private suspend fun backups(): List<DriveFile> = googleBackupFilesNatively(drive.list())
}

/** The sealed memory the keeper's devices share through Drive: this device's own file, and everyone else's to read (memory/MemorySync.kt). */
class GoogleDriveMemorySyncFile(private val drive: GoogleDrive, private val device: String) : MemorySyncFile {
    override suspend fun read(): SyncedMemory? = files().own?.let { SyncedMemory(drive.read(it), markOf(it)) }

    override suspend fun others(): List<String> = files().others.map { drive.read(it) }

    override suspend fun replace(sealed: String, mark: String?): Boolean {
        val own = files().own
        if (own?.let(::markOf) != mark) return false
        drive.write(googleSyncFileNameNatively(device), sealed, own)
        return true
    }

    private suspend fun files(): DriveSyncFiles = googleSyncFilesNatively(drive.list(), device)

    private fun markOf(file: DriveFile): String = file.id + "@" + file.modified
}

/** Google Drive in use: set by the app while the keeper is signed in. Nothing is sent to it until they ask. */
object GoogleDriveKeeper {
    /** Replaced by tests. Null where the platform has no settings store. */
    internal var settings: Settings? = runCatching { Settings() }.getOrNull()

    var drive: GoogleDrive? by mutableStateOf(null)

    private var syncing by mutableStateOf(settings?.getBoolean(SYNC, false) == true)

    /** Whether the keeper has switched memory sync through Drive on. It runs when they ask. */
    var sync: Boolean
        get() = syncing
        set(value) {
            settings?.putBoolean(SYNC, value)
            syncing = value
        }

    private var remembered: String? = null

    /** What tells this installation's files apart from another's. Random, says nothing about the device, and is not in a setup file. */
    fun device(): String = remembered ?: (
        settings?.getStringOrNull(DEVICE)?.takeIf(String::isNotBlank)
            ?: Random.nextBytes(DEVICE_BYTES).joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
                .also { settings?.putString(DEVICE, it) }
        ).also { remembered = it }

    private const val SYNC = "aive.google.sync"
    private const val DEVICE = "aive.google.device"
    private const val DEVICE_BYTES = 8
}
