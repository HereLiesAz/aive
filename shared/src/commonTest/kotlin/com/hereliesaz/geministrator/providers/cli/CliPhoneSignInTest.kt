package com.hereliesaz.geministrator.providers.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CliPhoneSignInTest {
    private val nonce = "0123456789abcdef0123456789abcdef"

    private fun script(spec: CliAgentSpec, signedIn: Boolean): String {
        val request = CliRunRequest(
            spec, CliRunMode.ReadOnly, null, null, "aive/cli-t-1", "t-1", "Reply OK.", nonce, signedIn = signedIn,
        )
        return assertIs<CliRunBuild.Ready>(CliRunScript.build(request)).script
    }

    @Test
    fun onlyACliThatRunsOnAPhoneHasASignIn() {
        assertEquals("CLAUDE_CODE_OAUTH_TOKEN", CliPhoneSignIn.of(CliAgentSpecs.Claude)?.variable)
        CliAgentSpecs.all.filter { it.androidInstall == null }.forEach { assertNull(CliPhoneSignIn.of(it), it.id) }
    }

    @Test
    fun aSignInVariableIsAPlainName() {
        CliAgentSpecs.all.mapNotNull { CliPhoneSignIn.of(it) }.forEach { assertTrue(Regex("^[A-Z][A-Z0-9_]{1,63}$").matches(it.variable), it.variable) }
    }

    @Test
    fun theVariableIsForwardedByNameOnlyWhenSignedIn() {
        assertFalse(script(CliAgentSpecs.Claude, signedIn = false).contains("CLAUDE_CODE_OAUTH_TOKEN"))
        assertTrue(script(CliAgentSpecs.Claude, signedIn = true).contains("CLAUDE_CODE_OAUTH_TOKEN"))
    }

    @Test
    fun aPastedSecretIsOneBoundedLine() {
        assertEquals("sk-ant-oat01-abc", CliPhoneSignIn.clean("  sk-ant-oat01-abc \n"))
        assertNull(CliPhoneSignIn.clean("   "))
        assertNull(CliPhoneSignIn.clean("two words"))
        assertNull(CliPhoneSignIn.clean("a".repeat(CliPhoneSignIn.MAX_SECRET_CHARS + 1)))
    }
}
