//! The engine this terminal runs. `aive-cli` needs nothing else running: where no
//! headless engine answers, it starts `aive serve --owned`, holds the only ends
//! of that engine's input and output, and stops it on leaving. The engine also
//! stops by itself when its input closes, so it never outlives this program.

use super::screen;
use aive_runtime::mcp::ControlClient;
use serde_json::Value;
use std::collections::VecDeque;
use std::ffi::{OsStr, OsString};
use std::io::{BufRead, BufReader, Read};
use std::path::{Path, PathBuf};
use std::process::{Child, ChildStdin, Command, Stdio};
use std::sync::mpsc::{channel, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, Instant};

/// Starts the lines of the engine's output that are meant for this program.
const MARK: &str = "@aive ";
const MAIN_CLASS: &str = "com.hereliesaz.geministrator.cli.MainKt";
/// A first start unpacks the documentation and opens the database.
const START_WITHIN: Duration = Duration::from_secs(180);
const STOP_WITHIN: Duration = Duration::from_secs(20);
/// How long a running engine is waited for when asked whether it is there.
const ANSWER_WITHIN: Duration = Duration::from_secs(10);
/// Lines of the engine's own words kept, to show if it fails.
const KEPT_LINES: usize = 30;
const KEPT_CHARS: usize = 400;

/// How the engine program is run.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Launcher {
    program: PathBuf,
    /// What goes before the engine's own arguments.
    first: Vec<OsString>,
}

impl Launcher {
    /// The engine program with `args`.
    pub fn command(&self, args: &[&str]) -> Command {
        let mut command = Command::new(&self.program);
        command.args(&self.first).args(args);
        command
    }
}

/// The bundled Java of the package at `root`, run on its jars: what the
/// package's `bin/aive` script runs, without the script, so that the process
/// started is the engine itself.
fn packaged(root: &Path) -> Option<Launcher> {
    let java = if cfg!(windows) { "java.exe" } else { "java" };
    let java = root.join("runtime").join("bin").join(java);
    let lib = root.join("lib");
    let ours = root.join("bin").join("aive").is_file();
    (ours && java.is_file() && lib.is_dir()).then(|| Launcher {
        program: java,
        first: vec![
            "-cp".into(),
            lib.join("*").into_os_string(),
            MAIN_CLASS.into(),
        ],
    })
}

/// The path with its links followed. Windows keeps the path as it is: the
/// resolved form there is one Java cannot read.
fn real(path: &Path) -> PathBuf {
    if cfg!(windows) {
        return path.to_owned();
    }
    path.canonicalize().unwrap_or_else(|_| path.to_owned())
}

/// The `aive` launcher in `folder`.
fn in_folder(folder: &Path) -> Option<Launcher> {
    let names: &[&str] = if cfg!(windows) {
        &["aive.exe", "aive.bat", "aive.cmd"]
    } else {
        &["aive"]
    };
    let file = names
        .iter()
        .map(|name| folder.join(name))
        .find(|file| file.is_file())?;
    let own = real(&file);
    let package = own.parent().and_then(Path::parent).and_then(packaged);
    Some(package.unwrap_or(Launcher {
        program: file,
        first: Vec::new(),
    }))
}

/// The engine program: the package this executable is in, else `aive` beside
/// it, else `aive` on `path`.
pub fn launcher(exe: Option<&Path>, path: Option<&OsStr>) -> Option<Launcher> {
    let exe = exe.map(real);
    let beside = exe.as_deref().and_then(Path::parent);
    let own = beside.and_then(|folder| {
        folder
            .parent()
            .and_then(packaged)
            .or_else(|| in_folder(folder))
    });
    own.or_else(|| {
        std::env::split_paths(path?)
            .filter(|folder| folder.is_absolute())
            .find_map(|folder| in_folder(&folder))
    })
}

/// Ctrl-C at this terminal is this program's to act on: the engine is stopped by
/// closing its input, and is not sent the terminal's signals.
#[cfg(unix)]
fn apart(command: &mut Command) {
    std::os::unix::process::CommandExt::process_group(command, 0);
}

