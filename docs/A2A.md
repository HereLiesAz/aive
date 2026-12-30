# A2A (Agent2Agent)

The Aive speaks Google's [Agent2Agent protocol](https://a2a-protocol.org) over its JSON-RPC binding, in both directions:

- **Client:** a role can delegate its task to a remote A2A agent. Evolve › **Remote agents** › **Add an agent** lets one in: give its address (and a token if it asks for one); the Agent Card is read first, and only a card that can be spoken to is kept (see below).
- **Server (the desktop app, the Android GitHub build and `aive serve`, off until the keeper turns it on, this computer only):** other agents on the same computer that hold its token can start runs in The Aive. On the desktop, **Open to this network** (off by default) lets allowed computers on the local network do the same. The switches are in **Settings** (the last item of the rail) under **This device**, as **Agent server**.

The Aive writes the current specification (1.0): `SendMessage`/`GetTask`/`CancelTask`, ProtoJSON enums such as `TASK_STATE_COMPLETED`, and parts without `kind`. It reads both 1.0 and the widely deployed 0.3 (`message/send`, `tasks/get`, `tasks/cancel`, lowercase states, `kind` members). The codec is `shared/.../a2a/A2aProtocol.kt`.

The existing duplex MCP channel ([DUPLEX_MCP](architecture/DUPLEX_MCP.md)) is separate and unchanged.

## Client: remote agents as sources

Evolve › Remote agents › **Add an agent** takes the agent's address (a bare address reads `/.well-known/agent-card.json`) and, if it asks for one, a token. The card is read first, with no token and no redirects (`A2aDrifters.read`); a card that cannot be spoken to is refused in words (no card, not reachable, not a card, no JSON-RPC) and nothing is kept. A good one is stored (`A2aAgentConnections.add`), linked as a Source and appears under **Works with** on the role card's **Role** tab. **Remove** asks once, then forgets it and its token.

**What the code does when a connection is made** (`A2aAgentConnections`, `A2aDrifters`):

