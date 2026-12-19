//! Runtime profile: Termux detection, colour depth, frame pacing, thread caps
//! and temp-dir resolution. All environment access goes through a lookup
//! closure so it is testable without touching the process environment.

use std::path::PathBuf;

/// Terminal colour capability.
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub enum ColorDepth {
    /// No escape colours at all.
    None,
    /// 8/16 ANSI colours.
    Ansi16,
    /// 256-colour palette.
    Ansi256,
    /// 24-bit colour.
    TrueColor,
}

/// Cells below which rendering stays single-threaded.
pub const SINGLE_THREAD_CELLS: usize = 4800;

/// Resolved runtime profile.
#[derive(Clone, Debug, PartialEq)]
pub struct Profile {
    /// Running under Termux (`TERMUX_VERSION` set).
    pub termux: bool,
    /// Frames per second while active.
    pub fps_active: u32,
    /// Frames per second while idle.
    pub fps_idle: u32,
    /// Detected colour depth (before `--no-color`).
    pub color: ColorDepth,
    /// Thread cap from `AIVE_THREADS`, if any.
    pub thread_cap: Option<usize>,
    /// Scratch directory (never a hardcoded `/tmp`).
    pub temp_dir: PathBuf,
}

fn nonempty(env: &dyn Fn(&str) -> Option<String>, key: &str) -> Option<String> {
    env(key).filter(|v| !v.is_empty())
}

/// Detects the colour depth from `NO_COLOR`, `COLORTERM` and `TERM`.
pub fn detect_color(env: &dyn Fn(&str) -> Option<String>) -> ColorDepth {
    if env("NO_COLOR").is_some_and(|v| !v.is_empty()) {
        return ColorDepth::None;
    }
    if let Some(ct) = nonempty(env, "COLORTERM") {
        let ct = ct.to_ascii_lowercase();
        if ct.contains("truecolor") || ct.contains("24bit") {
            return ColorDepth::TrueColor;
        }
    }
    match nonempty(env, "TERM") {
        None => ColorDepth::None,
        Some(t) if t == "dumb" => ColorDepth::None,
        Some(t) if t.contains("256color") => ColorDepth::Ansi256,
        Some(_) => ColorDepth::Ansi16,
    }
}

/// Resolves the temp dir: `$TMPDIR`, then `$PREFIX/tmp`, then the cwd.
pub fn resolve_temp_dir(env: &dyn Fn(&str) -> Option<String>) -> PathBuf {
    if let Some(t) = nonempty(env, "TMPDIR") {
        return PathBuf::from(t);
    }
    if let Some(p) = nonempty(env, "PREFIX") {
        return PathBuf::from(p).join("tmp");
    }
    PathBuf::from(".")
}

impl Profile {
    /// Builds the profile from an environment lookup.
    pub fn detect(env: &dyn Fn(&str) -> Option<String>) -> Self {
        let termux = nonempty(env, "TERMUX_VERSION").is_some();
        let (fps_active, fps_idle) = if termux { (24, 10) } else { (60, 20) };
        let thread_cap = nonempty(env, "AIVE_THREADS")
            .and_then(|v| v.trim().parse::<usize>().ok())
            .filter(|n| *n > 0);
        Self {
            termux,
            fps_active,
            fps_idle,
            color: detect_color(env),
            thread_cap,
            temp_dir: resolve_temp_dir(env),
        }
    }

    /// Worker threads for a frame of `cells` cells given `available` cores.
    pub fn threads_for(&self, cells: usize, available: usize) -> usize {
        if cells < SINGLE_THREAD_CELLS {
            return 1;
        }
        let avail = available.max(1);
        self.thread_cap.map_or(avail, |c| c.min(avail)).max(1)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    fn env_of(pairs: &[(&str, &str)]) -> impl Fn(&str) -> Option<String> {
        let m: HashMap<String, String> = pairs
            .iter()
            .map(|(k, v)| ((*k).to_string(), (*v).to_string()))
            .collect();
        move |k| m.get(k).cloned()
    }

    #[test]
    fn desktop_defaults() {
        let p = Profile::detect(&env_of(&[("TERM", "xterm-256color")]));
        assert!(!p.termux);
        assert_eq!((p.fps_active, p.fps_idle), (60, 20));
        assert_eq!(p.color, ColorDepth::Ansi256);
    }

    #[test]
    fn termux_defaults() {
        let p = Profile::detect(&env_of(&[("TERMUX_VERSION", "0.118"), ("TERM", "xterm")]));
        assert!(p.termux);
        assert_eq!((p.fps_active, p.fps_idle), (24, 10));
        assert_eq!(p.color, ColorDepth::Ansi16);
    }

    #[test]
    fn color_rules() {
        assert_eq!(
            detect_color(&env_of(&[("NO_COLOR", "1"), ("COLORTERM", "truecolor")])),
            ColorDepth::None
        );
        assert_eq!(
            detect_color(&env_of(&[("COLORTERM", "truecolor"), ("TERM", "xterm")])),
            ColorDepth::TrueColor
        );
        assert_eq!(detect_color(&env_of(&[("TERM", "dumb")])), ColorDepth::None);
        assert_eq!(detect_color(&env_of(&[])), ColorDepth::None);
        assert_eq!(
            detect_color(&env_of(&[("NO_COLOR", ""), ("TERM", "xterm")])),
            ColorDepth::Ansi16
        );
    }

    #[test]
    fn temp_dir_order() {
        assert_eq!(
            resolve_temp_dir(&env_of(&[("TMPDIR", "/a"), ("PREFIX", "/p")])),
            PathBuf::from("/a")
        );
        assert_eq!(
            resolve_temp_dir(&env_of(&[("PREFIX", "/data/usr")])),
            PathBuf::from("/data/usr/tmp")
        );
        assert_eq!(resolve_temp_dir(&env_of(&[])), PathBuf::from("."));
    }

    #[test]
    fn thread_caps() {
        let p = Profile::detect(&env_of(&[("AIVE_THREADS", "2")]));
        assert_eq!(p.threads_for(100, 8), 1);
        assert_eq!(p.threads_for(SINGLE_THREAD_CELLS, 8), 2);
        let q = Profile::detect(&env_of(&[]));
        assert_eq!(q.threads_for(10_000, 6), 6);
        let bad = Profile::detect(&env_of(&[("AIVE_THREADS", "zero")]));
        assert_eq!(bad.thread_cap, None);
    }
}
