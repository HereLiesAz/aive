package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopWebSessionsTest {
    @Test
    fun `the browser identity carries the installed browser's major version`() {
        assertTrue("Chrome/131.0.0.0" in DesktopWebSessions.userAgentFor("linux", 131))
        assertTrue("Windows NT 10.0" in DesktopWebSessions.userAgentFor("windows", 131))
        assertTrue("Macintosh" in DesktopWebSessions.userAgentFor("mac", null))
        assertEquals(131, DesktopWebSessions.majorFrom("Google Chrome 131.0.6778.85 \n"))
        assertNull(DesktopWebSessions.majorFrom("not a version"))
    }

    @Test
    fun `the sign-in window has nothing that could drive it, which is what Google refuses`() {
        val command = DesktopWebSessions.signInCommand("chrome", "/tmp/profile", "https://claude.ai/login")
        assertFalse(command.any { it.startsWith("--remote-debugging") || it.startsWith("--headless") || it.startsWith("--enable-automation") })
        assertTrue("--user-data-dir=/tmp/profile" in command)
        assertEquals("https://claude.ai/login", command.last())
    }

    @Test
    fun `a cookie is read for a host it would be sent to, and only that`() {
        val hosts = listOf("gemini.google.com", "accounts.google.com")
        assertTrue(DesktopWebSessions.cookieAppliesTo(".google.com", hosts))
        assertTrue(DesktopWebSessions.cookieAppliesTo("accounts.google.com", hosts))
        assertFalse(DesktopWebSessions.cookieAppliesTo("mail.google.com", hosts))
        assertFalse(DesktopWebSessions.cookieAppliesTo("notgoogle.com", hosts))
        assertFalse(DesktopWebSessions.cookieAppliesTo("", hosts))
    }

    @Test
    fun `a session is told apart from a visit by the site's own cookie`() {
        assertTrue(WebVendor.Claude.looksSignedIn("a=1; sessionKey=sk-ant; b=2"))
        assertFalse(WebVendor.Claude.looksSignedIn("a=1; __cf_bm=x"))
        assertTrue(WebVendor.ChatGpt.looksSignedIn("__Secure-next-auth.session-token.0=abc; __Secure-next-auth.session-token.1=def"))
        assertTrue(WebVendor.Gemini.looksSignedIn("SAPISID=1"))
        assertEquals("a=2; b=3", WebVendor.mergeCookies("a=1; b=3", "a=2"))
    }
}
