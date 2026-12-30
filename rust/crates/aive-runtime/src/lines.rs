//! A program whose output is wanted a line at a time while it runs: what a command-line agent
//! is run with. Argument list (no shell), exact environment, stdin written then closed, stdout
//! read as lines through a bounded queue, stderr kept as a tail, a timeout, and the whole
//! process tree ended when the program ends, passes its timeout or is no longer wanted.
//!
//! Everything lives in one task on the runtime. [`LineProcess::next`] only waits on its queue,
//! so it may be polled, or dropped, off the runtime.

use crate::tree::Tree;
use std::collections::{BTreeMap, VecDeque};
use std::fmt;
use std::path::PathBuf;
use std::process::{ExitStatus, Stdio};
use std::sync::{Arc, Mutex, OnceLock, PoisonError};
use std::time::Duration;
use tokio::io::{AsyncBufRead, AsyncBufReadExt, AsyncRead, AsyncReadExt, AsyncWriteExt, BufReader};
use tokio::process::Command;
use tokio::sync::{mpsc, oneshot};
use tokio::time::Instant;
use tokio_util::sync::CancellationToken;

/// Lines held for a reader that is behind; past this the program's output is not read, so it waits.
const LINE_BACKLOG: usize = 256;
/// Lines handed over at a time.
const LINE_BATCH: usize = 64;
/// How long output is still read once the program has ended, for a process that left its tree and
/// holds the pipe open. Time spent waiting for the reader does not count.
const EXIT_GRACE: Duration = Duration::from_secs(5);

/// What to run.
#[derive(Clone, Debug)]
pub struct LineSpec {
    /// Program and arguments. Never passed through a shell.
    pub command: Vec<String>,
    /// Working directory; inherited when `None`.
    pub cwd: Option<PathBuf>,
    /// The whole environment: nothing is inherited.
    pub env: BTreeMap<String, String>,
    /// Written to stdin, then stdin is closed. Stdin is closed at once when `None`.
    pub stdin: Option<Vec<u8>>,
    /// The process tree is killed after this long.
    pub timeout: Duration,
    /// A line keeps its first this many characters; the rest of it is dropped.
    pub max_line_chars: usize,
    /// Stderr keeps its last this many bytes.
    pub max_stderr_bytes: usize,
}

/// How the program ended.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LineEnd {
    /// The exit code; `128 + n` when signal `n` ended it, `-1` when it was stopped at the timeout.
    pub exit_code: i32,
    /// True when it was stopped at the timeout.
    pub timed_out: bool,
    /// The last of its stderr, lossily decoded.
    pub stderr_tail: String,
}

/// What [`LineProcess::next`] returns.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum LineStep {
    /// Lines without their terminators, in order; never empty.
    Lines(Vec<String>),
    /// The program has ended and every line has been handed over.
    Ended(LineEnd),
    /// It was stopped, or its end has already been handed over.
    Stopped,
}

struct Source {
    lines: mpsc::Receiver<String>,
    /// Taken once the end has been handed over.
    end: Option<oneshot::Receiver<LineEnd>>,
}

/// A running program. Dropping it ends the program and everything it started.
pub struct LineProcess {
    source: tokio::sync::Mutex<Source>,
    unwanted: CancellationToken,
    /// Cancelled when the task is gone, and with it the process tree.
    gone: CancellationToken,
}

impl fmt::Debug for LineProcess {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("LineProcess").finish_non_exhaustive()
    }
}

impl LineProcess {
    /// Starts the program, or says why it could not be started. Must be called within a tokio
    /// runtime; the program lives on that runtime.
    pub fn start(spec: LineSpec) -> std::io::Result<Self> {
        let Some((program, args)) = spec.command.split_first() else {
            return Err(std::io::Error::new(
                std::io::ErrorKind::InvalidInput,
                "empty command",
            ));
        };
        let mut cmd = Command::new(program);
        cmd.args(args)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .env_clear()
            .envs(&spec.env)
            .kill_on_drop(true);
        if let Some(dir) = &spec.cwd {
            cmd.current_dir(dir);
        }
        let tree = Tree::spawn(cmd)?;
        let (lines, received) = mpsc::channel(LINE_BACKLOG);
        let (end, ended) = oneshot::channel();
        let unwanted = CancellationToken::new();
        let gone = CancellationToken::new();
        let task = (unwanted.clone(), gone.clone().drop_guard());
        tokio::spawn(async move {
            // `_gone` is dropped last, when the tree is gone.
            let (unwanted, _gone) = task;
            let mut tree = tree;
            tokio::select! {
                biased;
                () = unwanted.cancelled() => {}
                result = supervise(&mut tree, spec, lines) => {
                    let _ = end.send(result);
                    return;
                }
            }
            // Killed and waited for: one only killed stays in the process table until
            // someone waits, and looks alive from outside.
            tree.kill_tree().await;
        });
        Ok(Self {
            source: tokio::sync::Mutex::new(Source {
                lines: received,
                end: Some(ended),
            }),
            unwanted,
            gone,
        })
    }

