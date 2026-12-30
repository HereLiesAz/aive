package com.hereliesaz.aive.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.hereliesaz.aive.ClosedAppSwarms
import com.hereliesaz.aive.MainActivity
import com.hereliesaz.aive.R
import com.hereliesaz.geministrator.loggingExceptionHandler
import com.hereliesaz.geministrator.remote.RelayHostLink
import com.hereliesaz.geministrator.remote.RemoteRelayPairing
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service for what may reach The Aive while no screen of it is open. Each part is off by default and has its own switch:
 *
 * - Remote access: the encrypted link to the user's own IDEaz. It holds the host WebSocket to the relay ([RelayHostLink]) and answers
 *   sealed prompts and launches through the same [AiveRemoteHandler] the bound [AiveRemoteService] uses (docs/Remote-API.md, "Relay").
 * - The A2A server for other agents on this phone ([AndroidA2aServer], docs/A2A.md).
 *
 * While it runs, a launch that arrives with the app closed is planned and started here ([ClosedAppSwarms]). The persistent
 * notification's Turn off turns off both, which deletes the relay's room and forgets the pairing; a service the system merely stops
 * leaves both switches and the pairing in place. Every start brings it to what the switches say.
 */
class AiveRelayHostService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + loggingExceptionHandler("RelayHostService"))
    private var link: Job? = null
    private var httpClient: HttpClient? = null

    /** The pairing [link] holds, as stored; null without a link. */
    @Volatile
    private var linked: String? = null
    private var agentsOn = false
    private var agentServer: AndroidA2aServer? = null
    private var closedApp: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            turnOff()
            return START_NOT_STICKY
        }
        agentsOn = AndroidA2aServer.isOn(this)
        // Within seconds of startForegroundService, whatever happens next.
        try {
            enterForeground(getString(R.string.remote_access_notification_connecting))
        } catch (_: RuntimeException) {
            // Not allowed to run in the foreground right now (background start, missing grant).
            stopSelf()
            return START_NOT_STICKY
        }
        val store = RemoteRelayStore(this)
        val pairing = if (store.enabled) store.pairing() else null
        if (pairing == null) closeLink()
        if (pairing == null && !agentsOn) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (pairing != null && (link?.isActive != true || linked != pairing.toStorage())) openLink(pairing)
        agentServer = AndroidA2aServer.of(this).also { it.listen(agentsOn) }
        if (closedApp?.isActive != true) {
            val app = applicationContext
            closedApp = scope.launch(Dispatchers.Main) { ClosedAppSwarms.serve(app) }
        }
        // The notification says which of the two is on now.
        publish()
        return START_STICKY
    }

    private fun openLink(pairing: RemoteRelayPairing) {
        closeLink()
        val client = HttpClient(CIO) { install(WebSockets) }
        httpClient = client
        linked = pairing.toStorage()
        val handler = AiveRemoteHandler(this)
        link = scope.launch { RelayHostLink(pairing, handler, client, AiveRemoteBridge, ::publishStatus).run() }
    }

    private fun closeLink() {
        link?.cancel()
        link = null
        linked = null
        httpClient?.close()
        httpClient = null
        AiveRelayHostState.setStatus(null)
    }

    override fun onDestroy() {
        scope.cancel()
        closeLink()
        agentServer?.listen(false)
        super.onDestroy()
    }

    /** The user pressed Turn off: everything this service holds is off, and the pairing is revoked. */
    private fun turnOff() {
        RemoteRelayAdmin.deleteRoom(RemoteRelayStore(this).disable())
        AndroidA2aServer.setOn(this, false)
        AiveRelayHostState.settingsChanged()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun publishStatus(text: String) {
        AiveRelayHostState.setStatus(text)
        publish()
    }

    private fun publish() {
        val text = when {
            linked == null -> getString(R.string.agent_server_notification_text)
            else -> AiveRelayHostState.status.value ?: getString(R.string.remote_access_notification_connecting)
        }
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun enterForeground(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.remote_access_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val notification = notification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notification(text: String): Notification {
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, AiveRelayHostService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.aive_monochrome)
            .setContentTitle(getString(
                    when {
                        !agentsOn -> R.string.remote_access_notification_title
                        linked == null -> R.string.agent_server_notification_title
                        else -> R.string.remote_access_and_agents_notification_title
                    },
                ))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.remote_access_notification_stop), stop)
            .build()
    }

    companion object {
        private const val ACTION_STOP = "com.hereliesaz.aive.action.REMOTE_RELAY_STOP"
        private const val CHANNEL_ID = "aive.remote-access"
        private const val NOTIFICATION_ID = 7301

        /** Starts it as a foreground service, or brings a running one to the switches; the caller has already checked that Remote access or the A2A server is on. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, AiveRelayHostService::class.java))
            } catch (_: RuntimeException) {
                // The system refused a foreground start from the background; the next app open retries.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AiveRelayHostService::class.java))
        }
    }
}
