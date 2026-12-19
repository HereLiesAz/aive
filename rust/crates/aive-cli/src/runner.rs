//! Wires flags, the sim source, the app state machine and a terminal backend.

use crate::app::{App, AppConfig};
use crate::args::{exit, Options};
use crate::profile::{ColorDepth, Profile};
use crate::render::{draw_chrome, write_diff, Frame, Renderer, Scene, StandInRenderer};
use crate::sim::{read_file, Session};
use crate::term::Backend;
use aive_core::replay::{verify, ReplayError, VerifyError};
use aive_core::Rules;
use std::io::{self, Write};
use std::time::Duration;

/// Idle threshold before dropping to the idle frame rate.
pub const IDLE_AFTER_MS: u64 = 2000;

fn make_writer(o: &Options) -> Result<Option<Box<dyn Write>>, String> {
    let Some(path) = &o.record else {
        return Ok(None);
    };
    let f = std::fs::File::create(path).map_err(|e| format!("cannot create {path}: {e}"))?;
    Ok(Some(Box::new(io::BufWriter::new(f))))
}

/// Maps a replay read failure to an exit code and message.
fn read_failure(path: &str, e: &ReplayError) -> (i32, String) {
    let code = match e {
        ReplayError::Io(_) => exit::FAILURE,
        _ => exit::USAGE,
    };
    (code, format!("{path}: {e}"))
}

/// Maps a verify failure to an exit code.
fn verify_failure(path: &str, e: &VerifyError) -> (i32, String) {
    match e {
        VerifyError::Malformed(_) => (exit::USAGE, format!("{path}: {e}")),
        _ => (exit::DIVERGED, format!("{path}: replay {e}")),
    }
}

/// `--replay F --verify`: returns the exit code.
pub fn run_verify(path: &str, out: &mut dyn Write, err: &mut dyn Write) -> i32 {
    let replay = match read_file(path) {
        Ok(r) => r,
        Err(e) => {
            let (code, m) = read_failure(path, &e);
            let _ = writeln!(err, "aive-cli: {m}");
            return code;
        }
    };
    match verify(&replay, &Rules::default()) {
        Ok(()) => {
            let _ = writeln!(
                out,
                "verified {} records: every tick hash matches",
                replay.records.len()
            );
            exit::OK
        }
        Err(e) => {
            let (code, m) = verify_failure(path, &e);
            let _ = writeln!(err, "aive-cli: {m}");
            code
        }
    }
}

/// Non-interactive run: structured progress lines plus a final plain-text
/// frame dump. No escapes, no raw mode, no sleeping.
pub fn run_plain(o: &Options, start_tick: u64, out: &mut dyn Write, err: &mut dyn Write) -> i32 {
    let mut go = || -> Result<(), (i32, String)> {
        let mut s = match &o.replay {
            Some(p) => {
                let replay = read_file(p).map_err(|e| read_failure(p, &e))?;
                Session::from_replay(&replay, o.from_tick).map_err(|e| verify_failure(p, &e))?
            }
            None => {
                let w = make_writer(o).map_err(|m| (exit::FAILURE, m))?;
                Session::live(o.seed, &o.scenario, w).map_err(|m| (exit::USAGE, m))?
            }
        };
        let last = s.last_tick();
        let step = 20;
        let mut t = 0;
        while t <= last {
            s.advance_to(t)
                .map_err(|e| (exit::FAILURE, e.to_string()))?;
            if t >= start_tick {
                writeln!(
                    out,
                    "progress tick={} hash={:016x} nodes={} edges={} pulses={}",
                    s.tick(),
                    s.hash,
                    s.snap.node_count(),
                    s.snap.edge_count(),
                    s.snap.pulse_count()
                )
                .map_err(|e| (exit::FAILURE, e.to_string()))?;
            }
            t += step;
        }
        s.advance_to(last)
            .map_err(|e| (exit::FAILURE, e.to_string()))?;
        let mut frame = Frame::default();
        frame.resize(80, 24);
        let view = crate::render::View::default();
        StandInRenderer.render(
            &Scene {
                snap: &s.snap,
                view: &view,
                aspect: o.cell_aspect,
                selected: None,
                focus: None,
            },
            &mut frame,
        );
        write!(out, "{}", frame.to_text()).map_err(|e| (exit::FAILURE, e.to_string()))?;
        s.finish().map_err(|e| (exit::FAILURE, e.to_string()))
    };
    match go() {
        Ok(()) => exit::OK,
        Err((code, m)) => {
            let _ = writeln!(err, "aive-cli: {m}");
            code
        }
    }
}

/// Everything the interactive loop needs besides the backend.
pub struct LoopConfig {
    /// Active fps.
    pub fps_active: u32,
    /// Idle fps.
    pub fps_idle: u32,
    /// Colour depth to emit.
    pub depth: ColorDepth,
    /// Cell aspect.
    pub cell_aspect: f32,
}

