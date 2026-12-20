//! A local MCP server over stdio. Ports `McpStdioTransport.kt`: the keeper's
//! command started as a fixed argument list (no shell), one JSON-RPC message
//! per line each way, a `pending` map from request id to a waiting caller, a
//! write lock, stderr kept as a bounded tail, and a reader whose stop fails
//! every waiting call and refuses later ones.
//!
//! Differences from Kotlin, all deliberate:
//! - The server is ended with one group `SIGKILL` (Windows: job object) instead of
//!   "destroy, wait 2 s, destroy forcibly", the same trade the supervisor makes.
//! - The reader waits briefly for the stderr drain to finish before it builds the
//!   "stopped" message, so the message carries the server's last words reliably.
//! - The environment is whatever the caller passes (an allowlist, as the supervisor
//!   takes it); porting `ChildProcessEnvironment.allowed` is a separate step.

use super::command::require_usable;
use super::jsonrpc::{id_as_i64, id_of, is_request, notification, parse};
use crate::tree::Tree;
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap, VecDeque};
use std::fmt;
use std::path::PathBuf;
use std::process::Stdio;
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::{ChildStdin, Command};
use tokio::sync::oneshot;
use tokio::task::JoinHandle;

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

type Answer = Result<Value, McpProtocolError>;

#[derive(Default)]
struct State {
    pending: HashMap<i64, oneshot::Sender<Answer>>,
    /// Why the reader stopped, once it has: set before waiting calls are failed.
    stopped: Option<McpProtocolError>,
}

struct Shared {
    state: Mutex<State>,
    stderr_tail: Mutex<VecDeque<u8>>,
    writer: tokio::sync::Mutex<Option<ChildStdin>>,
    tree: tokio::sync::Mutex<Tree>,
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

    /// One compact JSON line, written under the write lock and flushed.
    async fn write(&self, message: &Value) -> std::io::Result<()> {
        let mut line = serde_json::to_vec(message).map_err(std::io::Error::other)?;
        line.push(b'\n');
        let mut guard = self.writer.lock().await;
        let stdin = guard
            .as_mut()
            .ok_or_else(|| std::io::Error::new(std::io::ErrorKind::BrokenPipe, "stdin closed"))?;
        stdin.write_all(&line).await?;
        stdin.flush().await
    }

    async fn alive(&self) -> bool {
        matches!(self.tree.lock().await.try_wait(), Ok(None))
    }

    async fn stop_process(&self) {
        self.tree.lock().await.kill_tree().await;
    }
}

/// A running local MCP server.
pub struct McpStdioClient {
    shared: Arc<Shared>,
    tasks: Vec<JoinHandle<()>>,
}

impl fmt::Debug for McpStdioClient {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("McpStdioClient").finish_non_exhaustive()
    }
}

/// Removes the pending call when the caller stops waiting, and if the call was
/// still unanswered tells the server to stop working on it
/// (`notifications/cancelled`), as Kotlin does on a timeout or cancelled run.
struct PendingGuard {
    shared: Arc<Shared>,
    id: i64,
    answered: bool,
}

impl Drop for PendingGuard {
    fn drop(&mut self) {
        self.shared
            .state
            .lock()
            .expect("state lock")
            .pending
            .remove(&self.id);
        if self.answered {
            return;
        }
        let Ok(handle) = tokio::runtime::Handle::try_current() else {
            return;
        };
        let shared = Arc::clone(&self.shared);
        let id = self.id;
        handle.spawn(async move {
            if shared.alive().await {
                let cancel = notification(
                    "notifications/cancelled",
                    Some(json!({"requestId": id, "reason": "The Aive stopped waiting for this request"})),
                );
                let _ = shared.write(&cancel).await;
            }
        });
    }
}

