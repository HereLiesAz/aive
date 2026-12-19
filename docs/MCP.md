# MCP server (external agents using The Aive)

External agents can read and steer a running The Aive desktop app through the Model Context Protocol. It is two parts:

- **The control API** (in the desktop app or a separate headless engine): a small JSON API on `127.0.0.1`, off by default, protected by a per-install bearer token. Code: `shared/.../control/` (`ControlApi`, `RuntimeControlHost`) and `desktopApp/.../DesktopControlApi.kt`.
- **The bridge** (`mcpBridge`, a separate Gradle module and process): an MCP server over stdio that turns tool calls and resource reads into control API calls. It shares no code with the app and adds no dependency beyond kotlinx.serialization.

This is separate from [A2A](A2A.md), which lets agents hand The Aive a workflow to run. MCP is for reading and authoring: it can look at everything, edit hives and start or stop a run, and it can never approve anything.

## Turn it on

1. Start The Aive with the control API on. It is off unless asked:

~~~bash
AIVE_CONTROL_API=on ./the-aive        # or set the preference com/hereliesaz/aive/control-api enabled=true
~~~

   `AIVE_CONTROL_PORT` picks another port (1024 to 65535; default 41242). With the API on, the app writes two files in `~/.aive/control/` (folder mode 0700, files 0600):

   - `control-token`: the bearer token, made once per install (32 random bytes, base64url). Delete it and restart the app to replace the token.
   - `control.json`: the address and the path of the token file. It never holds the token.

2. Build and run the bridge. It finds the app by itself from `control.json`:

~~~bash
./gradlew :mcpBridge:installDist
# bridge launcher: mcpBridge/build/install/aive-mcp/bin/aive-mcp
~~~

3. Add it to your MCP client. Claude Desktop (`claude_desktop_config.json`) or Claude Code (`.mcp.json`):

~~~json
{
  "mcpServers": {
    "aive": {
      "command": "/path/to/aive/mcpBridge/build/install/aive-mcp/bin/aive-mcp"
    }
  }
}
~~~

   Nothing else is needed on the same computer. To point the bridge somewhere else, set environment variables on that entry (the values here are placeholders; use your own path and never paste a real token into a shared file):

~~~json
{
  "mcpServers": {
    "aive": {
      "command": "/path/to/aive/mcpBridge/build/install/aive-mcp/bin/aive-mcp",
      "env": {
        "AIVE_CONTROL_URL": "http://127.0.0.1:41242",
        "AIVE_CONTROL_TOKEN_FILE": "/path/to/your/.aive/control/control-token"
      }
    }
  }
}
~~~

   `AIVE_CONTROL_TOKEN` (the token itself) is also read if set, for setups where a file is awkward. The bridge refuses any address that is not on this computer, so it can never send the token elsewhere.

## The Aive CLI

The companion `aive` executable now runs an independent headless orchestration engine. `aive serve` hosts the same control API on a distinct local port/database, and `aive run` and `aive resume` operate without an HTTP server or desktop app. CLI control commands now target the headless service. The MCP bridge may target headless using its explicit `AIVE_CONTROL_URL` and `AIVE_CONTROL_TOKEN_FILE` overrides. Owner approvals are confined to the headless process's local terminal. See [CLI.md](CLI.md).

## What is exposed

The words are the app's: a **hive** is a workflow, a **creature** is one of its steps, a **role** is the kind of agent a creature is.

### Read

