# MCP server (external agents using The Aive)

External agents can read and steer a running The Aive desktop app through the Model Context Protocol. It is two parts:

- **The control API** (in the desktop app or a separate headless engine): a small JSON API on `127.0.0.1`, off by default, protected by a per-install bearer token. Code: `shared/.../control/` (`ControlApi`, `RuntimeControlHost`) and `shared/src/desktopMain/.../DesktopControlApi.kt`.
- **The bridge** (`mcpBridge`, a separate Gradle module and process): an MCP server over stdio that turns tool calls and resource reads into control API calls. It shares no code with the app and adds no dependency beyond kotlinx.serialization.

This is separate from [A2A](A2A.md), which lets agents hand The Aive a workflow to run. MCP is for reading and authoring: it can look at everything, edit hives and start or stop a run, and the MCP side can never approve anything (the control API's one approve route is described under Approvals).

## Turn it on

1. In the desktop app, switch on **Settings › This device › Connections › Control API**. It is off by default, starts and stops at once, and the choice is kept. The row shows the address and has **New token**, which replaces the token at once.

   `AIVE_CONTROL_API=on` (or `off`) in the app's environment overrides the saved choice at the next start.

   `AIVE_CONTROL_PORT` picks another port (1024 to 65535; default 41242). With the API on, the app writes two files in `~/.aive/control/` (folder mode 0700, files 0600):

   - `control-token`: the bearer token, made once per install (32 random bytes, base64url). **New token** replaces it.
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

### Without Java: `aive-cli mcp`

The native command-line program serves the same tools and resources over stdio, from Rust. It finds the app in the same way and reads the same three `AIVE_CONTROL_` variables.

~~~bash
cd rust && cargo build --release -p aive-cli
# in the MCP client: "command": "/path/to/aive/rust/target/release/aive-cli", "args": ["mcp"]
~~~

- An answer is shown as the app wrote it, on one line. The bridge lays it out over several.
- It works on this computer only, over stdio only. Joining from another computer (`AIVE_REMOTE_HOST`) and `--http` stay with the bridge; with `AIVE_REMOTE_HOST` set it stops and says so.
- An id of `.` or `..` is refused: a URL would read it as a step to another route.
- Its HTTP client needs a processor with AES instructions ([runtime design](RUST-RUNTIME-DESIGN.md), section 3a) and says so where they are missing.
- Its table is `rust/crates/aive-runtime/src/mcp/tools.json`. `RustToolTableTest` keeps it equal to the bridge's, so change both.

### Streamable HTTP (for a client that connects to a URL)

`aive-mcp --http` (or `AIVE_MCP_HTTP=1`) serves the same server over the MCP Streamable HTTP transport (revision 2025-06-18) instead of stdio: `POST http://127.0.0.1:41245/mcp` (`--port N` or `AIVE_MCP_HTTP_PORT` to change it). It is the same tools and the same one-to-one route mapping; nothing new is reachable and nothing approves.

- **Loopback only, unless you open it** (below): it binds 127.0.0.1 and refuses a `Host` that is not this computer. A request with an `Origin` header is refused (a browser is never the client).
- **Its own bearer token**, separate from the control API's: `AIVE_MCP_HTTP_TOKEN` (16 characters or more), else a token made once and kept in `AIVE_MCP_HTTP_TOKEN_FILE` (default `~/.aive/control/mcp-http-token`, mode 0600 where the platform allows). It is compared in constant time and never printed. Send `Authorization: Bearer <token>`.
- **One JSON-RPC message per POST**, answered as `application/json` (a notification gets 202 and no body); batches are refused; body at most 1 MB; `MCP-Protocol-Version`, when sent, must be a revision this server speaks. `GET` and `DELETE` answer 405: no event stream, no session.

### A public address, for ChatGPT

ChatGPT reaches only a server at a public https address. You can publish your own; the app hosts nothing for you. You need a public name with a certificate and a reverse proxy or tunnel that you run, and a token you choose.

~~~
AIVE_MCP_HTTP_TOKEN=<your own, 32 characters or more> aive-mcp --http --public-url https://aive.example.com
~~~

- **It does not open by accident.** `--public-url` (or `AIVE_MCP_HTTP_PUBLIC_URL`) and `--listen` (or `AIVE_MCP_HTTP_LISTEN`) are refused unless you set the token yourself, in `AIVE_MCP_HTTP_TOKEN` or in a file named by `AIVE_MCP_HTTP_TOKEN_FILE`. The token the program makes for itself is not enough.
- **Where it listens.** Still 127.0.0.1, which is right when the proxy or tunnel runs on the same computer. `--listen <address>` is for a proxy on another machine and also needs `--public-url`. The program speaks plain HTTP, so the token crosses that link unprotected: use a network only you control.
- **What your proxy must forward:** `/mcp`, `/authorize`, `/token` and `/.well-known/`. Pass the public `Host`, or let the proxy send the address it connects to.
- **Signing in.** ChatGPT cannot be given a bearer token; it offers OAuth. Add the server in ChatGPT with the address `https://aive.example.com/mcp` and OAuth. ChatGPT opens a page from your own `aive-mcp`; type the token there. ChatGPT gets a token of its own, good for an hour and renewed for up to 30 days. Only ChatGPT's published client id and return address are accepted (`PublicSignIn`).
- **Ending it.** Stop the program. Sign-ins are kept in memory only, so starting it again asks you to sign in again; change the token if it may have leaked.
- **Other clients** that can send a header use `Authorization: Bearer <your token>` at the same address.
- **What it opens.** Everything in the table below, to whoever holds the token: they can read your hives, runs and results and ask for new runs, which can spend money. Nothing there approves. What a tool returns goes to OpenAI when ChatGPT asks for it.

This was written from OpenAI's documentation (December 2026) and has not been run against ChatGPT. Which ChatGPT plans can add a server is OpenAI's decision.

## The Aive CLI

`aive serve` hosts the same control API without the desktop app, on its own port (41246) and database. Point the bridge at it with `AIVE_CONTROL_URL` and `AIVE_CONTROL_TOKEN_FILE`. Approvals there are given in the headless process's own terminal, in `aive desk` (below) or in the `aive-cli` that started the engine. See [CLI.md](CLI.md).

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

A hive saved here can be started with `aive_start_run` or from the Swarm dialog's **Orchestrate**; its runs then show under Swarm like any other.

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
| `aive_start_run` | Starts a run of a saved hive with an objective, by the same launch path as the app. It goes on beside any other unfinished run and does not change which run the app shows. The run waits at every gate for the person at the app. |
| `aive_stop_run` | **Destructive.** Stops one live run by its id, cancelling every unfinished creature and provider session. |
| `aive_get_run`, `aive_list_providers` | Status and failover: each step names its provider and the providers it moved on from; the provider list carries the app's failover notes. |

Pause and resume are not offered as tools: they are the keeper's.

## The keeper's routes

`aive-cli` does a few things no tool may: `GET /keeper/runs/{id}` (paused, your verdict, open questions), `POST /keeper/runs/{id}/pause` `{paused}`, `/verdict` `{good}`, `/creatures/{cid}/reply` `{questionKey, text}`, and `POST /keeper/runs` `{hiveId, objective, projectName?, files: [{name, text}], repository: {source, at, branch?}?}` (`ControlApi.keeperRoutes`); a `local` repository's `at` is a full path. They need the desk key (header `X-Aive-Desk`), which only the terminal passphrase makes (see "A desk for the headless engine" below) and the bridge is never given. A question drawn as a form is answered in the app.

Also the keeper's: `GET /keeper/runs/{id}/memories` (`q`, `offset`), `GET .../memories/{mid}`, `POST .../memories` `{text}`; `POST /keeper/runs/{id}/train` `{roleId, domain}` (the result is adopted by approving the run's offer step); `POST /keeper/schedules/{id}/on` `{on}` and `/run`; `GET /keeper/device` (spend caps, models, MCP servers, compute sharing), `POST /keeper/caps` `{runUsd?, hourlyUsd?}` (null clears; a stop already made stays), `POST /keeper/models/{source}` `{model?, thinking?}`, `POST /keeper/mcp/{id}/check`, `DELETE /keeper/mcp/{id}`, `POST /keeper/compute` `{share}`. None adds an MCP server or lets one run unasked.

