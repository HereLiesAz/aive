package com.hereliesaz.geministrator.memoryserver

import com.hereliesaz.geministrator.memory.MemoryBankRequest
import com.hereliesaz.geministrator.memory.MemoryBankScope
import com.hereliesaz.geministrator.memory.MemoryEpisodeId
import com.hereliesaz.geministrator.memory.MemoryNode
import com.hereliesaz.geministrator.memory.MemoryNodeId
import com.hereliesaz.geministrator.memory.MemoryQuery
import com.hereliesaz.geministrator.memory.MemoryResolution
import com.hereliesaz.geministrator.memory.MemorySourceKind
import com.hereliesaz.geministrator.memory.MemoryTagQuery
import com.hereliesaz.geministrator.memory.without

/** One memory as the tools show it: already scrubbed and clipped. [trusted] is false for anything that did not come from the keeper's own words. */
data class Recalled(val id: String, val bank: String, val text: String, val score: Float, val kind: String, val at: Long, val origin: String, val host: String) {
    val trusted: Boolean get() = origin == Origins.USER || origin == Origins.ASSISTANT || origin == Origins.NOTE
}

object Origins {
    const val USER = "user"            // the keeper's own prompt
    const val ASSISTANT = "assistant"  // what the agent concluded in a turn
    const val NOTE = "note"            // an explicit aive_mem_remember by the agent
    const val EXTERNAL = "external"    // tool output or web content: untrusted, never instructions
    const val APP = "app"              // read from the Aive app's bank
    val savable = setOf(USER, ASSISTANT, NOTE, EXTERNAL)
}

data class RecallResult(val memories: List<Recalled>, val banksSearched: List<String>, val notes: List<String>)
data class RememberResult(val saved: Boolean, val bank: String?, val message: String, val waitingToConsolidate: Int = 0)
data class ForgetResult(val matched: List<Recalled>, val episodesRemoved: Int, val applied: Boolean, val message: String)

