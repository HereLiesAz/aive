# MCP host

Agents call tools from MCP servers the keeper connects. The Aive is the MCP *host*: it holds one client per server, offers a run's tools to the model, executes the calls itself, and feeds the results back. This is separate from [Duplex MCP](DUPLEX_MCP.md), a peer link for messages, which runs no tools.

## Parts

All in `shared/.../mcp/` unless noted.

| Type | Role |
|---|---|
| `McpJsonRpc`, `McpProtocol` | JSON-RPC 2.0 framing, protocol constants, header-value encoding |
| `McpTransport` | A message pipe: `McpStreamableHttpTransport` (every platform); `McpStdioTransport` (desktop, `desktopMain`), a thin adapter over the Rust client in `aive-runtime` (`mcp::McpStdioClient`) |
| `McpClient` | One server: era detection, `listTools`, `callTool` |
| `McpServerConfig`, `McpServerStore` | The keeper's servers, as JSON in general settings (no secrets) |
| `KeptSecrets` | The keeper's passwords and keys for the agents: names, notes and grants in general settings, values in the vault. See [Secrets](#secrets) |
| `McpCredentialVault` | Bearer tokens and secrets, per platform: `AndroidMcpCredentialStore` (Keystore), `DesktopMcpCredentialStore` (Keychain, Secret Service, DPAPI) |
| `McpConsentGate`, `PromptingMcpConsentGate` | The approval gate |
| `McpElicitationRequest`, `McpElicitationGate`, `PromptingMcpElicitationGate` | A server's request for the keeper's input, its form fields and validation, and the queue behind its card (an Ask in the world's stack; `WorldAsks.kt`) |
| `McpHost` (`McpToolSource`) | Servers, clients, consent; hands a run its `McpToolbox` of `McpToolOffer`s |
| `ToolCallingTextGenerationApi`, `McpToolLoop` (`providers/llm`) | The tool-use loop |
| `CodeExecutionToolSource`, `CodeExecutionSettings`, `ScriptSandboxRuntime` | Code execution: the `run_script` tool over the host's tools, the keeper's opt-in, the sandbox contract |
| `QuickJsScriptSandbox` (`jvmSandboxMain`), `androidScriptSandbox` (`androidMain`) | The desktop and Android sandbox: QuickJS in WebAssembly on Endive |

## Protocol

The client is dual-era. It never declares sampling or roots, so a server cannot borrow the host's model or read its folders.

- **Modern (`2026-07-28`):** stateless. Every request carries `_meta` with `io.modelcontextprotocol/protocolVersion`, `clientInfo` and `clientCapabilities`. The capabilities are `{"extensions":{"io.modelcontextprotocol/tasks":{}}}` on every request, plus `"elicitation":{"form":{},"url":{}}` on a `tools/call` (and its retries and task requests) made where a keeper can be asked. Capabilities are declared per request; nothing carries over from an earlier one. Over HTTP it also sends `MCP-Protocol-Version`, `Mcp-Method`, `Mcp-Name` (for `tools/call`) and the `Mcp-Param-*` headers a tool's `x-mcp-header` annotations ask for. A tool whose annotations break the rule is dropped from the listing. Header values outside visible ASCII use the `=?base64?…?=` form.
- **Era detection:** the first request is `server/discover`. A result means modern. A modern error (`-32020`…`-32022`) means modern. If the server speaks only versions The Aive does not, the client stops rather than falling back. Any other answer, or silence for 15 seconds, means a legacy server: `initialize` (offering `2025-11-25`), then `notifications/initialized`. Over HTTP the legacy `Mcp-Session-Id` is echoed, and an expired session (404) is renewed once. A 401 or 403 is reported as a credential refusal.
- **Responses:** JSON or a request-scoped SSE stream; the response with the request's id is taken and notifications before it are skipped. Bodies are capped at 4 MB, requests time out after 120 s, and redirects are never followed.
- **Handshake era:** `initialize` offers empty capabilities, and nothing below applies: no elicitation, no tasks. A handshake-era server that answers with a task is refused.
- **Not used:** resources, prompts, subscriptions (`subscriptions/listen`, `notifications/tasks`), sampling and roots.

### Elicitation (multi round-trip requests)

A modern server may answer `tools/call` with `resultType: "input_required"`: an `inputRequests` map (key → `elicitation/create` request) and/or an opaque `requestState`.

- Every request in the map must be `elicitation/create`, there must be at most 8, and the call must have a keeper to ask; otherwise the call ends with `McpInputRequiredException` and nothing is answered. A map that mixes elicitation with sampling or roots is not answered in part.
- Each request is put to the keeper in turn. The call is then retried as a new JSON-RPC request (new id, same name, arguments and headers) with `inputResponses` (key → `ElicitResult`) and the `requestState` echoed byte for byte. A round with only `requestState` is retried at once. Only the latest round's answers and state are sent; a round without `requestState` sends none. At most 4 retries, then the call ends.
- **Form mode** (`mode` `form` or absent): `requestedSchema` must be a flat object of primitive properties (string with `minLength`, `maxLength`, `format` `email`/`uri`/`date`/`date-time`; number or integer with `minimum`/`maximum`; boolean; single-select `enum`, `enumNames` or `oneOf` of `{const,title}`; multi-select array of `enum` or `anyOf` items with `minItems`/`maxItems`). Defaults prefill the form. The answer is validated before it can be sent and is typed: integers and numbers as JSON numbers, booleans, string arrays. Anything else (a nested object, an unknown type, more than 32 fields) is answered `cancel` without asking.
- **URL mode:** the address must be `https://` or `http://`; anything else is answered `cancel` without asking. It is shown in full as plain, unlinked text with its host set apart, and with a warning for Punycode, non-ASCII hosts, an embedded user name, or cleartext. **Open in browser** hands it to the system browser (`LocalUriHandler`) only on the keeper's tap; The Aive never fetches or reads it. **I'm done, continue** then answers `accept`, and the server decides on the retry whether the out-of-band step finished.
- Every request is titled with the server's name and shows its address and the tool being run; the server's message is quoted as its words. The form says never to type passwords, API keys or other secrets, and a field whose name looks like one (password, token, API key, PIN, card number…) carries its own warning.
- Answers are **Send** (`accept` with content), **Decline** (`decline`) and **Cancel** or dismissing (`cancel`). An unanswered request is cancelled after 10 minutes. Platforms without a UI pass no gate, and their calls do not declare elicitation.

### Tasks (`io.modelcontextprotocol/tasks`, SEP-2663)

A modern server may answer `tools/call` with `resultType: "task"` and a task (`taskId`, `status`, `ttlMs`, `pollIntervalMs`). `McpClient.callTool` drives it internally and returns the final `CallToolResult`, so the loop sees an ordinary result.

- `tasks/get {taskId}` is polled until `completed` (its `result` is the tool result), `failed` (its JSON-RPC `error` is raised) or `cancelled`. Polls wait the longer of the server's `pollIntervalMs` (clamped to 0.5–60 s) and a backoff that starts at 1 s and doubles to 15 s. The whole wait, keeper input included, is capped at 30 minutes and 1,000 polls.
- `input_required` carries `inputRequests`; elicitations are put to the keeper as above and answered with `tasks/update {taskId, inputResponses}`. A key is asked once, however many polls repeat it. Input that cannot be given ends the call.
- If the wait ends for any reason other than the task ending (the run is cancelled, the cap is reached, input cannot be given, a poll fails), `tasks/cancel {taskId}` is sent once, best effort, within 5 seconds. Cancellation is cooperative: the server may still finish the work.
- Over HTTP, `tasks/get`, `tasks/update` and `tasks/cancel` carry `Mcp-Method` and `Mcp-Name: <taskId>`, and, like every modern request, `_meta`.
- Task ids are not persisted; a task outlives neither the run nor the app. The 2025-11-25 experimental tasks (`task` request parameter, `tasks/result`, `tasks/list`) are not used.

## Configuration

Evolve › **Tools** (`ToolsSection.kt`). A server is added by address and an optional bearer token on every platform, or by command on the desktop (**Add an MCP server**). Each row has **Check** (connect and count its tools), **Always allow** or **Ask each swarm**, and **Remove** (which asks once in the row, then deletes its token). Tools also holds the **Script sandbox** switch (where a sandbox exists) and the queen's research switch.

- An address must be `https://`, or `http://` to this device or a private network (`CleartextPolicy`), and may not embed a user name or password. **On Android** cleartext reaches only `127.0.0.1` and `localhost`: `network_security_config.xml` refuses it everywhere else, so an `http://` address on a private network is accepted here and then fails to connect.
- **A phone starts no local MCP server programs** (owner ruling, 2026-12-25). Android dials servers over HTTP, including ones another app on the phone serves, for example MCPserved at `http://127.0.0.1:8791/mcp` with its bearer token. Both checks above allow that address; it has not been tried on a phone.
- A command is split into a fixed argument list (`McpCommandLine`: quotes only; no variables, globs, pipes or redirection) and started directly in the home folder, never through a shell. Rust owns the process, its pipes and the calls waiting on it. The program gets a short allowlist of environment variables (`ChildProcessEnvironment.allowed`) and the secrets the keeper gave it, and its stderr is kept only to quote in an error. Closing asks it to end, then kills it and everything it started. Cancelling a call tells the server to stop working on it.
- Tokens and secrets are not part of the setup file.

## Secrets

An agent that needs a password or key names it and never holds it. `KeptSecrets` keeps the value; an agent writes `{{secret:GITHUB_TOKEN}}` in a tool call's arguments, and `McpHost` puts the value in as the call leaves.

- **Keeping one.** Evolve › Tools › **Secrets**: a name (`GITHUB_TOKEN`: capitals, digits, `_`), what it is for, the value (typed hidden, 4 to 4,096 characters, one line, never shown again). Typing an existing name replaces its value and keeps its grants. **Remove** asks once.
- **An agent can ask.** Where there is a keeper to ask, every toolbox ends with The Aive's own tool, `ask_for_secret(name, purpose)`. The keeper sees a card with a hidden field; the agent gets back only the reference. A name already in use gets a number (`API_KEY_2`), so an agent cannot replace a secret. The call is not remembered and never becomes a habit. Keeping a secret this way lets no tool have it.
- **What agents are told.** The names and what each is for, after the tool guidance (`KeptSecrets.guidance`). Never a value.
- **Who gets it.** Leave to call a server is not leave to have a secret. The first call that would send one asks, naming the secret, the tool and the server: **Approve** is for this swarm, **Always** is for that one tool. A switch per server on the secret's screen gives it to every tool of that server. Anything else, or a name nothing is kept under, is refused and nothing is sent. Removing a server removes its grants.
- **Local servers.** A secret given to a whole local server is also in that program's environment under its own name when it starts, so it need not stand in its command. Changing that starts the server again. A secret never replaces a variable the program is given anyway, such as `PATH`.
- **On the way back.** Results, failures and tool descriptions from a server have the secrets it was given put back as references before the model, the story or memory sees them: the value as it is, and as JSON, a URL and base64 write it.
- **Memory and habits** hold the reference, because that is what the agent wrote. A habit whose call names a secret counts as handling something sensitive, so it asks until its continued use is approved; its replay goes through the same gate.
- **A vendor's command-line agent** (`AgentSecrets`) gets the secrets its task names, and no other: write `{{secret:GITHUB_TOKEN}}` in the task, the role's instructions or a criterion. A reference in context from elsewhere asks for nothing. The same card asks first (**Approve** for this swarm, **Always** for that agent); a switch per agent on the secret's screen answers it ahead. The value goes into the program's environment under its own name. The prompt holds the name alone, and what comes back is masked as a server's results are. A change that writes the value into a file is discarded. A secret whose name decides how programs start (`PATH`, `LD_PRELOAD`, `NODE_OPTIONS`, `GIT_*`) is not handed over. The app cannot stop the agent's own tools from reading its environment, so a value it reads there reaches its vendor's model: give it only what you would type into that program yourself.
- **A remote agent** ([A2A](../A2A.md)) gets one secret at most, as the bearer token of its connection, in place of the token saved with it. The switch on the secret's screen gives it. It is sent in the request's header to that agent's own address, never in the task's text, and is masked in what the agent answers. Giving an agent two is an error it reports. Removing the agent removes its grants.
- **The headless command line** uses the same secrets for its command-line and remote agents, and for its own keys. `aive secrets` keeps and gives them at a terminal ([CLI](../CLI.md#secrets)).
- **Not covered.** A browser agent and a chat session under your own account use their own sign-ins and are offered no secret. The question form ([Agent questions](../Agent-UI.md)) tells agents not to ask for one there, because an answer reaches them as plain text. The headless command line connects no MCP servers.

## Searching the public catalog

Evolve › Tools › **Add an MCP server** has **Search catalog**. The query is sent only when the keeper presses it (at least three characters), over HTTPS to `https://azphalt.store/api/mcp/servers?search=...`, which reads the standard MCP Registry v0.1 API. Searching contacts no advertised server, runs no tool, sends no token and adds no connection.

`mcp/McpRegistryDirectory.kt` accepts only `schema:1`, `source:mcp-registry-v0.1`, `kind:mcp-server`, `installable:false`, `verification:registry_metadata_only` entries with a public HTTPS Streamable HTTP endpoint. It rejects private or credential-bearing URLs, forged verification and other transports. Versions are opaque strings. A result is a lead only: **Use address** fills the name and address and **clears any token or command already entered**, so a credential meant for one place cannot follow the selection to another. **Add** is still needed to connect, and the per-swarm consent is unchanged.

**Other registries and gateways.** The Azphalt storefront's `MCP_REGISTRY_BASE_URL` can point at any public HTTPS registry with the v0.1 read API, for example [agentregistry](https://github.com/agentregistry-dev/agentregistry) with `AGENT_REGISTRY_MCP_REGISTRY_COMPAT_ENABLED=true` (off by default there). Its `/v0/agents`, `/v0/skills` and `/v0/prompts` are not MCP servers, and the localhost endpoints it may list are discarded. A server behind [agentgateway](https://github.com/agentgateway/agentgateway) is connected by its HTTPS address like any other; the gateway's own policy decisions grant nothing in The Aive. Neither is required, and neither is a control plane for The Aive.

## Servers from the Store

On Android the Store installs an Azphalt `kind:"mcp"` package (`azphalt/AzphaltMcp.kt`; the format is Azphalt's own `spec/mcp-server.md`). The package goes through the same checks as any other: digests, signature, trust, revocation and no downgrade. The screen then shows who signed it and every address it would connect to, and asks for the tokens it declares. Only then are its servers added, through `McpHost.addPackageServers`.

- Each server records the package it came from (`packageId`, `packageVersion`), which Evolve › Tools shows. Removing the package removes its servers, tokens and grants.
- A new version replaces the servers of the old one and asks again: "always allow" does not carry over.
- Only `remote` servers of type `http`, over HTTPS, are added, with no header but `Authorization: Bearer ${input:…}`. Anything else is refused with the reason.
- The Store lists an MCP package only when it belongs to a pack, as for every tool.

## The loop

`TextLlmProvider` takes an optional `McpToolSource`. A run's toolbox is offered when three things hold: the API implements `ToolCallingTextGenerationApi`, the run has no provider-side plan gate, and a server lists at least one tool. A model with no other tool whose tool turns stream (below) is still offered `read_app_doc`, the app's own documentation (`appDocsToolbox`), with no permission question; one whose turns do not stream is given nothing, so it keeps its live thinking. Today that means Anthropic Messages (`tool_use`), OpenAI-compatible chat (`tools`, so every hosted provider and store `llm` package), Gemini (`functionDeclarations` with `parametersJsonSchema`; thought signatures are replayed), OpenAI and xAI Responses (`function_call` / `function_call_output`; see below) and the on-device LFM models. The workspace agents get no tools.
- **Responses** tool runs are stateless: `store: false`, `include: ["reasoning.encrypted_content"]`, every output item of every turn sent back as received, and `strict: false` so a server's schema is offered as it is.

- **Turns stream** for Anthropic Messages, OpenAI and xAI Responses, Gemini (`streamGenerateContent`) and OpenAI-compatible chat, always over Kotlin's client. Reasoning is reported as it arrives, and a memory recall can interrupt a turn ([GRIP](GRIP.md#which-providers-think-out-loud)); a tool call is read once the turn is over. The streamed pieces are put back into the reply the service gives whole (`ToolStreaming.kt`), so signatures and encrypted reasoning are replayed as before: Claude's blocks with their signatures, Responses items from `response.output_item.done`, Gemini's signed parts in their places, and `reasoning_content` or `reasoning_details` for compatible services. A compatible server that refuses to stream a turn with tools is asked for it whole. The on-device models answer whole.
- Claude takes one thinking setting for a whole tool loop, and its stable prompt prefix keeps its cache breakpoint on a streamed turn.
- Tools are offered as `m{n}_{tool}`: letters, digits and `_`, at most 64 characters, at most 64 tools per run. Each description names its server.
- `McpToolLoop` runs at most 8 rounds of calls, and at most 8 calls per round; extra calls are answered with an error and not run. After the last round, or once the loop has used 400,000 tokens, one more turn is requested with tools refused. Malformed arguments are answered with an error and not run.
- If the first request, the one that offers the tools, is refused as malformed (HTTP 400, 404 or 422, or a 500 or 501 that says the service cannot take tools), the run is retried once without tools. This covers models and services that do not take tools.
- Each call is reported as a `Progress` event ("Calling get_weather on Weather").
- The answer artifact of a run that called tools is labelled `ExternalContent` (`aive.provenance`, which the context-taint rule reads: a later step that can change something is held at a gate) and carries `contentProvenance=external-tool-results` and `mcpToolCalls` (`server/tool, …`).

## Authority

- **Consent is per server, per swarm.** A server's tools run only if it is **Always allow**, or if the keeper answered the gate for it in this run (the workflow run id, or the task run id outside one). The first call asks. The question names the tool, the server and the arguments that would leave the device. The question is an Ask card at the bottom of the world; the answers are **Deny**, **Approve** (for this swarm) and **Always**. An unanswered question is refused after 10 minutes. Platforms without a UI use `McpConsentGate.DenyUnasked`. A refusal reaches the model as an error result, and nothing is sent to the server.
- Listing a server's tools is not consent: listing sends no task content.
- **Elicitation is the keeper's own disclosure.** It reaches only calls the keeper already allowed. The Aive sends what the keeper types or picks to that server only, never to the model or into run artifacts (a result the server returns may repeat it, and is fenced like any other). A URL is opened only on the keeper's tap, in the system browser.
- **Results are external content.** Each one is fenced (`⟦external tool result · MCP server "…" · tool "…"⟧ … ⟦end external tool result⟧`), so a server cannot close the fence early, and the model is told to treat it as data. The Aive never executes it (invariant 3).
- **Repository invariant 4 holds.** MCP calls are not `RepositoryOperation` tasks and never receive The Aive's repository credentials. A server that changes a repository with its own credentials is the keeper's explicit choice, gated by the consent above. Workspace agents, which write branches, get no MCP tools.
- Tool arguments are written by the model from the already redacted task payload (invariant 5); the consent question shows them, with a secret as its reference.

## Code execution

Instead of calling tools turn by turn, a model can write one short script that calls the run's tools as functions; only the script's final value goes back to it. Intermediate results (a long listing, a page of search hits) stay in the sandbox, which saves tokens and rounds.

- **Opt-in.** Evolve › Tools › **Script sandbox**, off by default (`CodeExecutionSettings`, `aive.mcp.codeExecution.enabled.v1` in general settings). Shown only where a sandbox exists.
- **Shape.** `CodeExecutionToolSource` wraps the `McpHost` and is what the desktop and Android hand the text providers. When it is on and the run has at least one MCP tool, it adds `run_script` (first, within the 64-tool cap) with one string argument, `script`. Off, or with no MCP tools, the run sees exactly what the host offers.
- **Script.** JavaScript, the body of an async function: `return` the final value (a string, or anything `JSON.stringify` accepts). Each of the run's other offers is `tools.<offer name>(args)`, synchronous, returning that tool's text (`JSON.parse` it for JSON); a refused or failed call throws. The script cannot call `run_script`.
- **Parallel calls.** `tools.<offer name>.async(args)` returns a promise. The calls queued before the script next yields are one batch, run side by side, at most 4 at once (`await Promise.all([...])`); a refused or failed one rejects. Each counts against the 16 bridged calls. An uncaught rejection fails the script, and so does awaiting a promise that never settles.
- **Bridge, no new authority.** A bridged call is an ordinary `McpToolbox.call` on the host's toolbox for the same run, so the per-server, per-run consent applies unchanged (calls made side by side to one server ask once: the others wait for that answer; a destructive-looking tool still asks for each call): the first call to a server asks, and a refusal reaches the script as an error and nothing is sent. The script receives the tool's unfenced text (`McpToolOutcome.rawText`); the model never does.
- **Step tool lists.** Where a step's contract narrows its tools ([Step templates](../Step-Templates.md)), `run_script` is offered only if the list names it, and its script reaches only the other tools the list names.
- **Result.** The final value is fenced as external content (`⟦external tool result · Script sandbox · tools "Server/tool", …⟧`) and cannot close its fence, and the run's answer carries `contentProvenance=external-tool-results` like any other tool use. A failure's console output is fenced the same way.
- **Limits** (`ScriptLimits`): script 20,000 characters; 16 bridged calls; result 16,000 characters (a longer one is an error, not a truncation); 10 s of computing time, not counting time spent waiting on a server or on the keeper's approval; 12 minutes in all; 64 MB of WebAssembly memory; 4,000 characters of console output, kept only to explain a failure. A run is still bounded by the loop's 8 rounds of 8 calls, so one run makes at most 64 scripts.
- **The sandbox** (`QuickJsScriptSandbox`, desktop and Android): [quickjs4j](https://github.com/roastedroot/quickjs4j) (QuickJS compiled to WebAssembly with Javy, ahead-of-time translated to JVM bytecode) on [Endive](https://github.com/bytecodealliance/endive), a pure-Java WebAssembly runtime: no native code, no JNI. The guest gets WASI with stdout and stderr only, into a bounded buffer: no preopened directories, no environment or arguments, and WASI preview 1 has no sockets. Its one host module with an effect is `aive` (`tool_names`, `call`, `call_all`, `finish`, `fail`). Memory is capped by the memory factory; time by a watchdog that interrupts the guest thread, which Endive's compiled code checks. Endive's compiled mode has no fuel metering, so computing time stands in for an instruction budget. Cancelling the run interrupts the guest.
- **Android.** The same sandbox with the same bridge, consent and limits, behind the same opt-in (off by default), from **Android 13 (API 33)**; below it the tool is never offered and the switch is not shown (owner ruling, 2026-12-25: turn it on and measure it). What differs:
  - The guest's memory is a `ByteBuffer` (`ByteBufferMemory`), not a `ByteArray` read through `VarHandle`s.
  - Why API 33: quickjs4j calls `ByteArrayOutputStream.toString(Charset)` when a script does not compile or traps, and Android has that overload only from 33.
  - Only `quickjs4j-core` is shipped, with the sandbox's own string codec (no Jackson) and a silent logger (Endive's default needs `java.lang.System.Logger`, which Android lacks).
  - The APK drops the `THIRD-PARTY.txt` each Endive jar carries at its root (four files of one name fail the merge), and release builds keep `io.roastedroot.quickjs4j.**` and `run.endive.**` from R8.
  - No code is generated at run time: quickjs4j ships QuickJS already translated to classes, about 2.8 MB of dex before R8. The Android configuration is tested on a desktop JVM only. **Nothing has run it on ART**, so start-up time, speed, memory use and whether it runs on a phone at all are unmeasured.
- **Measuring it.** Every run writes one line to the app's diagnostic log (the **Log** tab; logcat on Android) under `Script sandbox`, on every platform that has the sandbox: how it ended (`completed`, `failed (ErrorName)`, `stopped by a limit (…)` or `cancelled`), the milliseconds in all and outside tool calls (approval waits are inside tool calls), the number of tool calls and the script's length. Never the script, its result or a tool's arguments.

## Not built

- Sampling and roots. They need their own consent design first.
- Task ids that survive a restart, and `notifications/tasks` over `subscriptions/listen`.
- Programs from a package. A `kind:"mcp"` package's `local` servers (a WASI module, a desktop command, an Android component) are refused in words; only its `remote` Streamable HTTP servers are added (see "Servers from the Store").
- Choosing servers per role.

## Verification

Tests: `shared/src/commonTest/.../mcp/`, `providers/llm/.../McpToolLoopTest` and `ToolStreamingTest` (recorded streams of each format), `desktopTest/.../QuickJsScriptSandboxTest` and `androidApp/src/test/.../AndroidScriptSandboxTest` (the Android build of the sandbox on the host JVM, not ART).

**Live server.** `desktopTest/.../McpLiveServerTest` speaks to a real server and is skipped unless one is named, so it proves nothing until someone runs it:

~~~bash
AIVE_LIVE_MCP_URL=https://... ./gradlew :shared:desktopTest --tests '*McpLiveServerTest'
# or AIVE_LIVE_MCP_COMMAND='npx -y @modelcontextprotocol/server-everything'
# to call a read-only tool too: AIVE_LIVE_MCP_TOOL=echo AIVE_LIVE_MCP_ARGS='{"message":"hi"}'
~~~

`AIVE_LIVE_MCP_TOKEN` is the bearer token, if the server wants one. Only the named tool is allowed to run.
