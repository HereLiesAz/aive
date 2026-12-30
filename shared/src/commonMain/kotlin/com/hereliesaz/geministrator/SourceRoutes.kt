package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.providers.cli.CliAgentStatus

/** The ways to hook into a Source that exist today. A way that is not built is not listed (a control with nothing behind it is not drawn). */
internal enum class SourceRouteKind { ApiKey, AccountSignIn, Keyless, LocalAgent, WebSession, WebAccountLink, KeylessMember }

/**
 * One way to hook into a Source, as its page says it. [agentId] names the local agent behind a [SourceRouteKind.LocalAgent] route, and [targetId]
 * the Source a [SourceRouteKind.WebAccountLink] route opens (the vendor's signed-in web account, which is a Source of its own).
 */
internal data class SourceRoute(val kind: SourceRouteKind, val title: String, val say: String, val agentId: String? = null, val targetId: String? = null)

/**
 * The vendors whose page holds every way in to them: their own Source (a key), their signed-in web account, their command-line agents, and any free
 * link of theirs. Claude, ChatGPT, Gemini, Grok, Kilo, Perplexity and Mistral, so far; a vendor with one way in is just its Source.
 */
internal val SOURCE_VENDORS: List<String> = listOf(
    ProviderCatalog.ANTHROPIC_ID, ProviderCatalog.OPENAI_ID, ProviderCatalog.GEMINI_ID, ProviderCatalog.XAI_ID, ProviderCatalog.KILO_ID,
    ProviderCatalog.PERPLEXITY_ID, ProviderCatalog.MISTRAL_ID,
)

/**
 * The Sources that are ways in to [sourceId]'s vendor rather than rows of their own: its signed-in web account, and Google's search route for Gemini
 * (a free link). They are connected, switched on and off, and removed on the vendor's page.
 */
internal fun memberSourcesOf(sourceId: String): List<String> = buildList {
    webAccountFor(sourceId)?.let(::add)
    if (sourceId == ProviderCatalog.GEMINI_ID) {
        add(ProviderCatalog.GOOGLE_AI_MODE_ID)
        add(ProviderCatalog.ANTIGRAVITY_AGENT_ID)
    }
    ProviderCatalog.GUEST_CHATS.forEach { (id, vendor) -> if (vendor.apiSourceId == sourceId) add(id) }
}

/** Every Source id [sourceId]'s page owns: itself, its member Sources and its command-line agents. */
internal fun vendorIds(sourceId: String): List<String> = listOf(sourceId) + memberSourcesOf(sourceId) + cliAgentsFor(sourceId)

/** The vendor whose page [id] is a way in to, or null when [id] is a row of its own. */
internal fun vendorOf(id: String): String? = SOURCE_VENDORS.firstOrNull { it != id && id in vendorIds(it) }

/** The web-account Source of a vendor's own Source (Anthropic's is Claude on the web), or null for a vendor with no chat site Aive signs in to. */
internal fun webAccountFor(sourceId: String): String? = WebVendor.standingInFor(sourceId)?.providerId

/**
 * The command-line agents that sign in to the same vendor's subscription as a Source (docs/Local-CLI-Agents.md): Claude Code is Anthropic's,
 * Codex is OpenAI's, and so on. A Source with none has no such route; agents with no Source of their own (Cursor, Aider, Goose...) are only
 * under Evolve › Local agents.
 */
internal fun cliAgentsFor(sourceId: String): List<String> = when (sourceId) {
    ProviderCatalog.ANTHROPIC_ID -> listOf("cli-claude")
    ProviderCatalog.OPENAI_ID -> listOf("cli-codex")
    ProviderCatalog.GEMINI_ID -> listOf("cli-gemini", "cli-antigravity")
    ProviderCatalog.XAI_ID -> listOf("cli-grok")
    ProviderCatalog.KILO_ID -> listOf("cli-kilo")
    else -> emptyList()
}

/**
 * The command-line agents this host can run that no vendor Source names ([cliAgentsFor]): Qwen Code, Copilot CLI, Amp and the rest. Each is a
 * Source of its own in the list (its page holds the agent's own controls), on a phone as on a computer, so it can be found without Settings.
 */
internal fun standaloneCliAgents(statuses: List<CliAgentStatus>): List<CliAgentStatus> {
    val vendors = SOURCE_VENDORS.flatMap(::cliAgentsFor).toSet()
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
    /** This device can sign in to the Source's own account in a browser for a credential ([SourceAccountSignIn]). */
    canAccountSignIn: Boolean = false,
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
    // Its own member Sources are ways in on this page: the signed-in account (its controls are drawn here) and a free link.
    memberSourcesOf(entry.id).forEach { target ->
        val member = ProviderCatalog.entry(target) ?: return@forEach
        when {
            ProviderCatalog.isWebSession(target) ->
                if (canSignIn && canConnectFree) add(SourceRoute(SourceRouteKind.WebAccountLink, member.displayName, "The same subscription, through its website instead of its command line or a key: nothing is billed per call.", targetId = target))
            canConnectFree -> add(SourceRoute(SourceRouteKind.KeylessMember, member.displayName, member.description, targetId = target))
        }
    }
    // Its row words itself ([SourceAccountRow]); it stands before the key because nothing has to be made or copied.
    if (canAccountSignIn && canSaveKey) add(SourceRoute(SourceRouteKind.AccountSignIn, entry.displayName, ""))
    if (takesKey(entry) && canSaveKey) {
        add(SourceRoute(SourceRouteKind.ApiKey, if (entry.keyOptional) "A key, if you have one" else "An API key", "From ${entry.displayName}'s own site. Each call is billed to that key."))
    }
}