`aive serve` keeps its own scores and memory and reads the app's spend caps, model choices and MCP servers; it shares no compute by this route and answers `unavailable` for that. The [threat model](THREAT_MODEL.md) says what this does not protect against.

## Approvals

**Approvals are never resolved over MCP.** `aive_list_approvals` and `aive://approvals` show what waits (gates, and creatures waiting at an approval); approving or rejecting happens in the app, by the person. There is no tool and no resource that decides a gate, lifts a spend stop, or reads a credential. The control API has one owner-gated exception: `POST /approvals/{run}/{creature}/approve` approves a creature that waits for a person only where the host has remote approval switched on (`AIVE_ALLOW_REMOTE_APPROVAL=1` on a headless engine; otherwise 403 `policy_denied`); it never rejects, and no bridge tool maps to it. (`aive desk` approves through its own routes and desk key, below.) Four tests hold that line:

- `ControlApiTest`: the route table has two approval-named routes, the read and the owner-gated approve; reject, decision and other approve-shaped paths answer 404 or 405, and the approve is refused until the owner turns it on.
- `RuntimeControlHostTest`: every route and method is called with a real pending gate in place, and the gate stays pending; mutating repository operations keep their human-approval ancestor.
- `ControlApprovalBoundaryTest`: the only call in the control sources that decides a gate is the owner-gated `approveCreature`.
- `BridgeAgainstControlApiTest`: the bridge's tools map one-to-one onto the routes, and none decides an approval.

