package com.hereliesaz.geministrator.remotejoin

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MiniHttpTest {
    private fun read(text: String, maxHeader: Int = 8192, maxBody: Int = 1000, deadlineMillis: Long = 5_000): RemoteRequest =
        MiniHttp.readRequest(ByteArrayInputStream(text.toByteArray(Charsets.ISO_8859_1)), maxHeader, maxBody, System.nanoTime() + deadlineMillis * 1_000_000)

    private fun status(text: String, maxHeader: Int = 8192, maxBody: Int = 1000): Int = assertFailsWith<HttpRefused> { read(text, maxHeader, maxBody) }.status

    @Test
    fun aPlainRequestIsRead() {
        val r = read("POST /remote/v1/join HTTP/1.1\r\nHost: 10.0.0.1:41244\r\nContent-Type: application/json\r\nContent-Length: 7\r\n\r\n{\"a\":1}")
        assertEquals("POST", r.method)
        assertEquals("/remote/v1/join", r.path)
        assertEquals("10.0.0.1:41244", r.headers["host"])
        assertEquals("{\"a\":1}", r.body)
    }

    @Test
    fun oddAndOversizedRequestsAreRefusedWithAReason() {
        assertEquals(431, status("GET / HTTP/1.1\r\nX: " + "a".repeat(9000) + "\r\n\r\n"))
        assertEquals(413, status("POST / HTTP/1.1\r\nContent-Length: 1001\r\n\r\n"))
        assertEquals(411, status("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"))
        assertEquals(400, status("POST / HTTP/1.1\r\nExpect: 100-continue\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nUpgrade: websocket\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nHost: a\r\nHost: b\r\n\r\n"), "a repeated header")
        assertEquals(400, status("GET / HTTP/1.1\r\nContent-Length: abc\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nContent-Length: -1\r\n\r\n"))
        assertEquals(400, status("NOPE\r\n\r\n"))
        assertEquals(400, status("GET relative HTTP/1.1\r\n\r\n"))
        assertEquals(400, status("get / HTTP/1.1\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/2\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nbroken header line\r\n\r\n"))
        assertEquals(400, status("GET / HTTP/1.1\r\nHost: a\r\n"), "the headers never end")
        assertEquals(400, status("POST / HTTP/1.1\r\nContent-Length: 10\r\n\r\nshort"), "the body ends early")
    }

    @Test
    fun aSlowRequestIsStoppedByItsDeadline() {
        val slow = object : java.io.InputStream() {
            override fun read(): Int { Thread.sleep(20); return 'a'.code }
        }
        val e = assertFailsWith<HttpRefused> { MiniHttp.readRequest(slow, 8192, 1000, System.nanoTime() + 100 * 1_000_000L) }
        assertEquals(408, e.status)
    }

    @Test
    fun theAnswerIsJsonWithALengthAndNoKeepAlive() {
        val text = String(MiniHttp.write(429, """{"ok":false}"""), Charsets.ISO_8859_1)
        assertTrue(text.startsWith("HTTP/1.1 429 Too Many Requests\r\n"))
        assertTrue("Content-Length: 12\r\n" in text && "Connection: close" in text && "nosniff" in text)
        assertTrue(text.endsWith("""{"ok":false}"""))
        assertTrue(MiniHttp.errorJson("x", "say \"hi\"").contains("\\\"hi\\\""))
    }
}