    /// Waits for the next lines, or the end. Every line comes before the end. Cancelling a call
    /// loses nothing.
    pub async fn next(&self) -> LineStep {
        let mut source = self.source.lock().await;
        let mut lines = Vec::new();
        if source.lines.recv_many(&mut lines, LINE_BATCH).await > 0 {
            return LineStep::Lines(lines);
        }
        let Some(end) = source.end.as_mut() else {
            return LineStep::Stopped;
        };
        let result = end.await;
        source.end = None;
        result.map_or(LineStep::Stopped, LineStep::Ended)
    }

    /// Ends the program and everything it started, and waits until that is done. Lines not yet
    /// read may be lost. Stopping one that has ended does nothing.
    pub async fn stop(&self) {
        self.unwanted.cancel();
        self.gone.cancelled().await;
    }
}

impl Drop for LineProcess {
    fn drop(&mut self) {
        self.unwanted.cancel();
    }
}

/// Runs the program to its end. Dropping the future lets go of the pipes; the tree is the caller's to end.
async fn supervise(tree: &mut Tree, spec: LineSpec, lines: mpsc::Sender<String>) -> LineEnd {
    let stdin = tree.stdin();
    let stdout = tree.stdout().expect("stdout piped");
    let stderr = tree.stderr().expect("stderr piped");
    let tail = Tail::new(spec.max_stderr_bytes);
    let ended = Ended::default();

    // A program that does not read its input must not hold up its output.
    let feed = async {
        if let Some(mut stdin) = stdin {
            if let Some(text) = &spec.stdin {
                let _ = stdin.write_all(text).await;
            }
            let _ = stdin.shutdown().await;
        }
    };
    let run = async {
        let waited = tokio::time::timeout(spec.timeout, tree.wait()).await;
        tree.kill_tree().await;
        ended.mark();
        match waited {
            Ok(Ok(status)) => (exit_code(status), false),
            Ok(Err(_)) => (-1, false),
            Err(_) => (-1, true),
        }
    };
    let read = read_lines(BufReader::new(stdout), spec.max_line_chars, &lines, &ended);
    let errors = async {
        tokio::select! {
            biased;
            () = tail.fill(stderr) => {}
            () = ended.grace_over(EXIT_GRACE) => {}
        }
    };
    let work = async { tokio::join!(run, read, errors).0 };
    let (exit_code, timed_out) = {
        let mut work = std::pin::pin!(work);
        tokio::select! {
            result = &mut work => result,
            // Input that is all written, or was refused, leaves the rest to go on.
            () = feed => work.await,
        }
    };
    LineEnd {
        exit_code,
        timed_out,
        stderr_tail: tail.text(),
    }
}

#[cfg(unix)]
fn exit_code(status: ExitStatus) -> i32 {
    use std::os::unix::process::ExitStatusExt;
    status
        .code()
        .or_else(|| status.signal().map(|signal| 128 + signal))
        .unwrap_or(-1)
}

#[cfg(not(unix))]
fn exit_code(status: ExitStatus) -> i32 {
    status.code().unwrap_or(-1)
}

/// The moment the program ended, for the readers of its pipes.
#[derive(Default)]
struct Ended {
    at: OnceLock<Instant>,
    token: CancellationToken,
}

impl Ended {
    fn mark(&self) {
        let _ = self.at.set(Instant::now());
        self.token.cancel();
    }

    /// Returns once the program has ended and `grace` more has passed.
    async fn grace_over(&self, grace: Duration) {
        self.token.cancelled().await;
        tokio::time::sleep(grace).await;
    }

    /// How much of the time since `began` came after the program ended.
    fn time_after(&self, began: Instant) -> Duration {
        self.at.get().map_or(Duration::ZERO, |at| {
            Instant::now().saturating_duration_since(began.max(*at))
        })
    }
}

/// The last bytes of a stream, readable while it is still being filled.
#[derive(Clone)]
struct Tail {
    bytes: Arc<Mutex<VecDeque<u8>>>,
    max: usize,
}

impl Tail {
    fn new(max: usize) -> Self {
        Self {
            bytes: Arc::default(),
            max,
        }
    }

