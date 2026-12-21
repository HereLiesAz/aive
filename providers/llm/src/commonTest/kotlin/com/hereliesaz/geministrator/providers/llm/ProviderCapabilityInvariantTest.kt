package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.providers.cli.CliAgentSpecs
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Invariant 4's test gap (docs/THREAT_MODEL.md): every provider spec's claimed capabilities, walked in one place. The paths that keep a
 * repository change behind a human approval are closed elsewhere; this test fails when a provider starts claiming the power to change
 * something that no one decided it should, so adding such a claim means editing the allowlist below on purpose.
 */
class ProviderCapabilityInvariantTest {
    /** Capabilities that let a provider change something outside its own reply. */
    private val mutating = setOf(
        AgentCapability.RepositoryWrite,
        AgentCapability.ShellExecution,
        AgentCapability.PullRequestCreation,
        AgentCapability.Testing,
        AgentCapability.TestAuthoring,
    )

    /** What a text-only model may claim: writing up what it knows and plans, never an effect (the same set a habit may replay). */
    private val textSafe = setOf(
        AgentCapability.PlanGeneration,
        AgentCapability.PlanApproval,
        AgentCapability.Research,
        AgentCapability.Messaging,
    )

    @Test
    fun everyBuiltInTextProviderClaimsOnlyWhatATextOnlyModelMay() = runTest {
        val checked = mutableListOf<String>()
        HostedLlmProviders.builtInEntries.forEach { spec ->
            // The Moyai session is the one hosted protocol that claims effects (its own sandbox); it is not a text-only provider.
            if ("moyai-session" in spec.protocols) return@forEach
            // A provider that needs a browser, a local model file or a signed-in session cannot be built in a test; each is a TextLlmProvider
            // (one fixed capability set) when it can be, so a spec that is built stands for the kind.
            val credential = when {
                spec.accountScoped -> "test-account:test-token"
                spec.keyOptional -> ProviderCatalog.ANONYMOUS_CREDENTIAL
                else -> "test-key"
            }
            val provider = runCatching { HostedLlmProviders.create(spec, credential) }.getOrNull() ?: return@forEach
            val claimed = provider.capabilities().supported
            assertTrue(claimed.all { it in textSafe }, "${spec.id} claims ${claimed - textSafe}, which a text-only provider may not")
            assertTrue(claimed.none { it in mutating }, "${spec.id} claims a capability that changes things: ${claimed.filter { it in mutating }}")
            checked += spec.id
        }
        assertTrue(checked.size >= 10, "the walk reached only ${checked.size} providers: $checked")
    }

    @Test
    fun everyCliAgentSpecClaimsOnlyWhatItsSandboxAndTheKnownListAllow() {
        CliAgentSpecs.all.forEach { spec ->
            val claimed = spec.capabilities
            assertTrue(AgentCapability.PullRequestCreation !in claimed, "${spec.id} claims pull-request creation")
            assertTrue(AgentCapability.RepositoryRead in claimed, "${spec.id} cannot even read the repository")
            assertTrue(AgentCapability.PlanGeneration in claimed && AgentCapability.PlanApproval in claimed, "${spec.id} has no plan gate")
            assertTrue(spec.sandboxNote.isNotBlank(), "${spec.id} does not say what its sandbox does")
        }
        // Shell and testing: Codex alone (its own OS sandbox confines it). Writing the repository: exactly these, so a new CLI that claims it is a decision.
        assertEquals(listOf("cli-codex"), CliAgentSpecs.all.filter { AgentCapability.ShellExecution in it.capabilities }.map { it.id })
        assertEquals(listOf("cli-codex"), CliAgentSpecs.all.filter { AgentCapability.Testing in it.capabilities }.map { it.id })
        assertEquals(
            setOf("cli-claude", "cli-codex", "cli-gemini", "cli-qwen", "cli-grok", "cli-copilot", "cli-cursor", "cli-aider"),
            CliAgentSpecs.all.filter { AgentCapability.RepositoryWrite in it.capabilities }.map { it.id }.toSet(),
        )
    }
}
