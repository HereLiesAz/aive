package com.hereliesaz.aive.remote

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import com.hereliesaz.aive.MainActivity
import com.hereliesaz.aive.R
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Remote access service without a pairing. A pairing needs the device's keystore, and what the link answers is tested in RelayHostRouterTest. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AiveRelayHostServiceTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun withNoPairingItShowsItsNoticeThenStopsItself() {
        val service = Robolectric.buildService(AiveRelayHostService::class.java).create().get()

        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(Intent(), 0, 1))

        // Android ends an app whose foreground service shows no notification, so that comes first even here.
        val notice = assertNotNull(shadowOf(service).lastForegroundNotification)
        assertEquals(context.getString(R.string.remote_access_notification_title), notice.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertNotNull(context.getSystemService(NotificationManager::class.java).getNotificationChannel(notice.channelId))
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertNull(AiveRelayHostState.status.value)
    }

    @Test
    fun theNoticeOpensTheAppAndItsButtonTurnsOffAllTheServiceHolds() {
        val service = Robolectric.buildService(AiveRelayHostService::class.java).create().get()
        service.onStartCommand(Intent(), 0, 1)
        val notice = assertNotNull(shadowOf(service).lastForegroundNotification)
        assertEquals(MainActivity::class.java.name, shadowOf(notice.contentIntent).savedIntent.component?.className)
        val stop = notice.actions.single()
        assertEquals(context.getString(R.string.remote_access_notification_stop), stop.title.toString())

        val settings = context.getSharedPreferences("aive.remote-relay.settings", Context.MODE_PRIVATE)
        settings.edit().putBoolean("enabled", true).commit()
        assertFalse(AndroidA2aServer.isOn(context))
        AndroidA2aServer.setOn(context, true)
        assertTrue(AndroidA2aServer.isOn(context))
        val revision = AiveRelayHostState.revision.value
        val asked = shadowOf(stop.actionIntent).savedIntent
        assertEquals(AiveRelayHostService::class.java.name, asked.component?.className)

        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(asked, 0, 2))
        assertFalse(settings.getBoolean("enabled", true))
        assertFalse(AndroidA2aServer.isOn(context))
        assertEquals(revision + 1, AiveRelayHostState.revision.value)
        assertTrue(shadowOf(service).isForegroundStopped)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun startingItAsksForAForegroundService() {
        AiveRelayHostService.start(context)
        val started = shadowOf(RuntimeEnvironment.getApplication()).nextStartedService
        assertEquals(AiveRelayHostService::class.java.name, started.component?.className)
    }
}
