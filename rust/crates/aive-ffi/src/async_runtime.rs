//! The crossing into `aive-runtime` (docs/RUST-RUNTIME-DESIGN.md, section 3b): one owned
//! tokio runtime behind [`NativeRuntime`], and the four things Kotlin gives it to do, a
//! hosted-model stream ([`NativeLlmStream`]), a local MCP server ([`NativeMcpServer`]), a
//! message to an MCP server over HTTP and a program read a line at a time ([`NativeLineProcess`]).
//!
//! - **Kotlin pulls.** Nothing here calls into Kotlin. An exported `async fn` becomes a
//!   suspend function that waits on a tokio channel; the work itself runs on the runtime's
//!   own threads. So a slow reader fills a bounded channel and the socket waits with it.
//! - **Cancellation is a drop.** Cancelling the coroutine drops the future; dropping the last
//!   reference to a stream aborts its request, and to a server or program kills its process group. The
//!   drop happens on Kotlin's thread, outside the runtime, so nothing here may need its context.
//! - **Keys** arrive as call arguments, are held by the request alone, and are masked in every
//!   error. No exported record or error has a field for one.

use aive_runtime::lines::{LineProcess, LineSpec, LineStep};
use aive_runtime::llm::{
    build_client, stream_with, AnthropicDecoder, ChatAccumulator, ChatRequest, ChatResult,
    FailureNature, GeminiDecoder, HttpClient, LlmChunk, LlmError, ResponsesDecoder, StreamDecoder,
    StreamLimits,
};
use aive_runtime::mcp::{self, McpPost, McpProtocolError, McpStdioClient, StdioConfig};
use std::collections::HashMap;
use std::fmt;
use std::sync::{Arc, Mutex, MutexGuard, PoisonError, Weak};
use std::time::Duration;
use tokio::runtime::{Handle, Runtime};
use tokio::sync::{mpsc, oneshot};
use tokio::task::{AbortHandle, JoinSet};

/// Threads for all streams and servers together: the work is waiting, not computing.
const WORKERS: usize = 2;
/// Threads tokio may add for blocking calls (name lookups).
const MAX_BLOCKING: usize = 8;
/// Pieces of a stream held for a reader that is behind; past this the socket is not read.
const PIECE_BUFFER: usize = 64;
/// Longer than closing one server can take (two grace periods of 2 s), and servers close together.
const CLOSE_SERVERS: Duration = Duration::from_secs(6);
const STOP_TASKS: Duration = Duration::from_secs(1);
/// A line of a program's output keeps its first this many characters.
const MAX_LINE_CHARS: usize = 64_000;
/// A program's stderr keeps its last this many bytes.
const MAX_STDERR_BYTES: usize = 8_000;

/// The stream format an endpoint speaks.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum LlmStreamFormat {
    /// OpenAI Responses, which xAI speaks too.
    Responses,
    /// Anthropic Messages.
    Anthropic,
    /// Gemini `streamGenerateContent`.
    Gemini,
    /// Chat Completions.
    Chat,
}

/// One piece of a generation, in arrival order.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum LlmStreamPiece {
    /// Visible reasoning.
    Thinking {
        /// The words.
        text: String,
    },
    /// The answer.
    Text {
        /// The words.
        text: String,
    },
}

/// The finished generation.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct LlmStreamEnd {
    /// The whole answer.
    pub text: String,
    /// The whole reasoning, if there was any.
    pub thinking: Option<String>,
    /// Prompt tokens billed.
    pub input_tokens: Option<i64>,
    /// Output tokens billed.
    pub output_tokens: Option<i64>,
    /// Prompt tokens read from the provider's cache.
    pub cached_tokens: Option<i64>,
}

/// What [`NativeLlmStream::next`] returns.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum LlmStreamStep {
    /// The pieces that have arrived since the last call; never empty.
    Pieces {
        /// In order.
        pieces: Vec<LlmStreamPiece>,
    },
    /// The stream is complete; there is nothing after it.
    Done {
        /// The whole result.
        end: LlmStreamEnd,
    },
}