impl McpStdioClient {
    /// Starts `command` directly (no shell). Fails when it is refused or cannot start.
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
        let stdin = tree.stdin();
        let stdout = tree.stdout().expect("stdout piped");
        let stderr = tree.stderr().expect("stderr piped");
        let shared = Arc::new(Shared {
            state: Mutex::new(State::default()),
            stderr_tail: Mutex::new(VecDeque::new()),
            writer: tokio::sync::Mutex::new(stdin),
            tree: tokio::sync::Mutex::new(tree),
        });
        let err_task = tokio::spawn(drain_stderr(Arc::clone(&shared), stderr));
        let read_task = tokio::spawn(read_loop(
            Arc::clone(&shared),
            stdout,
            config.max_line_bytes,
            err_task,
        ));
        Ok(Self {
            shared,
            tasks: vec![read_task],
        })
    }

    /// Sends `message`. A message with a whole-number id waits for its answer; anything
    /// else (a notification) is written and `Ok(None)` is returned. Dropping the
    /// returned future cancels the wait and tells the server (see [`PendingGuard`]).
    pub async fn exchange(&self, message: Value) -> Result<Option<Value>, McpProtocolError> {
        let Some(id) = id_of(&message).and_then(id_as_i64) else {
            self.write(&message).await?;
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
            answered: false,
        };
        if !self.shared.alive().await {
            return Err(McpProtocolError(format!(
                "The MCP server process has exited{}",
                self.shared.stderr_note()
            )));
        }
        self.write(&message).await?;
        let answer = rx.await;
        guard.answered = true;
        match answer {
            Ok(Ok(v)) => Ok(Some(v)),
            Ok(Err(e)) => Err(e),
            Err(_) => Err(McpProtocolError(STOPPED.into())),
        }
    }

    async fn write(&self, message: &Value) -> Result<(), McpProtocolError> {
        self.shared
            .write(message)
            .await
            .map_err(|e| McpProtocolError(format!("Writing to the MCP server failed: {e}")))
    }

    /// Closes stdin, gives the server two seconds to exit, then ends it and everything it started.
    pub async fn close(mut self) {
        // Closing stdin first: a launcher that exits when its input closes may leave its server running.
        drop(self.shared.writer.lock().await.take());
        {
            let mut tree = self.shared.tree.lock().await;
            let _ = tokio::time::timeout(Duration::from_secs(2), tree.wait()).await;
            tree.kill_tree().await;
        }
        for task in self.tasks.drain(..) {
            task.abort();
        }
    }
}

impl Drop for McpStdioClient {
    fn drop(&mut self) {
        for task in &self.tasks {
            task.abort();
        }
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
                let Some(message) = parse(&line) else {
                    continue;
                };
                if is_request(&message) {
                    answer_server_request(&shared, &message);
                } else if let Some(id) = id_of(&message) {
                    let waiter = id_as_i64(id)
                        .and_then(|i| shared.state.lock().expect("state lock").pending.remove(&i));
                    if let Some(tx) = waiter {
                        let _ = tx.send(Ok(message));
                    }
                } // notifications about in-flight requests are not used
            }
            Ok(None) | Err(LineError::Io(_)) => break,
            Err(LineError::TooLong(_)) => {
                // The stream cannot be resynchronised after an oversized line.
                too_large = true;
                shared.stop_process().await;
                break;
            }
        }
    }
    // Let the stderr drain finish so the message can quote the server's last words.
    let _ = tokio::time::timeout(Duration::from_millis(500), stderr_task).await;
    let failure = if too_large {
        McpProtocolError("The MCP server sent a message that is too large; it was stopped".into())
    } else {
        McpProtocolError(format!("{STOPPED}{}", shared.stderr_note()))
    };
    let waiting: Vec<_> = {
        let mut state = shared.state.lock().expect("state lock");
        state.stopped = Some(failure.clone());
        state.pending.drain().map(|(_, tx)| tx).collect()
    };
    for tx in waiting {
        let _ = tx.send(Err(failure.clone()));
    }
}

/// Handshake-era servers may send requests; only `ping` is answered, the rest declined.
fn answer_server_request(shared: &Arc<Shared>, request: &Value) {
    let Some(id) = id_of(request).cloned() else {
        return;
    };
    let reply = if request.get("method").and_then(Value::as_str) == Some("ping") {
        json!({"jsonrpc": "2.0", "id": id, "result": {}})
    } else {
        json!({"jsonrpc": "2.0", "id": id, "error": {
            "code": -32601, "message": "The Aive does not offer this to MCP servers"}})
    };
    let shared = Arc::clone(shared);
    tokio::spawn(async move {
        let _ = shared.write(&reply).await;
    });
}
