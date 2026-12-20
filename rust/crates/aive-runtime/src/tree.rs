//! A spawned process and everything it starts, killable as one unit.
//!
//! Unix: the child leads its own process group and the group is killed with
//! `killpg` (safe `nix` API). Windows: the child runs in a job object through
//! the maintained `process-wrap` crate, so this crate needs no `unsafe`.

use std::io;
use std::process::ExitStatus;
use tokio::process::{ChildStderr, ChildStdin, ChildStdout, Command};

#[cfg(unix)]
mod imp {
    use super::*;
    use tokio::process::Child;

    #[derive(Debug)]
    pub(crate) struct Tree {
        child: Child,
        pid: Option<u32>,
    }

    impl Tree {
        pub(crate) fn spawn(mut cmd: Command) -> io::Result<Self> {
            cmd.process_group(0);
            let child = cmd.spawn()?;
            let pid = child.id();
            Ok(Self { child, pid })
        }
        pub(crate) fn stdin(&mut self) -> Option<ChildStdin> {
            self.child.stdin.take()
        }
        pub(crate) fn stdout(&mut self) -> Option<ChildStdout> {
            self.child.stdout.take()
        }
        pub(crate) fn stderr(&mut self) -> Option<ChildStderr> {
            self.child.stderr.take()
        }
        pub(crate) async fn wait(&mut self) -> io::Result<ExitStatus> {
            self.child.wait().await
        }
        pub(crate) fn try_wait(&mut self) -> io::Result<Option<ExitStatus>> {
            self.child.try_wait()
        }
        /// Kills the whole group; the child leads it, so its pid is the group id.
        pub(crate) async fn kill_tree(&mut self) {
            use nix::sys::signal::{killpg, Signal};
            use nix::unistd::Pid;
            if let Some(p) = self.pid.and_then(|p| i32::try_from(p).ok()) {
                let _ = killpg(Pid::from_raw(p), Signal::SIGKILL);
            }
            let _ = self.child.kill().await;
        }
    }
}

#[cfg(windows)]
mod imp {
    use super::*;
    use process_wrap::tokio::{ChildWrapper, CommandWrap, JobObject};

    #[derive(Debug)]
    pub(crate) struct Tree {
        child: Box<dyn ChildWrapper>,
    }

    impl Tree {
        pub(crate) fn spawn(cmd: Command) -> io::Result<Self> {
            let mut wrapped = CommandWrap::from(cmd);
            wrapped.wrap(JobObject);
            Ok(Self {
                child: wrapped.spawn()?,
            })
        }
        pub(crate) fn stdin(&mut self) -> Option<ChildStdin> {
            self.child.stdin().take()
        }
        pub(crate) fn stdout(&mut self) -> Option<ChildStdout> {
            self.child.stdout().take()
        }
        pub(crate) fn stderr(&mut self) -> Option<ChildStderr> {
            self.child.stderr().take()
        }
        pub(crate) async fn wait(&mut self) -> io::Result<ExitStatus> {
            self.child.wait().await
        }
        pub(crate) fn try_wait(&mut self) -> io::Result<Option<ExitStatus>> {
            self.child.try_wait()
        }
        /// Terminates the job object, which ends every process in the tree.
        pub(crate) async fn kill_tree(&mut self) {
            let _ = Box::into_pin(self.child.kill()).await;
        }
    }
}

pub(crate) use imp::Tree;