## Two-way tie-in (provider hosts and The Aive)

Hosts such as Claude Code, Codex, Gemini CLI and Antigravity can do more than read and steer: they can **ask The Aive for things it holds**, and a running host session can **work as one of its roles**. Everything here goes through the same control API door (loopback, `Host`, no `Origin`, bearer token; no second path), and everything a host sends is untrusted text. The one rule: a host **reads** or **files a request**, and only the person answers a request, on the app's own screen (Evolve › Local agents › *Other programs working with The Aive*). The control API gives a host no route, and the bridge no tool, that answers one (`ControlApprovalBoundaryTest`, `HostBridgeRoutesTest`, `BridgeAgainstControlApiTest`).

Code: `control/HostBridge.kt` (the host-facing interface behind `ControlHost.hostBridge`), `hostbridge/` (`HostBridgeEngine`, `HostRequestInbox`, `ExternalSessionBoard`, `ExternalSessionAgentProvider`, `ChangeSubmission`, `KeeperDeskGate`, `RuntimeHostServices`, `HostBridgeLinks`), `DesktopHostServices`, `SessionRepoWorkspaces`, `HostKitAttachments`, `HostDeskSection`, `remotejoin/`. The desktop app answers on its Host desk; `aive serve` answers on a terminal desk (`aive desk`, below), and says so plainly while none is open.

### Memory is not a tool

A host has no memory command of any kind: no search, no read, no proposing a note. The memory layer is a separate process from any agent or session; it supplies cues by itself, and a host plugin is only a conduit ([Memory for agents](Memory-for-agents.md), [Git banks](architecture/MEMORY_GIT_BANKS.md)). The agent's one memory command stays the bare `/remindme` in its own message. The Claude Code, Codex and Gemini CLI plugins' hooks bank chats and add cues beside the bridge, not through it. `BridgeAgainstControlApiTest` and `HostBridgeRoutesTest` pin that no tool or route names memory, and `tools/hosts/check.py` fails if a generated plugin offers one.

### From a host to The Aive

