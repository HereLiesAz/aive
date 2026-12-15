package com.hereliesaz.aive

import com.hereliesaz.geministrator.telemetry.TraceHeaderVault

/** The trace-export headers, sealed with the same Keystore key as the provider keys. */
internal class AndroidTraceHeaderVault(private val store: AndroidProviderCredentialStore) : TraceHeaderVault {
    override fun read(): String? = store.readSession(SLOT)

    override fun write(headers: String): Boolean = runCatching { store.writeSession(SLOT, headers) }.isSuccess

    override fun clear() = store.clearSession(SLOT)

    private companion object {
        const val SLOT = "trace-export-headers"
    }
}