#[cfg(windows)]
fn apart(command: &mut Command) {
    const CREATE_NEW_PROCESS_GROUP: u32 = 0x0000_0200;
    std::os::windows::process::CommandExt::creation_flags(command, CREATE_NEW_PROCESS_GROUP);
}

#[cfg(not(any(unix, windows)))]
fn apart(_: &mut Command) {}

type Tail = Arc<Mutex<VecDeque<String>>>;

fn keep(tail: &Tail, line: &str) {
    let line: String = line.chars().take(KEPT_CHARS).map(screen::clean).collect();
    let mut tail = tail.lock().unwrap_or_else(PoisonError::into_inner);
    if tail.len() == KEPT_LINES {
        tail.pop_front();
    }
    tail.push_back(line);
}

/// Reads `stream` to its end, so the engine is never held by a full pipe. Lines
/// marked for this program go to `marked`; the rest are kept to show.
fn listen(stream: impl Read + Send + 'static, marked: Option<Sender<String>>, tail: Tail) {
    std::thread::spawn(move || {
        let mut stream = BufReader::new(stream);
        let mut line = Vec::new();
        loop {
            line.clear();
            match stream.read_until(b'\n', &mut line) {
                Ok(0) | Err(_) => return,
                Ok(_) => {}
            }
            let text = String::from_utf8_lossy(&line);
            let text = text.trim_end();
            match (text.strip_prefix(MARK), &marked) {
                (Some(message), Some(marked)) => {
                    let _ = marked.send(message.to_owned());
                }
                _ => keep(&tail, text),
            }
        }
    });
}

/// An engine this terminal started.
#[derive(Debug)]
pub struct Owned {
    child: Child,
    input: Option<ChildStdin>,
    /// What the engine says to this program.
    said: Receiver<String>,
    tail: Tail,
}