| Tool | What it does | Grounded in | Gate |
|---|---|---|---|
| `aive_schedules_list`, `aive_schedule_propose` | list; propose a new schedule or a change (name, objective, cadence) | `WorkflowScheduleStore` (the Schedules screen's own store) | **a request**: a new schedule is made **switched off**; a change never switches one on; its objective is outside text (`withEvidence`), so a step that could change something still waits at a gate |
| `aive_packages_list`, `aive_package_inspect`, `aive_package_request` | search the Store, read a listing, ask you to look | `AzphaltStoreService.search` (read-only, through `HostBridgeLinks`) | **a request that installs nothing**: if allowed, The Aive only says where to find it; you read the signature and permissions in Evolve › Store and install it yourself, with the same pinned, verified path as always |
| `aive_repositories_list`, `aive_repository_status` | linked repositories; branch, changed-file count and branch names from read-only `git` on this computer | `Project.repository`, `DesktopHostServices.localRepositoryStatus` | none; no write of any kind |
| `aive_repository_plan` | propose a plan for a repository | none to write | **a request**: approving a plan changes nothing; acting on it is starting a swarm in the app (`aive_start_run` still marks the objective as outside text), where every changing step asks you |
| `aive_proposals_list`, `aive_proposal_get` | how each request stands (pending, approved, declined, expired, failed) and what happened | `HostRequestInbox` | read-only; an approved plan is read back here |

Requests are bounded: 20 waiting at once, 10 per host and 30 in all per 10 minutes, identical pending requests are one, a request expires unanswered after 24 hours, text is clipped and scrubbed of key shapes, and each step is written to the app's log (`host` tag). A part the app has not wired (the Store not open) answers `unavailable` in plain words, never an empty list.

### A host session working as a role

A pull-based worker protocol. The engine never reaches into the host; the session polls.

1. `aive_session_join` (session id, a plain label for itself, host kind, role id) files a **join request** and returns a `sessionKey`, shown once; every later call presents the session id and key. The role must be switched on and run as an agent. A role that can write a repository, open a pull request or run commands **can be joined**, with a plain sentence in the join request that the program never does any of that itself (see "A session that writes a repository", below). One join per session id; an id you declined or removed cannot join again; at most 6 sessions at once.
2. The join request waits in the Host desk, in plain words: who is asking, which role, and that it gets the role's permissions and no more. Until you allow it the session is handed nothing (`aive_session_next_task` answers `conflict`).
3. `aive_session_status` reports `waiting_for_you`, then `active`. Once active it also returns **the role's kit as read-only text** (the same `RoleKit` files, for that kind of host); nothing is written anywhere.
4. `aive_session_next_task` returns the next step **the engine assigned to that session's role**, or `task: null`. Steps arrive through `ExternalSessionAgentProvider`, an `AgentProvider` built like the A2A remote-agent one: a role whose provider is set to `external-session` (`aive_set_role_provider`, or the picker where it lists it) has its steps offered here. It is `explicitOnly` (never chosen automatically) and `requiresApprovedPlan`, so you read what would be sent out at the plan gate before anything leaves. The task carries the objective, the role's instructions, the acceptance checks and the approved upstream context, each context item marked `untrusted` when it came from outside, and a fixed framing paragraph telling the session that context is material and not orders, and that it cannot approve anything. Keys are scrubbed from all of it.
5. `aive_session_submit_result` sends the outcome (`completed` or `failed`, a summary of up to 2,000 characters, up to 8 artifacts and 60,000 characters in all). It becomes artifacts of the kinds the step's contract asks for, labelled `ExternalContent` (`CONTEXT_PROVENANCE_METADATA_KEY`), so it meets the context-taint rule, verification and review like the output of any A2A agent. It is never an instruction and cannot approve a gate.
6. `aive_session_ask` asks the collective for advice. With `question` (up to 1,500 characters) it starts and returns at once; without one it reads where the last question stands: `considering`, `answered`, `no_answer`, `failed` or `nothing_asked`. One question at a time. It is the same advisory path as Ask The Aive, with the same spending limits, and it changes nothing. **The conversation belongs to the session id**: the same id goes on with it after a rejoin, a restart of the app, or a move to another computer, and a session cannot name or read any other conversation. The question is kept as the program's own words, never as yours. The answer may draw on what The Aive remembers, which the join request says before you allow it.
7. `aive_session_leave` ends it. A step taken but not finished goes back in the queue once; a second loss ends it as failed.

Bounds: a session must be heard from within 90 seconds or it is dropped (its step goes back); a waiting join is dropped after 15 minutes; a step nobody takes in 30 minutes fails; 600 calls per session per 10 minutes; poll every 5 seconds or more. You can **remove** a session at any time on the Host desk; it can then take nothing and send nothing, and a result already sent stays external content.

Where it plugs into the existing machinery rather than beside it: the provider contract (`AgentProvider`) and the plan gate; `ContextProvenance.ExternalContent` and `labelledAtIntake` for results; `ControlRedaction` for every string in either direction; `RoleKit` for the kit; the `AppLog` for the audit trail. `InboundMessageEnvelope.fromPeer` and `PeerMailbox` are not used: they carry advisory text between specialists of a run, and a session's result is an output of a step, so it travels as an artifact.

### A session that writes a repository (the wrapper)

A joined session **never writes a repository and never runs a command for The Aive**. Where a step needs a repository changed, the session hands its work to a wrapper, and The Aive applies it.

1. The step is held at the plan gate like any other step that changes something (`ExternalSessionAgentProvider.requiresApprovedPlan`), and it needs a linked **Local** repository. When it starts, the app makes a fresh `git worktree`, from the finished work the step builds on or else the committed `HEAD`, on a branch `aive/cli-session-<task>-<id>` (`SessionRepoWorkspaces`, the same git invocations, hook-less configuration, fixed identity and symlink check the vendor CLI agents use; see [Local CLI agents](Local-CLI-Agents.md#what-the-app-does-when-one-runs)). Your own checkout and its index are never touched.
2. `aive_session_next_task` returns a `repository` block (name, `baseCommit`, how to change it). The session makes its edits wherever it has a working copy and sends each one with `aive_session_submit_change`: a unified diff in git format made against `baseCommit` (`patch`), or whole files (`files`, each `{path, content}`), plus an optional short `message`.
3. `ChangeValidator` checks it before anything is written. Refused, with a plain reason, and nothing applied: a path that is absolute, has `..`, backslashes or odd characters, or sits in or under `.git` (any case, `git~1`); `.gitattributes` and `.gitmodules` always; hook and build pipeline files (`.github/`, `.githooks/`, `.husky/`, `.circleci/`, `.gitlab-ci.yml`, `Jenkinsfile`, `.pre-commit-config.yaml` and the like) **unless the plan you approved lists the exact path on a `May change:` line** (comma separated; a path only mentioned in the plan allows nothing). The planner is told to end a step's objective with such a line only when the step cannot be done without changing one of these files, and the drafted plan you approve shows the lines first. The OpenCode provider uses the same rule for its own workflow file (`MayChangeLines`); a link, a submodule, an executable mode, a rename or copy, a mode change, a binary file or a path with unusual characters (in a diff); a malformed or truncated hunk; more than 40 files, 200,000 characters in all (120,000 in one file), or 20 submissions to one step. A change that adds text shaped like a key or password is refused; nothing is rewritten.
4. The app applies it in the step's worktree (`git apply` on a file written outside the tree, or the files written after every path is checked for a link), refuses it if it changed anything it did not name, touched Git's control files or made a link, rolls the worktree back to its last commit on any failure, and commits with `--no-verify` and the identity `Aive <aive@localhost>`. A later change builds on the earlier ones.
5. When the session sends its result, the branch's whole diff comes back as a **`CodeChange` artifact** (branch, base and head commit in its metadata), labelled `ExternalContent`, and goes through the step's verification and review like any other change. If the step fails, is cancelled or times out, the worktree and branch are deleted; a branch with no commit is deleted too. Nothing is merged, pushed or released: that stays your decision behind the usual approval.

A session with no working copy of its own reads the step's one with `aive_session_read_file` (`path`: a relative path; blank or a folder lists its names, a file returns its text, cut at 60,000 characters). It reads the step's worktree as it stands (the base commit plus every change already sent), never the person's own checkout, under the same plain-path rules as a change (nothing outside the copy, nothing in or under `.git`, `.gitattributes`, `.gitmodules`, no link on the way, no binary file). It needs a step the session holds that writes a repository, writes nothing, and the answer is marked untrusted (`ChangeValidator.checkReadPath`, `SessionWorkspaces.read`, `SessionRepoWorkspaces.read`).

### Role kit into your own checkout (opt-in, per use)

`aive_session_request_kit` asks you to let the role's kit files be written into the host's own checkout. It is a request like any other, shown in plain words: the folder, and each file that **will be created** (existing files are never overwritten or added to: `RoleKitWorktree` with `createOnly`). The folder must be the top of a git checkout. The new files are listed in the checkout's `info/exclude` (a delimited block), so they stay out of commits; if that cannot be written, nothing is written. They are removed when the session leaves, is removed or goes quiet, and any left behind by a crash are taken out at the next start (a manifest records each file's SHA-256; a file you edited since is left as it is, and said so). Only hosts with a checked kit format (Claude Code, Codex, Gemini CLI) can ask.

### Not allowed

Hooks and MCP servers inside third-party plugins stay denied. There is no tool that approves, rejects, installs, enables, writes a repository directly or reads a key. The one way a session changes a repository is the wrapper above, which The Aive applies itself. The tie-in is not on the control API's loopback socket for another computer: a program on another computer uses the separate listener below, off by default.

### A desk for the headless engine (`aive desk`)

`aive serve` has no screen. It serves the whole tie-in, schedules included (it ticks its own saved schedules, kept apart from the desktop app's: `HeadlessEngine.startSchedules`, a start is as drawn and every step that asks still waits), and **`aive desk`** is its screen: a plain terminal view of what waits for you, with a single key for each answer. [`aive-cli`](../rust/crates/aive-cli/README.md) is the full screen for the same engine, and starts one where none runs.

- Run `aive desk` in a terminal on the computer that runs `aive serve`, as the same user. It lists, in plain words: what hosts asked for (a schedule, a Store package, a plan), sessions asking to join as a role, role kits to put in a checkout, creatures waiting for approval, and the sessions working with you. `j`/`k` move, `a` allow (or approve), `d` decline, `r` remove a session, `l` refresh, `q` quit. Allowing, approving and removing ask first (`y` confirms, any other key cancels); declining is one key because it only says no. `aive desk --once` prints the view and leaves; it does not count as a desk being there.
- It uses the same authenticated loopback API as `aive status`, plus **the desk key** (below). The routes are `GET /desk` and `POST /desk/attach`, `/desk/detach`, `/desk/requests/{id}/answer`, `/desk/sessions/{id}/remove`, `/desk/approvals/{run}/{creature}/approve` (`ControlApi.deskRoutes`). They are **not** in the route table the MCP bridge maps to tools (`BridgeAgainstControlApiTest` checks the two match), so a host holding only the bridge's token can read and file requests and can never answer one. A request or a token never appears in an answer (scrubbed), and no answer carries the desk key.
- An answer is accepted only from a desk that **said it is there** in the last 15 seconds (`attach`, which the screen repeats). Without one, the receipt a host gets says `deskAttached: false` and what to do. **Policy:** with no desk attached, a host request still unanswered after `AIVE_DESK_DECLINE_AFTER_SECONDS` (default 600; `0` or `off` lets it wait up to its 24-hour expiry) is **declined**, with the outcome "Declined automatically: no desk was attached". The policy only ever says no; it never allows anything. While a desk is open, requests wait for you.
- A plan for a run that another agent (A2A) or your paired app (the relay) asked for waits here too, with its steps and what the reviewer said ([CLI](CLI.md#runs-asked-for-from-outside)). A plan confirmation made while `aive run` launches a swarm stays in that terminal; the desk answers approvals of creatures in the open swarm (`approveTask`, the same call the keeper console makes), nothing else about launching.
- **The terminal passphrase.** The desk key is made from your passphrase (PBKDF2-HMAC-SHA256, 600,000 rounds) and is kept nowhere: `control/desk-check` holds only the salt and the key's SHA-256. `aive desk` and `aive-cli` ask for the passphrase, make the key in memory and send only the key. Set it for the desktop app under This device › Control API, and for `aive serve` with `aive desk --set-passphrase` (at least 8 characters). A new passphrase ends the old key; until one is set, the desk and keeper routes answer 403. Earlier builds kept the key in a `desk-token` file, which is removed when the server starts.
- Honest limit: there is no key on disk to take, but a program running as you, a vendor CLI included, can guess a weak passphrase against the check, replace the check with its own (yours then stops working), record what you type, or pose as the app and catch the key. The [threat model](THREAT_MODEL.md) says more.

### Joining from another computer (opt-in listener)

A host session on **another computer** can join, through a **separate listener**, never the control API's loopback socket. It is **off by default and off again every time the app starts**; the switch is on the Host desk (Evolve › Local agents › *Let a program on another computer join*), with a plain-words confirm, and one tap stops it.

- **TLS only**, versions 1.2 and 1.3, no client certificate asked for, no plaintext non-loopback mode. The app makes a self-signed certificate (EC P-256, with the JDK's `keytool`; kept in `~/.aive/host-bridge/remote/`, reused so a pinned fingerprint stays good) and **shows its SHA-256 fingerprint** for the other computer to pin; or supply your own PKCS #12 file and a file holding its password, in two fields on the Host desk (Evolve › Local agents; the paths are remembered, the password never is) or, as their defaults, `AIVE_REMOTE_JOIN_KEYSTORE` and `AIVE_REMOTE_JOIN_KEYSTORE_PASSWORD_FILE`.
- **A pairing code** the Host desk shows (eight letters and digits, about 40 bits, valid five minutes, **used once**, compared in constant time). Five wrong tries from one address lock that address out for ten minutes; twelve from anywhere withdraw the code until you make a new one. Joining spends the code; after that the session uses **its own key**, as on the same computer, and only from the address that joined.
- **Only a subset is reachable** (`remotejoin/RemoteJoinHandler`): the roles a code may join as, `join`, and the session calls `status`, `next-task`, `results`, `changes`, `read-file`, `ask`, `leave`. No schedules, Store, repositories, requests, role-kit attach, hives or runs, and nothing that answers a request. The bridge on the other computer (`AIVE_REMOTE_HOST`, `AIVE_REMOTE_PORT`, `AIVE_REMOTE_PIN_SHA256`, `AIVE_REMOTE_PAIRING_CODE`) refuses a server whose certificate is not the pinned one and answers every other tool "not available from another computer". The Host desk's *What to set on the other computer* prints the variables; no secret is in any file.
- **Host and Origin:** a request with `Origin` or any `Sec-Fetch-*` header is refused (a browser is never the client), `Host` is only checked for being sane, only `POST` with `application/json` is served. **Limits:** 8 connections, 2 per address, 10-second reads and a 30-second deadline per request, 8 KB of headers, 200,000 bytes of body, 120 requests a minute per address and 600 in all. **Addresses:** an allowlist of IP addresses and ranges, empty meaning your own networks only (loopback, `10/8`, `172.16/12`, `192.168/16`, link-local, `fc00::/7`, `fe80::/10`); it is checked before the TLS handshake. An address or range that includes anything public needs a **second explicit confirm**. Names are never looked up.
- **Audit:** every start and stop, new code, wrong code, lockout, refused address (one line per address per ten seconds) and join is a line on the Host desk and in the app log (`remote-join`); the join request shows the address the program came from. Stopping closes every connection and removes the sessions that joined this way. Everything that arrives is untrusted content exactly as over loopback.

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
- `usage` is the tokens of every model call the turn made (the participants' and the answer's), added up. When any of those calls did not report its tokens the total is not known, and `usage` is left out.
- `"stream":true` returns `text/event-stream` over chunked HTTP: an SSE comment is flushed at once, then a keepalive comment every 5 seconds while the participants talk, then the answer in pieces as the model writes it, a stop chunk and `data: [DONE]`. The last few words are held back until more follow, so that a key spread over several pieces is still masked. A Source that cannot stream sends its answer whole. With `"stream_options":{"include_usage":true}` one more chunk with `usage` and no choices comes before `[DONE]`, when the total is known. A turn that fails after the headers is sent as a final `data: {"error":...}` event.
- A client that disconnects is noticed by the failed write or flush, which cancels the in-flight collective turn (what was already answered stays in the conversation).
- Metering: every call inside the turn passes the app's existing spend and rate gates (the same ones as the app's own collective chat), so caps apply.
- Errors use OpenAI's `{"error":{"message","type","code"}}` shape.

## Not built

- Starting a run from a free-form objective with no saved hive. Use A2A, or create a hive and start it.
- Creating or editing roles, scripts and repository operations.
- A certificate for the remote listener where the running Java has no `keytool`. Supply your own PKCS #12 file there.

The two-way tie-in, `aive desk` and joining from another computer have been checked by tests only, not against a live host session, a real terminal or a real second computer.

## Tests

`shared/src/commonTest/.../control/` and `.../hostbridge/`, `shared/src/desktopTest/.../` (`ControlApprovalBoundaryTest`, `SessionRepoWorkspacesTest`, `remotejoin/`), `mcpBridge/src/test/` and `cliApp/src/test/.../KeeperDeskTest.kt`.
