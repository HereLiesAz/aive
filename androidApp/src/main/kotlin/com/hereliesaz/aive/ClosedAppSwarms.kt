package com.hereliesaz.aive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.hereliesaz.aive.remote.AiveRemoteBridge
import com.hereliesaz.aive.remote.AndroidA2aServer
import com.hereliesaz.geministrator.ApplicationRuntime
import com.hereliesaz.geministrator.ApplicationRuntimeState
import com.hereliesaz.geministrator.OnDeviceSmallTaskPreference
import com.hereliesaz.geministrator.UnattendedStall
import com.hereliesaz.geministrator.appPlanStore
import com.hereliesaz.geministrator.createUnattendedRuntime
import com.hereliesaz.geministrator.domain.WorkflowRun
import com.hereliesaz.geministrator.domain.WorkflowRunId
import com.hereliesaz.geministrator.goesOnUnattended
import com.hereliesaz.geministrator.log.AppLog
import com.hereliesaz.geministrator.loggingExceptionHandler
import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.CodeExecutionSettings
import com.hereliesaz.geministrator.mcp.CodeExecutionToolSource
import com.hereliesaz.geministrator.mcp.DefaultMcpTransportFactory
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.mcp.McpHost
import com.hereliesaz.geministrator.mcp.McpServerStore
import com.hereliesaz.geministrator.mcp.androidScriptSandbox
import com.hereliesaz.geministrator.persistence.WorkflowPersistenceFactory
import com.hereliesaz.geministrator.providers.llm.configuredPlanReviewer
import com.hereliesaz.geministrator.providers.llm.configuredPlanningRuntime
import com.hereliesaz.geministrator.providers.llm.configuredQueenModel
import com.hereliesaz.geministrator.providers.llm.memoryTextApi
import com.hereliesaz.geministrator.providers.onDeviceTextProviderOrNull
import com.hereliesaz.geministrator.remote.OutsideLaunches
import com.hereliesaz.geministrator.unfinishedStoredRuns
import com.hereliesaz.geministrator.waitsForPersonKeys
import com.hereliesaz.geministrator.workflow.RoleSurfaceRuntimeRegistry
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Swarms while the app is closed, worked by [com.hereliesaz.aive.remote.AiveRelayHostService] when no screen of The Aive exists: a launch
 * from the paired app or from another agent on this phone, and the swarms that were still going when the last screen closed or Android
 * ended the process. It makes the runtime the screen would have made, on the same stores, plans and starts the launch, and keeps every
 * swarm going until none can go on without the user, or a screen opens. The screen then takes the runs over where they stand: there is
 * never more than one runtime, and one memory layer, on the phone's databases, so [MainActivity] waits for [awaitEnd] before it makes
 * its own.
 *
 * Nobody is looking, so nothing is answered for the user: a reviewed plan is kept for them and shown when they next open the app, a run
 * waits at its gates, and an MCP tool that would ask is refused.
 *
 * Switched off ([ENABLED]): the owner refused the elevated permissions it needs and ruled that closing the app pauses the swarm
 * (2026-12-30).
 */
internal object ClosedAppSwarms {
    const val ENABLED = false

    private val mutableWorking = MutableStateFlow(false)

    /** True from before the first store is opened until the last one is closed. */
    val working: Boolean get() = mutableWorking.value

    suspend fun awaitEnd() {
        mutableWorking.first { !it }
    }

    /** The app is open, so what was waiting is on its screen: the notifications have done their work. */
    fun opened(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(PLAN_NOTIFICATION_ID)
        manager.cancel(RUN_NOTIFICATION_ID)
    }

    /**
     * While the app is closed, takes launches and goes on with the swarms that can; never returns. On the main thread, where screens open
     * and close, so the two never cross.
     */
    suspend fun serve(context: Context) = coroutineScope {
        val agents = AndroidA2aServer.of(context)
        // What the last session could not take further: not taken up again by itself, or it would start over and over.
        var left = emptySet<WorkflowRunId>()
        while (true) {
            AppScreens.count.first { it == 0 }
            if (!launchesWait(agents)) {
                // A screen that is only being made again (a turned phone) is back within moments.
                val interrupted = withTimeoutOrNull(SETTLE_MILLIS) { screenOrLaunch(agents).first { it } } != null
                if (!interrupted && storedRuns().none { it.id !in left && it.goesOnUnattended() }) screenOrLaunch(agents).first { it }
            }
            if (AppScreens.open) {
                left = emptySet()
                continue
            }
            mutableWorking.value = true
            val session = launch { recorded(agents) { runSession(context, agents) } }
            session.invokeOnCompletion { mutableWorking.value = false }
            var screenCame = false
            val screen = launch {
                AppScreens.count.first { it > 0 }
                screenCame = true
                session.cancel()
            }
            session.join()
            screen.cancel()
            left = if (screenCame) emptySet() else storedRuns().mapTo(mutableSetOf()) { it.id }
        }
    }