    async fn fill(&self, mut stream: impl AsyncRead + Unpin) {
        let mut chunk = [0u8; 4096];
        while let Ok(n) = stream.read(&mut chunk).await {
            if n == 0 {
                break;
            }
            let mut bytes = self.bytes.lock().unwrap_or_else(PoisonError::into_inner);
            bytes.extend(&chunk[..n]);
            let excess = bytes.len().saturating_sub(self.max);
            bytes.drain(..excess);
        }
    }

    fn text(&self) -> String {
        let bytes = self.bytes.lock().unwrap_or_else(PoisonError::into_inner);
        // A tail may begin inside a character: what is left of it says nothing.
        let whole: Vec<u8> = bytes
            .iter()
            .copied()
            .skip_while(|byte| byte & 0xC0 == 0x80)
            .collect();
        String::from_utf8_lossy(&whole).into_owned()
    }
}

/// Sends each line of `input` on, until it ends, nobody wants lines, or the grace after the
/// program's end is used up.
async fn read_lines(
    input: impl AsyncBufRead + Unpin,
    max_chars: usize,
    lines: &mpsc::Sender<String>,
    ended: &Ended,
) {
    let mut reader = CutLines {
        input,
        max_chars,
        line: Vec::new(),
    };
    let mut grace = EXIT_GRACE;
    while !grace.is_zero() {
        let began = Instant::now();
        let read = tokio::select! {
            biased;
            read = reader.next() => read,
            () = ended.grace_over(grace) => None,
        };
        grace = grace.saturating_sub(ended.time_after(began));
        let Some(line) = read else { return };
        if lines.send(line).await.is_err() {
            return;
        }
    }
}

/// Lines cut at a number of characters, never holding more than that needs.
struct CutLines<R> {
    input: R,
    max_chars: usize,
    line: Vec<u8>,
}

impl<R: AsyncBufRead + Unpin> CutLines<R> {
    /// The next line without its terminator or any carriage return; `None` at the end or when
    /// reading fails. A last line without a newline is returned if it has any text.
    async fn next(&mut self) -> Option<String> {
        self.line.clear();
        // The longest character is four bytes.
        let max_bytes = self.max_chars.saturating_mul(4);
        loop {
            let chunk = self.input.fill_buf().await.unwrap_or_default();
            if chunk.is_empty() {
                return (!self.line.is_empty()).then(|| self.text());
            }
            let newline = chunk.iter().position(|&byte| byte == b'\n');
            let body = &chunk[..newline.unwrap_or(chunk.len())];
            let room = max_bytes - self.line.len();
            self.line
                .extend(body.iter().filter(|&&byte| byte != b'\r').take(room));
            let used = newline.map_or(body.len(), |at| at + 1);
            self.input.consume(used);
            if newline.is_some() {
                return Some(self.text());
            }
        }
    }

