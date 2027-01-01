package com.hereliesaz.geministrator

import java.util.prefs.Preferences

/** Source keys in this computer's protected store: one store for the app and the terminal engine. */
class DesktopProviderCredentialStore {
    // Preferences hold only Windows DPAPI ciphertext and the keyless marker.
    private val fallback = Preferences.userRoot().node(PREFERENCES_NODE)

    fun read(providerId: String): String? {
        if (!CredentialTool.isSafeAccountId(providerId)) return null
        val secure = readFromKeychain(providerId)
            ?: readWindowsDpapi(providerId)
        if (secure != null) return secure
        // A keyless link holds no secret, so it needs no keychain: it works where none exists.
        if (fallback.get(keylessKey(providerId), null) != null) return ProviderCatalog.ANONYMOUS_CREDENTIAL
        return null
    }

    fun readAll(): Map<String, String> = buildMap {
        ProviderCatalog.entries.forEach { entry ->
            read(entry.id)?.let { put(entry.id, it) }
        }
    }

    fun write(providerId: String, apiKey: String) {
        require(ProviderCatalog.entry(providerId) != null) { "Unknown provider $providerId" }
        require(CredentialTool.isSafeAccountId(providerId)) { "Unsupported provider id $providerId" }
        val clean = apiKey.trim()
        require(clean.isNotEmpty()) { "API key is required" }
        if (clean == ProviderCatalog.ANONYMOUS_CREDENTIAL) {
            deleteFromKeychain(providerId)
            fallback.put(keylessKey(providerId), "1")
            fallback.flush()
            return
        }
        fallback.remove(keylessKey(providerId))
        require(writeSecure(providerId, clean)) {
            "No protected credential backend is available for this desktop platform"
        }
        fallback.remove(providerId)
        fallback.flush()
    }

    fun clear(providerId: String) {
        // An id that could not have been stored is never handed to a credential tool.
        if (CredentialTool.isSafeAccountId(providerId)) deleteFromKeychain(providerId)
        if (os.contains("win")) fallback.remove(windowsDpapiKey(providerId))
        fallback.remove(providerId)
        fallback.remove(keylessKey(providerId))
        fallback.flush()
    }

    /**
     * A signed-in web session (the cookies of a chat site, docs/Web-Sessions.md): longer than a key, so it is kept in pieces under
     * `<id>.session.0`, `.1`, ... in the same protected places a key is (the keychain, the Secret Service, or Windows DPAPI). False when this
     * computer has no protected place, and then nothing is kept.
     */
    fun writeSession(providerId: String, cookies: String): Boolean {
        val clean = cookies.trim()
        if (clean.isEmpty()) return false
        clearSession(providerId)
        val pieces = clean.chunked(SESSION_PIECE_CHARS)
        pieces.forEachIndexed { index, piece ->
            val slot = sessionSlot(providerId, index)
            if (!CredentialTool.isSafeAccountId(slot) || !writeSecure(slot, piece)) {
                clearSession(providerId)
                return false
            }
        }
        return true
    }

    fun readSession(providerId: String): String? {
        val pieces = generateSequence(0) { it + 1 }
            .map { index -> sessionSlot(providerId, index).takeIf(CredentialTool::isSafeAccountId)?.let { slot -> readFromKeychain(slot) ?: readWindowsDpapi(slot) } }
            .takeWhile { it != null }
            .take(MAX_SESSION_PIECES)
            .filterNotNull()
            .toList()
        return pieces.joinToString("").takeIf(String::isNotEmpty)
    }

    fun clearSession(providerId: String) {
        for (index in 0 until MAX_SESSION_PIECES) {
            val slot = sessionSlot(providerId, index)
            if (!CredentialTool.isSafeAccountId(slot)) return
            // Pieces are written in order, so the first one that is not there is the end of the session.
            if ((readFromKeychain(slot) ?: readWindowsDpapi(slot)) == null) break
            deleteFromKeychain(slot)
            if (os.contains("win")) fallback.remove(windowsDpapiKey(slot))
        }
        fallback.flush()
    }

    private fun sessionSlot(providerId: String, index: Int) = "$providerId.session.$index"

