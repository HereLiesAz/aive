package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.llm.GoogleAiModeUnavailable
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.yield

class DesktopAiModePageTest {
    /** Accepts everything sent and never answers. */
    private class SilentSocket : WebSocket {
        private fun sent() = CompletableFuture.completedFuture<WebSocket>(this)
        override fun sendText(data: CharSequence, last: Boolean) = sent()
        override fun sendBinary(data: ByteBuffer, last: Boolean) = sent()
        override fun sendPing(message: ByteBuffer) = sent()
        override fun sendPong(message: ByteBuffer) = sent()
        override fun sendClose(statusCode: Int, reason: String) = sent()
        override fun request(n: Long) = Unit
        override fun getSubprotocol() = ""
        override fun isOutputClosed() = false
        override fun isInputClosed() = false
        override fun abort() = Unit
    }

    @Test
    fun aPageThatNeverAnswersFailsInsteadOfHanging() {
        val page = DesktopAiModeBrowser.CdpPage(replyTimeoutMillis = 100).also { it.socket = SilentSocket() }
        assertFailsWith<GoogleAiModeUnavailable> { runBlocking { page.text() } }
    }

    @Test
    fun aClosedPageFailsWhatWaitsAndWhatComesAfter() = runBlocking {
        val socket = SilentSocket()
        val page = DesktopAiModeBrowser.CdpPage(replyTimeoutMillis = 30_000).also { it.socket = socket }
        supervisorScope {
            val waiting = async { page.text() }
            yield()
            page.listener.onClose(socket, WebSocket.NORMAL_CLOSURE, "")
            assertFailsWith<GoogleAiModeUnavailable> { waiting.await() }
        }
        assertFailsWith<GoogleAiModeUnavailable> { page.text() }
        Unit
    }
}
