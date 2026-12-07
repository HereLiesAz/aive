package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.CliAgentStatus

/** The ways to hook into a Source that exist today. A way that is not built is not listed (a control with nothing behind it is not drawn). */
internal enum class SourceRouteKind { ApiKey, Keyless, LocalAgent, WebSession, WebAccountLink }

/**
 * One way to hook into a Source, as its page says it. [agentId] names the local agent behind a [SourceRouteKind.LocalAgent] route, and [targetId]
 * the Source a [SourceRouteKind.WebAccountLink] route opens (the vendor's signed-in web account, which is a Source of its own).
 */
internal data class SourceRoute(val kind: SourceRouteKind, val title: String, val say: String, val agentId: String? = null, val targetId: String? = null)

/** The web-account Source of a vendor's own Source (Anthropic's is Claude on the web), or null for a vendor with no chat site Aive signs in to. */
internal fun webAccountFor(sourceId: String): String? = when (sourceId) {
    ProviderCatalog.ANTHROPIC_ID -> ProviderCatalog.CLAUDE_WEB_ID
    ProviderCatalog.OPENAI_ID -> ProviderCatalog.CHATGPT_WEB_ID
    ProviderCatalog.GEMINI_ID -> ProviderCatalog.GEMINI_WEB_ID
    else -> null
}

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
 * The command-line agents this host can run that no vendor Source names ([cliAgentsFor]): Qwen Code, Copilot CLI, Amp and the rest. Each is a
 * Source of its own in the list (its page holds the agent's own controls), on a phone as on a computer, so it can be found without Settings.
 */
internal fun standaloneCliAgents(statuses: List<CliAgentStatus>): List<CliAgentStatus> {
    val vendors = listOf(ProviderCatalog.ANTHROPIC_ID, ProviderCatalog.OPENAI_ID, ProviderCatalog.GEMINI_ID, ProviderCatalog.XAI_ID).flatMap(::cliAgentsFor).toSet()
    return statuses.filter { it.offered && it.spec.id !in vendors }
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
    /** This device can sign in to a chat site and keep the session (docs/Web-Sessions.md). */
    canSignIn: Boolean = false,
): List<SourceRoute> = buildList {
    // A command-line agent listed as a Source of its own has one way in: itself, under its own sign-in.
    if (ProviderCatalog.isCliAgent(entry.id)) {
        localAgents[entry.id]?.let { name ->
            add(SourceRoute(SourceRouteKind.LocalAgent, "$name on this device", "Runs its command-line agent under its own sign-in: nothing is billed per call by Aive.", entry.id))
        }
        return@buildList
    }
    val web = ProviderCatalog.isWebSession(entry.id)
    // A web account is signed in to, not connected by a tap: the free route is not offered for it.
    if (entry.keyOptional && canConnectFree && !web) {
        add(SourceRoute(SourceRouteKind.Keyless, "Free, no key", "Connect it and it answers without an account."))
    }
    cliAgentsFor(entry.id).forEach { agentId ->
        val name = localAgents[agentId] ?: return@forEach
        add(SourceRoute(SourceRouteKind.LocalAgent, "$name on this device", "Uses your own ${entry.displayName} subscription through its command-line agent: nothing is billed per call.", agentId))
    }
    if (web && canSignIn && canConnectFree) {
        add(SourceRoute(SourceRouteKind.WebSession, "Your ${entry.displayName.substringBefore(" (")} account", "Sign in once on its own website. Aive keeps only the session, in this device's secure store, and uses your subscription: nothing is billed per call."))
    }
    if (canSignIn && canConnectFree) webAccountFor(entry.id)?.let { target ->
        ProviderCatalog.entry(target)?.let { account ->
            add(SourceRoute(SourceRouteKind.WebAccountLink, account.displayName, "The same subscription, through its website instead of its command line or a key.", targetId = target))
        }
    }
    if (takesKey(entry) && canSaveKey) {
        add(SourceRoute(SourceRouteKind.ApiKey, if (entry.keyOptional) "A key, if you have one" else "An API key", "From ${entry.displayName}'s own site. Each call is billed to that key."))
    }
}