    private fun launchesWait(agents: AndroidA2aServer): Boolean =
        AiveRemoteBridge.pendingLaunches.value.isNotEmpty() || agents.core.pendingLaunches.value.isNotEmpty()

    /** True while a screen exists or a launch waits. */
    private fun screenOrLaunch(agents: AndroidA2aServer): Flow<Boolean> =
        combine(AppScreens.count, AiveRemoteBridge.pendingLaunches, agents.core.pendingLaunches) { screens, relay, others ->
            screens > 0 || relay.isNotEmpty() || others.isNotEmpty()
        }

    /** The unfinished swarms as they were last saved; none when they cannot be read. */
    private suspend fun storedRuns(): List<WorkflowRun> = try {
        withContext(Dispatchers.IO) { unfinishedStoredRuns(WorkflowPersistenceFactory.durable) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        AppLog.record("ClosedApp", "The unfinished swarms could not be read: ${failure.message ?: failure::class.simpleName}")
        emptyList()
    }

    /** A session that breaks ends the launches that waited for it, with the reason, and is written to the log. */
    private suspend fun recorded(agents: AndroidA2aServer, session: suspend () -> Unit) {
        try {
            session()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val reason = failure.message ?: failure::class.simpleName.orEmpty()
            AppLog.record("ClosedApp", "Work with the app closed failed: $reason")
            AiveRemoteBridge.pendingLaunches.value.forEach { AiveRemoteBridge.complete(it.requestId, reason) }
            agents.core.failPending(reason)
        }
    }

    private suspend fun runSession(context: Context, agents: AndroidA2aServer) {
        installAndroidHosts(context)
        // This session's own memory layer does deep REM's work from here on.
        DeepRemScheduler.cancel(context)
        val client = androidHttpClient()
        val mcp = McpHost(
            store = McpServerStore(),
            vault = AndroidMcpCredentialStore(context),
            transports = DefaultMcpTransportFactory(client),
            consent = McpConsentGate.DenyUnasked,
        )
        val job = SupervisorJob()
        var memory: AndroidMemoryLayerRuntime? = null
        try {
            val layer = withContext(NonCancellable + Dispatchers.IO) {
                AndroidMemoryLayerRuntime(context, client, context.cacheDir, AndroidOrchestrationSpecialistInstaller(context, client))
            }
            memory = layer
            layer.attach()
            val credentials = withContext(Dispatchers.IO) { AndroidProviderCredentialStore(context).readAll() }
            layer.hostedTextGenerator = { providerId, model, prompt ->
                val api = memoryTextApi(credentials, providerId, model) ?: error("Memory provider ${providerId ?: "(default)"} is not configured")
                api.generate(prompt).text
            }
            val runtime = runtimeOf(context, CoroutineScope(job + Dispatchers.Default + loggingExceptionHandler("ClosedApp")), client, mcp, layer, credentials)
            agents.attachRuntime(runtime)
            try {
                work(context, runtime, layer, agents, credentials)
            } finally {
                agents.attachRuntime(null)
                runtime.close()
            }
            layer.scheduleDeepRem()
        } finally {
            withContext(NonCancellable) {
                // The next runtime opens the same databases, so what this one still had in hand ends first.
                job.cancelAndJoin()
                memory?.close()
                mcp.close()
                client.close()
            }
        }
    }

    private suspend fun runtimeOf(
        context: Context,
        scope: CoroutineScope,
        client: HttpClient,
        mcp: McpHost,
        layer: AndroidMemoryLayerRuntime,
        credentials: Map<String, String>,
    ): ApplicationRuntime {
        val repositoryCredentials = withContext(Dispatchers.IO) { AndroidRepositoryCredentialStore(context).readAll() }
        val secrets = AgentSecrets(mcp.secrets, McpConsentGate.DenyUnasked)
        val surfaces = RoleSurfaceRuntimeRegistry(listOf(AndroidRoleSurfaceIntegration(context, client)))
        val providers = configuredAndroidProviders(
            credentials = credentials,
            repositoryCredentials = repositoryCredentials,
            repositoryHttpClient = client,
            // Not the installed Gemini app: it is worked through its own screen, which nobody has open.
            installedGeminiApi = null,
            mcpTools = CodeExecutionToolSource(inner = mcp, runtime = androidScriptSandbox(), settings = CodeExecutionSettings()),
            secrets = secrets,
        ) + listOfNotNull(
            onDeviceTextProviderOrNull(OnDeviceSmallTaskPreference().enabled, layer.onDeviceTextGenerator),
        ) + androidCliProviders(AndroidProcessLinux.of(context), repositoryCredentials, secrets)
        return createUnattendedRuntime(
            providers = providers,
            scope = scope,
            executorIntegrations = androidRunIntegrations(
                context, credentials, repositoryCredentials, client, surfaces, AndroidLocalRepositoryStore(context), mcp,
            ),
            roleSurfaceRuntime = surfaces,
            contextChunkSources = androidChunkSources(repositoryCredentials, client),
            memoryLayer = layer.controller,
            queenModelFor = { pin -> configuredQueenModel(credentials, pin) },
        )
    }

    /** Takes the launches of both queues, and returns when nothing is left that this phone can do without the user. */
    private suspend fun work(
        context: Context,
        runtime: ApplicationRuntime,
        layer: AndroidMemoryLayerRuntime,
        agents: AndroidA2aServer,
        credentials: Map<String, String>,
    ) = coroutineScope {
        val launches = OutsideLaunches(
            runtime = runtime,
            planner = configuredPlanningRuntime(credentials),
            reviewer = configuredPlanReviewer(credentials),
            planStore = appPlanStore(),
            starterWithoutPlanner = true,
        ) { _, decision, _ ->
            tell(context, PLAN_NOTIFICATION_ID, R.string.closed_app_plan_title, context.getString(R.string.closed_app_plan_text, decision.objective))
            error("The plan is ready and waits on the device for the user to open The Aive; nothing has started")
        }
        launch { AiveRemoteBridge.follow(runtime) }
        launch {
            runtime.state.collect { state -> agents.core.runtimeShowsRun((state as? ApplicationRuntimeState.Live)?.presentation?.run?.id?.value) }
        }
        launch { launches.serve("your paired app", AiveRemoteBridge.pendingLaunches) { id, outcome -> AiveRemoteBridge.complete(id, outcome.failure) } }
        launch {
            launches.serve("another agent", agents.core.pendingLaunches) { id, outcome ->
                agents.core.launchHandled(id, outcome.failure, outcome.runId)
            }
        }
        val stall = UnattendedStall(STALL_MILLIS)
        while (true) {
            // Read before the runs: a launch leaves its queue only after its run is there to be seen.
            val queued = launchesWait(agents)
            val (running, waiting) = runtime.swarmActivity()
            layer.controller.setSwarm(running, waiting)
            val unfinished = runtime.unfinishedRuns()
            tellWaiting(context, unfinished)
            val stalled = stall.stalled(unfinished, SystemClock.elapsedRealtime())
            // The queen's review of an ended swarm is waited for; its call has its own time limit.
            if (!queued && !runtime.reviewsPending() && (stalled || unfinished.none { it.goesOnUnattended() })) break
            delay(LOOK_MILLIS)
        }
        coroutineContext.cancelChildren()
    }

    /** Names the swarms that wait for the user with something not told before; what was told is kept, so a new process does not repeat it. */
    private fun tellWaiting(context: Context, unfinished: List<WorkflowRun>) {
        val store = context.getSharedPreferences(TOLD_STORE, Context.MODE_PRIVATE)
        val told = store.getStringSet(TOLD_KEY, null).orEmpty()
        val waiting = unfinished.associateWith { it.waitsForPersonKeys() }
        val now = waiting.values.flatten().toSet()
        if (now == told) return
        store.edit().putStringSet(TOLD_KEY, now).apply()
        if (told.containsAll(now)) return
        val names = waiting.filterValues { it.isNotEmpty() }.keys.joinToString("; ") { it.objective }
        tell(context, RUN_NOTIFICATION_ID, R.string.closed_app_run_title, context.getString(R.string.closed_app_run_text, names))
    }

    /** A notification that opens the app; the newest one of its kind, [id], replaces the last. */
    private fun tell(context: Context, id: Int, title: Int, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.closed_app_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            id,
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.aive_monochrome)
                .setContentTitle(context.getString(title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private const val LOOK_MILLIS = 5_000L
    private const val SETTLE_MILLIS = 3_000L

    /** How long a session stays for swarms with nothing under way that do not move. */
    private const val STALL_MILLIS = 10 * 60 * 1000L
    private const val TOLD_STORE = "aive.closed-app"
    private const val TOLD_KEY = "told"
    private const val CHANNEL_ID = "aive.waiting-for-you"
    private const val PLAN_NOTIFICATION_ID = 7302
    private const val RUN_NOTIFICATION_ID = 7303
}
