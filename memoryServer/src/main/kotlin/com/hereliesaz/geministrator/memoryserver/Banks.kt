package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.mcpbridge.ControlTransport
import com.hereliesaz.geministrator.mcpbridge.ControlUnreachable
import com.hereliesaz.geministrator.memory.AgentMemoryLayer
import com.hereliesaz.geministrator.memory.ClosableMemoryStore
import com.hereliesaz.geministrator.memory.MemoryConsolidationResult
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.ProgrammaticMemoryClerks
import com.hereliesaz.geministrator.memory.desktopSqlMemoryStore
import kotlinx.coroutines.future.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.net.URLEncoder

/**
 * The keeper's own memory banks: one SQLite file per bank under `<home>/banks`, each run by the shared memory engine (graph, BM25 and
 * built-in vector recall, tags, consolidation) with the deterministic clerks only: no model is called and nothing is downloaded.
 *
 * A bank is opened for one operation and closed again, never held. The server and the hooks are separate processes that share the files,
 * and the store's cached snapshot assumes no other writer, so nothing is cached across calls.
 */
class LocalBanks(private val configOf: () -> MemoryConfig, private val now: () -> Long = System::currentTimeMillis) {
    constructor(config: MemoryConfig, now: () -> Long = System::currentTimeMillis) : this({ config }, now)

    private val config: MemoryConfig get() = configOf()
    private val lock = Mutex()

    companion object { const val LOCK_WAIT_MS = 6_000L }

    fun file(id: String): File = File(config.banksDir, "$id.db")

    /** Every bank that has a file. */
    fun known(): List<String> = config.banksDir.listFiles { f -> f.isFile && f.name.endsWith(".db") }.orEmpty().map { it.name.removeSuffix(".db") }.filter(MemoryConfig::validBankId).sorted()

    class Open(val store: ClosableMemoryStore, val layer: AgentMemoryLayer)

    /**
     * Holds an exclusive lock on the bank's own lock file for the whole of [block], so two processes (a hook and the server, or two
     * hosts) never use one bank at once: the store's cache and compare-and-set assume a single writer. Waits up to [LOCK_WAIT_MS], politely
     * (cancellable), then gives up with [BankBusy], which a hook turns into `{}`.
     */
    private suspend fun <T> exclusive(id: String, block: suspend () -> T): T {
        config.banksDir.mkdirs()
        val channel = java.nio.channels.FileChannel.open(File(config.banksDir, "$id.lock").toPath(), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)
        try {
            val deadline = now() + LOCK_WAIT_MS
            var held: java.nio.channels.FileLock? = null
            while (held == null) {
                held = try { channel.tryLock() } catch (_: java.nio.channels.OverlappingFileLockException) { null }
                if (held == null) {
                    if (now() >= deadline) throw BankBusy("Bank $id is in use by another process.")
                    kotlinx.coroutines.delay(25)
                }
            }
            try { return block() } finally { runCatching { held.release() } }
        } finally {
            runCatching { channel.close() }
        }
    }

    /** Opens [id] (creating it when [create]), runs [block], closes it. Null when the bank has no file and [create] is false. */
    suspend fun <T> use(id: String, create: Boolean = true, block: suspend (Open) -> T): T? {
        require(MemoryConfig.validBankId(id)) { "Not a bank id: $id" }
        return lock.withLock { exclusive(id) {
            if (!create && !file(id).exists()) return@exclusive null
            val store = desktopSqlMemoryStore(file(id))
            try {
                val layer = AgentMemoryLayer.createWithMicroAgents(store, ProgrammaticMemoryClerks.all(now), subgraphRecall = true)
                block(Open(store, layer))
            } finally {
                runCatching { store.close() }
            }
        } }
    }

    /** Consolidates queued notes, a packet at a time, stopping at [maxPackets] or [budgetMs]. Returns (packets done, notes still waiting). */
    suspend fun drain(open: Open, maxPackets: Int = 24, budgetMs: Long = 1_500): Pair<Int, Int> {
        val deadline = now() + budgetMs
        var done = 0
        while (done < maxPackets && now() < deadline) {
            val result = open.layer.consolidatePacket(now())
            if (result is MemoryConsolidationResult.Idle || result is MemoryConsolidationResult.Failed || result is MemoryConsolidationResult.Declined) break
            done++
        }
        val waiting = open.store.queueEntries(MemoryQueueStatus.Pending).size
        return done to waiting
    }

    /** The idle pass: the associators and pair summaries, bounded by [budgetMs]; it stops early when the time is up. */
    suspend fun maintain(open: Open, budgetMs: Long = 2_000) {
        val deadline = now() + budgetMs
        open.layer.maintain(now()) { now() >= deadline }
    }

