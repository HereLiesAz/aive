package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.DesktopDistributedComputeCredentialStore
import com.hereliesaz.geministrator.remote.RelayProtocol
import com.hereliesaz.geministrator.remote.RemoteRelayPairing
import com.hereliesaz.geministrator.remote.deleteRelayRoom
import com.hereliesaz.geministrator.remote.normalizeRelayUrl
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The devices of this engine as `aive-cli` keeps them: whether a paired app may reach it through the relay, and the compute pool it is
 * in. Kept in `devices.json` under the engine's directory, the pool settings under the names of the environment's variables, which still
 * win over it. The pairing and the pool token are secrets and are in the system store. Changed only down the keeper's line
 * ([OwnedKeeper]); what is changed is taken up when the engine next starts.
 */
internal class HeadlessDevices(
    private val directory: File,
    private val env: Map<String, String> = System.getenv(),
    private val pairings: () -> RelayPairingStore = { SystemRelayPairingStore(directory) },
    private val tokens: () -> DesktopDistributedComputeCredentialStore = {
        DesktopDistributedComputeCredentialStore(
            account = "relay-token-headless",
            windowsFileName = "distributed-compute-headless-relay-token.dpapi",
            readEnvironment = false,
        )
    },
    private val deleteRoom: suspend (RemoteRelayPairing) -> Unit = { old -> HttpClient(CIO).use { deleteRelayRoom(it, old) } },
) {
    /** Read fresh: another `aive-cli` may have changed it before this engine started. */
    private fun kept() = FileSettings(File(directory, FILE), readOnly = false)

    val remoteOn: Boolean get() = HeadlessRelaySettings.enabled(env) || kept().getStringOrNull(REMOTE) == ON

    /** The pool kept here, or null when there is none. Refuses a half-given or unsafe one, as the environment's is refused. */
    fun storedPool(): HeadlessPoolSettings? = keptPool().takeIf { it.isNotEmpty() }?.let { HeadlessPoolSettings.fromEnvironment(it + (POOL_ON to "1")) }

    fun poolToken(): String? = tokens().readToken()

    private fun keptPool(): Map<String, String> {
        val kept = kept()
        return POOL_KEYS.mapNotNull { key -> kept.getStringOrNull(key)?.let { key to it } }.toMap()
    }

    /** What the terminal shows. The pairing code is in it: this goes only down the keeper's line. */
    fun view(pool: HeadlessPoolMember?, trouble: String?): JsonObject {
        val on = remoteOn
        val pairing = if (on) runCatching { pairings().read() }.getOrNull() else null
        val fromEnvironment = env[POOL_ON]?.trim() == "1"
        val values = if (fromEnvironment) env else keptPool()
        return buildJsonObject {
            put(
                "remote",
                buildJsonObject {
                    put("on", on)
                    pairing?.let {
                        put("code", it.code)
                        put("relay", it.relay)
                    }
                    if (HeadlessRelaySettings.enabled(env)) put("fromEnvironment", true)
                },
            )
            if (values[RELAY] != null) {
                put(
                    "pool",
                    buildJsonObject {
                        put("relay", values[RELAY])
                        put("pool", values[POOL])
                        put("name", values[NAME].orEmpty())
                        put("share", values[SHARE]?.trim() == "1")
                        pool?.let {
                            put("nodeId", it.configuration.nodeId)
                            put("ownCode", it.session.ownPairingCode)
                            it.notice?.let { notice -> put("notice", notice) }
                        }
                        trouble?.let { put("trouble", it) }
                        if (fromEnvironment) put("fromEnvironment", true)
                    },
                )
                put(
                    "paired",
                    buildJsonArray {
                        paired(values).forEach { (node, code) ->
                            add(
                                buildJsonObject {
                                    put("node", node)
                                    put("code", code)
                                },
                            )
                        }
                    },
                )
            }
        }
    }

    private fun paired(values: Map<String, String>): Map<String, String> = values[PAIRED].orEmpty()
        .split(',').map(String::trim).filter(String::isNotEmpty)
        .associate { it.substringBeforeLast('=') to it.substringAfterLast('=') }

    private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()

    private fun JsonObject.flag(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

    /**
     * Makes the one change [named] asks and says what it was. [running] is the pool this engine is in now: one left or unpaired is
     * closed at once, so nothing more goes to a device no longer trusted.
     */
    suspend fun change(named: JsonObject, running: HeadlessPoolMember?): String {
        val remote = named.flag("remote")
        val pool = named["pool"] as? JsonObject
        val pair = named["pair"] as? JsonObject
        val unpair = named.text("unpair")
        return when {
            remote == true -> {
                HeadlessRelayHost.pairingFor(pairings(), HeadlessRelaySettings.relay(env))
                kept().putString(REMOTE, ON)
                "Remote access is on."
            }
            remote == false -> {
                require(!HeadlessRelaySettings.enabled(env)) { "AIVE_REMOTE_ACCESS switches it on here; start without it." }
                kept().remove(REMOTE)
                val store = pairings()
                val old = runCatching { store.read() }.getOrNull()
                store.clear()
                old?.let { deleteRoom(it) }
                "Remote access is off; the code no longer works."
            }
            named.flag("newCode") == true -> {
                val store = pairings()
                val old = store.read()
                store.write(
                    RemoteRelayPairing.generate(
                        HeadlessRelaySettings.relay(env) ?: old?.relay ?: normalizeRelayUrl(RelayProtocol.DEFAULT_RELAY_URL),
                    ),
                )
                old?.let { deleteRoom(it) }
                "A new code is made; the old one no longer works."
            }
            pool != null -> joined(pool)
            named.flag("leave") == true -> {
                ownPool()
                running?.close()
                val kept = kept()
                POOL_KEYS.forEach(kept::remove)
                tokens().clear()
                "Left the pool."
            }
            pair != null -> {
                ownPool()
                val node = pair.text("node")
                val code = pair.text("code").uppercase()
                require(node.isNotEmpty() && code.isNotEmpty() && ',' !in node && ',' !in code && '=' !in code) {
                    "It needs the other device's node id and pairing code."
                }
                keep(keptPool() + (PAIRED to join(paired(keptPool()) + (node to code))))
                "Paired."
            }
            unpair.isNotEmpty() -> {
                ownPool()
                val left = paired(keptPool())
                require(unpair in left) { "There is no such paired device." }
                running?.close()
                keep(keptPool() + (PAIRED to join(left - unpair)))
                "Unpaired."
            }
            else -> throw IllegalArgumentException("Nothing was asked for.")
        }
    }

    private fun join(nodes: Map<String, String>): String = nodes.entries.joinToString(",") { "${it.key}=${it.value}" }

    /** Only a pool kept here is changed here. */
    private fun ownPool() {
        require(env[POOL_ON]?.trim() != "1") { "The environment sets this engine's pool; change it there." }
        require(keptPool().isNotEmpty()) { "Join a pool first." }
    }

    private fun joined(named: JsonObject): String {
        require(env[POOL_ON]?.trim() != "1") { "The environment sets this engine's pool; change it there." }
        val values = keptPool() + mapOf(
            RELAY to named.text("relay"),
            POOL to named.text("pool"),
            NAME to named.text("name"),
            SHARE to if (named.flag("share") == true) "1" else "0",
            INVITE to named.text("invite"),
        )
        // Refused here rather than at the next start.
        HeadlessPoolSettings.fromEnvironment(values + (POOL_ON to "1"))
        val token = named.text("token")
        val store = tokens()
        if (token.isNotEmpty()) {
            store.writeToken(token)
            check(store.notice == null) { "No system store can keep the pool token here. Set AIVE_RELAY_TOKEN instead." }
        } else {
            check(store.readToken() != null || DesktopDistributedComputeCredentialStore().readToken() != null) { "It needs the pool token." }
        }
        keep(values)
        return "Saved."
    }

    private fun keep(values: Map<String, String>) {
        val kept = kept()
        POOL_KEYS.forEach { key -> values[key]?.takeIf(String::isNotEmpty)?.let { kept.putString(key, it) } ?: kept.remove(key) }
    }

    private companion object {
        const val FILE = "devices.json"
        const val REMOTE = "remote"
        const val ON = "on"
        const val POOL_ON = "AIVE_COMPUTE"
        const val RELAY = "AIVE_COMPUTE_RELAY_URL"
        const val POOL = "AIVE_COMPUTE_POOL"
        const val NAME = "AIVE_COMPUTE_DEVICE_NAME"
        const val SHARE = "AIVE_COMPUTE_SHARE"
        const val INVITE = "AIVE_COMPUTE_INVITE"
        const val PAIRED = "AIVE_COMPUTE_PAIRED_NODES"
        val POOL_KEYS = listOf(RELAY, POOL, NAME, SHARE, INVITE, PAIRED)
    }
}