- A remote agent is never selected automatically: a role must prefer its provider.
- The URL is kept in Settings (`A2aAgentConnections`). The token goes in the platform credential store under the provider id `a2a:<host>`. A publisher-defined versioned name picked from SearchA2A's ANS results is kept as an **unverified** label after the card validates; it never replaces the local provider ID or becomes authorization. Removing a connection forgets both.
- Its token can be one of your [secrets](architecture/MCP_HOST.md#secrets) instead: switch the agent on under that secret in Evolve › Tools › **Secrets**.
- A remote A2A agent is a service hosted by its operator, not an Azphalt package. The remote source cannot approve Aive's gates or gain repository authority. No role is created implicitly.

**Agent directory and suggestions.** Evolve › Remote agents offers both: **Find an agent** and **Suggested agents**. `AgentDirectory` sends only the search phrase, on an explicit request, to [SearchA2A](https://searcha2a.azphalt.store/): embeddings when available, keyword matching (labelled as such) when not, and a keyword filter over SearchA2A's published read-only catalog on GitHub if its API is down. It does not call a2aregistry.org. A result never connects or assigns an agent. `A2aDrifterSeeds.SEEDS` holds two suggested agents; nothing is fetched from a suggestion unless it is connected, and a suggestion can be hidden on this device. See [Agent directory](architecture/AGENT_DIRECTORY.md).

A seed must need no key, serve its JSON-RPC endpoint on its card's origin, and answer `SendMessage` with something useful for free. Each entry records when and how it was checked. If a suggested agent stops answering, take it out of `SEEDS`.

**When it runs.** `A2aAgentProvider` is `explicitOnly`. The router never picks it on its own; it runs only for roles that prefer it, or tasks that require it by id. Its role must prefer it (the card's **Role** tab, **Works with**). It offers `PlanGeneration`, `PlanApproval` (through the engine-owned plan gate), `Messaging` and `Research`, and no repository access.

**A task's life:**

1. The Aive reads the card and uses the first `JSONRPC` interface. The interface's `protocolVersion` picks 1.0 or 0.3. Other bindings (gRPC, HTTP+JSON) are not spoken.
2. `SendMessage` sends one user message. It carries the objective, role instructions, acceptance criteria and approved upstream context as a text part, plus `metadata.aiveTaskRunId`. The remote task id becomes the provider run id, so a restart reconnects (`GetTask`) instead of sending the task again.
3. The Aive polls `GetTask` (every 2 s, for at most 6 h; 5 failed polls in a row end it). Streaming and push notifications are not used.
4. A message to the agent goes out as `SendMessage` with the task's `taskId` and `contextId`. This is how an `input-required` task gets its input: the agent's question is a card in the Asks stack with a line to answer in ([Agent UI](Agent-UI.md)), and the keeper's words are the message.
5. Cancelling the task sends `CancelTask`. A remote "not cancelable" or "not found" counts as already over.

If the agent answers `SendMessage` with a message instead of a task, that message is the whole result. It does not survive a restart.

| A2A task state | The Aive |
|---|---|
| `submitted`, `working` | Progress |
| `input-required` | Progress "waiting for your reply", and the agent's question to the keeper (a stand-in line when it sent no words). The creature waits on you |
| `auth-required` | Progress; The Aive cannot supply other credentials |
| `completed` | Artifacts, then Completed |
| `failed`, `rejected`, `canceled` | Failed, with the agent's status message |
| `unknown` (or anything unrecognized) | Progress; never treated as success |

**Artifacts.** On `completed`, the text and data parts of the remote artifacts become one text artifact (Markdown) for each kind the task requires (`CommandOutput` when it requires none). If there are no artifacts, the final status message is used. File parts with an `http(s)` URL become link artifacts. Inline file bytes are named but not kept. Artifact metadata carries `a2aTaskId`.

**Safety:**

- The card URL and the JSON-RPC endpoint must be `https://`, or `http://` to a loopback or private-network host (`CleartextPolicy`).
- When a token is set, the endpoint must be on the card's origin. A card cannot send the token anywhere else.
- Redirects are not followed, and the card is fetched without the token.
- Remote output is opaque text and links. The runtime never executes it.
- Remote output is external content (`THREAT_MODEL.md`, Context provenance). The provider labels its artifacts `ExternalContent`, and the runtime labels whatever an `a2a:` provider produced `ExternalContent` whatever the role (`outputProvenanceOnProvider`). A task that can change things and reads it waits at a context-taint gate for a person.

## Server: The Aive as an A2A agent (desktop)

The keeper turns it on in **Settings › This device › Connections › Agent server**. That row shows the address it listens on, and has **Copy token** and **New token**.

- **Off by default, and the choice is kept.** The switch is stored only when the keeper presses it (Java preferences node `com/hereliesaz/aive/a2a-server`, key `enabled`). A device that never pressed it gets the server off, because it opens a port. The default lives in `a2aServerEnabled` (`A2aServerSetting.kt`).
- **Address.** It listens on loopback only, `http://127.0.0.1:41241`. Set `AIVE_A2A_PORT` to use a different port (1024 to 65535).
- **Port in use.** If another program holds the port, the server stays off for this session and the row says so in plain words ("Port N is held by another program."). The rest of The Aive works as usual. It starts off the UI thread, so a slow keychain does not hold up the window.
- **Window closed.** While the server is on, closing the window leaves the app in the system tray and the server goes on, where the system has a tray ([Remote API](Remote-API.md#with-the-window-closed)).
- **Requests from browsers.** Requests whose `Host` header is not `127.0.0.1`, `localhost` or `[::1]` are refused, against DNS rebinding. No CORS headers are sent.
- **Token.** 32 random bytes, base64url, made on the first start and kept in the OS keychain (macOS Keychain, Secret Service, Windows DPAPI). It is never written to a log, shown on screen or put in the Agent Card. Without one, the token exists in memory only, changes on every start, and the row says so. **Copy token** puts it on the clipboard and it is never shown. **New token** locks out every holder of the old one.

| Request | Auth | Result |
|---|---|---|
| `GET /.well-known/agent-card.json` (also `/.well-known/agent.json`) | none | The Agent Card (1.0 shape) |
| `POST /a2a` JSON-RPC | `Authorization: Bearer <token>` | See below; `401` with `WWW-Authenticate: Bearer` otherwise |

### Open to this network

Under the Agent server row, **Open to this network** is off by default, separately from the server's own switch. The switch is kept once pressed (preferences key `lan`; `a2aServerOpenToNetwork`). Turning it on or off restarts the server on the other address; a launch still queued at that moment fails, as when the server is turned off.

- **Binding.** While on, the server binds every IPv4 interface (`0.0.0.0`) on the same port. This computer still reaches it at `127.0.0.1`. The row lists the Agent Card URL on each of this computer's IPv4 addresses (up, not loopback, not link-local), re-read every 30 seconds. IPv6 is not served. A single interface cannot be chosen.
- **Host check.** A request's `Host` must still be a loopback name, or one of this computer's own addresses as an IP literal. Host names are refused, so DNS rebinding still fails.
- **Who may call.** A caller from another computer needs the bearer token *and* its IP address on the keeper's allowlist (preferences key `lan-allowed`). A caller with the right token whose address is not listed gets `403` and appears on the row as "`<address>` is asking", with **Allow**. Allowed addresses are listed ("`<address>` allowed") with **Forget**. A caller without the token gets `401` and is never listed, so scanners cannot fill the list. At most 8 waiting addresses are shown, newest first. Callers on this computer need no entry. While the switch is off, every non-loopback caller is refused, card included.
- **Why an allowlist and not an Ask card.** An approval card in the Asks stack would need a new kind of wait that belongs to no run, plus a pending-client queue across restarts. The allowlist is deny-by-default, needs one keeper action per computer, is decided where the switch lives, and the "is asking" line gives the same first-contact prompt without new plumbing. It is keyed by address, not identity: see the threat model's residual risks.
- **Rate limit.** `SendMessage` is limited to 6 calls a minute per client (each network address; this computer counts as one client), whether or not the launch is accepted. Over the limit the answer is HTTP `429` with `Retry-After` in seconds. `GetTask` and `CancelTask` are not limited.
- **Agent Card.** A caller that reached the server at a network address gets a card whose interface URL is `https://<that address>:<port>/a2a`. A caller on loopback gets the loopback URL. With the switch off the card never names a network address. The card is public, as A2A discovery expects, so anyone on the network can read it while the switch is on.
- **Encrypted, with a certificate you pin.** Open to the network, the server speaks HTTPS only, on this computer's loopback address too (loopback only, it stays plain HTTP). The certificate is self-signed: the JDK has no public API to make one, so the `keytool` of the running runtime makes a P-256 key once, kept in a PKCS12 file in the user's data folder (owner-only where the file system has permissions) with its password in the OS keychain, as the bearer token is. Nothing else vouches for a self-signed certificate, so the Agent server row shows its SHA-256 fingerprint ("Pin this certificate: ..."): give it to the other computer and have it pin that (`openssl s_client -connect HOST:PORT </dev/null | openssl x509 -noout -fingerprint -sha256` prints the same form). A client that cannot pin cannot use the network switch. Where the keychain cannot keep the password, a new certificate is made on the next start and the fingerprint changes. If a certificate cannot be made (a runtime without `keytool`), the server does not open to the network: it never falls back to plain HTTP. The token still travels inside TLS, so press **New token** after using it on a network you do not trust, as before.

**The card** names one `JSONRPC` interface at `/a2a`, protocol version `1.0`, and declares an HTTP Bearer scheme (`securitySchemes.bearer.httpAuthSecurityScheme`). Streaming and push notifications are `false`. Its skills are `hive` ("Run a hive") followed by one `role:<id>` skill per enabled role in the swarm. The roles describe who the planner can staff; every message is planned the same way.

**Methods.** 1.0 names are answered in 1.0 shapes and 0.3 names in 0.3 shapes. A request with an `A2A-Version` header other than `0.3` or `1.0` gets `-32009`.

- **`SendMessage` / `message/send`.** The text parts become the objective (at most 20,000 characters). The request is queued as an `ExternalWorkflowLaunchRequest`, and the world's runtime launches it as a new run in a new project named `A2A: <first words>`. The run's objective is marked as external content (it came from another agent, not the keeper), so a step that can change something waits at a context-taint gate. The result is the task, `submitted`. When the launch finishes it becomes `working` (bound to the new run) or `failed`, with the reason.
  - The task is `rejected` while another launch is queued. A run that is unfinished does not matter: the new one goes on beside it and is put on show.
  - A message carrying a `taskId` gets `-32004`. A text-less message gets `-32005`.
- **`GetTask` / `tasks/get`.** Reads the run from the workflow store. `Created` maps to `submitted`. `Running` and `AwaitingHuman` map to `working`: the remote client cannot answer The Aive's gates, so they are not `input-required`. `Completed`, `Failed` and `Cancelled` map to `completed`, `failed` and `canceled`. The status message says "N/M tasks done" and the latest progress line. A completed task's artifacts are the text and `https` link artifacts of the run's final tasks, as the finished run lists what it made. `history` holds the original message.
- **`CancelTask` / `tasks/cancel`.** A queued launch is dropped. The task's run, if it is live, is cancelled through `ApplicationRuntime.cancelActiveRun`; the other runs go on. A finished task, or a run that is not live, gets `-32002`.
- **Everything else.** `SendStreamingMessage`, `SubscribeToTask`, `ListTasks` and `GetExtendedAgentCard` get `-32004`. Push-notification methods get `-32003`. Unknown methods get `-32601`.

**Other behavior:**

- Bodies over 1 MB get `413`.
- Tasks live in memory (the 64 most recent) and are lost when The Aive closes. The runs themselves persist as usual.
- Turning the server off fails any queued launch.

**Authority.** The server cannot approve a plan, task or gate, choose a source, or touch a repository. A run it starts waits at its gates for the person at The Aive, like any other run.

### Describing sources

The card can also say which sources the swarm can use, so another agent can see what a multi-source swarm is made of. **Settings › This device › Connections › Agent server › Describe my Sources in the card** controls it (desktop only; on Android the card never describes them). The switch is drawn while the server is on.

- **What is added.** One skill `provider:<id>` per provider that is linked here (the live provider registry holds only those), up to 24, sorted by id. Each has the name the app shows, the description "Linked provider. Reports: plan generation, research." built from its capability names, and tags `provider` plus the capability names. Each `role:<id>` skill gains the tag `provider:<id>` of its preferred provider (while that provider is linked) or `provider:auto`, and a clause "Provider: ..." in its description. A remote A2A agent shows as `provider:a2a-<hash>` named "Remote A2A agent", never by host.
- **What is never added.** Keys, tokens, base URLs, account names or emails, model names, balances, anything from the secret stores. Only id, shown name and capabilities are read.
- **Default (the rule).** If the keeper never pressed the switch, sources are described while the server is on this computer only, and left out as soon as **Open to this network** is on, since the card is then readable by the whole network. Once pressed, the choice is kept as set, on or off, on any network (`a2aDescribeProviders`, key `describe-providers` in the server's preferences). Loopback only is already limited to this computer's processes; the network is a wider audience, so it needs a deliberate yes.

## Swarm cards

A swarm card is a portable record of one swarm: which role each creature has and which source it runs on, plus its strands. It needs no server and works on every platform (`a2a/A2aHiveCard.kt`).

**Sharing:** Swarm › Orchestrate › **Edit a copy** › **Copy as a card** puts it on the clipboard, and on Android **Share the card** hands it to the system's share sheet (`LocalShareText`). **Importing has no screen**: `A2aHiveCard.import` is written and tested, and nothing calls it.

It is an A2A 1.0 Agent Card (`A2aCodec.encodeCard`) whose skills are the creatures (`creature:<id>`, tagged `role:<id>` and `provider:<id>` or `provider:auto`), with the record itself in one `capabilities.extensions` entry, URI `urn:aive:a2a:ext:hive-card:v1`, `required: false`. It describes a swarm and serves nothing, so it lists no interface.

The record (`params`): `format: "aive-hive-card"`, `version: 1`, `hive.name`, `includesObjectives`, and `creatures` (at most 12), each with `id`, `name`, `kind` (`role`, `approval` or `other`), `role` (role id), `assignment` (`pin` with `provider`, or `auto`), optional `cardUrl` (only for a pinned `a2a:` provider, and only an http(s) address without user info, query or fragment), `dependsOn` (strands) and, only if asked, a one-line `objective`.

- **What is in it.** The objectives are left out unless asked (an objective can say what the work is about; the button does not ask), so the card carries names and roles only. A pin is a task's required provider, or a role's preferred provider. Conditions on strands are not recorded.
- **Never included.** Keys, tokens, repository paths or URLs, memory, prompts or role instructions, scripts, executors.
- **Importing.** The importer reads pasted text, says what it will do in plain words, and makes a NEW swarm (a free `hive-N` id; nothing is overwritten). Creatures whose role is in this swarm keep that role, with the executor taken from this device's role. A pin to a provider that is linked here is kept; a pin to one that is not becomes auto and the summary says "Needs X". It connects nothing and fetches nothing. Creatures whose role is missing are left out with a note; steps of other kinds (scripts, actions, deployments, repository operations, nested workflows) are always left out and counted; human approval steps come back as plain human approvals. Strands to a left-out creature are dropped and counted.
- **Validation.** At most 256 KB, nesting depth 16, 12 creatures; version must be 1; ids are 1 to 64 of `A-Za-z0-9._:-`; duplicate ids, unknown strands, bad kinds and assignments are refused; names and objectives are cut to one line. The result goes through `WorkflowGraphValidator` like an authored swarm (cycles refused). Errors are plain sentences; nothing throws.

## Server on the headless engine

`aive serve` runs the same server with `AIVE_A2A_SERVER=on` ([CLI](CLI.md#runs-asked-for-from-outside)). It uses port 41247 (`AIVE_HEADLESS_A2A_PORT`), listens on loopback only and has no network switch. Its token is in `control/a2a-token` in the headless state directory. The card describes the linked providers, as on the desktop while loopback only. If the port is held by another program, `aive serve` stops and says so. A reviewed plan waits in `aive desk` before the run starts.

## Server on Android

The GitHub build has the same server, off until the keeper turns it on with **Settings › This device › Connections › Agent server**. The Google Play build does not: it needs a foreground service, which has to be declared to Play first ([Remote API](Remote-API.md#release-steps)). The client protocol works on every platform.

- **Where it runs.** In `AiveRelayHostService`, the foreground service that also holds the [relay link](Remote-API.md#relay). Its notification says which of the two is on, and **Turn off** there turns off both. It comes back when The Aive is next opened, if the switch is still on.
- **Address.** `http://127.0.0.1:41241`, loopback only. There is no network switch, so other devices cannot reach it. Every app on the phone can reach loopback: any of them can read the public Agent Card (the swarm's roles), and only one that holds the token can do more.
- **HTTP.** Android has no HTTP server of its own, so `LoopbackA2aHttp.kt` speaks the little that A2A needs: one request on each connection, with a `Content-Length`. A chunked body gets `411`.
- **Token.** Encrypted under the Android Keystore and left out of backups. **Copy token** clears the clipboard after a minute.
- **With the app closed.** The service plans and starts the run itself: see [Workflows while the app is closed](Remote-API.md#workflows-while-the-app-is-closed).

## Tests

`shared/src/commonTest/.../a2a/`, `workflow/ContextTaintTest.kt` (an `a2a:` provider's output is external whatever its role), `shared/src/desktopTest/.../a2a/LoopbackA2aHttpTest.kt` (Android's HTTP), `desktopApp/src/test/.../DesktopA2aServerTest.kt`, `cliApp/src/test/.../HeadlessOutsideRunsTest.kt` and `providers/llm/src/commonTest/.../A2aAgentProviderTest.kt` (the client against a mock agent).