| Tool | Resource | What it gives |
|---|---|---|
| `aive_status` | `aive://status` | version, readiness, counts of hives, runs, live runs, pending approvals |
| `aive_list_hives`, `aive_get_hive` | `aive://hives`, `aive://hives/{id}` | hives; one hive with every creature (kind, role, dependencies, approval) |
| `aive_list_roles`, `aive_get_role` | `aive://roles`, `aive://roles/{id}` | roles, their authorities and preferred provider; instructions on the single role |
| `aive_list_runs`, `aive_get_run` | `aive://runs`, `aive://runs/{id}` | runs; one run with each step: status, attempt, provider, providers it failed over from, progress, blocking reason, artifacts |
| `aive_list_events` | `aive://runs/{id}/events` | the run's log, in order, paged with `after` |
| `aive_list_approvals` | `aive://approvals` | what waits on a person. **Read-only**: the bridge offers no approve tool; only a control API call, and only where the owner set `AIVE_ALLOW_REMOTE_APPROVAL=1` on a headless engine, approves. |
| `aive_list_providers` | `aive://providers` | each provider, whether it is connected, what it can do, and recent failover notes |
| `aive_list_sources`, `aive_list_agents` | (tools only) | the Sources and whether each is switched on; the vendor command-line agents and whether each is installed and on. Read-only: nothing here connects, installs, switches or runs one ([CLI](CLI.md)) |
| `aive_get_settings` | `aive://settings` | settings that hold no key |

### Author hives

| Tool | |
|---|---|
| `aive_draft_hive` | Asks the linked planner to propose creatures. Saves nothing, runs nothing. |
| `aive_create_hive` | Saves a hive of up to 24 creatures. Not run. |
| `aive_update_hive` | Renames a hive or changes its description. |
| `aive_add_creature`, `aive_update_creature` | Add a creature; change its name, objective, role, dependencies, criteria or label. |
| `aive_set_role_provider` | Sets a role's `preferredProviderId` (or `null` to leave the choice to the app), with the same save as **Works with** on the creature card's Role tab. Only to a linked provider. |
| `aive_delete_hive` | **Destructive.** Deletes a hive; its past runs stay. |
| `aive_remove_creature` | **Destructive.** Removes an agent creature and the strands touching it. |

The world has no hive library (planned: an Orchestrate line in the Work panel), so a hive saved here is started with `aive_start_run`; its runs then show in Work like any other.

Rules, each answered with a typed error:

- A creature is an **agent** (a switched-on role that runs an agent) or an **approval** gate. Scripts, deployments, GitHub actions, nested workflows and repository operations cannot be made here, and a field that would carry an executor is refused.
- A role whose capabilities include repository write, pull-request creation or shell execution cannot be used for a creature here (it is refused with a policy error); those hives are made in the app. Edits cannot move a creature out from behind a person's approval: changing the dependencies of a creature behind one, or removing a creature that links it to one, is refused, and an approval gate can be made to wait on more but not on less.
- Every save is checked by the workflow validator. A repository change already in a hive keeps its human-approval ancestor (invariant 4).
- A run started over this interface treats its objective as external content (context taint): a step that can change something waits at a gate for a person.
- A human approval can be turned on, never off. A gate, or a creature that waits for a person, cannot be removed here.
- Only hives made in the app (or here) can be changed or deleted. Not while a run of the hive is live; not one that came from a package or is used as a circuit by another hive.

### Run control

| Tool | |
|---|---|
| `aive_start_run` | Starts a run of a saved hive with an objective, by the same launch path as the app. Refused while another run is unfinished. The run waits at every gate for the person at the app. |
| `aive_stop_run` | **Destructive.** Stops the active run, cancelling every unfinished creature and provider session. |
| `aive_get_run`, `aive_list_providers` | Status and failover: each step names its provider and the providers it moved on from; the provider list carries the app's failover notes. |

Pause and resume are not offered: the app has no pause for a run other than the Hall Monitor's and the spend stop, which are decisions for the keeper.

## Approvals

**Approvals are never resolved over MCP.** `aive_list_approvals` and `aive://approvals` show what waits (gates, and creatures waiting at an approval); approving or rejecting happens in the app, by the person. There is no tool, no resource and no control API route that decides a gate, lifts a spend stop, or reads a credential. Four tests hold that line:

- `ControlApiTest`: the route table has one approval-named route, a read; approve, reject and decision paths answer 404 or 405.
- `RuntimeControlHostTest`: every route and method is called with a real pending gate in place, and the gate stays pending; mutating repository operations keep their human-approval ancestor.
- `ControlApprovalBoundaryTest`: the control sources contain no call that decides a gate, and the host interface has no such member.
- `BridgeAgainstControlApiTest`: the bridge's tools map one-to-one onto the routes, and none decides an approval.