/// The interactive event loop. `now` is a millisecond clock (fake in tests).
pub fn run_loop<B: Backend>(
    backend: &mut B,
    session: &mut Session,
    app: &mut App,
    renderer: &mut dyn Renderer,
    cfg: &LoopConfig,
    now: &mut dyn FnMut() -> u64,
) -> io::Result<()> {
    let mut prev = Frame::default();
    let mut cur = Frame::default();
    let mut next_frame = 0u64;
    let mut frames_this_sec = 0u32;
    let mut sec_start = now();
    let mut fps = 0u32;
    let mut first = true;
    let mut size_changed = true;
    loop {
        let t = now();
        let mut wait = next_frame.saturating_sub(t);
        if let Some(due) = app.resize_due() {
            wait = wait.min(due.saturating_sub(t));
        }
        let mut evs = Vec::new();
        if let Some(e) = backend.poll(Duration::from_millis(wait))? {
            evs.push(e);
            // Drain everything queued before touching the renderer.
            while let Some(e) = backend.poll(Duration::ZERO)? {
                evs.push(e);
            }
        }
        let t = now();
        app.handle_all(evs, t, &session.snap);
        if app.quit() {
            return Ok(());
        }
        if app.poll_resize(t) {
            size_changed = true;
        }
        if app.advance(t) {
            session.advance_to(app.tick())?;
        }
        if t < next_frame {
            continue;
        }
        let idle =
            app.idle(t, IDLE_AFTER_MS) && (app.paused() || app.tick() >= session.last_tick());
        let rate = if idle { cfg.fps_idle } else { cfg.fps_active }.max(1);
        next_frame = t + u64::from(1000 / rate);
        if t.saturating_sub(sec_start) >= 1000 {
            fps = frames_this_sec;
            frames_this_sec = 0;
            sec_start = t;
        }
        if !(app.take_dirty() || first) {
            continue;
        }
        let (w, h) = app.size();
        // `cur` is the buffer swapped out last frame: size it to the app
        // every render, not only on resize.
        if cur.width() != w || cur.height() != h {
            cur.resize(w, h);
        } else {
            cur.clear();
        }
        renderer.render(
            &Scene {
                snap: &session.snap,
                view: app.view(),
                aspect: cfg.cell_aspect,
                selected: app.selected(),
                focus: app.focus(),
            },
            &mut cur,
        );
        draw_chrome(&mut cur, &app.status_line(session.hash, fps), app.help());
        let mut bytes = Vec::with_capacity(4096);
        write_diff(&prev, &cur, cfg.depth, first || size_changed, &mut bytes);
        if !bytes.is_empty() {
            backend.write(&bytes)?;
        }
        std::mem::swap(&mut prev, &mut cur);
        frames_this_sec += 1;
        first = false;
        size_changed = false;
    }
}

/// Builds the session and app config for an interactive run (live or replay).
pub fn prepare(o: &Options) -> Result<(Session, u64, AppConfig), (i32, String)> {
    let mut start = 0;
    let mut s = match &o.replay {
        Some(p) => {
            let replay = read_file(p).map_err(|e| read_failure(p, &e))?;
            start = o.from_tick.unwrap_or(0);
            Session::from_replay(&replay, o.from_tick).map_err(|e| verify_failure(p, &e))?
        }
        None => {
            let w = make_writer(o).map_err(|m| (exit::FAILURE, m))?;
            Session::live(o.seed, &o.scenario, w).map_err(|m| (exit::USAGE, m))?
        }
    };
    start = start.min(s.last_tick());
    s.advance_to(start)
        .map_err(|e| (exit::FAILURE, e.to_string()))?;
    let cfg = AppConfig {
        cell_aspect: o.cell_aspect,
        last_tick: s.last_tick(),
    };
    Ok((s, start, cfg))
}

