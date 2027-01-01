package com.hereliesaz.geministrator

/**
 * Free keyless Sources start enabled (docs/Keepers-Room.md, Connections).
 *
 * These need neither a key nor an account ([ProviderCatalog.freeKeylessEntries]): the free gateways Kilo, LLM7, OVHcloud
 * and BlockRun, the AI Horde image generator, and, where the device has a browser view, Google AI Mode and the ChatGPT and
 * Perplexity guest chats. Remote A2A agents, store models, vendor CLIs and signed-in accounts are never in this set.
 * Ollama Cloud is not keyless (it needs an account key, and from 2026-11-09 credits for its larger models), so it is
 * never turned on here.
 *
 * Each Source is turned on once, ever: [KeylessDefaultsState.appliedIds] remembers which have had their
 * default, so a Source the keeper disconnects later is not turned back on at the next launch. One switch
 * ([KeylessDefaultsState.allOff]) keeps all of them off.
 */
data class KeylessDefaultsState(
    /** Source ids connected right now. */
    val connectedIds: Set<String>,
    /** Source ids that have already had their default applied (persisted). */
    val appliedIds: Set<String>,
    /** The keeper turned every keyless Source off (persisted). */
    val allOff: Boolean = false,
)

/** What to do at launch: connect [connect] (in this order) and then remember [applied]. */
data class KeylessDefaultsPlan(val connect: List<String>, val applied: Set<String>)

/** The free keyless Sources, text writers first and best limits first, then the image-only ones. */
internal fun keylessSources(catalog: List<ProviderCatalogEntry> = ProviderCatalog.freeKeylessEntries): List<ProviderCatalogEntry> =
    catalog.filter { it.keyOptional }.sortedWith(
        compareBy({ ProviderCatalog.isImageOnly(it.id) }, { ProviderCatalog.freeReliabilityRank(it.id) }),
    )

/**
 * Which keyless Sources to turn on now. A Source is turned on only if it has not had its default before and is
 * not already connected; either way it is then remembered. Nothing happens while the keeper has them all off.
 * Pure.
 */
fun defaultsToApply(
    state: KeylessDefaultsState,
    catalog: List<ProviderCatalogEntry> = ProviderCatalog.freeKeylessEntries,
): KeylessDefaultsPlan {
    if (state.allOff) return KeylessDefaultsPlan(emptyList(), state.appliedIds)
    val fresh = keylessSources(catalog).map { it.id }.filter { it !in state.appliedIds }
    return KeylessDefaultsPlan(
        connect = fresh.filter { it !in state.connectedIds },
        applied = state.appliedIds + fresh,
    )
}

/** Where the defaults are remembered: the app's durable UI state, which survives upgrades. */
object KeylessDefaults {
    private const val APPLIED_KEY = "sources.keyless.defaults-applied"
    private const val ALL_OFF_KEY = "sources.keyless.all-off"
    private const val WARNED_KEY = "sources.keyless.warned"

    internal var store: DurableUiStateStore = DurableUiState.store

    internal fun appliedIds(): Set<String> =
        store.getString(APPLIED_KEY)?.split(',')?.filter(String::isNotBlank)?.toSet().orEmpty()

    /** True when the keeper turned every keyless Source off. */
    fun allOff(): Boolean = store.getBoolean(ALL_OFF_KEY) == true

    fun setAllOff(off: Boolean) {
        store.putBoolean(ALL_OFF_KEY, off)
    }

    /** The keyless Sources whose warning (what they are sent leaves the device and may be logged) the keeper has read. */
    private fun warnedIds(): Set<String> =
        store.getString(WARNED_KEY)?.split(',')?.filter(String::isNotBlank)?.toSet().orEmpty()

    /** The keeper read the warning about [id]: it is not shown for that one again. */
    fun noteWarned(id: String) = store.putString(WARNED_KEY, (warnedIds() + id).sorted().joinToString(","))

    /** Of [ids], the keyless Sources whose warning is still to be read. */
    internal fun unwarned(ids: Collection<String>): List<String> {
        val keyless = keylessSources().map { it.id }.filter { it in ids }
        return if (keyless.isEmpty()) keyless else keyless - warnedIds()
    }

    /** The keyless Sources to connect at this launch ([connected] is what is connected now); then [commit] it. */
    fun pending(connected: Set<String>): KeylessDefaultsPlan =
        defaultsToApply(KeylessDefaultsState(connected, appliedIds(), allOff()))

    /** Remember [plan] after its Sources were connected, so they are not turned on again. */
    fun commit(plan: KeylessDefaultsPlan) {
        if (plan.applied != appliedIds()) store.putString(APPLIED_KEY, plan.applied.sorted().joinToString(","))
    }

    /**
     * Turn every keyless Source on, or off, through the app's own connect and disconnect: the one switch in
     * Connections. Turning on counts as applying every default, so a later disconnect sticks.
     */
    fun setAll(
        on: Boolean,
        connectedIds: Set<String>,
        connect: (String) -> Unit,
        disconnect: (String) -> Unit,
    ) {
        setAllOff(!on)
        val ids = keylessSources().map { it.id }
        if (on) {
            ids.filter { it !in connectedIds }.forEach(connect)
            commit(KeylessDefaultsPlan(emptyList(), appliedIds() + ids))
        } else {
            ids.filter { it in connectedIds }.forEach(disconnect)
        }
    }
}
