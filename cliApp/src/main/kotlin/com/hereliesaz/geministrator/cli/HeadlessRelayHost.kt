package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.DesktopDistributedComputeCredentialStore
import com.hereliesaz.geministrator.StoredSecret
import com.hereliesaz.geministrator.log.AppLog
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
import java.io.File
import java.io.PrintStream
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Where this engine's relay pairing is kept: the system's secret store. */
internal interface RelayPairingStore {
    /** The pairing, or null when there is none. Throws [IllegalStateException] when the store cannot be read or holds something else. */
    fun read(): RemoteRelayPairing?

    /** Keeps [pairing]. Throws [IllegalStateException] when it would not outlive this process. */
    fun write(pairing: RemoteRelayPairing)

    fun clear()
}

/** One pairing for each state directory, so two engines on one computer never share a room. */
internal class SystemRelayPairingStore(directory: File) : RelayPairingStore {
    private val id = directory.canonicalPath.hashCode().toUInt().toString(16)
    private val store = DesktopDistributedComputeCredentialStore(
        account = "remote-relay-headless-$id",
        windowsFileName = "remote-relay-headless-$id.dpapi",
        readEnvironment = false,
    )

    override fun read(): RemoteRelayPairing? = when (val stored = store.readSecret()) {
        StoredSecret.Absent -> null
        StoredSecret.Unreadable -> error("The system store that keeps the pairing cannot be read. Unlock it and try again.")
        is StoredSecret.Found -> RemoteRelayPairing.fromStorage(stored.value)
            ?: error("The kept pairing is unreadable. Run 'aive remote off' to forget it.")
    }

    override fun write(pairing: RemoteRelayPairing) {
        store.writeToken(pairing.toStorage())
        check(store.notice == null) {
            "No system store can keep the pairing. Set AIVE_ALLOW_PLAINTEXT_SECRETS=1 to keep it in a plain preferences file."
        }
    }

    override fun clear() = store.clear()
}

/** The switches of the relay host, from the environment. */
internal object HeadlessRelaySettings {
    fun enabled(env: Map<String, String>): Boolean = HeadlessChatBots.isOn(env["AIVE_REMOTE_ACCESS"])

    /** The relay `AIVE_REMOTE_RELAY_URL` names, or null for the kept or default one. */
    fun relay(env: Map<String, String>): String? = env["AIVE_REMOTE_RELAY_URL"]?.trim()?.takeIf(String::isNotEmpty)?.let(::normalizeRelayUrl)
}

/** What the paired app may ask of this engine: a prompt on a linked Source, or a new run. Approvals never come this way. */
internal class HeadlessRemoteActions(
    private val bridge: RemoteBridge,
    private val textApi: (providerId: String?, model: String?) -> TextGenerationApi?,
) : RemoteActions {
    override suspend fun prompt(prompt: String, providerId: String?, model: String?): String {
        val api = textApi(providerId, model) ?: error("Aive provider ${providerId ?: "(default)"} is not linked")
        return withContext(Dispatchers.IO) { api.generate(prompt).text }
    }

    override fun launchWorkflow(projectName: String?, objective: String?, repositoryUrl: String?): Long {
        require(repositoryUrl.isNullOrBlank()) {
            "This engine links a repository only when a person names it at its own terminal: aive run --repository"
        }
        return queueRemoteLaunch(projectName, objective, null) { name, goal, repository -> bridge.enqueue(name, goal, repository) }
    }
}

/**
 * The relay host of `aive serve` (docs/Remote-API.md, "Relay"): the app paired with this engine sends prompts, starts runs and watches
 * them through the encrypted relay. Off unless `AIVE_REMOTE_ACCESS=on`. It opens no port here; it dials out to the relay.
 */