    private companion object {
        /** Small enough that a piece's DPAPI ciphertext stays well under a preferences value's 8 KB limit. */
        const val SESSION_PIECE_CHARS = 2_500
        const val MAX_SESSION_PIECES = 12

        fun keylessKey(providerId: String): String = "__keyless__:$providerId"

        const val PREFERENCES_NODE = "com/hereliesaz/aive/provider-credentials"
        const val KEYCHAIN_SERVICE = "com.hereliesaz.aive"
        const val DPAPI_PREFIX = "__dpapi__:"

        val os: String get() = System.getProperty("os.name", "").lowercase()

        fun readFromKeychain(providerId: String): String? {
            val command = when {
                os.contains("mac") -> listOf(
                    "security", "find-generic-password",
                    "-s", KEYCHAIN_SERVICE,
                    "-a", providerId,
                    "-w",
                )
                os.contains("nux") || os.contains("nix") || os.contains("bsd") -> listOf(
                    "secret-tool", "lookup",
                    "service", KEYCHAIN_SERVICE,
                    "account", providerId,
                )
                else -> return null
            }
            return CredentialTool.run(command)?.takeIf { it.ok }?.output?.trim()?.takeIf(String::isNotEmpty)
        }

        fun writeToKeychain(providerId: String, apiKey: String): Boolean = runCatching {
            when {
                os.contains("mac") -> {
                    // Delete first to avoid duplicate-item errors.
                    CredentialTool.run(
                        listOf(
                            "security", "delete-generic-password",
                            "-s", KEYCHAIN_SERVICE,
                            "-a", providerId,
                        ),
                    )
                    MacKeychain.addGenericPassword(KEYCHAIN_SERVICE, providerId, apiKey)
                }
                os.contains("win") -> false
                os.contains("nux") || os.contains("nix") || os.contains("bsd") -> CredentialTool.run(
                    listOf(
                        "secret-tool", "store",
                        "--label", "Aive API key ($providerId)",
                        "service", KEYCHAIN_SERVICE,
                        "account", providerId,
                    ),
                    stdin = apiKey,
                )?.ok == true
                else -> false
            }
        }.getOrElse { false }

        fun writeSecure(providerId: String, apiKey: String): Boolean =
            if (os.contains("win")) writeWindowsDpapi(providerId, apiKey) else writeToKeychain(providerId, apiKey)

        fun windowsDpapiKey(providerId: String): String = DPAPI_PREFIX + providerId

        fun readWindowsDpapi(providerId: String): String? {
            if (!os.contains("win")) return null
            val encoded = Preferences.userRoot()
                .node(PREFERENCES_NODE)
                .get(windowsDpapiKey(providerId), null)
                ?.trim()
                ?.takeIf(String::isNotEmpty)
                ?: return null
            val script = """
                ${'$'}cipher = [Console]::In.ReadToEnd().Trim()
                ${'$'}bytes = [Convert]::FromBase64String(${'$'}cipher)
                ${'$'}plain = [Security.Cryptography.ProtectedData]::Unprotect(
                    ${'$'}bytes, ${'$'}null, [Security.Cryptography.DataProtectionScope]::CurrentUser
                )
                [Console]::Out.Write([Text.Encoding]::UTF8.GetString(${'$'}plain))
            """.trimIndent()
            return CredentialTool.run(
                listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script),
                stdin = encoded,
            )?.takeIf { it.ok }?.output?.takeIf(String::isNotBlank)
        }

        fun writeWindowsDpapi(providerId: String, apiKey: String): Boolean {
            if (!os.contains("win")) return false
            return runCatching {
                val script = """
                    ${'$'}plain = [Console]::In.ReadToEnd()
                    ${'$'}bytes = [Text.Encoding]::UTF8.GetBytes(${'$'}plain)
                    ${'$'}cipher = [Security.Cryptography.ProtectedData]::Protect(
                        ${'$'}bytes, ${'$'}null, [Security.Cryptography.DataProtectionScope]::CurrentUser
                    )
                    [Console]::Out.Write([Convert]::ToBase64String(${'$'}cipher))
                """.trimIndent()
                val encoded = CredentialTool.run(
                    listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script),
                    stdin = apiKey,
                )?.takeIf { it.ok }?.output?.trim().orEmpty()
                val ok = encoded.isNotEmpty()
                if (ok) {
                    val prefs = Preferences.userRoot().node(PREFERENCES_NODE)
                    prefs.put(windowsDpapiKey(providerId), encoded)
                    prefs.flush()
                }
                ok
            }.getOrElse { false }
        }

        fun deleteFromKeychain(providerId: String) = runCatching {
            when {
                os.contains("mac") -> CredentialTool.run(
                    listOf(
                        "security", "delete-generic-password",
                        "-s", KEYCHAIN_SERVICE,
                        "-a", providerId,
                    ),
                )
                os.contains("nux") || os.contains("nix") || os.contains("bsd") -> CredentialTool.run(
                    listOf(
                        "secret-tool", "clear",
                        "service", KEYCHAIN_SERVICE,
                        "account", providerId,
                    ),
                )
                else -> null
            }
        }
    }
}
