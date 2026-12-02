package com.hereliesaz.geministrator.workflow

import com.hereliesaz.geministrator.domain.AgentCapability
import com.hereliesaz.geministrator.domain.AgentProviderId
import com.hereliesaz.geministrator.domain.ProviderRunId
import com.hereliesaz.geministrator.persistence.InMemorySettings
import com.hereliesaz.geministrator.providers.AgentCapabilities
import com.hereliesaz.geministrator.providers.AgentEvent
import com.hereliesaz.geministrator.providers.AgentProvider
import com.hereliesaz.geministrator.providers.AgentRunHandle
import com.hereliesaz.geministrator.providers.AgentTaskRequest
import com.hereliesaz.geministrator.providers.ProviderActionResult
import com.hereliesaz.geministrator.providers.ProviderBilling
import com.hereliesaz.geministrator.providers.SourcePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class BilledFake(name: String, override val billing: ProviderBilling, override val explicitOnly: Boolean = false) : AgentProvider {
    override val id = AgentProviderId(name)
    override suspend fun capabilities() = AgentCapabilities(supported = setOf(AgentCapability.RepositoryRead))
    override suspend fun start(request: AgentTaskRequest) = AgentRunHandle(ProviderRunId("$id-run"))
    override fun observe(runId: ProviderRunId): Flow<AgentEvent> = emptyFlow()
    override suspend fun sendMessage(runId: ProviderRunId, message: String) = ProviderActionResult.Accepted
    override suspend fun approvePlan(runId: ProviderRunId) = ProviderActionResult.Accepted
    override suspend fun cancel(runId: ProviderRunId) = ProviderActionResult.Accepted
}

/** "Use my subscriptions first": what costs nothing more goes first, a key that bills every call can be shut out, and a pinned creature is left alone. */
class SubscriptionFirstTest {
    private val cli = BilledFake("cli", ProviderBilling.Subscription)
    private val local = BilledFake("local", ProviderBilling.Free)
    private val key = BilledFake("key", ProviderBilling.PerCall)
    private val gateway = BilledFake("gateway", ProviderBilling.FreeGateway)

    private fun registry(preference: SourcePreference, vararg providers: AgentProvider) =
        AgentProviderRegistry(providers.toList(), inferenceSettings = InMemorySettings(), preference = { preference })

    private val auto = ProviderSelectionRequest(requiredCapabilities = setOf(AgentCapability.RepositoryRead), failoverAllowed = true)

    @Test
    fun theSubscriptionComesBeforeTheLocalOneBeforeTheKeyBeforeTheGateway() = runBlocking<Unit> {
        val on = SourcePreference(subscriptionFirst = true)
        assertEquals("cli", registry(on, gateway, key, local, cli).select(auto).id.value)
        assertEquals("local", registry(on, gateway, key, local).select(auto).id.value)
        assertEquals("key", registry(on, gateway, key).select(auto).id.value)
    }

    @Test
    fun withTheKeyShutOutItIsNeverUsedAndTheFailureSaysWhy() = runBlocking<Unit> {
        val strict = SourcePreference(subscriptionFirst = true, allowPerCall = false)
        assertEquals("gateway", registry(strict, key, gateway).select(auto).id.value)
        val failure = assertFailsWith<IllegalStateException> { registry(strict, key).select(auto) }
        assertTrue("bill every call are switched off" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun aCreaturePinnedToAKeyKeepsItWhateverThePreference() = runBlocking<Unit> {
        val strict = SourcePreference(subscriptionFirst = true, allowPerCall = false)
        val pinned = auto.copy(preferredProviderId = key.id, failoverAllowed = false)
        assertEquals("key", registry(strict, cli, key).select(pinned).id.value)
    }

    @Test
    fun withThePreferenceOffNothingChanges() = runBlocking<Unit> {
        val off = SourcePreference(subscriptionFirst = false)
        val chosen = List(4) { registry(off, key, gateway).select(auto).id.value }
        assertTrue("gateway" !in chosen, "a gateway stays the last resort: $chosen")
    }
}