    fn text(&self) -> String {
        let text = String::from_utf8_lossy(&self.line);
        match text.char_indices().nth(self.max_chars) {
            Some((cut, _)) => text[..cut].to_owned(),
            None => text.into_owned(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    async fn cut(text: &'static str, max_chars: usize) -> Vec<String> {
        let mut reader = CutLines {
            input: BufReader::with_capacity(3, text.as_bytes()),
            max_chars,
            line: Vec::new(),
        };
        let mut lines = Vec::new();
        while let Some(line) = reader.next().await {
            lines.push(line);
        }
        lines
    }

    #[tokio::test]
    async fn lines_lose_their_returns_and_blank_ones_are_kept() {
        assert_eq!(
            cut("one\r\n\ntwo\nend", 10).await,
            ["one", "", "two", "end"]
        );
        assert!(cut("", 10).await.is_empty());
    }

    #[tokio::test]
    async fn a_long_line_is_cut_by_characters_and_the_next_is_whole() {
        assert_eq!(cut("abcdefgh\nij\n", 4).await, ["abcd", "ij"]);
        assert_eq!(cut("€€€\n😀😀😀", 2).await, ["€€", "😀😀"]);
    }

    #[tokio::test]
    async fn a_tail_keeps_the_end_and_starts_at_a_character() {
        let tail = Tail::new(4);
        tail.fill("abc€d".as_bytes()).await;
        assert_eq!(tail.text(), "€d");
        tail.fill("e".as_bytes()).await;
        assert_eq!(tail.text(), "de");
    }

    #[cfg(unix)]
    mod processes {
        use super::*;

        fn sh(script: &str) -> LineSpec {
            LineSpec {
                command: vec!["sh".into(), "-c".into(), script.into()],
                cwd: None,
                env: BTreeMap::from([("PATH".into(), std::env::var("PATH").unwrap())]),
                stdin: None,
                timeout: Duration::from_secs(30),
                max_line_chars: 100,
                max_stderr_bytes: 100,
            }
        }

        async fn all(process: &LineProcess) -> (Vec<String>, LineStep) {
            let mut lines = Vec::new();
            loop {
                match process.next().await {
                    LineStep::Lines(more) => lines.extend(more),
                    end => return (lines, end),
                }
            }
        }

        fn alive(pid: &str) -> bool {
            std::fs::read_to_string(format!("/proc/{pid}/stat"))
                .is_ok_and(|s| s.rsplit(") ").next().is_some_and(|r| !r.starts_with('Z')))
        }

        async fn until_dead(pid: &str) {
            for _ in 0..200 {
                if !alive(pid) {
                    return;
                }
                tokio::time::sleep(Duration::from_millis(20)).await;
            }
            panic!("{pid} is still alive");
        }

        #[tokio::test]
        async fn lines_come_before_the_end_which_carries_the_code_and_the_errors() {
            let mut spec = sh("cat; echo after; echo wrong >&2; exit 3");
            spec.stdin = Some(b"first\nsecond\n".to_vec());
            let process = LineProcess::start(spec).unwrap();
            let (lines, end) = all(&process).await;
            assert_eq!(lines, ["first", "second", "after"]);
            assert_eq!(
                end,
                LineStep::Ended(LineEnd {
                    exit_code: 3,
                    timed_out: false,
                    stderr_tail: "wrong\n".into()
                })
            );
            assert_eq!(process.next().await, LineStep::Stopped);
            process.stop().await;
        }

        #[tokio::test]
        async fn input_the_program_never_reads_does_not_hold_it() {
            let mut spec = sh("exec <&-; echo done");
            spec.stdin = Some(vec![b'x'; 1_000_000]);
            let (lines, end) = all(&LineProcess::start(spec).unwrap()).await;
            assert_eq!(lines, ["done"]);
            assert!(matches!(end, LineStep::Ended(LineEnd { exit_code: 0, .. })));
        }

        #[tokio::test]
        async fn a_program_past_its_timeout_is_ended_with_its_children() {
            let mut spec = sh("sleep 60 & echo $!; wait");
            spec.timeout = Duration::from_millis(400);
            let (lines, end) = all(&LineProcess::start(spec).unwrap()).await;
            let LineStep::Ended(end) = end else {
                panic!("no end")
            };
            assert!(end.timed_out);
            assert_eq!(end.exit_code, -1);
            until_dead(&lines[0]).await;
        }

        #[tokio::test]
        async fn a_child_left_behind_is_ended_and_does_not_hold_the_run() {
            let began = Instant::now();
            let (lines, end) = all(&LineProcess::start(sh("sleep 60 & echo $!")).unwrap()).await;
            assert!(matches!(end, LineStep::Ended(LineEnd { exit_code: 0, .. })));
            until_dead(&lines[0]).await;
            assert!(began.elapsed() < Duration::from_secs(20));
        }

        #[tokio::test]
        async fn a_stopped_program_has_left_the_process_table() {
            let process = LineProcess::start(sh("echo $$; exec sleep 60")).unwrap();
            let LineStep::Lines(lines) = process.next().await else {
                panic!("no line")
            };
            process.stop().await;
            assert!(!std::path::Path::new(&format!("/proc/{}", lines[0])).exists());
        }

        #[tokio::test]
        async fn stopping_and_dropping_both_end_the_tree() {
            for stop in [true, false] {
                let process = LineProcess::start(sh("sleep 60 & echo $!; wait")).unwrap();
                let LineStep::Lines(lines) = process.next().await else {
                    panic!("no line")
                };
                assert!(alive(&lines[0]));
                if stop {
                    process.stop().await;
                    assert_eq!(process.next().await, LineStep::Stopped);
                }
                drop(process);
                until_dead(&lines[0]).await;
            }
        }

        #[tokio::test]
        async fn a_program_ended_by_a_signal_has_the_shells_code_for_it() {
            let (_, end) = all(&LineProcess::start(sh("kill -9 $$")).unwrap()).await;
            assert!(matches!(
                end,
                LineStep::Ended(LineEnd { exit_code: 137, .. })
            ));
        }

        #[tokio::test]
        async fn a_program_that_cannot_start_is_an_error() {
            let mut spec = sh("");
            spec.command = vec!["/no/such/program".into()];
            assert!(LineProcess::start(spec).is_err());
            let mut spec = sh("");
            spec.command.clear();
            assert!(LineProcess::start(spec).is_err());
        }
    }
}