    /** Removes the bank's files. The bank is closed (it is never held). */
    suspend fun wipe(id: String): Boolean = lock.withLock {
        exclusive(id) {
            val f = file(id)
            listOf(f, File(f.path + "-wal"), File(f.path + "-shm"), File(f.path + "-journal")).fold(false) { any, x -> (x.exists() && x.delete()) || any }
        }
    }
}

class BankBusy(message: String) : RuntimeException(message)

/** What one memory from the Aive app's bank looks like once read. */
data class AppHit(val id: String, val text: String, val score: Double?)

/**
 * The running Aive app's memory as a second bank, through the control API's host-bridge routes (the same two `aive_memory_*` tools):
 * reads are `GET /memory/search`; a write is `POST /memory/proposals`, which waits for the keeper in the app and is stored only if allowed.
 * Loopback only (the transport refuses any other address). Nothing here is cached and nothing is retried.
 */
class AppBank(private val transport: ControlTransport, private val timeoutMs: Long = 1_200) {
    sealed interface Reach {
        data object Up : Reach
        data class Down(val why: String) : Reach
    }

    private class Timeout : RuntimeException("The Aive did not answer in time")

    /** The blocking call on its own daemon thread, cut off after [timeoutMs] whatever the transport's own timeout is. */
    private suspend fun call(method: String, path: String, body: String?): com.hereliesaz.geministrator.mcpbridge.ControlReply {
        val future = java.util.concurrent.CompletableFuture<com.hereliesaz.geministrator.mcpbridge.ControlReply>()
        Thread({ try { future.complete(transport.send(method, path, body)) } catch (e: Throwable) { future.completeExceptionally(e) } }, "aive-memory-app").apply { isDaemon = true }.start()
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { future.await() } ?: run { future.cancel(true); throw Timeout() }
    }

    suspend fun reach(): Reach = try {
        val reply = call("GET", "/status", null)
        if (reply.status in 200..299) Reach.Up else Reach.Down("The app answered ${reply.status}")
    } catch (e: ControlUnreachable) {
        Reach.Down(e.message ?: "The Aive is not running")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Timeout) {
        Reach.Down(e.message!!)
    } catch (e: Exception) {
        Reach.Down("The Aive could not be reached")
    }

    /** Hits, or an explanation: the app not running is a normal state, not an error. */
    suspend fun search(query: String, limit: Int): Pair<List<AppHit>, String?> {
        val reply = try {
            call("GET", "/memory/search?query=" + URLEncoder.encode(query.take(200), Charsets.UTF_8) + "&limit=" + limit.coerceIn(1, 10), null)
        } catch (e: ControlUnreachable) {
            return emptyList<AppHit>() to (e.message ?: "The Aive is not running")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Timeout) {
            return emptyList<AppHit>() to e.message
        } catch (e: Exception) {
            return emptyList<AppHit>() to "The Aive could not be reached"
        }
        if (reply.status !in 200..299) return emptyList<AppHit>() to appError(reply.body)
        val root = runCatching { Json.parseToJsonElement(reply.body) as JsonObject }.getOrNull() ?: return emptyList<AppHit>() to "The app's answer could not be read"
        val result = (root["result"] as? JsonObject) ?: root
        val rows = (result["results"] as? JsonArray).orEmpty()
        return rows.mapNotNull { it as? JsonObject }.mapNotNull { o ->
            val text = (o["text"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            AppHit((o["id"] as? JsonPrimitive)?.contentOrNull.orEmpty(), text, (o["score"] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull())
        }.take(limit) to null
    }

    /** Files a proposal; returns what the app said or why it could not. Never stored until the keeper allows it. */
    suspend fun propose(text: String, title: String, host: String): Result<String> {
        val body = buildJsonObject { put("text", text.take(4_000)); put("title", title.take(80)); put("host", host.take(60)) }.toString()
        return try {
            val reply = call("POST", "/memory/proposals", body)
            if (reply.status in 200..299) Result.success(reply.body.take(400)) else Result.failure(IllegalStateException(appError(reply.body)))
        } catch (e: ControlUnreachable) {
            Result.failure(IllegalStateException(e.message ?: "The Aive is not running"))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Timeout) {
            Result.failure(IllegalStateException(e.message))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("The Aive could not be reached"))
        }
    }

    private fun appError(body: String): String =
        runCatching { (((Json.parseToJsonElement(body) as JsonObject)["error"] as JsonObject)["message"] as JsonPrimitive).content }.getOrDefault("The app refused the request")
}
