//! A local MCP server over stdio, behind Kotlin's `McpStdioTransport`: the keeper's
//! command started as a fixed argument list (no shell), one JSON-RPC message
//! per line each way, a `pending` map from request id to a waiting caller,
//! stderr kept as a bounded tail, and a reader whose stop fails every waiting
//! call and refuses later ones.
//!
//! Messages cross as the text the caller wrote and the server sent; only the
//! envelope (`id`, `method`) is read here.
//!
//! One task owns the server's stdin and writes whole lines in the order they were
//! handed over, so a caller that is cancelled mid-write never leaves half a line.
//!
//! Differences from the Kotlin it replaced, all deliberate:
//! - The whole process group is ended (Windows: job object), so children that were
//!   re-parented are ended too.
//! - The reader waits briefly for the stderr drain to finish before it builds the
//!   "stopped" message, so the message carries the server's last words reliably.
//! - The environment is whatever the caller passes; the allowlist is the caller's.

use super::command::require_usable;
use super::jsonrpc::{notification, parse, Envelope};
use crate::tree::Tree;
use serde_json::value::RawValue;
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap, VecDeque};
use std::fmt;
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::{ChildStdin, Command};
use tokio::runtime::Handle;
use tokio::sync::{mpsc, oneshot};
use tokio::task::{AbortHandle, JoinHandle};
use tokio_util::sync::CancellationToken;

use super::line_reader::{LineError, LineReader};

const MAX_STDERR_BYTES: usize = 4_000;
const MAX_STDERR_NOTE_CHARS: usize = 600;
const STOPPED: &str = "The MCP server process stopped";

/// The server broke the protocol, refused the connection, or could not be reached
/// (`McpProtocolException`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct McpProtocolError(pub String);

impl fmt::Display for McpProtocolError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for McpProtocolError {}

/// How to start a server.
#[derive(Clone, Debug)]
pub struct StdioConfig {
    /// Working directory; inherited when `None` (the Kotlin app passes the home folder).
    pub cwd: Option<PathBuf>,
    /// Replaces the environment when `Some` (an allowlist); inherited when `None`.
    pub env: Option<BTreeMap<String, String>>,
    /// A line longer than this stops the server (Kotlin: 8,000,000).
    pub max_line_bytes: usize,
}

impl Default for StdioConfig {
    fn default() -> Self {
        Self {
            cwd: None,
            env: None,
            max_line_bytes: 8_000_000,
        }
    }
}

/// How long a server gets to exit after its input closes, and again after it is asked to end.
const GRACE: Duration = Duration::from_secs(2);
/// Lines waiting to be written; a caller past this waits its turn.
const WRITE_QUEUE: usize = 16;

type Answer = Result<String, McpProtocolError>;

#[derive(Default)]
struct State {
    pending: HashMap<i64, oneshot::Sender<Answer>>,
    /// Why the reader stopped, once it has: set before waiting calls are failed.
    stopped: Option<McpProtocolError>,
}

/// One line for the server, and where to say how writing it went.
struct Line {
    bytes: Vec<u8>,
    written: Option<oneshot::Sender<std::io::Result<()>>>,
}

struct Shared {
    state: Mutex<State>,
    stderr_tail: Mutex<VecDeque<u8>>,
    lines: mpsc::Sender<Line>,
    /// Cancelled when the client closes: the writer lets go of stdin at once.
    closing: CancellationToken,
    tree: tokio::sync::Mutex<Tree>,
    /// The runtime the client lives on; a caller may be polled, or dropped, off it.
    runtime: Handle,
}

impl Shared {
    fn stderr_note(&self) -> String {
        let bytes: Vec<u8> = self
            .stderr_tail
            .lock()
            .expect("stderr lock")
            .iter()
            .copied()
            .collect();
        let text = String::from_utf8_lossy(&bytes);
        let text = text.trim();
        if text.is_empty() {
            return String::new();
        }
        let chars: Vec<char> = text.chars().collect();
        let tail: String = chars[chars.len().saturating_sub(MAX_STDERR_NOTE_CHARS)..]
            .iter()
            .collect();
        format!(". Its last output: {tail}")
    }