internal class HeadlessRelayHost private constructor(
    runtime: ApplicationRuntime,
    launches: HeadlessLaunches,
    textApi: (providerId: String?, model: String?) -> TextGenerationApi?,
    pairing: RemoteRelayPairing,
    replaced: RemoteRelayPairing?,
    private val say: (String) -> Unit,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = HttpClient(CIO) { install(WebSockets) }
    private val bridge = RemoteBridge(expiredMessage = "The launch waited over an hour, so it expired")
    private val lastStatus = AtomicReference<String?>(null)
    private val closed = AtomicBoolean(false)

    init {
        scope.launch { runtime.state.collect { bridge.publish(it) } }
        scope.launch {
            // The run's journal is read only while somebody watches it.
            combine(runtime.state, bridge.eventWatchers) { state, watchers -> state to watchers }.collect { (state, watchers) ->
                if (state is ApplicationRuntimeState.Live && watchers > 0) publishTimeline(runtime)
            }
        }
        scope.launch {
            while (true) {
                bridge.pruneExpired()
                delay(PRUNE_MILLIS)
            }
        }
        scope.launch { launches.serve("your paired app (relay)", bridge.pendingLaunches) { id, outcome -> bridge.complete(id, outcome.failure) } }
        scope.launch {
            replaced?.let { deleteRelayRoom(client, it) }
            RelayHostLink(pairing, HeadlessRemoteActions(bridge, textApi), client, bridge, ::status).run()
        }
    }

    private suspend fun publishTimeline(runtime: ApplicationRuntime) {
        try {
            bridge.publishTimeline(runtime.loadRunTimeline())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            AppLog.record("relay", "The run timeline could not be loaded: ${failure.message ?: failure::class.simpleName}")
        }
    }

    /** One line for each change that matters; a link that keeps trying does not repeat itself. */
    private fun status(text: String) {
        if (text == "Connecting" || text == "Creating the room") return
        if (lastStatus.getAndSet(text) != text) say("Remote access: $text.")
    }

    /** Safe to call twice: the shutdown hook closes it too. The room and its pairing stay. */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        client.close()
    }

    companion object {
        private const val PRUNE_MILLIS = 60_000L

        fun startIfEnabled(
            engine: HeadlessEngine,
            launches: HeadlessLaunches,
            env: Map<String, String> = System.getenv(),
            store: () -> RelayPairingStore = { SystemRelayPairingStore(HeadlessEngine.defaultDirectory()) },
            say: (String) -> Unit = ::println,
        ): HeadlessRelayHost? {
            if (!HeadlessRelaySettings.enabled(env)) return null
            val (pairing, replaced) = pairingFor(store(), HeadlessRelaySettings.relay(env))
            say("Remote access on, through ${pairing.relay}. Run 'aive remote code' in a terminal on this computer to see the pairing code.")
            return HeadlessRelayHost(engine.runtime, launches, engine.textApi, pairing, replaced, say)
        }

        /** The kept pairing, or a new one when there is none or [relay] names another relay; with the one it replaced. */
        fun pairingFor(store: RelayPairingStore, relay: String?): Pair<RemoteRelayPairing, RemoteRelayPairing?> {
            val kept = store.read()
            if (kept != null && (relay == null || relay == kept.relay)) return kept to null
            val fresh = RemoteRelayPairing.generate(relay ?: normalizeRelayUrl(RelayProtocol.DEFAULT_RELAY_URL))
            store.write(fresh)
            return fresh to kept
        }
    }
}

/**
 * `aive remote code | pair-again | off`: the pairing of this computer's engine. The code lets whoever holds it send prompts and start
 * runs, so it is shown only at a terminal. A pairing changes only while the engine is stopped: a running one would make its room again.
 */
internal class RemoteCommand(
    private val atTerminal: Boolean,
    private val env: Map<String, String> = System.getenv(),
    private val directory: File = HeadlessEngine.defaultDirectory(env),
    private val store: RelayPairingStore = SystemRelayPairingStore(directory),
    private val deleteRoom: (RemoteRelayPairing) -> Boolean = ::deleteRoomNow,
) {
    fun run(args: List<String>, out: PrintStream): Int {
        when (args.singleOrNull()) {
            "--help", "-h" -> out.println(HELP)
            "code" -> {
                needTerminal()
                val pairing = checkNotNull(store.read()) { "There is no pairing yet. Start 'aive serve' with AIVE_REMOTE_ACCESS=on first." }
                show(pairing, out)
            }
            "pair-again" -> {
                needTerminal()
                whileStopped {
                    val old = store.read()
                    val fresh = RemoteRelayPairing.generate(
                        HeadlessRelaySettings.relay(env) ?: old?.relay ?: normalizeRelayUrl(RelayProtocol.DEFAULT_RELAY_URL),
                    )
                    store.write(fresh)
                    old?.let { forgetRoom(it, out) }
                    show(fresh, out)
                }
            }
            "off" -> whileStopped {
                // A pairing that cannot be read is forgotten too; its room then expires on its own.
                val old = runCatching { store.read() }.getOrNull()
                store.clear()
                old?.let { forgetRoom(it, out) }
                out.println("The pairing is forgotten. 'aive serve' makes a new one if it starts with AIVE_REMOTE_ACCESS=on.")
            }
            else -> throw IllegalArgumentException("Usage: aive remote code | pair-again | off")
        }
        return 0
    }

    private fun needTerminal() = check(atTerminal) { "The pairing code is a secret, so it is shown only at a terminal on this computer." }

    private fun show(pairing: RemoteRelayPairing, out: PrintStream) {
        out.println("Pairing code. Whoever has it can send prompts and start runs here, so give it only to your own app:")
        out.println(pairing.code)
    }

    private fun forgetRoom(pairing: RemoteRelayPairing, out: PrintStream) {
        if (!deleteRoom(pairing)) {
            out.println("The relay did not answer, so the old room stays until it expires. No engine answers in it.")
        }
    }

    /** Holds the engine's own lock while [change] runs, so no engine can be using the pairing. */
    private fun whileStopped(change: () -> Unit) {
        require(directory.isDirectory || directory.mkdirs()) { "Cannot create headless state directory" }
        FileChannel.open(File(directory, "engine.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            val lock = try {
                channel.tryLock()
            } catch (_: OverlappingFileLockException) {
                null
            }
            checkNotNull(lock) { "Stop 'aive serve' first, then run this again." }
            change()
        }
    }

    private companion object {
        const val HELP = "aive remote code        Show the pairing code of this engine\n" +
            "aive remote pair-again  Make a new pairing; the old code stops working\n" +
            "aive remote off         Forget the pairing and delete its room\n" +
            "Remote access itself is on while 'aive serve' runs with AIVE_REMOTE_ACCESS=on (docs/Remote-API.md)."

        fun deleteRoomNow(pairing: RemoteRelayPairing): Boolean =
            HttpClient(CIO).use { client -> runBlocking { deleteRelayRoom(client, pairing) } }
    }
}
