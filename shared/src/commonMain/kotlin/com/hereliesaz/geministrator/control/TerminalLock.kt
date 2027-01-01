package com.hereliesaz.geministrator.control

/** The keeper's terminal passphrase as the host knows it (docs/MCP.md): only a check of the desk key made from it. */
interface TerminalLock {
    /** False until the keeper has set a passphrase. */
    val isSet: Boolean

    /** True where [key] is the one made from the passphrase. */
    fun opens(key: String): Boolean
}
