package com.hereliesaz.geministrator

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GoogleSignInUrlTest {
    @Test
    fun onlyGooglesOwnSignInHostIsRecognised() {
        assertTrue(isGoogleSignInUrl("https://accounts.google.com/o/oauth2/v2/auth?client_id=x"))
        assertTrue(isGoogleSignInUrl("https://ACCOUNTS.google.com:443/signin"))
        assertTrue(isGoogleSignInUrl("  https://accounts.google.com  "))
        assertFalse(isGoogleSignInUrl("https://claude.ai/login"))
        assertFalse(isGoogleSignInUrl("https://www.google.com/search?q=accounts.google.com"))
        assertFalse(isGoogleSignInUrl("https://evil.example/accounts.google.com"))
        assertFalse(isGoogleSignInUrl("https://accounts.google.com.evil.example/x"))
        assertFalse(isGoogleSignInUrl("https://user@accounts.google.com.evil.example/x"))
        assertFalse(isGoogleSignInUrl(null))
        assertFalse(isGoogleSignInUrl(""))
    }
}
