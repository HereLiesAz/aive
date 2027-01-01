package com.hereliesaz.geministrator.share

import com.hereliesaz.geministrator.control.ControlRedaction
import com.hereliesaz.geministrator.currentEpochMillis
import com.hereliesaz.geministrator.persistence.PrivateSettings
import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A report ready to be sent: [body] is exactly what will be posted. */
data class PendingShare(val body: String, val asOfEpochMillis: Long, val notes: List<String>)

enum class ShareOutcome { Sent, Off, Failed }

/** What is kept while sharing is on; removed whole when it is turned off. */
@Serializable
private data class ShareState(
    val enabled: Boolean = false,
    /** Counts after this have not been sent: the moment sharing was turned on, then the last report that arrived. */
    val sinceEpochMillis: Long = 0,
    /** The person's notes waiting to go, already redacted. */
    val notes: List<String> = emptyList(),
    /** The moment the last accepted report was built, so the same one is never posted twice. */
    val sentThroughEpochMillis: Long? = null,
    /** Whether the report also goes on its own each day; a switch of its own, off until turned on. */
    val daily: Boolean = false,
    /** When the daily switch was last turned on, or last tried to send: the next try is a day after this. */
    val dailyMarkEpochMillis: Long = 0,
)

/**
 * Opt-in sharing with the maintainer: off until turned on. While on, a report is sent when the person presses Send. Sending on its own is a
 * second switch ([setDaily]), also off until turned on: then [sendIfDue] sends the same report a manual send would, at most once a day.
 * Nothing from before sharing was turned on is counted. Turning sharing off cancels a send in progress and drops every note and mark that
 * was kept, the daily switch with them.
 */
class MaintainerShare(
    private val appVersion: String,
    private val platform: String,
    private val improvements: suspend (sinceExclusive: Long, untilInclusive: Long) -> List<ImprovementCount> = { _, _ -> emptyList() },
    private val recall: () -> RecallCountSource? = { ShareSources.recall },
    settings: Settings? = null,
    private val client: () -> HttpClient = ::defaultShareClient,
    private val now: () -> Long = ::currentEpochMillis,
) {
    private val backing: Settings by lazy { settings ?: PrivateSettings.forKeys(KEY) }
    private val http by lazy { client() }
    private val sending = Mutex()
    private var inFlight: Job? = null

    private fun load(): ShareState =
        backing.getStringOrNull(KEY)?.let { runCatching { json.decodeFromString(ShareState.serializer(), it) }.getOrNull() } ?: ShareState()

    private fun save(state: ShareState) = backing.putString(KEY, json.encodeToString(ShareState.serializer(), state))

    val enabled: Boolean get() = load().enabled

    val notes: List<String> get() = load().notes

    /** Whether the report also goes on its own each day. Only ever true while sharing is on. */
    val daily: Boolean get() = load().let { it.enabled && it.daily }

    /** Turns sending on its own on or off; ignored while sharing is off. The first such send is a day after it is turned on. */
    fun setDaily(on: Boolean) {
        val state = load()
        if (!state.enabled || state.daily == on) return
        save(state.copy(daily = on, dailyMarkEpochMillis = if (on) now() else 0))
    }

    fun setEnabled(on: Boolean) {
        if (on) {
            if (!load().enabled) save(ShareState(enabled = true, sinceEpochMillis = now()))
        } else {
            backing.remove(KEY)
            inFlight?.cancel()
        }
    }

    /** Redacts [text] and queues it for the next report; false when sharing is off, the text is blank or enough notes already wait. */
    fun addNote(text: String): Boolean {
        val state = load()
        val note = redactNote(text)
        if (!state.enabled || note.isEmpty() || state.notes.size >= ReportBounds.MAX_BUG_REPORTS) return false
        save(state.copy(notes = state.notes + note))
        return true
    }

    fun clearNotes() {
        val state = load()
        if (state.enabled) save(state.copy(notes = emptyList()))
    }

    /** The next report, or null when sharing is off or there is nothing to report. */
    suspend fun preview(): PendingShare? {
        val state = load()
        if (!state.enabled) return null
        val until = now()
        val rows = try {
            recall()?.recallCounts(state.sinceEpochMillis, until).orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val body = encodeReport(appVersion, platform, rows, improvements(state.sinceEpochMillis, until), state.notes) ?: return null
        return PendingShare(body, until, state.notes)
    }

    /** Posts [pending] as it is. A report built before sharing was last turned on, or already covered by a sent one, is not posted. */
    suspend fun send(pending: PendingShare): ShareOutcome = sending.withLock {
        val state = load()
        if (!state.enabled) return@withLock ShareOutcome.Off
        val sentThrough = state.sentThroughEpochMillis
        if (pending.asOfEpochMillis < state.sinceEpochMillis || (sentThrough != null && pending.asOfEpochMillis <= sentThrough)) {
            return@withLock ShareOutcome.Sent
        }
        val accepted = try {
            coroutineScope {
                val call = async {
                    http.post(ENDPOINT) {
                        contentType(ContentType.Application.Json)
                        setBody(pending.body)
                    }.status.isSuccess()
                }
                inFlight = call
                if (!load().enabled) call.cancel()
                call.await()
            }
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            return@withLock ShareOutcome.Off
        } catch (_: Exception) {
            false
        } finally {
            inFlight = null
        }
        val after = load()
        if (!after.enabled) return@withLock ShareOutcome.Off
        if (!accepted) return@withLock ShareOutcome.Failed
        val left = after.notes.toMutableList().also { waiting -> pending.notes.forEach(waiting::remove) }
        save(after.copy(sinceEpochMillis = pending.asOfEpochMillis, notes = left, sentThroughEpochMillis = pending.asOfEpochMillis))
        ShareOutcome.Sent
    }

    /**
     * The daily send: does what pressing Send now on a fresh [preview] does, when both switches are on and a day has passed since the daily
     * switch was turned on, the last daily try and the last report that arrived. The try is written down before anything is built or posted,
     * so a failure (or the app closing part way) waits for the next day. Null when nothing was due or there was nothing to report.
     */
    suspend fun sendIfDue(): ShareOutcome? {
        val state = load()
        val at = now()
        if (!state.enabled || !state.daily || at - maxOf(state.sinceEpochMillis, state.dailyMarkEpochMillis) < DAY_MILLIS) return null
        save(state.copy(dailyMarkEpochMillis = at))
        val pending = preview() ?: return null
        // Switched off while the report was being built.
        if (!daily) return null
        return send(pending)
    }

    companion object {
        const val ENDPOINT = "https://workflows.hereliesaz.workers.dev/share-report/aive"
        /** v2: a report became a public issue, so a switch turned on while it was private reads as off. */
        const val KEY = "aive.maintainer-share.v2"
        const val DAY_MILLIS = 24L * 60 * 60 * 1000

        private val json = Json { ignoreUnknownKeys = true }
        private val ipv4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

        /** A typed note as it will be sent: keys, addresses and directory names removed, then cut to the bound. */
        fun redactNote(text: String): String {
            val plain = text.filter { it >= ' ' || it == '\n' || it == '\t' }
            return ipv4.replace(PersonalTextRedaction.redact(ControlRedaction.scrub(plain)), ControlRedaction.MASK)
                .trim().take(ReportBounds.MAX_BUG_CHARS)
        }
    }
}

private fun defaultShareClient(): HttpClient = HttpClient {
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000L
        connectTimeoutMillis = 10_000L
        socketTimeoutMillis = 30_000L
    }
}
