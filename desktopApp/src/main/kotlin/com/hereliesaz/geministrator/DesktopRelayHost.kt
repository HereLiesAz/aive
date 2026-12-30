package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.llm.TextGenerationApi
import com.hereliesaz.geministrator.remote.RelayHostLink
import com.hereliesaz.geministrator.remote.RelayProtocol
import com.hereliesaz.geministrator.remote.RemoteActions
import com.hereliesaz.geministrator.remote.RemoteBridge
import com.hereliesaz.geministrator.remote.RemoteRelayPairing
import com.hereliesaz.geministrator.remote.deleteRelayRoom
import com.hereliesaz.geministrator.remote.normalizeRelayUrl
import com.hereliesaz.geministrator.remote.queueRemoteLaunch
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import java.util.prefs.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the Keeper's room shows of the desktop's Remote access. [problem] is why it did not turn on, or what the keeper should know while it is on. */
internal data class DesktopRelayState(
    val enabled: Boolean = false,
    val relayUrl: String = RelayProtocol.DEFAULT_RELAY_URL,
    val pairingCode: String? = null,
    val status: String? = null,
    val problem: String? = null,
)

/** Where the desktop's relay pairing is kept: the system's secret store, replaced in tests. */
internal interface RelayPairingKeep {
    fun read(): StoredSecret

    /** Keeps [pairing]; returns what the keeper should know when it will not outlive this session, else null. */
    fun write(pairing: String): String?

    fun clear()
}

private class SystemRelayPairingKeep : RelayPairingKeep {
    // Its own account: `aive serve` on the same computer keeps another pairing, so the two never share a room.
    private val store = DesktopDistributedComputeCredentialStore(
        account = "remote-relay-desktop",
        windowsFileName = "remote-relay-desktop.dpapi",
        readEnvironment = false,
    )

    override fun read(): StoredSecret = store.readSecret()

    override fun write(pairing: String): String? {
        store.writeToken(pairing)
        return store.notice
    }

    override fun clear() = store.clear()
}

/**
 * Remote access of the desktop app (docs/Remote-API.md, "Relay"): the keeper's own IDEaz sends prompts, starts hives and watches them
 * through the encrypted relay, as with the Android app and `aive serve`. Off by default. It opens no port here; it dials out to the relay,
 * and only while the app runs. Launches wait in [bridge] for the app's runtime. Every change runs off the UI thread, in the order made,
 * because the pairing is in the system's secret store, which can take seconds to answer.
 */