/// Why a stream failed. Each variant is one of Kotlin's failures; `reason` and `body` are
/// already scrubbed of credentials.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Error)]
pub enum LlmStreamError {
    /// Refused before any output: Kotlin's `StreamRejected`, which the option retries read.
    Rejected {
        /// HTTP status.
        status: i32,
        /// The start of the response body.
        body: String,
        /// The server's `Retry-After`, capped.
        retry_after_millis: Option<i64>,
    },
    /// Cut at an output limit: `OutputTruncatedException`.
    Truncated {
        /// What happened.
        reason: String,
        /// Prompt tokens billed.
        input_tokens: Option<i64>,
        /// Output tokens billed.
        output_tokens: Option<i64>,
        /// Prompt tokens read from the cache.
        cached_tokens: Option<i64>,
    },
    /// Billed and unusable: `SpentGenerationFailure`.
    Spent {
        /// What happened.
        reason: String,
        /// Prompt tokens billed.
        input_tokens: Option<i64>,
        /// Output tokens billed.
        output_tokens: Option<i64>,
        /// Prompt tokens read from the cache.
        cached_tokens: Option<i64>,
    },
    /// The connection could not be made, broke, or timed out.
    Connection {
        /// What happened, worded so the failure classifier reads it.
        reason: String,
    },
    /// Anything else, `IllegalStateException` in Kotlin: an error the provider sent mid-stream, a
    /// cut-off stream, unreadable data, or a device whose processor the TLS library cannot use.
    Failed {
        /// What happened.
        reason: String,
    },
    /// The runtime was shut down.
    Stopped,
}

/// Why a local MCP server could not be started or did not answer: `McpProtocolException` in Kotlin.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Error)]
pub enum McpServerError {
    /// The server, or the command, failed.
    Failed {
        /// What happened, in the words the app shows.
        reason: String,
    },
    /// The runtime was shut down.
    Stopped,
}

/// What an MCP server answered over HTTP.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct McpHttpReply {
    /// The HTTP status.
    pub status: u16,
    /// The session the server opened, when it named one.
    pub session_id: Option<String>,
    /// The body, or the response found in an event stream, as the server wrote it.
    pub message: Option<String>,
}

/// What [`NativeLineProcess::next`] returns.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum LineProcessStep {
    /// Lines of stdout in order, without their terminators; never empty.
    Lines {
        /// In order.
        lines: Vec<String>,
    },
    /// The program has ended; there is nothing after it.
    Ended {
        /// Its exit code; `128 + n` when signal `n` ended it, `-1` when it was stopped at the timeout.
        exit_code: i32,
        /// True when it was stopped at the timeout.
        timed_out: bool,
        /// The last of its stderr.
        stderr_tail: String,
    },
}

/// Why a program gives no lines.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Error)]
pub enum LineProcessError {
    /// It could not be started.
    NotStarted {
        /// Why.
        reason: String,
    },
    /// It was stopped, or the runtime was shut down.
    Stopped,
}

const STOPPED: &str = "The native runtime was shut down";

impl fmt::Display for LlmStreamError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Rejected { status, body, .. } => write!(f, "HTTP {status}: {body}"),
            Self::Truncated { reason, .. }
            | Self::Spent { reason, .. }
            | Self::Connection { reason }
            | Self::Failed { reason } => f.write_str(reason),
            Self::Stopped => f.write_str(STOPPED),
        }
    }
}

impl std::error::Error for LlmStreamError {}

impl fmt::Display for McpServerError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Self::Failed { reason } => reason,
            Self::Stopped => STOPPED,
        })
    }
}

impl std::error::Error for McpServerError {}

impl fmt::Display for LineProcessError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(match self {
            Self::NotStarted { reason } => reason,
            Self::Stopped => "The program was stopped",
        })
    }
}

impl std::error::Error for LineProcessError {}

impl From<McpProtocolError> for McpServerError {
    fn from(e: McpProtocolError) -> Self {
        Self::Failed { reason: e.0 }
    }
}

fn tokens(count: Option<u64>) -> Option<i64> {
    count.map(|n| i64::try_from(n).unwrap_or(i64::MAX))
}

impl From<LlmError> for LlmStreamError {
    fn from(e: LlmError) -> Self {
        if let Some(status) = e.status {
            return Self::Rejected {
                status: i32::from(status),
                body: e.body,
                retry_after_millis: tokens(e.retry_after_millis),
            };
        }
        let reason = e.message;
        let input_tokens = tokens(e.usage.prompt_tokens);
        let output_tokens = tokens(e.usage.completion_tokens);
        let cached_tokens = tokens(e.usage.cached_tokens);
        match e.nature {
            FailureNature::Truncated => Self::Truncated {
                reason,
                input_tokens,
                output_tokens,
                cached_tokens,
            },
            FailureNature::Spent => Self::Spent {
                reason,
                input_tokens,
                output_tokens,
                cached_tokens,
            },
            FailureNature::Plain if e.transport => Self::Connection { reason },
            FailureNature::Plain => Self::Failed { reason },
        }
    }
}

