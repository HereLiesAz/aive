package com.hereliesaz.aive.remote

import android.content.Context
import com.hereliesaz.aive.AndroidDistributedComputeCredentialStore
import com.hereliesaz.aive.installAndroidHosts
import com.hereliesaz.geministrator.A2aServerStatus
import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.RuntimeA2aHost
import com.hereliesaz.geministrator.a2a.A2aCodec
import com.hereliesaz.geministrator.a2a.A2aServer
import com.hereliesaz.geministrator.a2a.LoopbackA2aHttp
import com.hereliesaz.geministrator.loggingExceptionHandler
import com.hereliesaz.geministrator.newBearerToken
import com.hereliesaz.geministrator.persistence.WorkflowPersistenceFactory
import java.net.BindException
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The Aive's Agent2Agent server on this phone (docs/A2A.md): the desktop's core over HTTP on loopback only, off until the user turns it on.
 * It listens while [AiveRelayHostService] runs, which the Play build does not have. One for the process, so a task keeps its place in the
 * queue while the screen is closed and opened.
 */
internal class AndroidA2aServer private constructor(context: Context) {
    private val context = context.applicationContext
    private val tokenStore = AndroidDistributedComputeCredentialStore.forA2aServer(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + loggingExceptionHandler("A2aServer"))
    private val turn = Mutex()
    private val runtime = AtomicReference<ApplicationRuntime?>(null)
    private val token = AtomicReference<String?>(null)
    private val statusFlow = MutableStateFlow<A2aServerStatus>(A2aServerStatus.Off)
    private val temporaryToken = MutableStateFlow(false)
    private var http: LoopbackA2aHttp? = null

    @Volatile
    private var wanted = false

    /** What the settings show of it. */
    val status: StateFlow<A2aServerStatus> = statusFlow.asStateFlow()

    /** True while the token could not be kept in the Keystore-encrypted store and lives only in memory. */
    val tokenIsTemporary: StateFlow<Boolean> = temporaryToken.asStateFlow()

    val agentCardUrl: String get() = BASE_URL + A2aCodec.WELL_KNOWN_CARD_PATH

    val core = A2aServer(
        host = RuntimeA2aHost(persistence = { WorkflowPersistenceFactory.durable }) { runtime.get() },
        token = { token.get() },
        baseUrl = { BASE_URL },
        agentVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "dev",
        nowIso = { Instant.now().toString() },
    )

    init {
        // An agent may ask after a run before any screen was opened in this process.
        installAndroidHosts(context)
    }

    /** The runtime that takes launches now: the open app's, or a closed app's ([com.hereliesaz.aive.ClosedAppSwarms]); null for none. */
    fun attachRuntime(value: ApplicationRuntime?) = runtime.set(value)

    /** The run the runtime shows right now; read straight after a launch to learn the new run's id. */
    fun shownRunId(): String? = (runtime.get()?.state?.value as? ApplicationRuntimeState.Live)?.presentation?.run?.id?.value

    /** Starts or stops listening, off the caller's thread. The last call decides, however long an earlier one takes. */
    fun listen(on: Boolean) {
        wanted = on
        scope.launch { turn.withLock { if (wanted) start() else stop() } }
    }

    private fun start() {
        if (http != null) return
        if (token.get() == null) token.set(tokenStore.readToken() ?: newBearerToken().also(::keep))
        statusFlow.value = try {
            http = LoopbackA2aHttp(core, PORT)
            A2aServerStatus.Listening(BASE_URL)
        } catch (_: BindException) {
            A2aServerStatus.PortInUse(PORT)
        } catch (failure: Exception) {
            A2aServerStatus.Failed(failure.message ?: failure::class.simpleName.orEmpty())
        }
    }

    private suspend fun stop() {
        val listening = http
        http = null
        listening?.close()
        statusFlow.value = A2aServerStatus.Off
        if (listening != null) core.failPending("The A2A server was turned off before the launch started")
    }

    /** A new token: clients holding the old one are refused from now on. */
    fun resetToken() {
        scope.launch {
            turn.withLock {
                val fresh = newBearerToken()
                keep(fresh)
                token.set(fresh)
            }
        }
    }

    fun currentToken(): String? = token.get()

    private fun keep(fresh: String) {
        temporaryToken.value = runCatching { tokenStore.writeToken(fresh) }.isFailure
    }

    companion object {
        private const val PORT = 41241
        private const val BASE_URL = "http://127.0.0.1:$PORT"

        /** Beside Remote access's own switch, in the file backup leaves out: a restored phone starts with both off. */
        private const val PREFERENCES_NAME = "aive.remote-relay.settings"
        private const val KEY_ENABLED = "agent-server"

        private var instance: AndroidA2aServer? = null

        @Synchronized
        fun of(context: Context): AndroidA2aServer = instance ?: AndroidA2aServer(context.applicationContext).also { instance = it }

        /** The user's switch; off until it is pressed. */
        fun isOn(context: Context): Boolean = preferences(context).getBoolean(KEY_ENABLED, false)

        fun setOn(context: Context, on: Boolean) {
            preferences(context).edit().putBoolean(KEY_ENABLED, on).commit()
        }

        private fun preferences(context: Context) = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    }
}