    /// Hands a line over without waiting for it to be written.
    async fn post(&self, message: &Value) {
        if let Ok(bytes) = serde_json::to_vec(message) {
            let line = Line {
                bytes,
                written: None,
            };
            let _ = self.lines.send(line).await;
        }
    }

    async fn alive(&self) -> bool {
        !self.closing.is_cancelled() && matches!(self.tree.lock().await.try_wait(), Ok(None))
    }

    /// Ends the server: a request first, then for good.
    async fn stop_process(&self) {
        let mut tree = self.tree.lock().await;
        tree.terminate();
        let _ = tokio::time::timeout(GRACE, tree.wait()).await;
        tree.kill_tree().await;
    }

    /// Records why no more answers will come and fails every waiting call; the first reason stays.
    fn stop(&self, reason: McpProtocolError) {
        let (reason, waiting): (_, Vec<_>) = {
            let mut state = self.state.lock().expect("state lock");
            let reason = state.stopped.get_or_insert(reason).clone();
            (reason, state.pending.drain().map(|(_, tx)| tx).collect())
        };
        for tx in waiting {
            let _ = tx.send(Err(reason.clone()));
        }
    }
}

/// A running local MCP server. Dropping it ends the server and everything it started, without the grace [`close`](Self::close) gives.
pub struct McpStdioClient {
    shared: Arc<Shared>,
    aborts: Vec<AbortHandle>,
}

impl fmt::Debug for McpStdioClient {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("McpStdioClient").finish_non_exhaustive()
    }
}

/// Removes the pending call when the caller stops waiting, and if the call was
/// sent and still unanswered tells the server to stop working on it
/// (`notifications/cancelled`), as Kotlin does on a timeout or cancelled run.
struct PendingGuard {
    shared: Arc<Shared>,
    id: i64,
    tell_server: bool,
}

impl Drop for PendingGuard {
    fn drop(&mut self) {
        self.shared
            .state
            .lock()
            .expect("state lock")
            .pending
            .remove(&self.id);
        if !self.tell_server {
            return;
        }
        let shared = Arc::clone(&self.shared);
        let id = self.id;
        self.shared.runtime.spawn(async move {
            shared
                .post(&notification(
                    "notifications/cancelled",
                    Some(json!({"requestId": id, "reason": "The Aive stopped waiting for this request"})),
                ))
                .await;
        });
    }
}

impl McpStdioClient {
    /// Starts `command` directly (no shell). Fails when it is refused or cannot start.
    /// Must be called within a tokio runtime; the client lives on that runtime.
    pub fn start(command: &[String], config: StdioConfig) -> Result<Self, McpProtocolError> {
        require_usable(command).map_err(|e| McpProtocolError(e.to_string()))?;
        let (program, args) = command.split_first().expect("require_usable checked");
        let mut cmd = Command::new(program);
        cmd.args(args)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        if let Some(dir) = config.cwd.as_ref().filter(|d| d.is_dir()) {
            cmd.current_dir(dir);
        }
        if let Some(env) = &config.env {
            cmd.env_clear().envs(env);
        }
        let mut tree = Tree::spawn(cmd)
            .map_err(|e| McpProtocolError(format!("The MCP server could not be started: {e}")))?;
        let stdin = tree.stdin().expect("stdin piped");
        let stdout = tree.stdout().expect("stdout piped");
        let stderr = tree.stderr().expect("stderr piped");
        let (lines, queue) = mpsc::channel(WRITE_QUEUE);
        let closing = CancellationToken::new();
        let shared = Arc::new(Shared {
            state: Mutex::new(State::default()),
            stderr_tail: Mutex::new(VecDeque::new()),
            lines,
            closing: closing.clone(),
            tree: tokio::sync::Mutex::new(tree),
            runtime: Handle::current(),
        });
        let write_task = tokio::spawn(write_loop(stdin, queue, closing));
        let err_task = tokio::spawn(drain_stderr(Arc::clone(&shared), stderr));
        let err_abort = err_task.abort_handle();
        let read_task = tokio::spawn(read_loop(
            Arc::clone(&shared),
            stdout,
            config.max_line_bytes,
            err_task,
        ));
        Ok(Self {
            shared,
            aborts: vec![
                read_task.abort_handle(),
                err_abort,
                write_task.abort_handle(),
            ],
        })
    }

