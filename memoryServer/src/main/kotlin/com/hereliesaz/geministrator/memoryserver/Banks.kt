package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.mcpbridge.ControlTransport
import com.hereliesaz.geministrator.mcpbridge.ControlUnreachable
import com.hereliesaz.geministrator.memory.AgentMemoryLayer
import com.hereliesaz.geministrator.memory.ClosableMemoryStore
import com.hereliesaz.geministrator.memory.LineageMemoryStore
import com.hereliesaz.geministrator.memory.MemoryConsolidationResult
import com.hereliesaz.geministrator.memory.MemoryQueueStatus
import com.hereliesaz.geministrator.memory.ProgrammaticMemoryClerks
import com.hereliesaz.geministrator.memory.memoryBankFileStem
import com.hereliesaz.geministrator.memory.memoryWorkflowOf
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
 * The memory banks, laid out as docs/Memory-layer.md says: one bank per workflow run, a session outside any workflow its own root
 * (`session:<id>`, `memoryWorkflowOf`), one SQLite file per bank named by `memoryBankFileStem` under `<home>/banks` (the app's own
 * `~/.aive/memory/banks` by default). The shared engine runs each: graph, BM25 and built-in vector recall, tags, consolidation with the
 * deterministic clerks only (no model call, nothing downloaded).
 *
 * A bank is opened for one operation and closed again, never held, under an exclusive file lock: the server and the hooks are separate
 * processes, and the store's cache assumes one writer.
 */
