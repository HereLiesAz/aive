package com.hereliesaz.aive.remote

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.hereliesaz.aive.remote.AiveRemoteProtocol as P
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The bound service, spoken to as another app does: a Messenger each way. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AiveRemoteServiceTest {
    private class Reply(val what: Int, val data: Bundle)

    private lateinit var controller: ServiceController<AiveRemoteService>
    private lateinit var service: Messenger
    private val replies = mutableListOf<Reply>()
    private val client by lazy {
        Messenger(Handler(Looper.getMainLooper()) { message ->
            replies += Reply(message.what, Bundle(message.data))
            true
        })
    }

    @BeforeTest
    fun bind() {
        dropWaitingLaunches()
        controller = Robolectric.buildService(AiveRemoteService::class.java).create()
        service = Messenger(controller.get().onBind(Intent(P.ACTION_BIND)))
    }

    @AfterTest
    fun destroy() {
        controller.destroy()
        dropWaitingLaunches()
    }

    private fun dropWaitingLaunches() =
        AiveRemoteBridge.pendingLaunches.value.forEach { AiveRemoteBridge.complete(it.requestId, failure = "test over") }

    private fun send(what: Int, requestId: Long, fill: Bundle.() -> Unit = {}) {
        service.send(Message.obtain(null, what).apply {
            replyTo = client
            data = Bundle().apply {
                putLong(P.KEY_REQUEST_ID, requestId)
                fill()
            }
        })
    }

    /** The first reply that [matches]; some of the service's work leaves the main thread, so this keeps turning the looper. */
    private fun awaitReply(matches: (Reply) -> Boolean): Reply {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            replies.firstOrNull(matches)?.let { return it }
            Thread.sleep(10)
        }
        error("No such reply; got ${replies.map { it.what }}")
    }

    @Test
    fun aLaunchIsQueuedAndAnsweredWithItsId() {
        send(P.MSG_LAUNCH_WORKFLOW, 7L) {
            putString(P.KEY_PROJECT_NAME, " Garden ")
            putString(P.KEY_OBJECTIVE, "Plant the beans")
        }
        val reply = awaitReply { it.what == P.MSG_RESULT }
        assertEquals(7L, reply.data.getLong(P.KEY_REQUEST_ID))
        assertEquals(P.VERSION, reply.data.getInt(P.KEY_VERSION))
        val waiting = AiveRemoteBridge.pendingLaunches.value.single()
        assertEquals(waiting.requestId, reply.data.getLong(P.KEY_LAUNCH_ID))
    }

    @Test
    fun aLaunchWithNoObjectiveIsRefusedAndQueuesNothing() {
        send(P.MSG_LAUNCH_WORKFLOW, 8L) { putString(P.KEY_PROJECT_NAME, "Garden") }
        val reply = awaitReply { it.what == P.MSG_ERROR }
        assertEquals(8L, reply.data.getLong(P.KEY_REQUEST_ID))
        assertEquals("Objective is required", reply.data.getString(P.KEY_ERROR))
        assertTrue(AiveRemoteBridge.pendingLaunches.value.isEmpty())
    }

    @Test
    fun aPromptMessageWithoutAPromptIsAnsweredWithTheReason() {
        send(P.MSG_PROMPT, 9L)
        val reply = awaitReply { it.what == P.MSG_ERROR }
        assertEquals(9L, reply.data.getLong(P.KEY_REQUEST_ID))
        assertEquals("No prompt was sent", reply.data.getString(P.KEY_ERROR))
    }

    @Test
    fun anUnknownRequestIsAnsweredNotDropped() {
        send(99, 10L)
        assertEquals("Unknown request 99", awaitReply { it.what == P.MSG_ERROR }.data.getString(P.KEY_ERROR))
    }

    @Test
    fun aWatcherHearsHowALaunchEndedAndIsReleasedWhenItUnbinds() {
        val before = AiveRemoteBridge.eventWatchers.value
        send(P.MSG_WATCH_RUN, 11L) { putBoolean(P.KEY_EVENTS, true) }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(before + 1, AiveRemoteBridge.eventWatchers.value)

        val launch = assertNotNull(AiveRemoteBridge.enqueue("Garden", "Plant the beans", null))
        AiveRemoteBridge.complete(launch, failure = "Runtime is unavailable")
        val outcome = awaitReply { it.what == P.MSG_LAUNCH_OUTCOME && it.data.getLong(P.KEY_LAUNCH_ID) == launch }
        assertEquals(11L, outcome.data.getLong(P.KEY_REQUEST_ID))
        assertEquals(false, outcome.data.getBoolean(P.KEY_LAUNCH_STARTED))
        assertEquals("Runtime is unavailable", outcome.data.getString(P.KEY_ERROR))

        controller.get().onUnbind(Intent(P.ACTION_BIND))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(before, AiveRemoteBridge.eventWatchers.value)
    }

    @Test
    fun watchingAgainReplacesTheFirstWatch() {
        val before = AiveRemoteBridge.eventWatchers.value
        send(P.MSG_WATCH_RUN, 12L) { putBoolean(P.KEY_EVENTS, true) }
        send(P.MSG_WATCH_RUN, 13L) { putBoolean(P.KEY_EVENTS, true) }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(before + 1, AiveRemoteBridge.eventWatchers.value)
    }
}
