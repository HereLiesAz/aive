package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.telemetry.TraceHeaderVault

/** The trace-export headers in the desktop's protected store (Keychain, Secret Service or DPAPI); refused, never written to a file, where there is none. */
internal class DesktopTraceHeaderVault(private val store: DesktopChatBotCredentialStore) : TraceHeaderVault {
    override fun read(): String? = store.readSlot(SLOT)

    override fun write(headers: String): Boolean = store.writeSlot(SLOT, headers)

    override fun clear() = store.clearSlot(SLOT)

    private companion object {
        const val SLOT = "trace-export-headers"
    }
}