impl From<ChatResult> for LlmStreamEnd {
    fn from(r: ChatResult) -> Self {
        Self {
            text: r.text,
            thinking: r.thinking,
            input_tokens: tokens(r.usage.prompt_tokens),
            output_tokens: tokens(r.usage.completion_tokens),
            cached_tokens: tokens(r.usage.cached_tokens),
        }
    }
}

impl From<LlmChunk> for LlmStreamPiece {
    fn from(c: LlmChunk) -> Self {
        match c {
            LlmChunk::Thinking(text) => Self::Thinking { text },
            LlmChunk::Text(text) => Self::Text { text },
        }
    }
}

fn decoder(format: LlmStreamFormat, max_chars: usize) -> Box<dyn StreamDecoder> {
    match format {
        LlmStreamFormat::Responses => Box::new(ResponsesDecoder::new(max_chars)),
        LlmStreamFormat::Anthropic => Box::new(AnthropicDecoder::new(max_chars)),
        LlmStreamFormat::Gemini => Box::new(GeminiDecoder::new(max_chars)),
        LlmStreamFormat::Chat => Box::new(ChatAccumulator::new(max_chars)),
    }
}

/// Kotlin's limits for a stream. It never repeats a streamed request by itself (the gateway retry
/// belongs to its one-shot call), and it caps the stream as a whole, not each line.
fn limits() -> StreamLimits {
    let defaults = StreamLimits::default();
    StreamLimits {
        gateway_retries: 0,
        max_line_bytes: usize::try_from(defaults.max_wire_bytes).unwrap_or(usize::MAX),
        ..defaults
    }
}

struct Running {
    runtime: Runtime,
    client: Option<HttpClient>,
    servers: Vec<Weak<McpStdioClient>>,
}

enum Phase {
    /// Nothing has needed it yet: no thread exists.
    Idle,
    Running(Running),
    Stopped,
}

/// Why the runtime could not be used.
enum Refused {
    Stopped,
    Failed(String),
}

impl From<Refused> for LlmStreamError {
    fn from(r: Refused) -> Self {
        match r {
            Refused::Stopped => Self::Stopped,
            Refused::Failed(reason) => Self::Failed { reason },
        }
    }
}

impl From<Refused> for McpServerError {
    fn from(r: Refused) -> Self {
        match r {
            Refused::Stopped => Self::Stopped,
            Refused::Failed(reason) => Self::Failed { reason },
        }
    }
}

impl From<Refused> for LineProcessError {
    fn from(r: Refused) -> Self {
        match r {
            Refused::Stopped => Self::Stopped,
            Refused::Failed(reason) => Self::NotStarted { reason },
        }
    }
}

/// The one tokio runtime. Making the object starts nothing; the first stream, server or program does.
#[derive(uniffi::Object)]
pub struct NativeRuntime {
    phase: Mutex<Phase>,
}

impl fmt::Debug for NativeRuntime {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("NativeRuntime").finish_non_exhaustive()
    }
}

/// Ends a task when whoever waits for it stops waiting.
struct AbortOnDrop(AbortHandle);

impl Drop for AbortOnDrop {
    fn drop(&mut self) {
        self.0.abort();
    }
}

impl NativeRuntime {
    fn phase(&self) -> MutexGuard<'_, Phase> {
        self.phase.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// The runtime's handle and its one HTTP client, made on first use.
    fn http(&self) -> Result<(Handle, HttpClient), Refused> {
        self.with(|running| {
            let client = match &running.client {
                Some(client) => client.clone(),
                None => {
                    let made = build_client().map_err(|e| Refused::Failed(e.to_string()))?;
                    running.client.insert(made).clone()
                }
            };
            Ok((running.runtime.handle().clone(), client))
        })
    }

    /// Runs `f` with the running runtime, starting it if this is its first use.
    fn with<T>(&self, f: impl FnOnce(&mut Running) -> Result<T, Refused>) -> Result<T, Refused> {
        let mut phase = self.phase();
        if matches!(*phase, Phase::Idle) {
            let runtime = tokio::runtime::Builder::new_multi_thread()
                .worker_threads(WORKERS)
                .max_blocking_threads(MAX_BLOCKING)
                .thread_name("aive-runtime")
                .enable_all()
                .build()
                .map_err(|e| Refused::Failed(format!("The native runtime could not start: {e}")))?;
            *phase = Phase::Running(Running {
                runtime,
                client: None,
                servers: Vec::new(),
            });
        }
        match &mut *phase {
            Phase::Running(running) => f(running),
            _ => Err(Refused::Stopped),
        }
    }
}