internal class DesktopRelayHost(
    private val textApi: (providerId: String?, model: String?) -> TextGenerationApi?,
    private val keep: RelayPairingKeep = SystemRelayPairingKeep(),
    preferencesNode: () -> Preferences = { Preferences.userRoot().node(PREFERENCES_NODE) },
    /** Holds the link for one pairing until cancelled; replaced in tests. */
    private val holdLink: (suspend (RemoteRelayPairing, RemoteActions, RemoteBridge, (String) -> Unit) -> Unit)? = null,
    /** Deletes a pairing's room on the relay; replaced in tests. */
    private val deleteRoom: (suspend (RemoteRelayPairing) -> Unit)? = null,
) {
    private val preferences by lazy(preferencesNode)

    /** One lane, so changes start in the order they were made. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1) + loggingExceptionHandler("DesktopRelay"))
    private val changes = Mutex()
    private val clientDelegate = lazy { HttpClient(CIO) { install(WebSockets) } }
    private val client by clientDelegate
    private var link: Job? = null
    private val mutableState = MutableStateFlow(DesktopRelayState(relayUrl = storedRelayUrl()))

    val state: StateFlow<DesktopRelayState> = mutableState.asStateFlow()

    /** The launches waiting for the app's runtime, and what the paired app may watch of it. */
    val bridge = RemoteBridge(expiredMessage = "The launch waited over an hour, so it expired")

    private val actions = object : RemoteActions {
        override suspend fun prompt(prompt: String, providerId: String?, model: String?): String = withContext(Dispatchers.IO) {
            val api = textApi(providerId, model) ?: error("Aive provider ${providerId ?: "(default)"} is not linked")
            api.generate(prompt).text
        }

        override fun launchWorkflow(projectName: String?, objective: String?, repositoryUrl: String?): Long =
            queueRemoteLaunch(projectName, objective, repositoryUrl) { name, goal, repository -> bridge.enqueue(name, goal, repository) }
    }

    init {
        scope.launch {
            while (true) {
                bridge.pruneExpired()
                delay(PRUNE_MILLIS)
            }
        }
    }

    /** Opens the link again when the keeper left Remote access on. Nothing is read from the secret store otherwise. */
    fun resumeIfEnabled() {
        if (!runCatching { preferences.getBoolean(ENABLED_KEY, false) }.getOrDefault(false)) return
        change {
            // On only while a pairing exists too, as on Android.
            storedPairing()?.let { hold(it, notice = null) }
        }
    }

    /** Turns Remote access on, with the kept pairing when it is for the same relay and a new one otherwise. */
    fun turnOn() = change {
        val relay = normalizeRelayUrl(state.value.relayUrl)
        val pairing = storedPairing()?.takeIf { it.relay == relay } ?: RemoteRelayPairing.generate(relay)
        val notice = keep.write(pairing.toStorage())
        saveEnabled(true)
        hold(pairing, notice)
    }

    /** Turns it off and forgets the pairing; its room is deleted, so the old code stops working. */
    fun turnOff() = change {
        // A pairing that cannot be read is forgotten too; its room then expires on its own.
        val old = runCatching { storedPairing() }.getOrNull()
        letGo()
        saveEnabled(false)
        keep.clear()
        old?.let(::forgetRoom)
    }

    /** A new room, tokens and key on the same relay; the old code stops working. */
    fun pairAgain() = change {
        val old = runCatching { storedPairing() }.getOrNull()
        val fresh = RemoteRelayPairing.generate(normalizeRelayUrl(state.value.relayUrl))
        letGo()
        val notice = keep.write(fresh.toStorage())
        hold(fresh, notice)
        old?.let(::forgetRoom)
    }

    fun setRelayUrl(url: String) {
        runCatching {
            preferences.put(RELAY_KEY, url.trim())
            preferences.flush()
        }
        mutableState.update { it.copy(relayUrl = url, problem = null) }
    }

    /** The kept pairing, for the setup file. Throws [IllegalStateException] when the secret store does not answer. */
    fun storedPairing(): RemoteRelayPairing? = when (val stored = keep.read()) {
        StoredSecret.Absent -> null
        StoredSecret.Unreadable -> error("This computer's secret store did not answer. Unlock it and try again.")
        is StoredSecret.Found -> RemoteRelayPairing.fromStorage(stored.value)
    }

    /** The relay a setup file's pairing names when it differs from the kept pairing's; null otherwise. */
    fun relayChangeOf(pairing: String): String? {
        val incoming = RemoteRelayPairing.fromStorage(pairing) ?: return null
        val current = runCatching { storedPairing() }.getOrNull() ?: return null
        return incoming.relay.takeIf { it != current.relay }
    }

    /**
     * Keeps a pairing from a setup file without turning Remote access on; [turnOn] then uses it. A file never moves an existing pairing to
     * another relay unless the keeper confirmed it ([replaceExisting]).
     */
    fun importPairing(pairing: String, replaceExisting: Boolean = false) {
        val incoming = requireNotNull(RemoteRelayPairing.fromStorage(pairing)) { "Remote access pairing is unreadable" }
        change {
            val current = storedPairing()
            if (!replaceExisting && current != null && current.relay != incoming.relay) return@change
            setRelayUrl(incoming.relay)
            val notice = keep.write(incoming.toStorage())
            if (link != null) hold(incoming, notice)
        }
    }

    /** The app is closing: the link ends, the pairing and its room stay. */
    fun stop() {
        scope.cancel()
        if (clientDelegate.isInitialized()) client.close()
    }

    private fun change(body: suspend () -> Unit) {
        scope.launch {
            changes.withLock {
                try {
                    body()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    mutableState.update { it.copy(problem = failure.message ?: failure::class.simpleName) }
                }
            }
        }
    }

    private suspend fun hold(pairing: RemoteRelayPairing, notice: String?) {
        letGo()
        mutableState.update { it.copy(enabled = true, relayUrl = pairing.relay, pairingCode = pairing.code, status = null, problem = notice) }
        link = scope.launch {
            val onStatus: (String) -> Unit = { text -> mutableState.update { it.copy(status = text) } }
            holdLink?.invoke(pairing, actions, bridge, onStatus) ?: RelayHostLink(pairing, actions, client, bridge, onStatus).run()
        }
    }

    private suspend fun letGo() {
        link?.cancelAndJoin()
        link = null
        mutableState.update { it.copy(enabled = false, pairingCode = null, status = null, problem = null) }
    }

    private fun forgetRoom(pairing: RemoteRelayPairing) {
        scope.launch {
            val delete = deleteRoom
            if (delete != null) delete(pairing) else deleteRelayRoom(client, pairing)
        }
    }

    private fun saveEnabled(on: Boolean) {
        preferences.putBoolean(ENABLED_KEY, on)
        preferences.flush()
    }

    private fun storedRelayUrl(): String =
        runCatching { preferences.get(RELAY_KEY, null) }.getOrNull()?.takeIf(String::isNotBlank) ?: RelayProtocol.DEFAULT_RELAY_URL

    private companion object {
        const val PREFERENCES_NODE = "com/hereliesaz/aive/remote-relay"
        const val ENABLED_KEY = "enabled"
        const val RELAY_KEY = "relay-url"
        const val PRUNE_MILLIS = 60_000L
    }
}
