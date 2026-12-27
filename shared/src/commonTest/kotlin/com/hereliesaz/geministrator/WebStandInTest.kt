package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.TaskRunId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.workflow.AgentProviderRegistry
import com.hereliesaz.geministrator.workflow.FailoverAdvice
import com.hereliesaz.geministrator.workflow.ManagedSessionRequest
import com.hereliesaz.geministrator.workflow.ProviderBackedManagedSessionGateway
import com.hereliesaz.geministrator.workflow.ProviderSelectionRequest
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A signed-in web account is used where its company's API key would have been. */
class WebStandInTest {
    private val api = Stub(ProviderCatalog.ANTHROPIC_ID, setOf(AgentCapability.PlanGeneration, AgentCapability.RepositoryRead))
    private val web = Stub(ProviderCatalog.CLAUDE_WEB_ID, setOf(AgentCapability.PlanGeneration))

    private suspend fun pick(vararg providers: AgentProvider, pin: String? = null, need: AgentCapability = AgentCapability.PlanGeneration, excluded: Set<String> = emptySet()) =
        AgentProviderRegistry(providers.toList(), inferenceSettings = MapSettings()).select(
            ProviderSelectionRequest(
                preferredProviderId = pin?.let(::AgentProviderId),
                requiredCapabilities = setOf(need),
                excludedProviderIds = excluded.map(::AgentProviderId).toSet(),
            ),
        ).id.value

    @Test
    fun theAccountIsUsedInsteadOfTheKey() = runTest {
        assertEquals(web.id.value, pick(api, web))
        assertEquals(web.id.value, pick(api, web, pin = api.id.value))
        // Signed in with no key at all: a role set to the key's Source still works.
        assertEquals(web.id.value, pick(web, pin = api.id.value))
    }

    @Test
    fun theKeyIsTheFallback() = runTest {
        assertEquals(api.id.value, pick(api, web, need = AgentCapability.RepositoryRead))
        assertEquals(api.id.value, pick(api, web, excluded = setOf(web.id.value)))
    }

    @Test
    fun aPinnedKeyIsStillTheFallbackWhenItsAccountFails() = runTest {
        val expired = Stub(ProviderCatalog.CLAUDE_WEB_ID, setOf(AgentCapability.PlanGeneration), fails = "HTTP 401 Unauthorized")
        val registry = AgentProviderRegistry(listOf(api, expired), inferenceSettings = MapSettings())
        val gateway = ProviderBackedManagedSessionGateway(registry, backgroundScope)
        val pinned = ProviderSelectionRequest(preferredProviderId = api.id, requiredCapabilities = setOf(AgentCapability.PlanGeneration))
        val handle = gateway.createSession(
            ManagedSessionRequest(
                providerSelection = pinned.copy(resolvedProviderId = expired.id),
                taskRequest = AgentTaskRequest(taskRunId = TaskRunId("t"), objective = "Do it", roleInstructions = "Do it.", acceptanceCriteria = emptyList()),
            ),
        )
        assertEquals(api.id, handle.providerId)
        // Failing later, the same: the step restarts, and the key takes it.
        assertIs<FailoverAdvice.Restart>(gateway.adviseFailover(expired.id, "HTTP 401 Unauthorized", pinned))
        // The key failing stops it: a pinned creature goes nowhere else.
        assertIs<FailoverAdvice.Stop>(gateway.adviseFailover(api.id, "HTTP 401 Unauthorized", pinned.copy(excludedProviderIds = setOf(expired.id))))
    }

    @Test
    fun everySiteHasASelectorAndACookie() {
        WebVendor.entries.forEach {
            assertTrue(it.sessionCookies.isNotEmpty() && it.boxSelector.isNotBlank() && it.answerSelector.isNotBlank() && it.busySelector.isNotBlank(), it.name)
        }
        assertEquals(WebVendor.entries.size, WebVendor.entries.mapNotNull { it.apiSourceId }.toSet().size + WebVendor.entries.count { it.apiSourceId == null })
    }

    private class Stub(name: String, private val can: Set<AgentCapability>, private val fails: String? = null) : AgentProvider {
        override val id = AgentProviderId(name)
        override suspend fun capabilities() = AgentCapabilities(supported = can)
        override suspend fun start(request: AgentTaskRequest): AgentRunHandle = fails?.let { error(it) } ?: AgentRunHandle(ProviderRunId("x"))
        override fun observe(runId: ProviderRunId): Flow<AgentEvent> = emptyFlow()
        override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted
        override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted
        override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
    }
}
