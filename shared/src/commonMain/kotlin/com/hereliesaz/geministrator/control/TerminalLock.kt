package com.hereliesaz.geministrator.control

/** The desk key as the host knows it (docs/MCP.md): locked with the keeper's terminal passphrase, checked and never read back. */
interface TerminalLock {
    /** False until the keeper has set a passphrase. */
    val isSet: Boolean

    /** True where [key] is the one the passphrase unlocks. */
    fun opens(key: String): Boolean
}