#[uniffi::export]
impl NativeRuntime {
    /// A runtime that has not started.
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self {
            phase: Mutex::new(Phase::Idle),
        })
    }

    /// POSTs `body` to `url` and reads the answer as a stream of `format`. Returns at once: a refusal
    /// arrives from [`NativeLlmStream::next`]. `headers` carry the key; `body` is sent as it is.
    pub fn stream_llm(
        &self,
        format: LlmStreamFormat,
        url: String,
        headers: HashMap<String, String>,
        body: Vec<u8>,
    ) -> Result<Arc<NativeLlmStream>, LlmStreamError> {
        let (handle, client) = self.http()?;
        let request = ChatRequest {
            url,
            api_key: None,
            headers: headers.into_iter().collect(),
            body,
        };
        let limits = limits();
        let decoder = decoder(format, limits.max_output_chars);
        let (pieces, received) = mpsc::channel(PIECE_BUFFER);
        let (end, ended) = oneshot::channel();
        let task = handle.spawn(async move {
            let result = stream_with(&client, &request, &limits, &pieces, decoder).await;
            let _ = end.send(result);
        });
        Ok(Arc::new(NativeLlmStream {
            source: tokio::sync::Mutex::new(Source {
                pieces: received,
                end: Some(ended),
            }),
            task: task.abort_handle(),
        }))
    }

    /// POSTs one message to an MCP server over HTTP and waits for its reply, reading at most
    /// `max_response_bytes`. `headers` carry the token. `id` is the request's; without one no message
    /// is read. No redirect is followed. Cancelling closes the connection.
    pub async fn post_mcp(
        &self,
        url: String,
        headers: HashMap<String, String>,
        body: Vec<u8>,
        id: Option<i64>,
        max_response_bytes: u32,
    ) -> Result<McpHttpReply, McpServerError> {
        let (handle, client) = self.http()?;
        let post = McpPost {
            url,
            headers: headers.into_iter().collect(),
            body,
            id,
            max_response_bytes: usize::try_from(max_response_bytes).unwrap_or(usize::MAX),
        };
        let task = handle.spawn(async move { mcp::post(&client, post).await });
        let _abandoned = AbortOnDrop(task.abort_handle());
        let reply = task.await.map_err(|_| McpServerError::Stopped)??;
        Ok(McpHttpReply {
            status: reply.status,
            session_id: reply.session_id,
            message: reply.message,
        })
    }

    /// Starts a local MCP server from a fixed argument list, never through a shell, with exactly
    /// `environment`. Without a usable `working_directory` it starts in this process's own.
    pub fn start_mcp_server(
        &self,
        command: Vec<String>,
        working_directory: Option<String>,
        environment: HashMap<String, String>,
    ) -> Result<Arc<NativeMcpServer>, McpServerError> {
        self.with(|running| {
            let handle = running.runtime.handle().clone();
            let client = {
                let _entered = handle.enter();
                let config = StdioConfig {
                    cwd: working_directory.map(Into::into),
                    env: Some(environment.into_iter().collect()),
                    ..StdioConfig::default()
                };
                McpStdioClient::start(&command, config).map_err(|e| Refused::Failed(e.0))?
            };
            let client = Arc::new(client);
            running.servers.retain(|s| s.strong_count() > 0);
            running.servers.push(Arc::downgrade(&client));
            Ok(Arc::new(NativeMcpServer { client, handle }))
        })
        .map_err(Into::into)
    }

    /// Runs a program from a fixed argument list, never through a shell, in `working_directory` with
    /// exactly `environment`. `stdin` is written and closed; without it stdin is closed at once. After
    /// `timeout_millis` the program and everything it started are ended.
    pub fn start_line_process(
        &self,
        command: Vec<String>,
        working_directory: String,
        environment: HashMap<String, String>,
        stdin: Option<Vec<u8>>,
        timeout_millis: u64,
    ) -> Result<Arc<NativeLineProcess>, LineProcessError> {
        self.with(|running| {
            let _entered = running.runtime.enter();
            let process = LineProcess::start(LineSpec {
                command,
                cwd: Some(working_directory.into()),
                env: environment.into_iter().collect(),
                stdin,
                timeout: Duration::from_millis(timeout_millis),
                max_line_chars: MAX_LINE_CHARS,
                max_stderr_bytes: MAX_STDERR_BYTES,
            })
            .map_err(|e| Refused::Failed(e.to_string()))?;
            Ok(Arc::new(NativeLineProcess { process }))
        })
        .map_err(Into::into)
    }

    /// Ends every server, program and stream and stops the threads, waiting a bounded few seconds; everything
    /// asked for afterwards is refused. Blocks, so not for a UI thread.
    pub fn shutdown(&self) {
        let before = std::mem::replace(&mut *self.phase(), Phase::Stopped);
        let Phase::Running(running) = before else {
            return;
        };
        let mut closing = JoinSet::new();
        for server in running.servers.iter().filter_map(Weak::upgrade) {
            closing.spawn_on(
                async move { server.close().await },
                running.runtime.handle(),
            );
        }
        running.runtime.block_on(async {
            let all = async { while closing.join_next().await.is_some() {} };
            let _ = tokio::time::timeout(CLOSE_SERVERS, all).await;
        });
        running.runtime.shutdown_timeout(STOP_TASKS);
    }
}

