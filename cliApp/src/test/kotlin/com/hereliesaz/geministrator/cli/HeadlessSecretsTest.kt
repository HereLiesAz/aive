package com.hereliesaz.geministrator.cli

import com.hereliesaz.geministrator.mcp.AgentSecrets
import com.hereliesaz.geministrator.mcp.InMemoryMcpCredentialVault
import com.hereliesaz.geministrator.mcp.KeptSecrets
import com.hereliesaz.geministrator.mcp.McpConsentDecision
import com.hereliesaz.geministrator.mcp.McpConsentGate
import com.hereliesaz.geministrator.mcp.McpConsentRequest
import com.hereliesaz.geministrator.mcp.McpServerStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class HeadlessSecretsTest {
    private val value = "s3cr3t-value"
    private val output = StringBuilder()
    private val errors = StringBuilder()
    private val kept = KeptSecrets(McpServerStore(FileSettings(Files.createTempDirectory("aive-secrets-").resolve("s.json").toFile(), readOnly = true)), InMemoryMcpCredentialVault())

    private class Typed(private val line: String?, private val hidden: String? = null) : SecretsTerminal {
        override fun readLine(prompt: String): String? = line
        override fun readHidden(prompt: String): String? = hidden
    }

    private fun run(terminal: SecretsTerminal?, vararg args: String): Int =
        SecretsCommand(terminal, { kept }, { setOf("cli-claude", "openai") }).run(args.toList(), output, errors)

    @Test fun aSecretIsKeptHiddenGivenByNameAndNeverPrinted() {
        assertEquals(0, run(Typed(null, value), "keep", "OPENAI_KEY", "for", "planning"))
        assertEquals(2, run(Typed("no"), "allow", "OPENAI_KEY", "openai"), "not confirmed")
        assertEquals(0, run(Typed("OPENAI_KEY"), "allow", "OPENAI_KEY", "openai"))
        assertEquals(2, run(Typed("OPENAI_KEY"), "allow", "OPENAI_KEY", "nobody"))
        assertEquals(0, run(null, "list"))
        assertTrue("OPENAI_KEY  for planning" in output && "openai" in output, output.toString())
        assertFalse(value in output || value in errors)
        assertEquals(0, run(Typed("x"), "deny", "OPENAI_KEY", "openai"))
        assertEquals(emptySet(), kept.all.value.single().grants)
        assertEquals(0, run(Typed("OPENAI_KEY"), "remove", "OPENAI_KEY"))
        assertTrue(kept.all.value.isEmpty())
    }

    @Test fun nothingChangesWithoutAPersonAtATerminal() {
        assertEquals(2, run(null, "keep", "OPENAI_KEY"))
        runBlocking { kept.put("OPENAI_KEY", value) }
        assertEquals(2, run(null, "allow", "OPENAI_KEY", "openai"))
        assertEquals(2, run(null, "remove", "OPENAI_KEY"))
        assertEquals(emptySet(), kept.all.value.single().grants)
    }

    @Test fun aKeyInTheEnvironmentMayBeASecretsName() = runBlocking {
        kept.put("OPENAI_KEY", value)
        val credentials = mapOf("openai" to "{{secret:OPENAI_KEY}}", "gemini" to "plain")
        val secrets = AgentSecrets(kept, McpConsentGate.DenyUnasked)
        val refused = assertFailsWith<IllegalStateException> { runBlocking { HeadlessSecrets.resolve(credentials, secrets) } }
        assertFalse(value in refused.message.orEmpty())
        kept.allow("OPENAI_KEY", "openai", true)
        assertEquals(mapOf("openai" to value, "gemini" to "plain"), HeadlessSecrets.resolve(credentials, secrets))
    }

    @Test fun theTerminalQuestionRefusesUnlessYesOrAlwaysIsTyped() = runBlocking {
        val request = McpConsentRequest("cli-claude", "Claude Code", "a program on this computer", "Claude Code", "Do it\u001b[2J", "run", "OPENAI_KEY")
        suspend fun answer(line: String?) = TerminalConsentGate(KeeperConsole { line }, output).decide(request)
        assertEquals(McpConsentDecision.AllowForRun, answer("YES"))
        assertEquals(McpConsentDecision.AllowAlways, answer("ALWAYS"))
        assertEquals(McpConsentDecision.Deny, answer("yes"))
        assertEquals(McpConsentDecision.Deny, answer(null))
        assertTrue("have the secret OPENAI_KEY" in output)
        assertFalse('\u001b' in output)
    }
}
