//! Cancellable subprocess supervision: argument list (no shell), own process
//! group, bounded output, timeout. Mirrors Kotlin's `runBoundedProcess`.

use std::collections::{BTreeMap, VecDeque};
use std::path::PathBuf;
use std::process::Stdio;
use std::time::Duration;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWriteExt};
use tokio::process::Command;
use tokio_util::sync::CancellationToken;

/// What to run.
#[derive(Clone, Debug)]
pub struct ProcessSpec {
    /// Program and arguments. Never passed through a shell.
    pub command: Vec<String>,
    /// Working directory; inherited when `None`.
    pub cwd: Option<PathBuf>,
    /// Replaces the environment when `Some` (an allowlist); inherited when `None`.
    pub env: Option<BTreeMap<String, String>>,
    /// Written to stdin, then stdin is closed. Stdin is closed at once when `None`.
    pub stdin: Option<Vec<u8>>,
    /// The process group is killed after this long.
    pub timeout: Duration,
    /// Each of stdout and stderr keeps only its last this many bytes.
    pub max_output_bytes: usize,
}

impl ProcessSpec {
    /// A spec with a 30-minute timeout and 64 KiB of tail per stream.
    pub fn new(command: Vec<String>) -> Self {
        Self {
            command,
            cwd: None,
            env: None,
            stdin: None,
            timeout: Duration::from_secs(30 * 60),
            max_output_bytes: 64 * 1024,
        }
    }
}

/// The last bytes a stream produced, and how many it produced in all.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct BoundedTail {
    /// The retained tail, lossily decoded.
    pub text: String,
    /// Total bytes the stream produced.
    pub total_bytes: u64,
}

impl BoundedTail {
    /// True when earlier output was dropped.
    pub fn truncated(&self) -> bool {
        self.total_bytes > self.text.len() as u64
    }
}

/// How the process ended.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ProcessStatus {
    /// Exited with a code.
    Exited(i32),
    /// Ended by a signal.
    Signaled,
    /// Killed at the timeout.
    TimedOut,
    /// Killed because the caller cancelled.
    Cancelled,
    /// Never started.
    StartFailed(String),
}

/// Everything a run produced.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ProcessOutcome {
    /// How it ended.
    pub status: ProcessStatus,
    /// Tail of stdout.
    pub stdout: BoundedTail,
    /// Tail of stderr.
    pub stderr: BoundedTail,
}

impl ProcessOutcome {
    /// True only for a clean exit with code 0.
    pub fn success(&self) -> bool {
        self.status == ProcessStatus::Exited(0)
    }
}

async fn drain<R: AsyncRead + Unpin>(mut reader: R, max: usize) -> BoundedTail {
    let mut tail: VecDeque<u8> = VecDeque::with_capacity(max.min(8192));
    let mut total = 0u64;
    let mut buf = [0u8; 8192];
    loop {
        match reader.read(&mut buf).await {
            Ok(0) | Err(_) => break,
            Ok(n) => {
                total += n as u64;
                tail.extend(&buf[..n]);
                while tail.len() > max {
                    tail.pop_front();
                }
            }
        }
    }
    let bytes: Vec<u8> = tail.into_iter().collect();
    BoundedTail {
        text: String::from_utf8_lossy(&bytes).into_owned(),
        total_bytes: total,
    }
}

#[cfg(unix)]
fn kill_group(pid: Option<u32>) {
    use nix::sys::signal::{killpg, Signal};
    use nix::unistd::Pid;
    if let Some(p) = pid.and_then(|p| i32::try_from(p).ok()) {
        // The child leads its own group (process_group(0)), so its pid is the
        // group id. ESRCH (already gone) is fine.
        let _ = killpg(Pid::from_raw(p), Signal::SIGKILL);
    }
}

#[cfg(not(unix))]
fn kill_group(_pid: Option<u32>) {}

