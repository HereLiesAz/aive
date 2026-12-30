# `aive-runtime` design: from Kotlin supervision to tokio task trees

**Status: design.** Migration step 3 of [`RUST-CENTRIC-BLUEPRINT.md`](RUST-CENTRIC-BLUEPRINT.md). The components marked *built* live in `rust/crates/aive-runtime`; everything marked *later* is not built. Kotlin reaches two of them through `aive-ffi` (section 3b): the MCP stdio client is live on the desktop, and the hosted-model stream client is wired to the end but switched off until the owner decides (section 3b, "What the owner decides"). For everything else Kotlin remains the behavior of record.

What was read to write this: `shared/src/desktopMain/.../BoundedProcess.kt`, `CliProcess.kt`, `CliAgentProvider.kt`, `mcp/McpStdioTransport.kt`; `shared/src/commonMain/.../mcp/McpTransport.kt`, `duplex/DuplexMcpPeer.kt`, `control/ControlApi.kt`, `net/BoundedBody.kt`; `mcpBridge/.../McpServer.kt`; `relay/src/worker.js`; `computeRelay/.../ComputeRelayServer.kt`. The hosted-LLM adapters are inventoried in section 1a.

## 1. What Kotlin does today

| Concern | Kotlin | Behavior to keep |
|---|---|---|
| Run an external program with limits | `BoundedProcess.kt` (`runBoundedProcess`), `CliProcess.kt` | Argument list, never a shell string. Environment replaced, or inherited with Git variables cleared. Stdin closed unless a prompt is piped. Both streams drained concurrently; stdout and stderr keep only their last N characters and report the total. On timeout **or caller cancellation** the whole process tree is destroyed (`destroyTree`: descendants, then the process). A process that starts as the caller is cancelled must not be left running (`started` held outside the suspension). |
| Limits | `CliProcess.kt:43-44` | 64,000 characters per stdout line (overlong lines are dropped, not buffered), 8,000 characters of stderr tail. `CliAgentProvider.kt:373` default timeout 30 minutes; git helpers use their own short timeout and 400,000 characters. |
| CLI agent run | `CliAgentProvider.kt` | Allowlisted environment (no API key unless the keeper passes one), prompt on stdin or argument, output parsed line by line into agent events, result redacted (`ControlRedaction.scrub`) and truncated before it reaches the swarm; a timeout becomes a `Failed` event with a plain message. |
| MCP over stdio | `mcp/McpStdioTransport.kt` | Keeper-configured command as a fixed argument list, one JSON-RPC message per line each way, `pending` map from request id to a waiting caller, a write lock, stderr kept as a bounded tail so an exit or timeout can say what the server printed, reader stop fails all waiting calls and refuses later ones. |
| MCP over HTTP | `mcp/McpTransport.kt` (`McpStreamableHttpTransport`) | Streamable HTTP; a reply may arrive as an SSE stream read line by line. |
| Duplex peer | `duplex/DuplexMcpPeer.kt` | Server-sent events as a low-latency hint, not the acknowledged inbox; SSE line capped at 1 MiB. |
| Bounded network bodies | `net/BoundedBody.kt` | Byte cap enforced while reading, so a server that never stops costs at most the cap. |
| The app as an MCP server | `mcpBridge/.../McpServer.kt` | Newline-delimited JSON-RPC (revision 2025-06-18, tools and resources); every tool is one control API route sent through a `ControlTransport`; unreachable app is an error, not a hang. |
| App control API | `control/ControlApi.kt:150-160` | OpenAI-compatible chat, with `text/event-stream` when the call asks to stream. |
| Remote relay (edge) | `relay/src/worker.js` | Cloudflare Durable Object rooms; forwards frames unread; stores only token hashes; frame size and client count limits. Stays JavaScript; it is not a Rust target. |
| Compute relay | `computeRelay/.../ComputeRelayServer.kt`, `RelayPool.kt` | Ktor server with bounded request bodies, node enrolment and signatures, a pool that places work on nodes. |

## 1a. Hosted-LLM adapters today

The adapters live in `providers/llm` (`OpenAiCompatibleChatApi.kt`, `LlmRestApis.kt`, `StreamingTextGeneration.kt`), with failover in `shared/.../workflow/ProviderFailover.kt` and error classification in `shared/.../UserFacingError.kt`. They use one Ktor client per provider.