class LocalBanks(
    private val configOf: () -> MemoryConfig,
    private val now: () -> Long = System::currentTimeMillis,
    /** Which banks exist, as the app enumerates them (`MemoryBanks.known()`): the app's own settings-backed registry in a real run. */
    private val registry: com.hereliesaz.geministrator.memory.MemoryBankRegistry = com.hereliesaz.geministrator.memory.InMemoryMemoryBankRegistry(),
    /** The workflow DAG and project membership, as the app records them (`MemoryLineage`). */
    private val lineage: com.hereliesaz.geministrator.memory.MemoryLineage = com.hereliesaz.geministrator.memory.MemoryLineage(),
) {
    constructor(config: MemoryConfig, now: () -> Long = System::currentTimeMillis) : this({ config }, now)

    private val config: MemoryConfig get() = configOf()
    private val lock = Mutex()

    companion object { const val LOCK_WAIT_MS = 6_000L }

    /** The bank of a session outside any workflow: its own root workflow (`session:<id>`). The id must be a plain token. */
    fun stemOfSession(sessionId: String): String {
        require(MemoryConfig.validSessionId(sessionId)) { "Not a session id" }
        return memoryBankFileStem(workflowOfSession(sessionId))
    }

    fun workflowOfSession(sessionId: String): String {
        require(MemoryConfig.validSessionId(sessionId)) { "Not a session id" }
        return memoryWorkflowOf(null, null, sessionId)
    }

    /**
     * Registers the run, its project and its repository the way the app does: each in the bank registry (so the app's `MemoryBanks.known()`
     * lists them) and in the lineage (a run continues its project, a project its repository; add-only). Done under a lock shared by every
     * process, because the registry and the lineage are one settings store.
     */
    suspend fun register(chain: Chain) {
        MemoryConfig.privateDir(config.home)
        val channel = java.nio.channels.FileChannel.open(File(config.home, "registry.lock").toPath(), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)
        try {
            val deadline = now() + LOCK_WAIT_MS
            var held: java.nio.channels.FileLock? = null
            while (held == null) {
                held = try { channel.tryLock() } catch (_: java.nio.channels.OverlappingFileLockException) { null }
                if (held == null) { if (now() >= deadline) throw BankBusy("The bank registry is in use by another process."); kotlinx.coroutines.delay(25) }
            }
            try {
                val projectId = chain.project?.removePrefix(RepoIdentity.PROJECT_PREFIX)
                chain.workflows.forEach { registry.add(it) }
                lineage.registerWorkflow(chain.run, projectId, listOfNotNull(chain.project ?: chain.repository), now())
                chain.project?.let { lineage.registerWorkflow(it, projectId, listOfNotNull(chain.repository), now()) }
                chain.repository?.let { lineage.registerWorkflow(it, null, emptyList(), now()) }
            } finally { runCatching { held.release() } }
        } finally { runCatching { channel.close() } }
    }

    /**
     * Consolidates queued notes in a few banks per call, fairly: [first] (the caller's own line) and then banks in stem order from a cursor
     * kept in the folder, which moves on each call, so no bank with pending work waits for ever behind newer ones.
     */
    suspend fun drainFairly(first: List<String>, maxBanks: Int = 4, budgetMs: Long = 800) {
        val deadline = now() + budgetMs
        val all = config.banksDir.listFiles { f -> f.isFile && f.name.endsWith(".db") }.orEmpty().map { it.name.removeSuffix(".db") }.filter(MemoryConfig::validBankId).sorted()
        val cursorFile = File(config.home, "drain.cursor")
        val start = runCatching { cursorFile.readText().trim() }.getOrDefault("")
        val rotated = all.filter { it > start } + all.filter { it <= start }
        val order = (first.filter { it in all } + rotated).distinct().take(maxBanks)
        var last: String? = null
        for (stem in order) {
            if (now() >= deadline) break
            runCatching { use(stem, create = false) { open -> if (open.store.queueEntries(MemoryQueueStatus.Pending).isNotEmpty()) drain(open, maxPackets = 6, budgetMs = 300) } }
            if (stem !in first) last = stem
        }
        last?.let { runCatching { MemoryConfig.privateDir(config.home); MemoryConfig.privateWrite(cursorFile, it) } }
    }

    /** The bank file stem of a workflow id of any kind (`session:`, `project:`, `repository:`). */
    fun stemOf(workflowId: String): String = memoryBankFileStem(workflowId)

    fun file(stem: String): File {
        require(MemoryConfig.validBankId(stem)) { "Not a bank id: $stem" }
        return File(config.banksDir, "$stem.db")
    }

    /** Every bank that has a file, the most recently written first. */
    fun known(): List<String> = config.banksDir.listFiles { f -> f.isFile && f.name.endsWith(".db") }.orEmpty()
        .sortedByDescending { it.lastModified() }.map { it.name.removeSuffix(".db") }.filter(MemoryConfig::validBankId)

    class Open(val store: ClosableMemoryStore, val layer: AgentMemoryLayer, val view: com.hereliesaz.geministrator.memory.MemoryStore = store)

    /**
     * Holds an exclusive lock on the bank's own lock file for the whole of [block], so two processes never use one bank at once. Waits up to
     * [LOCK_WAIT_MS], politely (cancellable), then gives up with [BankBusy], which a hook turns into `{}`.
     */
    private suspend fun <T> exclusive(stem: String, block: suspend () -> T): T {
        require(MemoryConfig.validBankId(stem)) { "Not a bank id: $stem" }
        MemoryConfig.privateDir(config.home)
        MemoryConfig.privateDir(config.banksDir)
        val channel = java.nio.channels.FileChannel.open(File(config.banksDir, "$stem.lock").toPath(), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)
        try {
            val deadline = now() + LOCK_WAIT_MS
            var held: java.nio.channels.FileLock? = null
            while (held == null) {
                held = try { channel.tryLock() } catch (_: java.nio.channels.OverlappingFileLockException) { null }
                if (held == null) {
                    if (now() >= deadline) throw BankBusy("Bank $stem is in use by another process.")
                    kotlinx.coroutines.delay(25)
                }
            }
            try { return block() } finally { runCatching { held.release() } }
        } finally {
            runCatching { channel.close() }
        }
    }

    /** Opens [stem] (creating it when [create]), runs [block], closes it. Null when the bank has no file and [create] is false. */
    suspend fun <T> use(stem: String, create: Boolean = true, block: suspend (Open) -> T): T? {
        require(MemoryConfig.validBankId(stem)) { "Not a bank id: $stem" }
        return lock.withLock { exclusive(stem) {
            if (!create && !file(stem).exists()) return@exclusive null
            val store = desktopSqlMemoryStore(file(stem), allowExternalReferences = true)
            try {
                val layer = AgentMemoryLayer.createWithMicroAgents(store, ProgrammaticMemoryClerks.all(now), subgraphRecall = true)
                block(Open(store, layer))
            } finally {
                runCatching { store.close() }
            }
        } }
    }

    /**
     * Opens the banks of a heredity line (the run's own first, then its ancestors, nearest first), each under its lock (taken in stem order,
     * so two callers never wait on each other), and hands [block] a layer whose recall reads through all of them with the engine's own
     * `LineageMemoryStore`. A bank with no file or switched off is left out; null when none is left.
     */
    suspend fun <T> useLine(workflows: List<String>, block: suspend (Open) -> T): T? {
        val present = workflows.map { it to memoryBankFileStem(it) }.filter { (_, stem) -> file(stem).exists() && config.bankOn(stem) }
        if (present.isEmpty()) return null
        return lock.withLock {
            val opened = linkedMapOf<String, ClosableMemoryStore>()
            suspend fun go(rest: List<Pair<String, String>>): T {
                if (rest.isEmpty()) {
                    val stores = present.map { opened.getValue(it.second) }
                    val own = stores.first()
                    val view = LineageMemoryStore(present.first().first, own) { stores.drop(1) }
                    return block(Open(own, AgentMemoryLayer.createWithMicroAgents(own, ProgrammaticMemoryClerks.all(now), recallStore = view, subgraphRecall = true), view))
                }
                val stem = rest.first().second
                return exclusive(stem) {
                    opened[stem] = desktopSqlMemoryStore(file(stem), allowExternalReferences = true)
                    try { go(rest.drop(1)) } finally { runCatching { opened.remove(stem)?.close() } }
                }
            }
            go(present.sortedBy { it.second })
        }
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

    /**
     * The app's project whose linked repository is [ownerName] (`owner/name`): `project:<ProjectId>`, from `GET /repositories` (the route behind
     * `aive_repositories_list`; an entry's id is its project's id). Null when the app is not running, answers late or has no such project.
     */
    suspend fun projectOf(ownerName: String): String? {
        val reply = try { call("GET", "/repositories", null) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return null }
        if (reply.status !in 200..299) return null
        val root = runCatching { Json.parseToJsonElement(reply.body) }.getOrNull() ?: return null
        val body = (root as? JsonObject)?.let { (it["result"] as? JsonObject) ?: it } ?: root
        val rows: List<JsonObject> = when (body) {
            is JsonArray -> body.mapNotNull { it as? JsonObject }
            is JsonObject -> body.values.filterIsInstance<JsonArray>().firstOrNull()?.mapNotNull { it as? JsonObject }.orEmpty()
            else -> emptyList()
        }
        val id = rows.firstOrNull { (it["name"] as? JsonPrimitive)?.contentOrNull.equals(ownerName, ignoreCase = true) }?.get("id")?.let { (it as? JsonPrimitive)?.contentOrNull }
        return id?.takeIf { MemoryConfig.validSessionId(it) }?.let { RepoIdentity.PROJECT_PREFIX + it }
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
