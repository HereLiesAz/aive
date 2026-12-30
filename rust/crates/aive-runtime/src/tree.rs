//! A spawned process and everything it starts, killable as one unit.
//!
//! Unix: the child leads its own process group and the group is killed with
//! `killpg` (safe `nix` API). Windows: the child runs in a job object through
//! the maintained `process-wrap` crate, so this crate needs no `unsafe`.
//!
//! The group is killed once and no later than the moment the child is seen to
//! have exited: after that its pid may belong to someone else, so a later
//! kill (a close hours after a server crashed) must not signal it.

use std::io;
use std::process::ExitStatus;
use tokio::process::{ChildStderr, ChildStdin, ChildStdout, Command};

#[cfg(unix)]
mod imp {
    use super::*;
    use nix::sys::signal::{killpg, Signal};
    use nix::unistd::Pid;
    use tokio::process::Child;

    #[derive(Debug)]
    pub(crate) struct Tree {
        child: Child,
        /// The process group, until it has been killed.
        group: Option<Pid>,
    }

    impl Tree {
        pub(crate) fn spawn(mut cmd: Command) -> io::Result<Self> {
            cmd.process_group(0);
            // The host is not always a Rust program: the JVM opens sockets without
            // close-on-exec, and a child holding a copy keeps a closed connection open
            // and a listening port taken. The three standard streams are set by `cmd`.
            close_fds::set_fds_cloexec_threadsafe(3, &[]);
            let child = cmd.spawn()?;
            let group = child
                .id()
                .and_then(|p| i32::try_from(p).ok())
                .map(Pid::from_raw);
            Ok(Self { child, group })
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
        /// Waits for the child, then ends whatever it left running.
        pub(crate) async fn wait(&mut self) -> io::Result<ExitStatus> {
            let status = self.child.wait().await?;
            self.kill_group();
            Ok(status)
        }
        /// The child's status if it has exited, in which case what it left running is ended.
        pub(crate) fn try_wait(&mut self) -> io::Result<Option<ExitStatus>> {
            let status = self.child.try_wait()?;
            if status.is_some() {
                self.kill_group();
            }
            Ok(status)
        }
        /// Asks the whole group to end (`SIGTERM`).
        pub(crate) fn terminate(&mut self) {
            if let Some(group) = self.group {
                let _ = killpg(group, Signal::SIGTERM);
            }
        }
        /// Kills the whole group; the child leads it, so its pid is the group id.
        pub(crate) async fn kill_tree(&mut self) {
            self.kill_group();
            let _ = self.child.kill().await;
        }

        /// [`kill_tree`](Self::kill_tree) without waiting, for a drop.
        pub(crate) fn kill_now(&mut self) {
            self.kill_group();
            let _ = self.child.start_kill();
        }

        fn kill_group(&mut self) {
            if let Some(group) = self.group.take() {
                let _ = killpg(group, Signal::SIGKILL);
            }
        }
    }

    impl Drop for Tree {
        fn drop(&mut self) {
            self.kill_group();
        }
    }
}

#[cfg(windows)]
mod imp {
    use super::*;
    use process_wrap::tokio::{ChildWrapper, CommandWrap, CreationFlags, JobObject, KillOnDrop};

    /// `CREATE_NO_WINDOW`: the desktop app has no console, so a console program would open one.
    const NO_WINDOW: u32 = 0x0800_0000;

    #[derive(Debug)]
    pub(crate) struct Tree {
        child: Box<dyn ChildWrapper>,
    }

    impl Tree {
        pub(crate) fn spawn(cmd: Command) -> io::Result<Self> {
            let mut wrapped = CommandWrap::from(cmd);
            // With `KillOnDrop` the job ends its processes when its handle closes.
            wrapped
                .wrap(KillOnDrop)
                .wrap(CreationFlags(NO_WINDOW))
                .wrap(JobObject);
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
        /// Waits for the child, then ends whatever it left running. The job's own wait would
        /// last until all of that had ended by itself.
        pub(crate) async fn wait(&mut self) -> io::Result<ExitStatus> {
            let status = self.child.inner_mut().wait().await?;
            self.kill_now();
            Ok(status)
        }
        /// The child's status if it has exited, in which case what it left running is ended.
        pub(crate) fn try_wait(&mut self) -> io::Result<Option<ExitStatus>> {
            let status = self.child.inner_mut().try_wait()?;
            if status.is_some() {
                self.kill_now();
            }
            Ok(status)
        }
        /// Windows has no request to end that a console program must hear; the kill follows.
        pub(crate) fn terminate(&mut self) {}
        /// Terminates the job object, which ends every process in the tree.
        pub(crate) async fn kill_tree(&mut self) {
            let _ = Box::into_pin(self.child.kill()).await;
        }
        /// [`kill_tree`](Self::kill_tree) without waiting, for a drop.
        pub(crate) fn kill_now(&mut self) {
            let _ = self.child.start_kill();
        }
    }
}

pub(crate) use imp::Tree;