    /// [`exchange_text`](Self::exchange_text) for a message held as a tree.
    pub async fn exchange(&self, message: Value) -> Result<Option<Value>, McpProtocolError> {
        let answer = self.exchange_text(message.to_string().into_bytes()).await?;
        answer
            .map(|text| {
                parse(&text).ok_or_else(|| {
                    McpProtocolError("The MCP server sent an answer that cannot be read".into())
                })
            })
            .transpose()
    }

    /// Sends one message, given as a single line of JSON. A message with a whole-number id waits
    /// for its answer, returned as the server wrote it; anything else (a notification) is written
    /// and `Ok(None)` is returned. Dropping the returned future cancels the wait and tells the
    /// server (see [`PendingGuard`]). May be polled outside the runtime.
    pub async fn exchange_text(
        &self,
        message: Vec<u8>,
    ) -> Result<Option<String>, McpProtocolError> {
        if message.contains(&b'\n') {
            return Err(McpProtocolError(
                "A message to an MCP server must be a single line".into(),
            ));
        }
        let id = std::str::from_utf8(&message)
            .ok()
            .and_then(Envelope::read)
            .and_then(|envelope| envelope.numeric_id());
        let Some(id) = id else {
            self.write(message, || ()).await?;
            return Ok(None);
        };
        let (tx, rx) = oneshot::channel();
        {
            // Registered and checked under one lock: either the reader sees this call
            // when it fails the waiting ones, or this sees why the reader stopped.
            let mut state = self.shared.state.lock().expect("state lock");
            if let Some(stopped) = &state.stopped {
                return Err(stopped.clone());
            }
            state.pending.insert(id, tx);
        }
        let mut guard = PendingGuard {
            shared: Arc::clone(&self.shared),
            id,
            tell_server: false,
        };
        if !self.shared.alive().await {
            return Err(McpProtocolError(format!(
                "The MCP server process has exited{}",
                self.shared.stderr_note()
            )));
        }
        // From the moment the line is queued the server will see it, so a cancelled call must be called off.
        self.write(message, || guard.tell_server = true).await?;
        let answer = rx.await;
        guard.tell_server = false;
        match answer {
            Ok(answer) => answer.map(Some),
            Err(_) => Err(McpProtocolError(STOPPED.into())),
        }
    }

    async fn write(&self, bytes: Vec<u8>, queued: impl FnOnce()) -> Result<(), McpProtocolError> {
        let failed =
            |why: String| McpProtocolError(format!("Writing to the MCP server failed: {why}"));
        let (written, outcome) = oneshot::channel();
        let line = Line {
            bytes,
            written: Some(written),
        };
        if self.shared.lines.send(line).await.is_err() {
            return Err(failed("its input is closed".into()));
        }
        queued();
        match outcome.await {
            Ok(result) => result.map_err(|e| failed(e.to_string())),
            Err(_) => Err(failed("its input is closed".into())),
        }
    }

    /// Closes stdin, gives the server two seconds to exit, asks it to end, gives it two more, then
    /// ends it and everything it started. Every waiting call fails. Closing again does nothing more.
    pub async fn close(&self) {
        // The input first: that is how a stdio server is told to end.
        self.shared.closing.cancel();
        {
            let mut tree = self.shared.tree.lock().await;
            if tokio::time::timeout(GRACE, tree.wait()).await.is_err() {
                tree.terminate();
                let _ = tokio::time::timeout(GRACE, tree.wait()).await;
            }
            tree.kill_tree().await;
        }
        self.shared.stop(McpProtocolError(format!(
            "{STOPPED}{}",
            self.shared.stderr_note()
        )));
        for task in &self.aborts {
            task.abort();
        }
    }
}