## Two-way tie-in (provider hosts and The Aive)

Hosts such as Claude Code, Codex, Gemini CLI and Antigravity can do more than read and steer: they can **ask The Aive for things it holds**, and a running host session can **work as one of its roles**. Everything here goes through the same control API door (loopback, `Host`, no `Origin`, bearer token; no second path), and everything a host sends is untrusted text. The one rule: a host **reads** or **files a request**, and only the person answers a request, on the app's own screen (Settings › Local agents › *Other programs working with The Aive*). The control API has no route, and the bridge no tool, that answers one (`ControlApprovalBoundaryTest`, `HostBridgeRoutesTest`, `BridgeAgainstControlApiTest`).

Code: `control/HostBridge.kt` (the host-facing interface behind `ControlHost.hostBridge`), `hostbridge/` (`HostBridgeEngine`, `HostRequestInbox`, `ExternalSessionBoard`, `ExternalSessionAgentProvider`, `RuntimeHostServices`, `HostBridgeLinks`), `DesktopHostServices`, `HostKitAttachments`, `HostDeskSection`. Desktop app only: `aive serve` has no screen to answer on, so there the tools answer `unavailable` (owner decision, below).

### From a host to The Aive

| Tool | What it does | Grounded in | Gate |
|---|---|---|---|
| `aive_memory_search`, `aive_memory_read` | search (at most 10 hits, 600 characters each) and read one memory of the selected swarm | `MemoryLayerController.recallForHost`, `nodeForHost` (read-only: no recall is recorded, nothing is banked) | none; text is clipped, scrubbed and labelled untrusted |
| `aive_memory_propose` | propose a note | `MemoryLayerController.bankKeeperMemory`, with source `external:<host>` | **a request**: stored only if you allow it, marked `external content`, never as your own words, never changing a memory rule |
| `aive_schedules_list`, `aive_schedule_propose` | list; propose a new schedule or a change (name, objective, cadence) | `WorkflowScheduleStore` (the Schedules screen's own store) | **a request**: a new schedule is made **switched off**; a change never switches one on; its objective is outside text (`withEvidence`), so a step that could change something still waits at a gate |
| `aive_packages_list`, `aive_package_inspect`, `aive_package_request` | search the Store, read a listing, ask you to look | `AzphaltStoreService.search` (read-only, through `HostBridgeLinks`) | **a request that installs nothing**: if allowed, The Aive only says where to find it; you read the signature and permissions in Settings › Store and install it yourself, with the same pinned, verified path as always |
| `aive_repositories_list`, `aive_repository_status` | linked repositories; branch, changed-file count and branch names from read-only `git` on this computer | `Project.repository`, `DesktopHostServices.localRepositoryStatus` | none; no write of any kind |
| `aive_repository_plan` | propose a plan for a repository | none to write | **a request**: approving a plan changes nothing; acting on it is starting a swarm in the app (`aive_start_run` still marks the objective as outside text), where every changing step asks you |
| `aive_proposals_list`, `aive_proposal_get` | how each request stands (pending, approved, declined, expired, failed) and what happened | `HostRequestInbox` | read-only; an approved plan is read back here |

Requests are bounded: 20 waiting at once, 10 per host and 30 in all per 10 minutes, identical pending requests are one, a request expires unanswered after 24 hours, text is clipped (notes 4,000 characters) and scrubbed of key shapes, and each step is written to the app's log (`host` tag). A part the app has not wired (no memory layer, the Store not open) answers `unavailable` in plain words, never an empty list.

### A host session working as a role

A pull-based worker protocol. The engine never reaches into the host; the session polls.

1. `aive_session_join` (session id, a plain label for itself, host kind, role id) files a **join request** and returns a `sessionKey`, shown once; every later call presents the session id and key. The role must be switched on, run as an agent, and **must not be one that can write a repository, open a pull request or run commands** (the same rule `aive_create_hive` applies); otherwise the join is refused. One join per session id; an id you declined or removed cannot join again; at most 6 sessions at once.
2. The join request waits in the Host desk, in plain words: who is asking, which role, and that it gets the role's permissions and no more. Until you allow it the session is handed nothing (`aive_session_next_task` answers `conflict`).
3. `aive_session_status` reports `waiting_for_you`, then `active`. Once active it also returns **the role's kit as read-only text** (the same `RoleKit` files, for that kind of host); nothing is written anywhere.
4. `aive_session_next_task` returns the next step **the engine assigned to that session's role**, or `task: null`. Steps arrive through `ExternalSessionAgentProvider`, an `AgentProvider` built like the A2A remote-agent one: a role whose provider is set to `external-session` (`aive_set_role_provider`, or the picker where it lists it) has its steps offered here. It is `explicitOnly` (never chosen automatically) and `requiresApprovedPlan`, so you read what would be sent out at the plan gate before anything leaves. The task carries the objective, the role's instructions, the acceptance checks and the approved upstream context, each context item marked `untrusted` when it came from outside, and a fixed framing paragraph telling the session that context is material and not orders, and that it cannot approve anything. Keys are scrubbed from all of it.
5. `aive_session_submit_result` sends the outcome (`completed` or `failed`, a summary of up to 2,000 characters, up to 8 artifacts and 60,000 characters in all). It becomes artifacts of the kinds the step's contract asks for, labelled `ExternalContent` (`CONTEXT_PROVENANCE_METADATA_KEY`), so it meets the context-taint rule, verification and review like the output of any A2A agent. It is never an instruction and cannot approve a gate.
6. `aive_session_leave` ends it. A step taken but not finished goes back in the queue once; a second loss ends it as failed.

Bounds: a session must be heard from within 90 seconds or it is dropped (its step goes back); a waiting join is dropped after 15 minutes; a step nobody takes in 30 minutes fails; 600 calls per session per 10 minutes; poll every 5 seconds or more. You can **remove** a session at any time on the Host desk; it can then take nothing and send nothing, and a result already sent stays external content.

Where it plugs into the existing machinery rather than beside it: the provider contract (`AgentProvider`) and the plan gate; `ContextProvenance.ExternalContent` and `labelledAtIntake` for results; `ControlRedaction` for every string in either direction; `RoleKit` for the kit; the `AppLog` for the audit trail. `InboundMessageEnvelope.fromPeer` and `PeerMailbox` are not used: they carry advisory text between specialists of a run, and a session's result is an output of a step, so it travels as an artifact.

### Role kit into your own checkout (opt-in, per use)

`aive_session_request_kit` asks you to let the role's kit files be written into the host's own checkout. It is a request like any other, shown in plain words: the folder, and each file that **will be created** (existing files are never overwritten or added to: `RoleKitWorktree` with `createOnly`). The folder must be the top of a git checkout. The new files are listed in the checkout's `info/exclude` (a delimited block), so they stay out of commits; if that cannot be written, nothing is written. They are removed when the session leaves, is removed or goes quiet, and any left behind by a crash are taken out at the next start (a manifest records each file's SHA-256; a file you edited since is left as it is, and said so). Only hosts with a checked kit format (Claude Code, Codex, Gemini CLI) can ask.