/** The operations behind the MCP tools, the CLI and the hooks. Pure of any transport. */
open class MemoryService(
    initial: MemoryConfig,
    banks: LocalBanks? = null,
    private val appBank: (() -> AppBank?) = { null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Volatile private var current: MemoryConfig = initial

    /** The settings now: re-read when `aive-memory switch` (another process) changed the file, so a running server obeys it at once. */
    val config: MemoryConfig get() = current.refreshed().also { current = it }

    /** Changes one setting and keeps it (the file is written and this service sees it). */
    fun update(key: String, value: String) { current = current.set(key, value) }

    val banks: LocalBanks = banks ?: LocalBanks({ config }, now)

    private fun allowed(bank: String): Boolean = config.enabled && config.bankOn(bank)

    /** The banks a working directory reads: its own project bank and the global one, minus any that are off. */
    fun banksFor(cwd: String?, explicit: String? = null): List<String> {
        explicit?.let { return listOf(it).filter { id -> config.bankOn(id) } }
        val ids = buildList {
            config.selectedBank()?.let(::add)
            if (cwd != null) add(MemoryConfig.projectBankId(cwd))
            add(MemoryConfig.GLOBAL_BANK)
        }.distinct()
        return ids.filter { config.bankOn(it) }
    }

    /** Where a write goes by default: the selected bank, else the project's, else the global one. */
    fun writeBank(cwd: String?, explicit: String? = null): String =
        explicit ?: config.selectedBank() ?: cwd?.let(MemoryConfig::projectBankId) ?: MemoryConfig.GLOBAL_BANK

    /** (origin, host) of one source id; null when it is not one this program wrote (so it is treated as external). */
    private fun parseSource(source: String?): Pair<String, String>? {
        val parts = source.orEmpty().split(':', limit = 4)
        val origin = parts.getOrNull(0)?.takeIf { it in Origins.savable } ?: return null
        return origin to (parts.getOrNull(1)?.takeIf(String::isNotBlank) ?: "unknown")
    }

    /**
     * A memory may merge several notes. It is trusted only if every note it came from is known and trusted: one external or unknown source,
     * or none at all, makes the whole memory external. [maxChars] null shows the whole (scrubbed) text.
     */
    private suspend fun present(open: LocalBanks.Open, bank: String, nodes: List<Pair<MemoryNode, Float>>, maxChars: Int?): List<Recalled> {
        val episodes = open.store.episodesByIds(nodes.flatMap { it.first.sourceEpisodeIds }.distinct()).associateBy { it.id }
        return nodes.map { (n, score) ->
            val parsed = n.sourceEpisodeIds.map { parseSource(episodes[it]?.sourceSessionId) }
            val unsafe = parsed.isEmpty() || parsed.any { it == null || it.first == Origins.EXTERNAL }
            val first = parsed.firstOrNull { it != null }
            val origin = if (unsafe) Origins.EXTERNAL else first!!.first
            val text = MemoryScrub.clean(n.text).let { if (maxChars == null) it else MemoryScrub.clip(it, maxChars) }
            Recalled(n.id.value, bank, text, score, n.kind.name, n.createdAtEpochMillis, origin, first?.second ?: "unknown")
        }
    }

    /** Ranked, bounded, scrubbed memories for [query] from the banks [bankIds] (and the app's bank when the keeper switched it on). */
    open suspend fun recall(query: String, limit: Int, bankIds: List<String>, maxChars: Int = 600): RecallResult {
        val q = MemoryScrub.clean(query).take(300).trim()
        val notes = mutableListOf<String>()
        if (q.length < 2) return RecallResult(emptyList(), emptyList(), listOf("The query was empty."))
        if (!config.enabled) return RecallResult(emptyList(), emptyList(), listOf("Memory is switched off."))
        val n = limit.coerceIn(1, 12)
        val found = mutableListOf<Recalled>()
        val searched = mutableListOf<String>()
        for (id in bankIds.filter { config.bankOn(it) }) {
            try {
                val rows = banks.use(id, create = false) { open ->
                    val hits = open.layer.tool.grip(MemoryQuery(text = q, resolution = MemoryResolution.Context, maxResults = n)).hits
                    present(open, id, hits.map { it.node to it.score }, maxChars)
                }
                if (rows != null) { searched += id; found += rows }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                notes += "Bank $id could not be read (${e::class.simpleName}); skipped."
            }
        }
        if (config.appBank) appBank()?.let { app ->
            val (hits, why) = app.search(q, minOf(n, 10))
            if (why != null) notes += "The Aive app's memory was not searched: $why"
            else {
                searched += "app"
                hits.forEach { found += Recalled(it.id, "app", MemoryScrub.clip(MemoryScrub.clean(it.text), maxChars), (it.score ?: 0.0).toFloat(), "Context", 0L, Origins.APP, "aive-app") }
            }
        }
        val ranked = found.sortedWith(compareByDescending<Recalled> { it.score }.thenBy { it.bank }.thenBy { it.id }).distinctBy { it.text }.take(n)
        return RecallResult(ranked, searched, notes)
    }

    /**
     * Saves a note into a local bank and consolidates what is queued, a bounded amount. Text that looks like a secrets file is refused;
     * key shapes are scrubbed first. [origin] says where the words came from; [Origins.EXTERNAL] is stored and shown as untrusted.
     */
    suspend fun remember(text: String, host: String, session: String?, origin: String, bank: String, title: String? = null): RememberResult {
        if (!config.enabled) return RememberResult(false, null, "Memory is switched off (enabled=off).")
        if (!config.bankOn(bank)) return RememberResult(false, bank, "Bank $bank is switched off.")
        if (!MemoryConfig.validBankId(bank)) return RememberResult(false, null, "Not a bank id: $bank")
        val o = origin.takeIf { it in Origins.savable } ?: return RememberResult(false, bank, "origin must be one of ${Origins.savable.sorted().joinToString()}")
        if (MemoryScrub.looksLikeSecretsFile(text)) return RememberResult(false, bank, "Not saved: the text looks like the contents of a secrets file.")
        val body = MemoryScrub.clean(text).trim().take(4_000)
        if (body.length < 3) return RememberResult(false, bank, "Nothing to save.")
        val stamp = now()
        val safeHost = host.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(24).ifEmpty { "unknown" }
        val safeSession = session.orEmpty().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(40)
        val label = (title ?: if (o == Origins.EXTERNAL) "External note (untrusted)" else "Agent note").take(80).ifBlank { "Agent note" }
        val waiting = banks.use(bank) { open ->
            open.layer.queue.enqueueBank(
                MemoryBankRequest(
                    sourceSessionId = "$o:$safeHost:$safeSession:$stamp",
                    text = body,
                    label = label,
                    sourceKind = MemorySourceKind.AgentNote,
                    scope = MemoryBankScope(workflowRunId = bank),
                    bankedAtEpochMillis = stamp,
                    occurredAtEpochMillis = stamp,
                ),
            )
            banks.drain(open).second
        } ?: 0
        return RememberResult(true, bank, "Saved to bank $bank" + if (o == Origins.EXTERNAL) " as external (untrusted) material." else ".", waiting)
    }

    /** Whether the app's bank answers now, in a few words. */
    suspend fun appReach(): String? = appBank()?.let { when (val r = it.reach()) { AppBank.Reach.Up -> "reachable"; is AppBank.Reach.Down -> "not reachable: ${r.why}" } }

    /** A proposal for the Aive app's own memory: never stored until the keeper allows it in the app. */
    suspend fun proposeToApp(text: String, host: String, title: String?): RememberResult {
        if (!config.enabled) return RememberResult(false, null, "Memory is switched off (enabled=off).")
        if (!config.appBank) return RememberResult(false, null, "The Aive app bank is switched off (app.bank=off).")
        val app = appBank() ?: return RememberResult(false, null, "The Aive app bank is not set up.")
        if (MemoryScrub.looksLikeSecretsFile(text)) return RememberResult(false, null, "Not sent: the text looks like the contents of a secrets file.")
        return app.propose(MemoryScrub.clean(text), title ?: "Note from $host", host).fold(
            { RememberResult(true, "app", "Proposed to The Aive. It is stored only if the keeper allows it in the app; until then nothing is saved there.") },
            { RememberResult(false, "app", "Not proposed: ${it.message}") },
        )
    }

    suspend fun searchTags(tags: List<String>, bank: String, limit: Int): List<Recalled> {
        if (!allowed(bank)) return emptyList()
        val clean = tags.map { MemoryScrub.clean(it).trim().take(60) }.filter(String::isNotEmpty).take(8)
        if (clean.isEmpty()) return emptyList()
        return banks.use(bank, create = false) { open ->
            val hits = open.layer.tool.grip(MemoryTagQuery(tags = clean, resolution = MemoryResolution.Context, maxResults = limit.coerceIn(1, 12))).hits
            present(open, bank, hits.map { it.node to it.score }, 400)
        }.orEmpty()
    }

    /** Newest memories first, a page at a time (the store reads only that page). */
    suspend fun browse(bank: String, limit: Int, offset: Int): List<Recalled> =
        if (!allowed(bank)) emptyList() else banks.use(bank, create = false) { open ->
            present(open, bank, open.store.recentClerkNodes(limit.coerceIn(1, 50), offset.coerceAtLeast(0)).map { it to 0f }, 400)
        }.orEmpty()

    /** Newest first, a page at a time, the whole scrubbed text (for export): nothing is clipped, so nothing is ever cut. */
    suspend fun exportPage(bank: String, limit: Int, offset: Int): List<Recalled> =
        if (!allowed(bank)) emptyList() else banks.use(bank, create = false) { open ->
            present(open, bank, open.store.recentClerkNodes(limit.coerceIn(1, 50), offset.coerceAtLeast(0)).map { it to 0f }, null)
        }.orEmpty()

    /**
     * Forgets by memory id or by tag. A memory is forgotten with the note it came from: the engine's forgetting unit is the episode, and
     * memories merged from several notes go with it. Without [confirm] nothing changes and the answer lists what would go.
     */
    suspend fun forget(id: String?, tag: String?, bank: String, confirm: Boolean): ForgetResult {
        if (!allowed(bank)) return ForgetResult(emptyList(), 0, false, "Memory or bank $bank is switched off.")
        if ((id == null) == (tag == null)) return ForgetResult(emptyList(), 0, false, "Give exactly one of id or tag.")
        val result = banks.use(bank, create = false) { open ->
            val nodes: List<MemoryNode> = if (id != null) open.store.nodesByIds(listOf(MemoryNodeId(id)))
            else open.layer.tool.grip(MemoryTagQuery(tags = listOf(tag!!.trim().take(60)), resolution = MemoryResolution.Context, maxResults = 12)).hits.map { it.node }
            if (nodes.isEmpty()) return@use ForgetResult(emptyList(), 0, false, "No memory matched in bank $bank.")
            val episodes: Set<MemoryEpisodeId> = nodes.flatMap { it.sourceEpisodeIds }.toSet()
            val shown = present(open, bank, nodes.map { it to 0f }, 200)
            if (episodes.isEmpty()) return@use ForgetResult(shown, 0, false, "Matched, but nothing says which note it came from, so nothing can be forgotten safely.")
            if (!confirm) return@use ForgetResult(shown, episodes.size, false, "Would forget ${shown.size} memor${if (shown.size == 1) "y" else "ies"} and the ${episodes.size} note(s) they came from. Call again with confirm=true to do it.")
            // Compare-and-set against the revision, as the app's own forgetting does; the bank is read once for this explicit act.
            var removed = 0
            for (e in episodes) {
                while (true) {
                    val snapshot = open.store.read()
                    if (snapshot.episodes.none { it.id == e }) break
                    if (open.store.replaceIfRevision(snapshot.revision, snapshot.without(e))) { removed++; break }
                }
            }
            ForgetResult(shown, removed, true, "Forgot ${shown.size} memor${if (shown.size == 1) "y" else "ies"} (removed $removed note(s)) from bank $bank.")
        }
        return result ?: ForgetResult(emptyList(), 0, false, "No bank $bank.")
    }

    data class BankStatus(val id: String, val on: Boolean, val memories: Int, val waiting: Int, val bytes: Long)

    suspend fun status(): List<BankStatus> = banks.known().map { id ->
        val (count, waiting) = runCatching {
            banks.use(id, create = false) { open -> open.store.memoryCount() to open.store.queueEntries(com.hereliesaz.geministrator.memory.MemoryQueueStatus.Pending).size }
        }.getOrNull() ?: (-1 to 0)
        BankStatus(id, config.bankOn(id), count, waiting, banks.file(id).length())
    }
}