impl Drop for NativeRuntime {
    fn drop(&mut self) {
        let before = std::mem::replace(&mut *self.phase(), Phase::Stopped);
        // A plain drop of a runtime waits for its threads; this does not, and still drops its tasks.
        if let Phase::Running(running) = before {
            running.runtime.shutdown_background();
        }
    }
}

struct Source {
    pieces: mpsc::Receiver<LlmChunk>,
    /// Taken once the result has been handed over.
    end: Option<oneshot::Receiver<Result<ChatResult, LlmError>>>,
}

/// One request in progress. Releasing it (Kotlin's `close`) abandons the request and its connection.
#[derive(uniffi::Object)]
pub struct NativeLlmStream {
    source: tokio::sync::Mutex<Source>,
    task: AbortHandle,
}

impl fmt::Debug for NativeLlmStream {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("NativeLlmStream").finish_non_exhaustive()
    }
}

#[uniffi::export]
impl NativeLlmStream {
    /// Waits for the next pieces, or the end. Every piece that arrived comes before the result or
    /// the failure. Cancelling a call loses nothing.
    pub async fn next(&self) -> Result<LlmStreamStep, LlmStreamError> {
        let mut source = self.source.lock().await;
        let mut pieces = Vec::new();
        if source.pieces.recv_many(&mut pieces, PIECE_BUFFER).await > 0 {
            return Ok(LlmStreamStep::Pieces {
                pieces: pieces.into_iter().map(Into::into).collect(),
            });
        }
        let Some(end) = source.end.as_mut() else {
            return Err(LlmStreamError::Failed {
                reason: "The stream has already ended".into(),
            });
        };
        let result = end.await;
        source.end = None;
        match result {
            Ok(Ok(result)) => Ok(LlmStreamStep::Done { end: result.into() }),
            Ok(Err(e)) => Err(e.into()),
            // The task went without a word: only stopping the runtime does that while this is held.
            Err(_) => Err(LlmStreamError::Stopped),
        }
    }
}

impl Drop for NativeLlmStream {
    fn drop(&mut self) {
        self.task.abort();
    }
}

/// A running local MCP server. Releasing it without [`stop`](Self::stop) kills it at once.
#[derive(uniffi::Object)]
pub struct NativeMcpServer {
    client: Arc<McpStdioClient>,
    handle: Handle,
}

impl fmt::Debug for NativeMcpServer {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("NativeMcpServer").finish_non_exhaustive()
    }
}

#[uniffi::export]
impl NativeMcpServer {
    /// Sends one JSON-RPC message (one line of UTF-8). A request returns the server's answer as it
    /// was written; a notification returns nothing. Cancelling tells the server to stop working on it.
    pub async fn exchange(&self, message: Vec<u8>) -> Result<Option<String>, McpServerError> {
        Ok(self.client.exchange_text(message).await?)
    }

    /// Closes the server's input, gives it time to end, then ends it and all it started. Runs to its
    /// end even when the caller is cancelled.
    pub async fn stop(&self) {
        let client = Arc::clone(&self.client);
        let _ = self.handle.spawn(async move { client.close().await }).await;
    }
}