/// Runs the process until it exits, `spec.timeout` passes, or `cancel` fires.
/// On every path the whole process group is killed, so no grandchild outlives
/// the call, and the pipes are drained to their end first so no output is lost.
pub async fn run_process(spec: ProcessSpec, cancel: CancellationToken) -> ProcessOutcome {
    let failed = |msg: String| ProcessOutcome {
        status: ProcessStatus::StartFailed(msg),
        stdout: BoundedTail::default(),
        stderr: BoundedTail::default(),
    };
    let Some((program, args)) = spec.command.split_first() else {
        return failed("empty command".into());
    };
    if cancel.is_cancelled() {
        return ProcessOutcome {
            status: ProcessStatus::Cancelled,
            stdout: BoundedTail::default(),
            stderr: BoundedTail::default(),
        };
    }
    let mut cmd = Command::new(program);
    cmd.args(args)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .kill_on_drop(true);
    #[cfg(unix)]
    cmd.process_group(0);
    if let Some(dir) = &spec.cwd {
        cmd.current_dir(dir);
    }
    if let Some(env) = &spec.env {
        cmd.env_clear().envs(env);
    }
    let mut child = match cmd.spawn() {
        Ok(c) => c,
        Err(e) => return failed(e.to_string()),
    };
    let pid = child.id();
    let max = spec.max_output_bytes;
    let stdout = child.stdout.take().map(|r| tokio::spawn(drain(r, max)));
    let stderr = child.stderr.take().map(|r| tokio::spawn(drain(r, max)));
    if let Some(mut stdin) = child.stdin.take() {
        let data = spec.stdin.clone().unwrap_or_default();
        tokio::spawn(async move {
            let _ = stdin.write_all(&data).await;
            let _ = stdin.shutdown().await;
        });
    }

    let status = tokio::select! {
        r = child.wait() => match r {
            Ok(s) => s.code().map_or(ProcessStatus::Signaled, ProcessStatus::Exited),
            Err(e) => ProcessStatus::StartFailed(e.to_string()),
        },
        () = tokio::time::sleep(spec.timeout) => ProcessStatus::TimedOut,
        () = cancel.cancelled() => ProcessStatus::Cancelled,
    };
    // Kill the group on every path: a timeout or cancel needs it, and a clean
    // exit may have left background grandchildren holding the pipes open.
    kill_group(pid);
    let _ = child.kill().await;
    let take = |h: Option<tokio::task::JoinHandle<BoundedTail>>| async move {
        match h {
            Some(h) => h.await.unwrap_or_default(),
            None => BoundedTail::default(),
        }
    };
    ProcessOutcome {
        status,
        stdout: take(stdout).await,
        stderr: take(stderr).await,
    }
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;

    fn sh(script: &str) -> ProcessSpec {
        ProcessSpec::new(vec!["sh".into(), "-c".into(), script.into()])
    }

    #[tokio::test]
    async fn captures_output_and_exit_code() {
        let o = run_process(
            sh("echo out; echo err >&2; exit 3"),
            CancellationToken::new(),
        )
        .await;
        assert_eq!(o.status, ProcessStatus::Exited(3));
        assert_eq!(o.stdout.text, "out\n");
        assert_eq!(o.stderr.text, "err\n");
        assert!(!o.success());
        let ok = run_process(sh("true"), CancellationToken::new()).await;
        assert!(ok.success());
    }

    #[tokio::test]
    async fn output_is_bounded_to_the_tail_and_counts_everything() {
        let mut spec = sh("i=0; while [ $i -lt 5000 ]; do echo line$i; i=$((i+1)); done");
        spec.max_output_bytes = 100;
        let o = run_process(spec, CancellationToken::new()).await;
        assert_eq!(o.stdout.text.len(), 100);
        assert!(o.stdout.text.ends_with("line4999\n"));
        assert!(o.stdout.truncated());
        assert!(o.stdout.total_bytes > 40_000);
    }

    #[tokio::test]
    async fn stdin_is_delivered_and_closed() {
        let mut spec = sh("cat");
        spec.stdin = Some(b"hello".to_vec());
        let o = run_process(spec, CancellationToken::new()).await;
        assert_eq!(o.stdout.text, "hello");
        assert!(o.success());
    }

    #[tokio::test]
    async fn environment_is_replaced_when_given() {
        let mut spec = ProcessSpec::new(vec!["/usr/bin/env".into()]);
        spec.env = Some(BTreeMap::from([("ONLY".to_string(), "1".to_string())]));
        let o = run_process(spec, CancellationToken::new()).await;
        assert_eq!(o.stdout.text.trim(), "ONLY=1");
    }

    #[tokio::test]
    async fn start_failure_is_reported_not_panicked() {
        let o = run_process(
            ProcessSpec::new(vec!["/no/such/program".into()]),
            CancellationToken::new(),
        )
        .await;
        assert!(matches!(o.status, ProcessStatus::StartFailed(_)));
        let e = run_process(ProcessSpec::new(vec![]), CancellationToken::new()).await;
        assert_eq!(e.status, ProcessStatus::StartFailed("empty command".into()));
    }

    /// Running or sleeping; a killed process awaiting reaping (zombie) is dead.
    fn alive(pid: i32) -> bool {
        std::fs::read_to_string(format!("/proc/{pid}/stat"))
            .map(|s| {
                s.rsplit(") ")
                    .next()
                    .is_some_and(|rest| !rest.starts_with('Z'))
            })
            .unwrap_or(false)
    }

    async fn grandchild_pid(
        script: &str,
        finish: impl FnOnce(&CancellationToken),
    ) -> (ProcessOutcome, i32) {
        let mut spec = sh(script);
        spec.timeout = Duration::from_millis(400);
        let cancel = CancellationToken::new();
        finish(&cancel);
        let o = run_process(spec, cancel).await;
        let pid: i32 = o
            .stdout
            .text
            .lines()
            .next()
            .unwrap()
            .trim()
            .parse()
            .unwrap();
        (o, pid)
    }

    #[tokio::test]
    async fn timeout_kills_the_whole_process_group() {
        let (o, pid) = grandchild_pid("sleep 60 & echo $!; wait", |_| {}).await;
        assert_eq!(o.status, ProcessStatus::TimedOut);
        tokio::time::sleep(Duration::from_millis(100)).await;
        assert!(!alive(pid), "grandchild {pid} must be dead");
    }

    #[tokio::test]
    async fn cancellation_kills_the_group_and_keeps_output_so_far() {
        let mut spec = sh("echo started; sleep 60 & echo $!; wait");
        spec.timeout = Duration::from_secs(30);
        let cancel = CancellationToken::new();
        let c2 = cancel.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(300)).await;
            c2.cancel();
        });
        let o = run_process(spec, cancel).await;
        assert_eq!(o.status, ProcessStatus::Cancelled);
        let pid: i32 = o
            .stdout
            .text
            .lines()
            .nth(1)
            .unwrap()
            .trim()
            .parse()
            .unwrap();
        tokio::time::sleep(Duration::from_millis(100)).await;
        assert!(!alive(pid));
    }

    #[tokio::test]
    async fn a_background_grandchild_does_not_outlive_a_clean_exit() {
        let (o, pid) = grandchild_pid("sleep 60 >/dev/null 2>&1 & echo $!", |_| {}).await;
        assert!(o.success());
        tokio::time::sleep(Duration::from_millis(100)).await;
        assert!(!alive(pid));
    }

    #[tokio::test]
    async fn a_token_cancelled_before_the_start_never_runs_the_program() {
        let t = CancellationToken::new();
        t.cancel();
        let o = run_process(sh("echo ran"), t).await;
        assert_eq!(o.status, ProcessStatus::Cancelled);
        assert_eq!(o.stdout.total_bytes, 0);
    }
}
