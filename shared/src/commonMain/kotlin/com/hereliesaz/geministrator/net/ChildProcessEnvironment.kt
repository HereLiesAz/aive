package com.hereliesaz.geministrator.net

/**
 * The environment a program the app starts is given: an allowlist, so what the app was launched with (API keys,
 * repository tokens, `GIT_*`) is not handed to a CLI agent or an MCP server process just because it was there.
 * Names match without regard to case (Windows). One list serves both, so they cannot drift apart.
 */
object ChildProcessEnvironment {
    val BASE: List<String> = listOf(
        "PATH", "HOME", "USER", "USERNAME", "LOGNAME", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "TMPDIR", "TMP", "TEMP",
        "XDG_CONFIG_HOME", "XDG_DATA_HOME", "XDG_CACHE_HOME", "XDG_STATE_HOME",
        "SYSTEMROOT", "SYSTEMDRIVE", "COMSPEC", "PATHEXT", "WINDIR", "USERPROFILE", "APPDATA", "LOCALAPPDATA", "PROGRAMDATA",
        "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY", "ALL_PROXY", "SSL_CERT_FILE", "SSL_CERT_DIR", "NODE_EXTRA_CA_CERTS", "REQUESTS_CA_BUNDLE",
        // The person's own refusals of usage reporting: dropped, the program would report after they said no.
        "DO_NOT_TRACK", "DISABLE_TELEMETRY", "DISABLE_ERROR_REPORTING", "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC",
    )

    /**
     * What a program also needs in Termux: where Termux is, and the library it preloads so that a script naming
     * `/usr/bin/env` or `/bin/sh`, paths Android does not have, still starts.
     */
    private val TERMUX: List<String> = listOf("PREFIX", "LD_PRELOAD")

    /** The entries of [inherited] whose names are in [BASE] or [extra], and in Termux also [TERMUX]. */
    fun allowed(inherited: Map<String, String>, extra: List<String> = emptyList()): Map<String, String> {
        val termux = inherited["PREFIX"]?.contains("com.termux") == true
        val names = BASE + extra + if (termux) TERMUX else emptyList()
        return inherited.filterKeys { key -> names.any { it.equals(key, ignoreCase = true) } }
    }
}