/// A running program, read a line at a time. Releasing it ends the program and everything it started.
#[derive(uniffi::Object)]
pub struct NativeLineProcess {
    process: LineProcess,
}

impl fmt::Debug for NativeLineProcess {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("NativeLineProcess").finish_non_exhaustive()
    }
}

#[uniffi::export]
impl NativeLineProcess {
    /// Waits for the next lines, or the end. Every line comes before the end, and a caller that is
    /// behind holds the program up. Cancelling a call loses nothing.
    pub async fn next(&self) -> Result<LineProcessStep, LineProcessError> {
        match self.process.next().await {
            LineStep::Lines(lines) => Ok(LineProcessStep::Lines { lines }),
            LineStep::Ended(end) => Ok(LineProcessStep::Ended {
                exit_code: end.exit_code,
                timed_out: end.timed_out,
                stderr_tail: end.stderr_tail,
            }),
            LineStep::Stopped => Err(LineProcessError::Stopped),
        }
    }

    /// Ends the program and everything it started, and waits until that is done. Does nothing to one
    /// that has ended. The program is ended even when the caller gives up waiting.
    pub async fn stop(&self) {
        self.process.stop().await;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use aive_runtime::llm::{classify_error, ErrorKind, Usage};

    fn failure(nature: FailureNature, transport: bool) -> LlmError {
        LlmError {
            kind: ErrorKind::Other,
            message: "why".into(),
            status: None,
            body: String::new(),
            retry_after_millis: None,
            nature,
            usage: Usage {
                prompt_tokens: Some(3),
                completion_tokens: Some(u64::MAX),
                cached_tokens: None,
            },
            transport,
        }
    }

    #[test]
    fn each_failure_has_its_own_variant() {
        let (reason, input, output) = ("why".to_string(), Some(3), Some(i64::MAX));
        assert_eq!(
            LlmStreamError::from(failure(FailureNature::Truncated, false)),
            LlmStreamError::Truncated {
                reason: reason.clone(),
                input_tokens: input,
                output_tokens: output,
                cached_tokens: None
            }
        );
        assert_eq!(
            LlmStreamError::from(failure(FailureNature::Spent, false)),
            LlmStreamError::Spent {
                reason: reason.clone(),
                input_tokens: input,
                output_tokens: output,
                cached_tokens: None
            }
        );
        assert_eq!(
            LlmStreamError::from(failure(FailureNature::Plain, true)),
            LlmStreamError::Connection {
                reason: reason.clone()
            }
        );
        assert_eq!(
            LlmStreamError::from(failure(FailureNature::Plain, false)),
            LlmStreamError::Failed { reason }
        );
        let refused = LlmError {
            status: Some(429),
            body: "slow".into(),
            retry_after_millis: Some(7_000),
            ..failure(FailureNature::Plain, false)
        };
        assert_eq!(
            LlmStreamError::from(refused),
            LlmStreamError::Rejected {
                status: 429,
                body: "slow".into(),
                retry_after_millis: Some(7_000)
            }
        );
    }

    #[test]
    fn a_processor_the_tls_library_cannot_use_is_an_ordinary_failure() {
        let refused = Refused::Failed(aive_runtime::llm::ClientError::UnsupportedCpu.to_string());
        let LlmStreamError::Failed { reason } = refused.into() else {
            panic!("not an ordinary failure");
        };
        assert!(reason.contains("processor"), "{reason}");
        // Not read as a rejected key, a limit or a lost connection.
        assert_eq!(classify_error(Some(&reason)), ErrorKind::Other);
    }

    #[test]
    fn a_new_runtime_has_no_threads_and_a_stopped_one_refuses() {
        let runtime = NativeRuntime::new();
        assert!(matches!(*runtime.phase(), Phase::Idle));
        runtime.shutdown();
        let refused = runtime.stream_llm(
            LlmStreamFormat::Chat,
            "http://127.0.0.1:9/".into(),
            HashMap::new(),
            vec![],
        );
        assert_eq!(refused.unwrap_err(), LlmStreamError::Stopped);
        let refused = runtime.start_mcp_server(vec!["true".into()], None, HashMap::new());
        assert_eq!(refused.unwrap_err(), McpServerError::Stopped);
        let refused = runtime.start_line_process(
            vec!["true".into()],
            "/".into(),
            HashMap::new(),
            None,
            1_000,
        );
        assert_eq!(refused.unwrap_err(), LineProcessError::Stopped);
        runtime.shutdown();
    }
}