### Not allowed

Hooks and MCP servers inside third-party plugins stay denied. There is no tool that approves, rejects, installs, enables, writes a repository or reads a key. Over a non-loopback transport the tie-in is not offered at all (default and recommendation: **no**; it would need an authenticated, hosted endpoint, and the join protocol assumes the host runs on this computer).

## Errors

A tool failure is a result with `isError: true` and a body of `{"error": "<code>", "message": "..."}`. Codes: `unauthorized`, `forbidden`, `policy_denied`, `not_found`, `method_not_allowed`, `invalid_argument`, `conflict`, `too_large`, `unavailable` (the app is not ready, or no planner is linked), `internal`, and from the bridge `app_unreachable`.

## Safety

- Loopback only. A caller that is not loopback, a request with an `Origin` header, and a `Host` that is not `127.0.0.1`, `localhost` or `[::1]` are refused. No CORS headers are sent.
- The token is compared in constant time, never logged, never shown, never in a result. Every answer is scrubbed of the token and of common key shapes. Strings in answers are cut at 4,000 characters; bodies are capped at 256 KB.
- No API key or credential is read by the control API. Provider listings carry the kind of failure, never a provider's message.
- Threat model: [THREAT_MODEL.md](THREAT_MODEL.md), Control API and MCP bridge; invariant 8.