impl Drop for McpStdioClient {
    fn drop(&mut self) {
        self.shared.closing.cancel();
        for task in &self.aborts {
            task.abort();
        }
        // The aborted tasks let go of the process in their own time; it is ended now.
        if let Ok(mut tree) = self.shared.tree.try_lock() {
            tree.kill_now();
        }
    }
}

/// Writes queued lines whole and in order until the client closes; letting go of `stdin` closes it.
async fn write_loop(
    mut stdin: ChildStdin,
    mut queue: mpsc::Receiver<Line>,
    closing: CancellationToken,
) {
    let write_all = async {
        while let Some(mut line) = queue.recv().await {
            line.bytes.push(b'\n');
            let mut result = stdin.write_all(&line.bytes).await;
            if result.is_ok() {
                result = stdin.flush().await;
            }
            if let Some(written) = line.written {
                let _ = written.send(result);
            }
        }
    };
    tokio::select! {
        biased;
        () = closing.cancelled() => {}
        () = write_all => {}
    }
}

async fn drain_stderr(shared: Arc<Shared>, mut stderr: tokio::process::ChildStderr) {
    let mut chunk = [0u8; 1024];
    while let Ok(n) = stderr.read(&mut chunk).await {
        if n == 0 {
            break;
        }
        let mut tail = shared.stderr_tail.lock().expect("stderr lock");
        tail.extend(&chunk[..n]);
        while tail.len() > MAX_STDERR_BYTES {
            tail.pop_front();
        }
    }
}

async fn read_loop(
    shared: Arc<Shared>,
    stdout: tokio::process::ChildStdout,
    max_line_bytes: usize,
    stderr_task: JoinHandle<()>,
) {
    let mut reader = LineReader::new(BufReader::new(stdout), max_line_bytes);
    let mut too_large = false;
    loop {
        match reader.read_line().await {
            Ok(Some(line)) => {
                let Some(envelope) = Envelope::read(&line) else {
                    continue;
                };
                if envelope.is_request() {
                    answer_server_request(&shared, &envelope);
                } else if let Some(id) = envelope.numeric_id() {
                    let waiter = shared.state.lock().expect("state lock").pending.remove(&id);
                    if let Some(tx) = waiter {
                        let _ = tx.send(Ok(line));
                    }
                } // notifications about in-flight requests are not used
            }
            Ok(None) | Err(LineError::Io(_)) => break,
            Err(LineError::TooLong(_)) => {
                // The stream cannot be resynchronised after an oversized line.
                too_large = true;
                break;
            }
        }
    }
    if too_large {
        shared.stop(McpProtocolError(
            "The MCP server sent a message that is too large; it was stopped".into(),
        ));
        shared.stop_process().await;
        return;
    }
    // Let the stderr drain finish so the message can quote the server's last words.
    let _ = tokio::time::timeout(Duration::from_millis(500), stderr_task).await;
    shared.stop(McpProtocolError(format!(
        "{STOPPED}{}",
        shared.stderr_note()
    )));
}

/// Handshake-era servers may send requests; only `ping` is answered, the rest declined.
fn answer_server_request(shared: &Arc<Shared>, request: &Envelope) {
    // The id goes back exactly as it came.
    let Some(id) = request.raw_id().map(RawValue::get) else {
        return;
    };
    let body = if request.is_method("ping") {
        r#""result":{}"#
    } else {
        r#""error":{"code":-32601,"message":"The Aive does not offer this to MCP servers"}"#
    };
    let line = Line {
        bytes: format!(r#"{{"jsonrpc":"2.0","id":{id},{body}}}"#).into_bytes(),
        written: None,
    };
    let lines = shared.lines.clone();
    tokio::spawn(async move {
        let _ = lines.send(line).await;
    });
}