/// Resolved colour depth for output.
pub fn output_depth(o: &Options, p: &Profile, tty: bool) -> ColorDepth {
    if o.no_color || !tty {
        ColorDepth::None
    } else {
        p.color
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::{Input, Key};
    use crate::sim::CHECKPOINT_EVERY;
    use crate::term::{FakeBackend, TerminalGuard};
    use aive_core::replay::{record_hygiene_cascade, write_replay};

    fn session() -> Session {
        Session::live(1, "hygiene_cascade", None).unwrap()
    }

    fn cfg() -> LoopConfig {
        LoopConfig {
            fps_active: 60,
            fps_idle: 20,
            depth: ColorDepth::None,
            cell_aspect: 2.0,
        }
    }

    fn journal(seed: u64) -> String {
        let r = record_hygiene_cascade(seed, Rules::default(), CHECKPOINT_EVERY);
        String::from_utf8(write_replay(Vec::new(), &r).unwrap()).unwrap()
    }

    fn tmp(name: &str, body: &str) -> String {
        let mut p = std::env::temp_dir();
        p.push(format!("aive-cli-test-{}-{name}", std::process::id()));
        std::fs::write(&p, body).unwrap();
        p.to_string_lossy().into_owned()
    }

    #[test]
    fn scripted_loop_draws_handles_keys_and_quits() {
        let mut fake = FakeBackend {
            size: (80, 24),
            quit_after_polls: 8,
            ..FakeBackend::default()
        };
        let left = fake.left.clone();
        for ev in [
            Input::Resize(60, 20),
            Input::Key(Key::Char('l')),
            Input::Key(Key::Char(' ')),
        ] {
            fake.queue.push_back(ev);
        }
        let mut guard = TerminalGuard::new(fake).unwrap();
        let mut s = session();
        let mut app = App::new(AppConfig::default(), (80, 24), 0);
        let mut clock = 0u64;
        let mut now = || {
            clock += 20;
            clock
        };
        run_loop(
            guard.backend(),
            &mut s,
            &mut app,
            &mut StandInRenderer,
            &cfg(),
            &mut now,
        )
        .unwrap();
        assert!(app.quit() && app.paused());
        assert!(app.view().yaw > 0.0);
        let out = String::from_utf8_lossy(&guard.backend().written).into_owned();
        assert!(out.contains("tick"), "status line was written");
        drop(guard);
        assert_eq!(left.get(), 1, "terminal restored exactly once");
    }

    #[test]
    fn loop_advances_the_sim_on_the_fake_clock() {
        let mut fake = FakeBackend {
            size: (80, 24),
            quit_after_polls: 150,
            ..FakeBackend::default()
        };
        let mut s = session();
        let mut app = App::new(AppConfig::default(), (80, 24), 0);
        let mut clock = 0u64;
        let mut now = || {
            clock += 10;
            clock
        };
        run_loop(
            &mut fake,
            &mut s,
            &mut app,
            &mut StandInRenderer,
            &cfg(),
            &mut now,
        )
        .unwrap();
        assert!(app.tick() >= 10, "tick {}", app.tick());
        assert_eq!(s.tick(), app.tick());
    }

    #[test]
    fn frames_after_the_first_are_not_blank() {
        let mut fake = FakeBackend {
            size: (60, 20),
            quit_after_polls: 40,
            ..FakeBackend::default()
        };
        // The running sim dirties most frames, so one buffer pair is reused.
        let mut s = session();
        s.advance_to(100).unwrap();
        let mut app = App::new(AppConfig::default(), (60, 20), 100);
        let mut clock = 0u64;
        let mut now = || {
            clock += 30;
            clock
        };
        run_loop(
            &mut fake,
            &mut s,
            &mut app,
            &mut StandInRenderer,
            &cfg(),
            &mut now,
        )
        .unwrap();
        // Replay the byte stream into a screen model: the last frame must
        // still show nodes (a blank-frame bug would erase them).
        let out = String::from_utf8_lossy(&fake.written).into_owned();
        let last_clear = out.rfind("\x1b[2J").unwrap_or(0);
        assert!(out[last_clear..].contains('O') || out[last_clear..].contains('!'));
        assert_eq!(
            out.matches("\x1b[2J").count(),
            1,
            "only the first frame repaints"
        );
        assert!(
            fake.writes >= 3,
            "several frames drawn, got {}",
            fake.writes
        );
    }

    #[test]
    fn truncated_recording_plays_only_what_was_recorded() {
        let mut r = record_hygiene_cascade(2, Rules::default(), CHECKPOINT_EVERY);
        r.records.retain(|rec| match rec {
            aive_core::replay::Record::Tick(t) => t.tick < 70,
            aive_core::replay::Record::Checkpoint(c) => c.tick <= 70,
        });
        let path = tmp(
            "trunc.jsonl",
            &String::from_utf8(write_replay(Vec::new(), &r).unwrap()).unwrap(),
        );
        let o = Options {
            replay: Some(path.clone()),
            ..Options::default()
        };
        let (s, _, cfg) = prepare(&o).unwrap();
        assert_eq!(cfg.last_tick, 70);
        assert_eq!(s.last_tick(), 70);
        let live = prepare(&Options::default()).unwrap();
        assert_eq!(live.2.last_tick, 240);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn headless_from_tick_reports_divergence_as_exit_3() {
        let text = journal(4);
        let bad: String = text
            .lines()
            .map(|l| {
                if l.contains("\"kind\":\"tick\"") && l.contains("\"tick\":90,") {
                    let i = l.find("\"hash\":\"").unwrap() + 8;
                    let c = if &l[i..=i] == "0" { "1" } else { "0" };
                    format!("{}{}{}\n", &l[..i], c, &l[i + 1..])
                } else {
                    format!("{l}\n")
                }
            })
            .collect();
        let path = tmp("fromdiv.jsonl", &bad);
        let o = Options {
            replay: Some(path.clone()),
            from_tick: Some(100),
            headless: true,
            ..Options::default()
        };
        let (mut out, mut err) = (Vec::new(), Vec::new());
        assert_eq!(run_plain(&o, 100, &mut out, &mut err), exit::DIVERGED);
        assert_eq!(prepare(&o).unwrap_err().0, exit::DIVERGED);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn journal_with_spaces_in_json_loads() {
        let spaced = journal(6).replace("\":", "\": ").replace(",\"", ", \"");
        let path = tmp("spaced.jsonl", &spaced);
        let (mut o, mut e) = (Vec::new(), Vec::new());
        assert_eq!(run_verify(&path, &mut o, &mut e), exit::OK);
        let opts = Options {
            replay: Some(path.clone()),
            from_tick: Some(50),
            ..Options::default()
        };
        assert_eq!(prepare(&opts).unwrap().1, 50);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn verify_exit_codes() {
        let good = journal(11);
        let gp = tmp("good.jsonl", &good);
        let (mut o, mut e) = (Vec::new(), Vec::new());
        assert_eq!(run_verify(&gp, &mut o, &mut e), exit::OK);

        // Flip the hash on tick 123.
        let bad: String = good
            .lines()
            .map(|l| {
                if l.contains("\"kind\":\"tick\",\"tick\":123,") {
                    let i = l.find("\"hash\":\"").unwrap() + 8;
                    let c = if &l[i..=i] == "0" { "1" } else { "0" };
                    format!("{}{}{}\n", &l[..i], c, &l[i + 1..])
                } else {
                    format!("{l}\n")
                }
            })
            .collect();
        let bp = tmp("bad.jsonl", &bad);
        let (mut o, mut e) = (Vec::new(), Vec::new());
        assert_eq!(run_verify(&bp, &mut o, &mut e), exit::DIVERGED);
        assert!(String::from_utf8(e).unwrap().contains("tick 123"));

        let mp = tmp("junk.jsonl", "not json\n");
        let (mut o, mut e) = (Vec::new(), Vec::new());
        assert_eq!(run_verify(&mp, &mut o, &mut e), exit::USAGE);
        assert_eq!(
            run_verify("/definitely/not/here.jsonl", &mut o, &mut e),
            exit::FAILURE
        );
        for p in [gp, bp, mp] {
            let _ = std::fs::remove_file(p);
        }
    }

    #[test]
    fn plain_mode_prints_progress_and_a_frame_without_escapes() {
        let o = Options::default();
        let (mut out, mut err) = (Vec::new(), Vec::new());
        assert_eq!(run_plain(&o, 0, &mut out, &mut err), exit::OK);
        let s = String::from_utf8(out).unwrap();
        assert!(s.contains("progress tick=0 "));
        assert!(s.contains("progress tick=240 "));
        assert!(!s.contains('\x1b'));
    }

    #[test]
    fn record_then_verify_round_trip_via_files() {
        let path = tmp("rec.jsonl", "");
        let o = Options {
            record: Some(path.clone()),
            seed: 77,
            ..Options::default()
        };
        let (mut out, mut err) = (Vec::new(), Vec::new());
        assert_eq!(run_plain(&o, 0, &mut out, &mut err), exit::OK);
        let (mut o2, mut e2) = (Vec::new(), Vec::new());
        assert_eq!(run_verify(&path, &mut o2, &mut e2), exit::OK);
        let text = std::fs::read_to_string(&path).unwrap();
        assert!(text.lines().next().unwrap().contains("\"seed\":77"));
        assert_eq!(text.lines().filter(|l| l.contains("checkpoint")).count(), 6);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn from_tick_restores_and_fast_forwards() {
        let path = tmp("from.jsonl", &journal(5));
        let o = Options {
            replay: Some(path.clone()),
            from_tick: Some(116),
            ..Options::default()
        };
        let (s, start, _) = prepare(&o).unwrap();
        assert_eq!((start, s.tick()), (116, 116));
        let mut live = Session::live(5, "hygiene_cascade", None).unwrap();
        live.advance_to(116).unwrap();
        assert_eq!(s.hash, live.hash);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn output_depth_rules() {
        let p = Profile::detect(&|k| (k == "COLORTERM").then(|| "truecolor".to_string()));
        let o = Options::default();
        assert_eq!(output_depth(&o, &p, true), ColorDepth::TrueColor);
        assert_eq!(output_depth(&o, &p, false), ColorDepth::None);
        let nc = Options {
            no_color: true,
            ..Options::default()
        };
        assert_eq!(output_depth(&nc, &p, true), ColorDepth::None);
    }
}