| Concern | Kotlin | Behavior to keep |
|---|---|---|
| SSE transport | `StreamingTextGeneration.kt` `postServerSentEvents` | POST; non-2xx throws `StreamRejected(status, body, retryAfterMillis)` *before* any event, so it can be retried. Lines are read with a byte cap (`STREAM_MAX_WIRE_BYTES` 64 MiB total); error bodies capped at 16 KiB (`ERROR_BODY_MAX_BYTES`) and redacted, then cut to 800 characters. Parsing: blank line dispatches the event; lines starting `:` are comments; `event:` names the event; `data:` lines are joined with `\n` after dropping one leading space; a final pending event is dispatched at EOF. |
| Timeouts | `StreamingTextGeneration.kt:112`, `LlmRestApis.kt:167-172` | Non-streaming: request 300 s, connect 15 s, socket 300 s (reasoning models are silent for minutes). Streaming: request and socket 15 minutes. |
| Termination | `requireStreamTerminated` | A stream that hits EOF without its terminal event (`[DONE]` or a finish reason) was cut off; partial text is an error, never an answer. `finish_reason: length` is `OutputTooLong`. |
| Output cap | `STREAM_MAX_OUTPUT_CHARS` 2,000,000 (`cappedOutput`) | The consumer callback is capped; going past it abandons the stream. |
| OpenAI-compatible chunks | `OpenAiCompatibleChatApi.kt:178-245` | `data: [DONE]` ends; a chunk with `error` fails; `choices[].delta.content` is text, `reasoning_content` / `reasoning` is thinking, inline `<think>` spans are split out (`ThinkTagSplitter`, tags split across chunks are held back); `finish_reason` and a final `usage` chunk are recorded; a stream with no assistant text is a failure that still carries billed tokens. `stream_options.include_usage` is requested and switched off once an endpoint refuses it with 400/422 naming reasoning options (`rejectsReasoning`). |
| Other APIs | `LlmRestApis.kt` | OpenAI Responses (`"error"` event), Anthropic messages (named events), Gemini; each maps to the same text/thinking chunks and a terminal check. Not ported in the first slice. |
| Retry in the adapter | `OpenAiCompatibleChatApi.kt:122-135` | Only the routing-gateway hiccup ("Provider returned error", often HTTP 400) is retried, at most twice, after `800 ms * attempt`. Every other failure is final. |
| `Retry-After` | `net/RetryAfter.kt` | Header parsed only as delta-seconds (an HTTP date is ignored and the caller's own backoff is used); negative is ignored; capped at 5 minutes. Also written into the error text as `(retry-after Ns)` so the failover layer, which sees only text, can read it. |
| Backoff | `net/RetryAfter.kt` `backoffMillis` | `min(base << (n-1 clamped 0..20), cap)` with base 1 s and cap 60 s, never shorter than the server's `Retry-After` (itself capped at 5 minutes). Provider observers add up to 25% jitter (`ProviderBackedManagedSessionGateway.kt:751-753`, base doubling capped at 5 steps). |
| Error classification | `UserFacingError.kt` `classifyError` | Text to `ErrorKind` (KeyRejected, OutOfCredit, RateLimited, Offline, TimedOut, ServerError, NoAgent, OutputTooLong, InputTooLong, BadRequest, Blocked, Other), status codes before words, a free allowance that "retry in N seconds" is a rate limit not a spent balance. |
| Failover | `ProviderFailover.kt` | Fail over for every kind except NoAgent, BadRequest, Other. Conclusive (switched off until the keeper acts): KeyRejected, OutOfCredit. Cooldown: credit/key 30 min, ServerError 2 min, Blocked 5 min, RateLimited/TimedOut/Offline 1 min, none for the length and bad-request kinds; stretched to the provider's own ask for RateLimited and ServerError; capped at 1 hour; plus up to 25% jitter. A 401/403 from a keyless source is `Blocked`, not a rejected key. |
| Pacing | `ProviderCatalog.keylessRateLimit` | Fixed per-source limits (Kilo 200/hour, OVHcloud 2/minute, LLM7 1/second); a source with a tight limit is not used for parallel drafts (`FailoverOrchestrationAgentRuntime.kt`). Others are paced only by the 429s they return. |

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

Rules (from the blueprint, restated as runtime obligations):

1. **One owner of state.** A single task owns `State` and is the only caller of `advance`. Nothing else mutates graph state; everything else sends `Input` over a bounded `mpsc` channel.
2. **Effects out, events in.** After each tick the owner hands every `DomainEffect` to an `EffectExecutor`. The executor starts or stops work and returns nothing; results come back later as `Input::Event`.
3. **Generations protect against late callbacks.** Every event names a `NodeId` with its generation. A worker that outlives its node reports against a stale id and `aive-core` drops and logs it (`StaleRejected`). The runtime never has to remember "is this worker still wanted".
4. **Structured cancellation.** Every unit of work holds a `CancellationToken` that is a child of its node's token, which is a child of the run's token. Cancelling a node (it was flagged, started culling, was pruned) or the run cancels everything beneath it. No detached tasks.
5. **Bounded everywhere.** Channels, captured output, lines and request bodies all have caps; overflow is dropped and counted, never buffered without limit.

### Which effect starts or stops what (first slice)

| Effect from `aive-core` | Runtime action |
|---|---|
| `NodeSpawned { id }` | If a launcher maps the node to a `ProcessSpec`, spawn it under the supervisor with a token for `id`. |
| `NodeFlagged`, `NodeCullingStarted`, `NodePruned` | Cancel the token for `id`: the supervisor kills the process group. |
| Worker exits non-zero, times out, fails to start | Send `Event::InjectTrustDrift { target: id, delta }`. A clean exit sends nothing. |
| `StaleRejected`, `TransitionRejected`, `InputRejected`, `FilamentLinked`, `ImmunityWaveStarted` | No action (logged by the core). |

`DomainEffect` does not yet have variants for "start an LLM stream" or "call an MCP tool". They are added to `aive-core` when the first executor needs them, with the replay format recording only the resulting events.

## 3. Components

### 3.1 Process supervisor (built)

Ports `runBoundedProcess` / `CliProcess`:

- `tokio::process::Command` with an argument list, no shell, `kill_on_drop(true)`.
- Unix: the child leads its own process group (`process_group(0)`), and timeout, cancellation or normal exit end with `killpg(SIGKILL)` on the group, so grandchildren die with it. This replaces `descendants().forEach(destroyForcibly)` and also covers children re-parented after the parent exits. Windows: the child runs in a job object through the maintained `process-wrap` crate (`tree.rs`), so killing the job ends the whole tree and our crate still has no `unsafe`. Checked to compile for `x86_64-pc-windows-gnu`; not run on Windows.
- stdout and stderr drained concurrently into bounded tail buffers that count what was dropped.
- Outcome is one value: exited with a code, killed by signal, timed out, cancelled, or failed to start.
- Environment: replaced when given (allowlist), otherwise inherited.

### 3.2 Effect executor and feedback loop (built)

An `EffectExecutor` trait and a `RuntimeLoop` that owns `State`, drains the inbox each tick, calls `advance`, dispatches effects, and stops on its token. Tests use a fake executor, a fake clock (`tokio::time::pause`) and the scripted `hygiene_cascade` inputs.

### 3.3 MCP client over stdio (built; live on the desktop)

`aive-runtime::mcp`: `McpStdioClient` ports `McpStdioTransport` (request ids to waiting callers, write lock, bounded stderr tail quoted in the stop message, reader stop fails waiters and refuses later calls, ping answered and other server requests declined with -32601, dropped call sends `notifications/cancelled`, oversized line stops the server, close kills the tree). `LineReader` ports `StdioLineReader` (8,000,000-byte line cap), `jsonrpc` ports `McpJsonRpc` framing and `command` ports `McpCommandLine`. The Rust tests carry the cases of the Kotlin tests they replaced (`StdioLineReader` and its test are gone). Kotlin's `McpStdioTransport` is now a thin wrapper over it (section 3b). Still Kotlin: `ChildProcessEnvironment.allowed` (the caller passes the allowlist) and the HTTP transport.

How it runs a server:

- One task owns stdin and writes whole lines from a queue of 16, so a caller cancelled in mid-write never leaves half a line.
- A message crosses as the text the caller wrote and the server sent. Rust reads only `id` and `method`, so numbers, escapes and key order arrive untouched.
- Closing goes: close stdin, wait 2 s, `SIGTERM` to the group, wait 2 s, `SIGKILL` to the group. On Windows there is no polite signal, so the job is ended after the two waits. Dropping the client kills at once.
- The group is signalled no later than the moment the leader is seen to have exited, because after that its id may belong to another program.
- Before the spawn, every descriptor of this process above 2 is marked close-on-exec (`close_fds`, a safe call), since the JVM opens sockets a child would inherit. The mark is process-wide: a program the JVM itself is starting at that very instant could lose a pipe. The window is microseconds and no case has been seen; the alternative is `unsafe` code between fork and exec.
- A server that puts itself in a new session (`setsid`) leaves the group and is not killed. Kotlin's walk of the descendants could miss such a process too, once its parent had gone.

Original design:

A supervised child (3.1 with stdin kept open) plus a line codec. Request ids map to `oneshot` senders in a map owned by the reader task; when the reader stops, every waiter is failed and later calls are refused, exactly as in `McpStdioTransport`. Tool results become `Event`s.

### 3.4 MCP server for the app (later)

`mcpBridge` in Rust: the same JSON-RPC surface, but in-process against `aive-core` instead of through the loopback control API. The loopback transport stays as a compatibility mode because Kotlin remains the host for a while.

### 3.5 LLM streaming (built: all four formats; wired, not switched on)

`aive-runtime::llm`: `reqwest` with `rustls-no-provider` plus the pure-Rust `rustls-graviola` crypto provider and bundled Mozilla roots (`webpki-roots`), so there is no OpenSSL and, unlike `ring` or `aws-lc`, no C compiler is needed: `cargo check --target aarch64-linux-android` passes without an NDK (with `ring` it failed in its build script). `sse` is a bounded SSE parser with Kotlin's rules and caps; `chat` folds OpenAI-compatible chunks (thinking, `<think>` splitting, usage, `[DONE]`, finish reason `length`, cut-off detection, output cap); `errors` ports `classifyError`, `Retry-After`, `backoffMillis`, failover and cooldown rules; `client::stream_chat` sends typed chunks over an `mpsc` channel and is cancelled by dropping the future or the receiver. Only the routing-gateway hiccup is retried inside the client, exactly as Kotlin does; everything else is returned classified, for the caller (failover, cooldown) to decide. `stream_failure_input` maps a failover-worthy failure to a trust drift on the asking node.

Formats: OpenAI-compatible chat, Anthropic Messages, OpenAI/xAI Responses and Gemini each have a `StreamDecoder`; error bodies are scrubbed by `llm::redact` (a port of `ControlRedaction`) before they become messages. A failure carries what the provider billed and says whether it was a truncation or an unusable answer (`ChatFailure`), and the request's own credentials are masked in every error whatever their shape. Kept in Kotlin on purpose, because they sit above one request and work the same over either transport: the retries that switch a rejected reasoning option or amount of thinking off, the resend without pictures, and the memory-interrupt restart. Per-source pacing (`keylessRateLimit`) is ported in `aive-rules` (`pacing`). `graviola` is young and its own documentation says it has not been audited; swapping the provider is one function in `client.rs`.

### 3.6 Relays (later, probably not)

`computeRelay` could become a Rust service reusing the same bounded-body and signature code; `relay/` stays on Cloudflare. Neither blocks the app.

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
- **A limit the first decision missed:** it needs a CPU with AES instructions (aarch64: `aes`, `neon`, `pmull`, `sha2`, which leaves out a Raspberry Pi 4; x86_64: about 2014 and later, with `adx`, `avx2` and `bmi1`) and panics without them. `build_client` refuses in words on such a machine.
- **Our own check:** `tests/llm_tls.rs` had graviola at both ends, where an error it shares with itself would pass. It also speaks to a server on `ring`, for tests only.

## 3b. How Kotlin hands it work

The boundary is `rust/crates/aive-ffi/src/async_runtime.rs`. Three objects cross:

| Rust | What it is | Kotlin above it |
|---|---|---|
| `NativeRuntime` | The one tokio runtime: 2 workers for all work, at most 8 blocking threads. Nothing starts until the first stream or server. | `NativeAsyncRuntime` (`jvmNativeMain`), one per process, made on first use |
| `NativeLlmStream` | One request in progress; `next()` waits for the next pieces, the result, or the failure | `nativeLlmStream(request): Flow<NativeStreamPart>` |
| `NativeMcpServer` | One running server; `exchange(message)` and `stop()` | `McpStdioTransport` (`desktopMain`) |

**Rules.**

1. **Kotlin pulls; Rust never calls Kotlin.** An exported `async fn` is a suspend function that waits on a tokio channel while the work runs on tokio's threads. There is no callback, so none can reach an object that has gone, and no thread is spent per call.
2. **Cancelling is dropping.** Cancelling the coroutine drops the waiting future. For a stream, the flow then releases the `NativeLlmStream`, which aborts the request and closes its connection. For an MCP call, the server is sent `notifications/cancelled`. The drop happens on Kotlin's thread, so nothing in the path may need tokio's context.
3. **Backpressure.** 64 pieces are held for a reader that is behind; then the socket is not read. `next()` hands over all that has arrived in one crossing.
4. **Order and loss.** Every piece that arrived is delivered before the result or the failure, and a cancelled `next()` loses nothing.
5. **Stopping.** `McpStdioTransport.close()` runs on the runtime and finishes even when its caller is cancelled. `NativeRuntime.shutdown()` closes all servers together (6 s at most), ends the streams and stops the threads; later calls are refused. The desktop calls it on exit, after `McpHost.close()`. Android never calls it: the process ends.
6. **Keys.** They are arguments of `stream_llm` (in `headers`), never fields of an exported record, because a generated Kotlin data class prints its fields. `ChatRequest`'s `Debug` names its headers without values.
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
| Local MCP servers, Android | nowhere | Android has never offered them: `MainActivity` gives `McpHost` no launcher |
| Hosted models, streamed answers | Kotlin (Ktor); Rust is ready | Waits for the owner, below |
| Hosted models, one-shot and tool calls (`generate`, `converse`) | Kotlin | Not streams: `aive-runtime` has no client for them |
| MCP over HTTP | Kotlin | Not ported |

**Not exported: the supervisor, the effect executor and `RuntimeLoop`.** The run loop is `aive_core::workflow::run` behind `NativeRunMachine`: it returns effects as data and Kotlin's adapters carry them out. `RuntimeLoop` drives the older swarm `State`, which nothing in Kotlin feeds. `run_process` returns only the tail of the output when the program ends, while the CLI agents (`CliAgentProvider`) need each line as it comes. Exporting them would add surface with no caller. When the CLI agents move, they need a line stream shaped like `NativeLlmStream`.

### What the owner decides

`HOSTED_STREAM_TRANSPORT` in `providers/llm/.../HostedStreamTransport.kt` is the one switch, and is `Ktor`. Each API also takes it as an argument (`streamTransport`), which is how the tests use the Rust path. Setting it to `Native` moves every hosted model's streamed answers, on Android and the desktop. What changes with it:

- **The cryptography.** People's API keys and prompts would be protected by `rustls-graviola`, which has had no independent audit (section 3a). Today they are protected by the TLS of the JVM or Android.
- **Certificates.** Rust trusts the bundled Mozilla roots only. A company or home server with a private authority, which works today if the system trusts it, would fail.
- **Proxies.** Rust uses no system or environment proxy.
- **Android's cleartext rule** is applied by Android's own HTTP stacks, not by Rust. The app's own `CleartextPolicy` check still runs for compatible endpoints.
- **Old processors.** `x86_64` without AVX2, ADX, BMI1, AES or PCLMULQDQ, and `arm64` without AES, PMULL or SHA-2, cannot make a secure connection this way. They get a plain failure.
- **Small ones.** HTTP/1.1 only. The output cap counts characters, not UTF-16 units. An emoji whose two halves arrive in two separate events becomes two replacement characters.

The library already carries this code: linking `aive-runtime` grew the stripped Linux `x86_64` build of `libaive_ffi.so` from 9,905,400 to 15,001,280 bytes, whichever way the switch is set. Moving MCP alone would not need `reqwest`, `rustls` or graviola; if the answer is no, put them behind a Cargo feature to get most of that back.

## 4. Constraints

- **TLS: rustls only.** No `openssl`, no `native-tls`. CI should fail if `cargo tree` mentions either (checked by the runtime crate's tests when HTTP lands).
- `aive-runtime` stays `#![forbid(unsafe_code)]`. Process-group kill uses `nix`'s safe `killpg`.
- No Gradle involvement; `rust/` is a separate workspace.
- Android: the supervisor is for desktop and Termux. The Android app keeps its own platform process APIs.

## 5. Open questions

1. Settled: a failed generation carries its billed tokens (`ChatFailure`, `LlmStreamError`; section 3b).
2. Should worker exit codes map to a trust drift only, or also to a `StalledExecution` flag? The first slice uses a fixed drift; the amount is a tunable.
3. The Windows job-object path has been compiled but never run; a Windows test run is needed before relying on it.