impl Owned {
    /// Starts the engine and waits until it listens. `look` is for a one-off
    /// listing: the engine resumes and schedules nothing.
    pub fn start(launcher: &Launcher, look: bool, within: Duration) -> Result<Self, String> {
        let mut args = vec!["serve", "--owned"];
        if look {
            args.push("--look");
        }
        let mut command = launcher.command(&args);
        command
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped());
        apart(&mut command);
        let mut child = command.spawn().map_err(|e| {
            format!(
                "the engine could not be started ({}): {e}",
                launcher.program.display()
            )
        })?;
        let (marked, said) = channel();
        let tail = Tail::default();
        if let Some(out) = child.stdout.take() {
            listen(out, Some(marked), Arc::clone(&tail));
        }
        if let Some(err) = child.stderr.take() {
            listen(err, None, Arc::clone(&tail));
        }
        let input = child.stdin.take();
        let mut engine = Self {
            child,
            input,
            said,
            tail,
        };
        engine.wait_ready(within)?;
        Ok(engine)
    }

    fn wait_ready(&mut self, within: Duration) -> Result<(), String> {
        let deadline = Instant::now() + within;
        let why = loop {
            match self.said.recv_timeout(Duration::from_millis(100)) {
                Ok(message) => {
                    let message: Value = serde_json::from_str(&message).unwrap_or_default();
                    if message.get("ready").is_some() {
                        return Ok(());
                    }
                }
                Err(RecvTimeoutError::Disconnected) => break "ended before it was listening",
                Err(RecvTimeoutError::Timeout) => {}
            }
            if matches!(self.child.try_wait(), Ok(Some(_))) {
                break "ended before it was listening";
            }
            if Instant::now() > deadline {
                break "did not start in time";
            }
        };
        // Its last words may still be on the way.
        std::thread::sleep(Duration::from_millis(300));
        let tail = self.tail.lock().unwrap_or_else(PoisonError::into_inner);
        let said: Vec<&str> = tail.iter().map(String::as_str).collect();
        Err(format!("the engine {why}.\n{}", said.join("\n")))
    }

    /// Asks the engine to stop by closing its input, and ends it if it does not.
    pub fn stop(&mut self) {
        drop(self.input.take());
        let deadline = Instant::now() + STOP_WITHIN;
        while Instant::now() < deadline {
            match self.child.try_wait() {
                Ok(None) => std::thread::sleep(Duration::from_millis(50)),
                _ => return,
            }
        }
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

impl Drop for Owned {
    fn drop(&mut self) {
        self.stop();
    }
}

/// True where an engine answers this client.
fn answers(client: &ControlClient) -> bool {
    let Ok(runtime) = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
    else {
        return false;
    };
    runtime.block_on(async {
        let asked = client.send("GET", "/status", None);
        matches!(
            tokio::time::timeout(ANSWER_WITHIN, asked).await,
            Ok(Ok(reply)) if reply.status == 200
        )
    })
}

/// A client of the headless engine: the one already running, else one started
/// here, which is returned to be kept for as long as it is wanted.
pub fn connect(
    env: impl Fn(&str) -> Option<String>,
    home: &Path,
    launcher: Option<&Launcher>,
    look: bool,
) -> Result<(ControlClient, Option<Owned>), String> {
    let client = ControlClient::find_serve(&env, home)?;
    if answers(&client) {
        return Ok((client, None));
    }
    if env("AIVE_HEADLESS_CONTROL_URL").is_some_and(|url| !url.trim().is_empty()) {
        return Err(
            "no engine answers at AIVE_HEADLESS_CONTROL_URL. Unset it to have aive-cli run its own."
                .into(),
        );
    }
    let launcher = launcher.ok_or(
        "the engine program `aive` was not found beside aive-cli or on PATH. Install the package (docs/CLI.md).",
    )?;
    if !look {
        eprintln!("aive-cli: starting the engine...");
    }
    let engine = Owned::start(launcher, look, START_WITHIN)?;
    // What it wrote on starting says where it is.
    let client = ControlClient::find_serve(&env, home)?;
    Ok((client, Some(engine)))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A folder laid out like the package, under `name`.
    fn package(name: &str) -> PathBuf {
        let root = std::env::temp_dir().join(format!("aive-{name}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&root);
        let java = if cfg!(windows) { "java.exe" } else { "java" };
        for folder in ["bin", "lib", "runtime/bin"] {
            std::fs::create_dir_all(root.join(folder)).unwrap();
        }
        std::fs::write(root.join("runtime/bin").join(java), "").unwrap();
        std::fs::write(root.join("bin/aive"), "").unwrap();
        std::fs::write(root.join("bin/aive.bat"), "").unwrap();
        std::fs::canonicalize(&root)
            .ok()
            .filter(|_| !cfg!(windows))
            .unwrap_or(root)
    }

    #[test]
    fn the_package_beside_the_program_runs_its_own_java() {
        let root = package("launcher-beside");
        let found = launcher(Some(&root.join("bin/aive-cli")), None).unwrap();
        assert!(found.program.starts_with(root.join("runtime")));
        assert_eq!(found.first.last().unwrap(), MAIN_CLASS);
        let _ = std::fs::remove_dir_all(root);
    }

    #[test]
    fn a_program_built_apart_finds_the_engine_on_the_path() {
        let root = package("launcher-path");
        let elsewhere = std::env::temp_dir().join("aive-nowhere").join("aive-cli");
        let path = std::env::join_paths([root.join("bin")]).unwrap();
        let found = launcher(Some(&elsewhere), Some(&path)).unwrap();
        assert!(found.program.starts_with(root.join("runtime")));
        assert!(launcher(Some(&elsewhere), None).is_none());
        let _ = std::fs::remove_dir_all(root);
    }

    #[cfg(unix)]
    #[test]
    fn an_engine_is_waited_for_and_stopped_by_closing_its_input() {
        let shell = |script: &str| Launcher {
            program: "/bin/sh".into(),
            first: vec!["-c".into(), script.into(), "engine".into()],
        };
        let mut engine = Owned::start(
            &shell(r#"echo hello; echo '@aive {"ready":"x"}'; cat >/dev/null"#),
            false,
            Duration::from_secs(20),
        )
        .unwrap();
        assert!(matches!(engine.child.try_wait(), Ok(None)));
        engine.stop();
        assert!(engine.child.try_wait().unwrap().unwrap().success());

        let failed = Owned::start(
            &shell("echo the store is in use >&2; exit 1"),
            true,
            Duration::from_secs(20),
        )
        .unwrap_err();
        assert!(failed.contains("the store is in use"), "{failed}");
    }
}
