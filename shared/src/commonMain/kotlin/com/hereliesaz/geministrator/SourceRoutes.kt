package com.hereliesaz.geministrator

/** The ways to hook into a Source that exist today. A way that is not built is not listed (a control with nothing behind it is not drawn). */
internal enum class SourceRouteKind { ApiKey, Keyless, LocalAgent }

/** One way to hook into a Source, as its page says it. [agentId] names the local agent behind a [SourceRouteKind.LocalAgent] route. */
internal data class SourceRoute(val kind: SourceRouteKind, val title: String, val say: String, val agentId: String? = null)

/**
 * The command-line agents that sign in to the same vendor's subscription as a Source (docs/Local-CLI-Agents.md): Claude Code is Anthropic's,
 * Codex is OpenAI's, and so on. A Source with none has no such route; agents with no Source of their own (Cursor, Aider, Goose...) are only
 * under Settings › Local agents.
 */
internal fun cliAgentsFor(sourceId: String): List<String> = when (sourceId) {
    ProviderCatalog.ANTHROPIC_ID -> listOf("cli-claude")
    ProviderCatalog.OPENAI_ID -> listOf("cli-codex")
    ProviderCatalog.GEMINI_ID -> listOf("cli-gemini")
    ProviderCatalog.XAI_ID -> listOf("cli-grok")
    else -> emptyList()
}

/**
 * Every way to hook into [entry] on this device, in the order a keeper would reach for them: free first, then the subscription's own agent, then a
 * key that bills each call. [localAgents] are the ids of the local agents this device knows about (empty where there is no host for them).
 */
internal fun sourceRoutes(
    entry: ProviderCatalogEntry,
    canSaveKey: Boolean,
    canConnectFree: Boolean,
    localAgents: Map<String, String>,
): List<SourceRoute> = buildList {
    if (entry.keyOptional && canConnectFree) {
        add(SourceRoute(SourceRouteKind.Keyless, "Free, no key", "Connect it and it answers without an account."))
    }
    cliAgentsFor(entry.id).forEach { agentId ->
        val name = localAgents[agentId] ?: return@forEach
        add(SourceRoute(SourceRouteKind.LocalAgent, "$name on this device", "Uses your own ${entry.displayName} subscription through its command-line agent: nothing is billed per call.", agentId))
    }
    if (takesKey(entry) && canSaveKey) {
        add(SourceRoute(SourceRouteKind.ApiKey, if (entry.keyOptional) "A key, if you have one" else "An API key", "From ${entry.displayName}'s own site. Each call is billed to that key."))
    }
}