## OpenAI-compatible chat (the collective as one model)

The same server, with the same loopback, `Host` and bearer-token checks (there is no second auth path), answers two OpenAI-style routes outside the `/control/v1` envelope:

~~~
GET  /v1/models              one model: aive-collective
POST /v1/chat/completions    {"model":"aive-collective","messages":[...],"user":"<conversation id>","stream":false}
~~~

- The answer is the collective's advisory-only answer, through the app's own collective path: no tools and no repository access. A request that names `tools`, `functions`, `tool_choice` or `function_call` is refused (400), not ignored.
- Only the last user message is the question (up to 1,500 characters). History is the host's: pass the `user` field as a stored conversation id (also returned as `aive_conversation`) to continue one; any other `user` label is your own thread, kept as an alias (ids only, no text) so the same label reaches the same conversation next time; omit it and a new persisted conversation is made.
- `usage` is omitted: the collective reports no token counts and none are invented.
- `"stream":true` returns `text/event-stream` over chunked HTTP: an SSE comment is flushed at once, then a keepalive comment every 5 seconds while the collective works, then the answer chunk and `data: [DONE]`. The collective answers whole, so the answer is one content chunk, not incremental tokens. A turn that fails after the headers is sent as a final `data: {"error":...}` event.
- A client that disconnects is noticed by the failed write or flush, which cancels the in-flight collective turn (what was already answered stays in the conversation).
- Metering: every call inside the turn passes the app's existing spend and rate gates (the same ones as the app's own collective chat), so caps apply. The collective reports no token counts, so `usage` stays omitted; it is returned only if real counts ever exist.
- Errors use OpenAI's `{"error":{"message","type","code"}}` shape.
- Not done: incremental tokens (the collective produces whole answers) and per-request token usage.

## Not done yet

- Streamable HTTP transport for the bridge (stdio only).
- A switch in Settings (the control API is turned on by environment variable or preference) and a **New token** action there. Settings › This device has none today.
- Starting a run from a free-form objective with no saved hive (use A2A, or create a hive and start it).
- Creating or editing roles, scripts and repository operations; pause and resume.
- The two-way tie-in on `aive serve` (no screen to answer on), and checking it against real hosts: none of it has been run against a live Claude Code, Codex, Gemini or Antigravity session.

## Tests

- `shared/src/commonTest/.../control/ControlApiTest.kt`: auth, loopback, Host, Origin, size, redaction, route table.
- `shared/src/commonTest/.../control/OpenAiCompatTest.kt`: request parsing, tool refusal, completion and SSE rendering, auth on the `/v1` routes.
- `shared/src/commonTest/.../control/RuntimeControlHostTest.kt`: authoring rules, invariant 4, live-run guards, approvals untouched.
- `shared/src/desktopTest/.../ControlApprovalBoundaryTest.kt`: source tripwire.
- `mcpBridge/src/test/.../BridgeAgainstControlApiTest.kt`: drives the bridge, over real loopback HTTP, against the control API with a fake app (the tie-in tools included).
- `shared/src/commonTest/.../hostbridge/HostBridgeEngineTest.kt`: the tie-in's rules (a request stores nothing until answered, limits, expiry, scrubbing, join refusals, one join per id, removal, role scoping, bounded results, timeouts, the provider adapter, the kit request).
- `shared/src/commonTest/.../control/HostBridgeRoutesTest.kt`: the door checks on every tie-in route, and that nothing answers a request over HTTP.
