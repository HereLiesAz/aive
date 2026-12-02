package com.hereliesaz.geministrator.providers.llm

import com.hereliesaz.geministrator.ProviderCatalog
import com.hereliesaz.geministrator.providers.MyEndpoints
import com.hereliesaz.geministrator.providers.ProviderBilling
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** A model the keeper runs on their own machine is free; one at a public address is judged by its key like any other. */
class MyEndpointBillingTest {
    @AfterTest
    fun clear() = MyEndpoints.all().forEach { MyEndpoints.remove(it.providerId) }

    @Test
    fun aLocalEndpointIsFreeAndARemoteOneWithAKeyBillsPerCall() {
        val local = MyEndpoints.add("Ollama", "http://localhost:11434/v1", "llama3.2")
        val remote = MyEndpoints.add("Router", "https://openrouter.ai/api/v1", "meta/llama")
        val localProvider = HostedLlmProviders.create(assertNotNull(HostedLlmProviders.entry(local.providerId)), ProviderCatalog.ANONYMOUS_CREDENTIAL)
        val remoteProvider = HostedLlmProviders.create(assertNotNull(HostedLlmProviders.entry(remote.providerId)), "sk-test-key-123456")
        assertEquals(ProviderBilling.Free, localProvider.billing)
        assertEquals(ProviderBilling.PerCall, remoteProvider.billing)
        assertEquals(setOf(local.providerId, remote.providerId), HostedLlmProviders.entries.map { it.id }.filter { MyEndpoints.isMyEndpoint(it) }.toSet())
    }
}
