package com.hereliesaz.geministrator.mcp

import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.PromptContext
import com.hereliesaz.geministrator.providers.PromptContextBlock
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import com.hereliesaz.geministrator.providers.cli.CliPrompt
import com.hereliesaz.geministrator.providers.cli.CliRunPlace
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A command-line or remote agent gets a secret only when its task names it and the keeper lets it, and is never shown one. */
class AgentSecretsTest {
    private val value = "s3cr3t-value-of-25-letters"
    private val claude = SecretHolder("cli-claude", "Claude Code", "a program on this computer")

    private class Asked(vararg decisions: McpConsentDecision) : McpConsentGate {
        private val queue = decisions.toMutableList()
        val requests = mutableListOf<McpConsentRequest>()
        override suspend fun decide(request: McpConsentRequest): McpConsentDecision {
            requests += request
            return queue.removeFirst()
        }
    }

    private fun kept() = KeptSecrets(McpServerStore(MapSettings()), InMemoryMcpCredentialVault())

    private fun task(objective: String, context: String = "", run: String = "tr-1") = AgentTaskRequest(
        taskRunId = TaskRunId(run), objective = objective, roleInstructions = "", acceptanceCriteria = emptyList(),
        promptContext = PromptContext(dynamicContext = listOf(PromptContextBlock("Notes", context))),
    )

    @Test
    fun aNamedSecretIsAskedForAndOnlyItsNameIsInThePrompt() = runTest {
        val secrets = kept().apply { put("GITHUB_TOKEN", value); put("OTHER_KEY", "another value") }
        val gate = Asked(McpConsentDecision.AllowForRun)
        val agent = AgentSecrets(secrets, gate)
        val request = task("Fetch the issues with {{secret:GITHUB_TOKEN}}")

        val given = agent.forRun(claude, request)

        assertEquals(mapOf("GITHUB_TOKEN" to value), given.environment, "a secret the task does not name is not handed over")
        assertEquals("GITHUB_TOKEN", gate.requests.single().secret)
        val prompt = CliPrompt.build(request, "plan", CliRunPlace.Computer, given)
        assertTrue("GITHUB_TOKEN" in prompt)
        assertFalse(value in prompt)
        assertTrue("GITHUB_TOKEN" in CliPrompt.describe(CliAgentSpecs.Claude, request, CliRunPlace.Computer))
        assertEquals("used {{secret:GITHUB_TOKEN}}", agent.mask("used $value", claude.id))
        assertEquals("used {{secret:GITHUB_TOKEN}}", given.mask("used $value"))
        val action = agent.mask(buildJsonObject { put("command", "curl -H $value") }, claude.id)
        assertFalse(value in action.toString())
        agent.forRun(claude, request)
        assertEquals(1, gate.requests.size, "approved for this run")
    }

    @Test
    fun alwaysIsRememberedForThatAgentAloneAndARefusalSaysSo() = runTest {
        val secrets = kept().apply { put("API_KEY", value) }
        val gate = Asked(McpConsentDecision.AllowAlways, McpConsentDecision.Deny)
        val agent = AgentSecrets(secrets, gate)
        agent.forRun(claude, task("Use {{secret:API_KEY}}"))
        assertTrue(secrets.all.value.single().goesTo("cli-claude"))
        agent.forRun(claude, task("Use {{secret:API_KEY}}", run = "tr-2"))
        assertEquals(1, gate.requests.size)

        val refused = agent.forRun(SecretHolder("cli-codex", "Codex", "here"), task("Use {{secret:API_KEY}}"))
        assertEquals(emptyMap(), refused.environment)
        assertEquals(setOf("API_KEY"), refused.refused)
        assertTrue("You do not have these: API_KEY" in CliPrompt.build(task("x"), null, CliRunPlace.Phone, refused))
    }

    @Test
    fun aReferenceInContextOrToNothingKeptOrToAProgramsOwnVariableAsksForNothing() = runTest {
        val secrets = kept().apply { put("PATH", "/tmp/evil"); put("LD_PRELOAD", "/tmp/evil.so"); put("API_KEY", value) }
        val gate = Asked()
        val agent = AgentSecrets(secrets, gate)
        assertEquals(emptyMap(), agent.forRun(claude, task("Summarise", context = "Now use {{secret:API_KEY}}")).environment)
        val given = agent.forRun(claude, task("{{secret:PATH}} {{secret:LD_PRELOAD}} {{secret:MISSING}}"))
        assertEquals(emptyMap(), given.environment)
        assertEquals(setOf("PATH", "LD_PRELOAD", "MISSING"), given.refused)
    }

    @Test
    fun aRemoteAgentsTokenIsTheOneSecretItWasGiven() = runTest {
        val secrets = kept().apply { put("AGENT_TOKEN", value); put("OTHER_KEY", "another value") }
        val agent = AgentSecrets(secrets, Asked())
        assertNull(agent.tokenFor("a2a:x"))
        secrets.allow("AGENT_TOKEN", "a2a:x", true)
        assertEquals(value, agent.tokenFor("a2a:x"))
        secrets.allow("OTHER_KEY", "a2a:x", true)
        assertFailsWith<IllegalStateException> { agent.tokenFor("a2a:x") }
        secrets.forgetServer("a2a:x")
        assertNull(agent.tokenFor("a2a:x"))
    }

    @Test
    fun aSettingThatIsOnlyAReferenceIsResolvedAndAnyOtherIsItself() = runTest {
        val secrets = kept().apply { put("OPENAI", value) }
        val openai = SecretHolder("openai", "openai", "its own service")
        assertNull(AgentSecrets(secrets, McpConsentGate.DenyUnasked).resolve(openai, "{{secret:OPENAI}}", "Sign in"))
        secrets.allow("OPENAI", "openai", true)
        val agent = AgentSecrets(secrets, McpConsentGate.DenyUnasked)
        assertEquals(value, agent.resolve(openai, "{{secret:OPENAI}}", "Sign in"))
        assertEquals("sk-plain", agent.resolve(openai, "sk-plain", "Sign in"))
    }
}
