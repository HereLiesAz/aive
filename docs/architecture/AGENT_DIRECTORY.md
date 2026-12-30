# Remote agents and the Agent Directory

An A2A agent is a service somebody else operates. The Aive can call one as a Source, and it has an engine for finding them.

**What the world offers.** Evolve › Remote agents adds an agent by its address, with a token where it asks for one, lists and removes the connected ones, searches the directory (**Find an agent**) and offers the suggested ones (**Suggested agents**), in `AgentDirectoryPages.kt`. Letting one in from either reads its card first, as for a typed address.

| Layer | Code | Does |
|---|---|---|
| Discovery | `a2a/AgentDirectory.kt` | searches connected agents, suggestions and SearchA2A |
| Connection | `a2a/A2aAgentConnections.kt`, `A2aDrifters.read` | keeps a stable local `a2a:` ID and the Agent Card's address |
| Calls | `providers/llm/.../A2aAgentProvider.kt`, `workflow/AgentProviderRegistry.kt` | resolves the endpoint from a fresh card and applies the routing rules |

Finding an agent never adds a provider, starts a workflow, approves a gate or sends task context. A2A providers are **explicit-only**: they run only where the keeper assigned them, for example as a role's preferred Source, and never because a search result matched a task. Gates, the context-taint rule and repository permissions stay with the engine.

## Connecting and calling

1. The app fetches the Agent Card from the address, with no credentials and no redirects. It must offer a compatible JSON-RPC interface. Then the address and a cleaned name are stored, and the token goes to the credential store.
2. The keeper assigns the connected agent to a role.
3. When work is sent, `A2aClientApi.endpoint()` reads the card again and checks the endpoint's scheme and origin before it forwards the approved context or the token. If the agent fails, nothing is silently put in its place.

Fetching a card proves that the agent can be reached and speaks the protocol. It does not prove who publishes it: there is no certificate, DNSSEC, transparency-log or signature check for A2A operators. The local `a2a:<host>` ID is a connection key, not an authenticated name.

## Searching

Nothing is contacted until somebody searches, and a search needs at least two characters. Only the search terms go out, to SearchA2A:

`GET https://searcha2a-api.hereliesaz.workers.dev/api/v1/directory?q=...`

- SearchA2A, which the Azphalt Store also uses, ranks its registry by meaning (`match_mode: semantic`) or by keyword when its model is unavailable (`keyword-fallback`), and the result says which. A rank is relevance only, never trust.
- If it is down or rate-limited, the app reads the published catalog, `https://raw.githubusercontent.com/HereLiesAz/searcha2a/agent-feed/site/api/v1/azphalt-listings.json`, filters it on the device and labels it **cached catalog**. The search terms do not go to that address.
- If both fail, connected agents and suggestions are still searched and the source is shown as unavailable.

Limits: a query of 120 characters, a response of 16 MiB, 30 entries for each source and in total. A response must declare `schema: 1` and `source: searcha2a`, and only records with `kind: a2a-agent`, `installable: false` and `verification: card_read_only` are accepted. Addresses that are not HTTPS, are IP literals or private hosts, or carry credentials, a query, a fragment or a malformed port are refused. Redirects are not followed. Results are merged by card address, keeping local connection state apart from the hit.

No credential, prompt, artifact or list of connected agents is sent. SearchA2A sees the query and the caller's IP address; GitHub sees the IP address when the fallback is read. The index is as old as its last crawl.

**Names.** An ANS name (`ans://nightly.2026-Q4.agent.example.org`) is kept exactly as published, and only as an **unverified** claim: the record must say `unverified`, and the name must end with the declared host. An invalid claim is dropped without dropping the agent. It is never a provider ID or a source of permission.

## Gateways

[agentgateway](https://github.com/agentgateway/agentgateway) can proxy A2A traffic and rewrites the card it serves so that clients go through it. Connect to the **gateway's** card address, not the hidden backend's. The Aive checks that card as usual, and the gateway's rules and The Aive's apply separately.

[agentregistry](https://github.com/agentregistry-dev/agentregistry) describes agents as resources that are not necessarily A2A Agent Cards. Do not make up an A2A identity or an endpoint from them.

## Extending

A new `AgentDirectorySource` may supply candidates and report failures. It cannot write connections or steer routing. Verified names would need explicit identity bindings with renewal and revocation. Failover between endpoints would need its own rules for origin and credentials, and must not move a pinned role to another operator without permission. Neither is built.

Tests: `AgentDirectoryTest`, `A2aDriftersTest`, `A2aAgentConnectionsTest`, `A2aAgentProviderTest`. SearchA2A's response format is in [its API reference](https://github.com/HereLiesAz/searcha2a/blob/main/docs/API.md).
