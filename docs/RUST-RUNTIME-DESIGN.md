# `aive-runtime`: processes, MCP servers and model streams

**Status: current**, with the unbuilt parts named. `rust/crates/aive-runtime` has a process supervisor, a line stream for running programs, an effect loop, an MCP client (stdio and HTTP) and a hosted-model stream client. Kotlin reaches four of them through `aive-ffi` (section 3b): the MCP client over stdio and the line stream (command-line agents) are live on the desktop, MCP over HTTP is wired to the end but switched off, and the stream client is wired to the end but switched off: the owner keeps Ktor for now ("What the owner decides"). Everything else in section 1 runs in Kotlin.

## 1. The Kotlin behaviour to match

| Concern | Kotlin | Behavior to keep |
|---|---|---|
| Run an external program with limits | `BoundedProcess.kt` (`runBoundedProcess`) | Argument list, never a shell string. Environment replaced, or inherited with Git variables cleared. Stdin closed unless a prompt is piped. Both streams drained concurrently; stdout and stderr keep only their last N characters and report the total. On timeout **or caller cancellation** the whole process tree is destroyed (`destroyTree`: descendants, then the process). A process that starts as the caller is cancelled must not be left running (`started` held outside the suspension). |
| Limits | `CliProcess.kt`, over Rust | 64,000 characters per stdout line (a longer line is cut, not buffered), 8,000 bytes of stderr tail. `CliAgentProvider.kt`: default timeout 30 minutes; git helpers use their own short timeout and 400,000 characters. |
| CLI agent run | `CliAgentProvider.kt` | Allowlisted environment (no API key unless the keeper passes one), prompt on stdin or argument, output parsed line by line into agent events, result redacted (`ControlRedaction.scrub`) and truncated before it reaches the swarm; a timeout becomes a `Failed` event with a plain message. |
| MCP over stdio | `mcp/McpStdioTransport.kt`, over Rust | Keeper-configured command as a fixed argument list, one JSON-RPC message per line each way, `pending` map from request id to a waiting caller, a write lock, stderr kept as a bounded tail so an exit or timeout can say what the server printed, reader stop fails all waiting calls and refuses later ones. |
| MCP over HTTP | `mcp/McpTransport.kt` (`McpStreamableHttpTransport`) | Streamable HTTP; a reply may arrive as an SSE stream read line by line. |
| Duplex peer | `duplex/DuplexMcpPeer.kt` | Server-sent events as a low-latency hint, not the acknowledged inbox; SSE line capped at 1 MiB. |
| Bounded network bodies | `net/BoundedBody.kt` | Byte cap enforced while reading, so a server that never stops costs at most the cap. |
| The app as an MCP server | `mcpBridge/.../McpServer.kt`; also Rust (section 3.4) | Newline-delimited JSON-RPC (revision 2025-06-18, tools and resources); every tool is one control API route sent through a `ControlTransport`; unreachable app is an error, not a hang. |
| App control API | `control/ControlApi.kt` | OpenAI-compatible chat, with `text/event-stream` when the call asks to stream. |
| Remote relay (edge) | `relay/src/worker.js` | Cloudflare Durable Object rooms; forwards frames unread; stores only token hashes; frame size and client count limits. Stays JavaScript; it is not a Rust target. |
| Compute relay | `computeRelay/.../ComputeRelayServer.kt`, `RelayPool.kt` | Ktor server with bounded request bodies, node enrolment and signatures, a pool that places work on nodes. |

## 1a. Hosted-LLM adapters today

The adapters live in `providers/llm` (`OpenAiCompatibleChatApi.kt`, `LlmRestApis.kt`, `StreamingTextGeneration.kt`), with failover in `shared/.../workflow/ProviderFailover.kt` and error classification in `shared/.../UserFacingError.kt`. They use one Ktor client per provider.

| Concern | Kotlin | Behavior to keep |
|---|---|---|
| SSE transport | `StreamingTextGeneration.kt` `postServerSentEvents` | POST; non-2xx throws `StreamRejected(status, body, retryAfterMillis)` *before* any event, so it can be retried. Lines are read with a byte cap (`STREAM_MAX_WIRE_BYTES` 64 MiB total); error bodies capped at 16 KiB (`ERROR_BODY_MAX_BYTES`) and redacted, then cut to 800 characters. Parsing: blank line dispatches the event; lines starting `:` are comments; `event:` names the event; `data:` lines are joined with `\n` after dropping one leading space; a final pending event is dispatched at EOF. |
| Timeouts | `StreamingTextGeneration.kt`, `LlmRestApis.kt` | Non-streaming: request 300 s, connect 15 s, socket 300 s (reasoning models are silent for minutes). Streaming: request and socket 15 minutes. |
| Termination | `requireStreamTerminated` | A stream that hits EOF without its terminal event (`[DONE]` or a finish reason) was cut off; partial text is an error, never an answer. `finish_reason: length` is `OutputTooLong`. |
| Output cap | `STREAM_MAX_OUTPUT_CHARS` 2,000,000 (`cappedOutput`) | The consumer callback is capped; going past it abandons the stream. |
| OpenAI-compatible chunks | `OpenAiCompatibleChatApi.kt` | `data: [DONE]` ends; a chunk with `error` fails; `choices[].delta.content` is text, `reasoning_content` / `reasoning` is thinking, inline `<think>` spans are split out (`ThinkTagSplitter`, tags split across chunks are held back); `finish_reason` and a final `usage` chunk are recorded; a stream with no assistant text is a failure that still carries billed tokens. `stream_options.include_usage` is requested and switched off once an endpoint refuses it with 400/422 naming reasoning options (`rejectsReasoning`). |
| Other APIs | `LlmRestApis.kt` | OpenAI Responses (`"error"` event), Anthropic messages (named events), Gemini; each maps to the same text/thinking chunks and a terminal check. |
| Retry in the adapter | `OpenAiCompatibleChatApi.kt` | Only the routing-gateway hiccup ("Provider returned error", often HTTP 400) is retried, at most twice, after `800 ms * attempt`. Every other failure is final. |
| `Retry-After` | `net/RetryAfter.kt` | Header parsed only as delta-seconds (an HTTP date is ignored and the caller's own backoff is used); negative is ignored; capped at 5 minutes. Also written into the error text as `(retry-after Ns)` so the failover layer, which sees only text, can read it. |
| Backoff | `net/RetryAfter.kt` `backoffMillis` | `min(base << (n-1 clamped 0..20), cap)` with base 1 s and cap 60 s, never shorter than the server's `Retry-After` (itself capped at 5 minutes). Provider observers use it with a 32 s cap and add up to 25% jitter. |
| Error classification | `UserFacingError.kt` `classifyError` | Text to `ErrorKind` (KeyRejected, OutOfCredit, RateLimited, Offline, TimedOut, ServerError, NoAgent, OutputTooLong, InputTooLong, BadRequest, Blocked, Other), status codes before words, a free allowance that "retry in N seconds" is a rate limit not a spent balance. |
| Failover | `ProviderFailover.kt` | Fail over for every kind except NoAgent, BadRequest, Other. Conclusive (switched off until the keeper acts): KeyRejected, OutOfCredit. Cooldown: credit/key 30 min, ServerError 2 min, Blocked 5 min, RateLimited/TimedOut/Offline 1 min, none for the length and bad-request kinds; stretched to the provider's own ask for RateLimited and ServerError; capped at 1 hour; plus up to 25% jitter. A 401/403 from a keyless source is `Blocked`, not a rejected key. |
| Pacing | `KeylessPacer`, over `aive_rules::pacing` | Fixed per-source limits (Kilo 200/hour, OVHcloud 2/minute, LLM7 1/second); a source with a tight limit is not used for parallel drafts (`FailoverOrchestrationAgentRuntime.kt`). Others are paced only by the 429s they return. |

Ktor-specific details not ported: the shared client plugin setup and the Android engine's default read timeout workaround (reqwest has no such default).

## 2. Target shape

```
            Input (Command | Event)                      DomainEffect
 world ───────────────────────────────▶  aive-core  ─────────────────────▶  effect executor
 (users, runtime)       mpsc            State::advance   Vec<DomainEffect>   (aive-runtime)
        ▲                                                                            │
        └────────────── typed Event (worker exit, MCP result, stream chunk) ◀────────┘
                                   mpsc, carries the NodeId with its generation
```

Rules:

1. **One owner of state.** A single task owns `State` and is the only caller of `advance`. Nothing else mutates graph state; everything else sends `Input` over a bounded `mpsc` channel.
2. **Effects out, events in.** After each tick the owner hands every `DomainEffect` to an `EffectExecutor`. The executor starts or stops work and returns nothing; results come back later as `Input::Event`.
3. **Generations protect against late callbacks.** Every event names a `NodeId` with its generation. A worker that outlives its node reports against a stale id and `aive-core` drops and logs it (`StaleRejected`). The runtime never has to remember "is this worker still wanted".
4. **Structured cancellation.** Every unit of work holds a `CancellationToken` that is a child of its node's token, which is a child of the run's token. Cancelling a node (it was flagged, started culling, was pruned) or the run cancels everything beneath it. No detached tasks.
5. **Bounded everywhere.** Channels, captured output, lines and request bodies all have caps; overflow is dropped and counted, never buffered without limit.

### Which effect starts or stops what

| Effect from `aive-core` | Runtime action |
|---|---|
| `NodeSpawned { id }` | If a launcher maps the node to a `ProcessSpec`, spawn it under the supervisor with a token for `id`. |
| `NodeFlagged`, `NodeCullingStarted`, `NodePruned` | Cancel the token for `id`: the supervisor kills the process group. |
| Worker exits non-zero, times out, fails to start | Send `Event::InjectTrustDrift { target: id, delta }`. A clean exit sends nothing. |
| `StaleRejected`, `TransitionRejected`, `InputRejected`, `FilamentLinked`, `ImmunityWaveStarted` | No action (logged by the core). |

`DomainEffect` has no variant for starting a model stream or calling an MCP tool. A non-zero exit gives a fixed trust drift, which is a tunable. This loop drives the swarm simulation's `State`, not a workflow run.

## 3. Components

### 3.1 Process supervisor

- `tokio::process::Command` with an argument list, no shell, `kill_on_drop(true)`.
- Unix: the child leads its own process group (`process_group(0)`), and timeout, cancellation or normal exit end with `killpg(SIGKILL)` on the group, so grandchildren die with it. Children re-parented after the parent exits are covered too. Windows: the child runs in a job object through the maintained `process-wrap` crate (`tree.rs`), so killing the job ends the whole tree and our crate still has no `unsafe`. It compiles for `x86_64-pc-windows-gnu` and has never been run on Windows.
- stdout and stderr drained concurrently into bounded tail buffers that count what was dropped.
- Outcome is one value: exited with a code, killed by signal, timed out, cancelled, or failed to start.
- Environment: replaced when given (allowlist), otherwise inherited.

### 3.2 Effect executor and feedback loop

An `EffectExecutor` trait and a `RuntimeLoop` that owns `State`, drains the inbox each tick, calls `advance`, dispatches effects, and stops on its token. Tests use a fake executor, a fake clock (`tokio::time::pause`) and the scripted `hygiene_cascade` inputs.

### 3.3 MCP client over stdio

`aive-runtime::mcp`: `McpStdioClient` keeps one running server (request ids to waiting callers, write lock, bounded stderr tail quoted in the stop message, reader stop fails waiters and refuses later calls, ping answered and other server requests declined with -32601, dropped call sends `notifications/cancelled`, oversized line stops the server, close kills the tree). `LineReader` caps a line at 8,000,000 bytes, `jsonrpc` does the framing and `command` reads the command line. Kotlin's `McpStdioTransport` is a thin wrapper over it (section 3b). Still Kotlin: `ChildProcessEnvironment.allowed` (the caller passes the allowlist).

`mcp::post` sends one message over streamable HTTP and returns the reply: the status, the session id, and the JSON body or the response found in an event stream, read up to a byte cap. It follows no redirect. Protocol versions, sessions, retries and which addresses may be used stay in Kotlin (`McpClient`, `McpStreamableHttpTransport`).

How it runs a server:

- One task owns stdin and writes whole lines from a queue of 16, so a caller cancelled in mid-write never leaves half a line.
- A message crosses as the text the caller wrote and the server sent. Rust reads only `id` and `method`, so numbers, escapes and key order arrive untouched.
- Closing goes: close stdin, wait 2 s, `SIGTERM` to the group, wait 2 s, `SIGKILL` to the group. On Windows there is no polite signal, so the job is ended after the two waits. Dropping the client kills at once.
- The group is signalled no later than the moment the leader is seen to have exited, because after that its id may belong to another program.
- Before the spawn, every descriptor of this process above 2 is marked close-on-exec (`close_fds`, a safe call), since the JVM opens sockets a child would inherit. The mark is process-wide: a program the JVM itself is starting at that very instant could lose a pipe. The window is microseconds and no case has been seen; the alternative is `unsafe` code between fork and exec.
- A server that puts itself in a new session (`setsid`) leaves the group and is not killed.

### 3.3a A program read a line at a time

`aive-runtime::lines`: `LineProcess` runs a program and gives its stdout as lines. `next()` returns the lines that have arrived, then the end (exit code, whether it hit the timeout, the tail of stderr). The input is written by the same task, so a program that never reads it is not held up.

- 256 lines are held for a caller that is behind; then the pipe is not read and the program waits.
- The tree is ended when the program exits (whatever it left running goes too), at the timeout, on `stop()` and on a drop. `stop()` returns when that is done.
- A process that left the tree and still holds the pipe is read for 5 s more, then left. Time spent waiting for the caller does not count.
- **Windows.** The program runs in a job object, with no console window. The wait is for the program alone, then the job is ended; `process-wrap`'s own wait would last until every process in the job had ended by itself. This is the same `Tree` the MCP client uses.

### 3.4 MCP server for the app

`aive-runtime::mcp::McpServer`, run by `aive-cli mcp` over stdio. It serves the tools and resources of `mcpBridge` (Kotlin) through the loopback control API: `ControlClient` finds the app and sends the requests, and `tools.json` is the table, kept equal to the Kotlin one by `RustToolTableTest`. Still Kotlin only: joining from another computer (TLS to a pinned certificate) and serving over HTTP. So `mcpBridge` stays, and the host plugins start it. See [MCP](MCP.md).

### 3.5 LLM streaming

`aive-runtime::llm`: `reqwest` with `rustls-no-provider` plus the pure-Rust `rustls-graviola` crypto provider and bundled Mozilla roots (`webpki-roots`), so there is no OpenSSL and, unlike `ring` or `aws-lc`, no C compiler is needed: `cargo check --target aarch64-linux-android` passes without an NDK. `sse` is a bounded SSE parser with Kotlin's rules and caps; `chat` folds OpenAI-compatible chunks (thinking, `<think>` splitting, usage, `[DONE]`, finish reason `length`, cut-off detection, output cap); `errors` ports `classifyError`, `Retry-After`, `backoffMillis`, failover and cooldown rules; `client::stream_chat` sends typed chunks over an `mpsc` channel and is cancelled by dropping the future or the receiver. Only the routing-gateway hiccup is retried inside the client, exactly as Kotlin does; everything else is returned classified, for the caller (failover, cooldown) to decide. `stream_failure_input` maps a failover-worthy failure to a trust drift on the asking node.

Formats: OpenAI-compatible chat, Anthropic Messages, OpenAI/xAI Responses and Gemini each have a `StreamDecoder`; error bodies are scrubbed by `llm::redact` (a port of `ControlRedaction`) before they become messages. A failure carries what the provider billed and says whether it was a truncation or an unusable answer (`ChatFailure`), and the request's own credentials are masked in every error whatever their shape. Kept in Kotlin on purpose, because they sit above one request and work the same over either transport: the retries that switch a rejected reasoning option or amount of thinking off, the resend without pictures, and the memory-interrupt restart. Per-source pacing is `aive_rules::pacing`, which Kotlin asks through `NativeSourcePacer`. `graviola` is young and its own documentation says it has not been audited; swapping the provider is one function in `client.rs`.

### 3.6 Relays

Neither is in Rust. `computeRelay` is a Ktor server; `relay/` stays JavaScript on Cloudflare.

## 3a. Decision: TLS provider is `rustls-graviola` (2026-12-19)

The owner decided to keep `rustls-graviola` as the rustls crypto provider for `aive-runtime`.

- **Why:** pure Rust, so no C compiler and no NDK is needed to build it; `cargo check --target aarch64-linux-android` passes (and the `x86_64-pc-windows-gnu` check passes) with it. No OpenSSL anywhere.
- **Caveat:** it is young, and nobody has published an audit of it. `ring` was tried and rejected because its build script needs the NDK even for `cargo check`; `aws-lc` is C and was not considered.
- **Pinned:** `rustls-graviola = "=0.4.6"` in `rust/crates/aive-runtime/Cargo.toml` and `0.4.6` in `rust/Cargo.lock`. A version bump is a deliberate change, not a `cargo update`.
- **Containment:** the provider is chosen in exactly one place, `build_client` in `rust/crates/aive-runtime/src/llm/client.rs`. Swapping it touches that function and the dependency line only.
- **Revisit:** when graviola publishes an audit, or a stable release changes the picture (for example `ring` or another provider no longer needing a C toolchain for `check`). Tracked in `docs/roadmap.md`, Security open items.

**Checked again 2026-12-30: the decision stands.** The next look is due when the pinned version is to change, or before hosted models move to Rust (section 3b).

- **Audit:** none found. The README's own words are "very new, so exercise due caution".
- **Releases:** 0.4.6 (2026-12-04) is still the latest.
- **What is proven and what is not:** the big-number, NIST-curve, X25519, SHA-3 and ML-KEM arithmetic is assembler from `s2n-bignum`, which is formally verified. The Rust around it, the AES-GCM and ChaCha20-Poly1305 code and the table look-ups are not. The crate tests itself against Wycheproof and NIST vectors.
- **The others:** `ring` (0.17.14, March 2025) still builds C. `rustls-rustcrypto` is pure Rust and still a pre-release (0.1.0-pre.0, 2026-11-09).
- **A limit:** it needs a CPU with AES instructions (aarch64: `aes`, `neon`, `pmull`, `sha2`, which leaves out a Raspberry Pi 4; x86_64: about 2014 and later, with `adx`, `avx2` and `bmi1`) and panics without them. `build_client` refuses in words on such a machine.
- **Our own check:** `tests/llm_tls.rs` speaks to a server on graviola and to one on `ring`, because an error graviola shares with itself would pass with graviola at both ends. `ring` is a test dependency only.

## 3b. How Kotlin hands it work

The boundary is `rust/crates/aive-ffi/src/async_runtime.rs`. What crosses:

| Rust | What it is | Kotlin above it |
|---|---|---|
| `NativeRuntime` | The one tokio runtime: 2 workers for all work, at most 8 blocking threads. Nothing starts until the first stream or server. | `NativeAsyncRuntime` (`jvmNativeMain`), one per process, made on first use |
| `NativeLlmStream` | One request in progress; `next()` waits for the next pieces, the result, or the failure | `nativeLlmStream(request): Flow<NativeStreamPart>` |
| `NativeMcpServer` | One running server; `exchange(message)` and `stop()` | `McpStdioTransport` (`desktopMain`) |
| `NativeRuntime.post_mcp` | One message to an MCP server over HTTP, and its reply | `McpStreamableHttpTransport` (`commonMain`), when `MCP_HTTP_CARRIER` is `Native` |
| `NativeLineProcess` | One running program; `next()` waits for the next lines or the end, and `stop()` | `ProcessCliRunner` (`desktopMain`): the CLI agents and ffmpeg |

**Rules.**

1. **Kotlin pulls; Rust never calls Kotlin.** An exported `async fn` is a suspend function that waits on a tokio channel while the work runs on tokio's threads. There is no callback, so none can reach an object that has gone, and no thread is spent per call.
2. **Cancelling is dropping.** Cancelling the coroutine drops the waiting future. For a stream, the flow then releases the `NativeLlmStream`, which aborts the request and closes its connection. For an MCP call, the server is sent `notifications/cancelled`. The drop happens on Kotlin's thread, so nothing in the path may need tokio's context.
3. **Backpressure.** 64 pieces are held for a reader that is behind; then the socket is not read. `next()` hands over all that has arrived in one crossing.
4. **Order and loss.** Every piece that arrived is delivered before the result or the failure, and a cancelled `next()` loses nothing.
5. **Stopping.** `McpStdioTransport.close()` runs on the runtime and finishes even when its caller is cancelled. `NativeRuntime.shutdown()` closes all servers together (6 s at most), ends the streams and stops the threads; later calls are refused. The desktop calls it on exit, after `McpHost.close()`. A JVM that ends without it (Ctrl-C, `SIGTERM`) runs it from a shutdown hook, because the programs are in process groups of their own. Android never calls it: the process ends.
6. **Keys.** They are arguments of `stream_llm` and `post_mcp` (in `headers`) and `start_line_process` (in `environment`), never fields of an exported record, because a generated Kotlin data class prints its fields. `ChatRequest`'s `Debug` names its headers without values.
7. **A missing library.** `NativeCoreUnavailable` is thrown when something is asked of the runtime. Making an API, a flow or a launcher loads nothing.

**Failures.** One Rust variant for each Kotlin failure, so failover, retries and accounting read what they always read:

| `LlmStreamError` | In Kotlin | Read by |
|---|---|---|
| `Rejected { status, body, retry_after_millis }` | `StreamRejected` | the reasoning, thinking and picture retries; pacing |
| `Truncated { reason, tokens }` | `OutputTruncatedException` | the compact plan retry; billed tokens |
| `Spent { reason, tokens }` | `SpentGenerationFailure` | billed tokens |
| `Connection { reason }` | an `IllegalStateException`, classified by its text (offline, timed out) | failover |
| `Failed { reason }`, `Stopped` | an `IllegalStateException` | failover |

`McpServerError` becomes `McpProtocolException`. A device whose processor lacks the instructions graviola needs is refused in `build_client` before any cryptography runs, and arrives as `Failed`; nothing panics across the boundary.

**What runs where.**

| Path | Runs in | Why |
|---|---|---|
| Local MCP servers, desktop | Rust | Needs no TLS |
| Command-line agents and ffmpeg, desktop | Rust | Needs no TLS |
| Local MCP servers, Android | nowhere | Android has never offered them: `MainActivity` gives `McpHost` no launcher |
| Hosted models, streamed answers | Kotlin (Ktor); Rust is ready | Stays on Ktor for now (the owner, 2026-12-30), below |
| Hosted models, one-shot and tool calls (`generate`, `converse`) | Kotlin | Not streams: `aive-runtime` has no client for them |
| MCP over HTTP | Kotlin (Ktor); Rust is ready | The same TLS question as the streams, below |

**Not exported: the supervisor, the effect executor and `RuntimeLoop`.** The run loop is `aive_core::workflow::run` behind `NativeRunMachine`: it returns effects as data and Kotlin's adapters carry them out. `RuntimeLoop` drives the older swarm `State`, which nothing in Kotlin feeds. `run_process` returns only the tail of the output when the program ends; Kotlin's `runBoundedProcess` still does that for `git` and the test runner. Exporting them would add surface with no caller.

### What the owner decides

**Open: MCP over HTTP.** `MCP_HTTP_CARRIER` in `shared/.../mcp/NativeMcpHttp.kt` is the one switch, and is `Ktor`. Setting it to `Native` moves every MCP server that has an address, on Android and the desktop. The points on cryptography, certificates, proxies, cleartext and old processors below apply to it word for word; an `http://` server on this device uses no TLS but still needs the processor check to pass.

**Decided 2026-12-30, for hosted models:** Ktor stays for now ("It can stay for now").

`HOSTED_STREAM_TRANSPORT` in `providers/llm/.../HostedStreamTransport.kt` is the one switch, and is `Ktor`. Each API also takes it as an argument (`streamTransport`), which is how the tests use the Rust path. Setting it to `Native` moves every hosted model's streamed answers, on Android and the desktop. What changes with it:

- **The cryptography.** People's API keys and prompts would be protected by `rustls-graviola`, which has had no independent audit (section 3a). Today they are protected by the TLS of the JVM or Android.
- **Certificates.** Rust trusts the bundled Mozilla roots only. A company or home server with a private authority, which works today if the system trusts it, would fail.
- **Proxies.** Rust uses no system or environment proxy.
- **Android's cleartext rule** is applied by Android's own HTTP stacks, not by Rust. The app's own `CleartextPolicy` check still runs for compatible endpoints.
- **Old processors.** `x86_64` without AVX2, ADX, BMI1, AES or PCLMULQDQ, and `arm64` without AES, PMULL or SHA-2, cannot make a secure connection this way. They get a plain failure.
- **Small ones.** HTTP/1.1 only. The output cap counts characters, not UTF-16 units. An emoji whose two halves arrive in two separate events becomes two replacement characters.

The library already carries this code: linking `aive-runtime` grew the stripped Linux `x86_64` build of `libaive_ffi.so` from 9,905,400 to 15,001,280 bytes, whichever way the switch is set. Moving MCP alone would not need `reqwest`, `rustls` or graviola; if the answer is no, put them behind a Cargo feature to get most of that back.

## 4. Constraints

- **TLS: rustls only.** No `openssl`, no `native-tls`. A test reads `Cargo.lock` and fails if one comes back (`aive-cli/tests/no_openssl.rs`).
- `aive-runtime` stays `#![forbid(unsafe_code)]`. Process-group kill uses `nix`'s safe `killpg`.
- No Gradle involvement; `rust/` is a separate workspace.
- Android: the supervisor is for desktop and Termux. The Android app keeps its own platform process APIs.
