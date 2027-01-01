//! The live view: your hives and swarms in a terminal. It runs the engine
//! itself ([`engine`]), or attaches to one already running or, with `--app`, to
//! the desktop app. It reads and steers over the control API on this computer.

mod app;
mod console;
mod edit;
mod engine;
mod form;
mod keeper;
mod link;
mod more;
mod recall;
mod screen;
mod unlock;
mod world;

use crate::args::{exit, Options};
use crate::profile::Profile;
use crate::render::color_mode;
use crate::runner::output_depth;
use crate::term::{self, Backend, CrosstermBackend, TerminalGuard};
use aive_ascii::{ColorMode, DiffWriter, FrameBuffer, RenderConfig, Renderer};
use aive_runtime::mcp::ControlClient;
use app::Live;
use link::{Answer, Ask, Tag};
use std::io::{self, IsTerminal, Write};
use std::sync::mpsc::{Receiver, Sender};
use std::sync::Arc;
use std::time::{Duration, Instant};

/// How long an input is waited for before answers are looked at again.
const WAIT: Duration = Duration::from_millis(50);
/// How long leaving waits for the app to hear that the desk has gone.
const FAREWELL: Duration = Duration::from_secs(2);

/// The listing for a pipe: what there is and what waits, once, no escapes.
fn plain(
    asks: &Sender<Ask>,
    answers: &Receiver<Answer>,
    out: &mut dyn Write,
    desk: bool,
) -> Result<(), String> {
    let wanted = [
        (Tag::Hives, "/hives", "Hives"),
        (Tag::Swarms, "/runs?limit=20", "Swarms"),
        (Tag::Approvals, "/approvals", "Waiting"),
    ];
    let mut app = Live::new(false, (80, 24), 2.0);
    for (tag, path, _) in &wanted {
        asks.send(Ask::get(tag.clone(), *path))
            .map_err(|e| e.to_string())?;
    }
    // Looked at, not attached: a listing must not look like a keeper at the desk.
    if desk {
        let mut look = Ask::get(Tag::Desk, "/desk");
        look.desk = true;
        asks.send(look).map_err(|e| e.to_string())?;
    }
    for _ in 0..wanted.len() + usize::from(desk) {
        let answer = answers.recv().map_err(|e| e.to_string())?;
        if let Err(why) = &answer.result {
            return Err(why.clone());
        }
        app.answered(answer, 0);
    }
    let screens = [
        app::Screen::Hives,
        app::Screen::Swarms,
        app::Screen::Waiting,
    ];
    for ((_, _, title), screen) in wanted.iter().zip(screens) {
        app.screen = screen;
        writeln!(out, "{title}").map_err(|e| e.to_string())?;
        for row in app.rows() {
            let line: String = format!("{}  {}", row.id, row.text)
                .chars()
                .map(screen::clean)
                .collect();
            writeln!(out, "  {line}").map_err(|e| e.to_string())?;
        }
    }
    Ok(())
}

/// The interactive loop. `now` is a millisecond clock.
fn drive<B: Backend>(
    backend: &mut B,
    app: &mut Live,
    (asks, answers): (&Sender<Ask>, &Receiver<Answer>),
    (renderer, mode, cell_aspect): (&mut Renderer, ColorMode, f32),
    now: &mut dyn FnMut() -> u64,
) -> io::Result<()> {
    let send = |asks: &Sender<Ask>, list: Vec<Ask>| -> io::Result<()> {
        for ask in list {
            asks.send(ask)
                .map_err(|_| io::Error::other("the request thread ended"))?;
        }
        Ok(())
    };
    let mut fb = FrameBuffer::new(0, 0);
    let mut writer = DiffWriter::new();
    loop {
        send(asks, app.tick(now()))?;
        while let Ok(answer) = answers.try_recv() {
            let more = app.answered(answer, now());
            send(asks, more)?;
        }
        if app.dirty {
            app.dirty = false;
            let (w, h) = app.size();
            if fb.width() != usize::from(w) || fb.height() != usize::from(h) {
                fb.resize(usize::from(w), usize::from(h));
                backend.write(b"\x1b[2J")?;
            }
            screen::draw(&mut fb, app, renderer, cell_aspect);
            let bytes = writer.encode(&mut fb, mode);
            if !bytes.is_empty() {
                backend.write(bytes)?;
            }
            app.drawn();
        }
        // Once what was done has been said.
        if app.restart {
            return Ok(());
        }
        let mut input = backend.poll(WAIT)?;
        while let Some(event) = input {
            let more = app.handle(event, now());
            send(asks, more)?;
            if app.quit {
                return Ok(());
            }
            input = backend.poll(Duration::ZERO)?;
        }
    }
}

/// An engine started again, and the two ends of the talk with it.
type Again = (Option<engine::Owned>, Sender<Ask>, Receiver<Answer>);

/// Starts the engine again and opens the same doors to it: `key` is the desk
/// key the passphrase made before.
fn again(
    launcher: &engine::Launcher,
    home: &std::path::Path,
    key: Option<&str>,
) -> Result<Again, String> {
    let (mut client, mut own) = engine::connect(crate::real_env, home, Some(launcher), false)?;
    if let Some(key) = key {
        client.hold_desk_key(key)?;
    }
    let line = match (own.as_mut(), key) {
        (Some(engine), Some(key)) => engine.line(key.to_owned()),
        _ => None,
    };
    let (asks, answers) = link::spawn(client, line)?;
    Ok((own, asks, answers))
}

/// `aive-cli` with no simulation asked for.
pub fn run(o: &Options, profile: &Profile) -> i32 {
    let fail = |m: &str| {
        eprintln!("aive-cli: {m}");
        exit::FAILURE
    };
    let Some(home) = std::env::home_dir() else {
        return fail("the home folder could not be found");
    };
    let listing = o.headless || !term::is_tty();
    if o.set_passphrase && (listing || !io::stdin().is_terminal()) {
        return fail("--set-passphrase needs a terminal");
    }
    let launcher = (!o.app)
        .then(|| {
            let exe = std::env::current_exe().ok();
            let path = std::env::var_os("PATH");
            engine::launcher(exe.as_deref(), path.as_deref())
        })
        .flatten();
    // The engine started here, if one had to be: dropped, and so stopped, last.
    let mut own = None;
    let found = if o.app {
        ControlClient::find_keeper(crate::real_env, &home)
    } else {
        engine::connect(crate::real_env, &home, launcher.as_ref(), listing).map(
            |(client, engine)| {
                own = engine;
                client
            },
        )
    };
    let mut client = match found {
        Ok(c) => c,
        Err(m) => return fail(&m),
    };
    // The engine's passphrase is set from here: at first run, or when asked to.
    let first = !o.app && !listing && io::stdin().is_terminal() && !client.passphrase_set();
    if first || o.set_passphrase {
        let Some(engine) = launcher.as_ref() else {
            return fail("the engine program `aive` was not found, so no passphrase can be set");
        };
        let set = match o.set_passphrase {
            true => Ok(true),
            false => unlock::wanted(&mut io::stdin().lock()),
        }
        .and_then(|yes| match yes {
            true => unlock::set(engine),
            false => Ok(false),
        });
        match set {
            Ok(true) => {}
            Ok(false) if o.set_passphrase => return fail("the passphrase was not set"),
            Ok(false) => eprintln!("aive-cli: no passphrase set; you can look, and `aive-cli --set-passphrase` sets one"),
            Err(e) => return fail(&format!("cannot set the passphrase: {e}")),
        }
    }
    // The keeper's own actions, and the engine's desk, open only with the passphrase,
    // typed here. A listing of the app asks for nothing that needs it.
    let mut keeper = false;
    if (!listing || !o.app) && io::stdin().is_terminal() && client.passphrase_set() {
        match unlock::ask(&mut client) {
            Ok(Some(opened)) => keeper = opened,
            Ok(None) => return exit::OK,
            Err(e) => return fail(&format!("cannot read the passphrase: {e}")),
        }
    }
    // Only the headless engine has a desk to hold; the app's own screen answers there.
    let desk = !o.app && keeper;
    if !o.app && !keeper {
        eprintln!("aive-cli: without the terminal passphrase, what waits at the desk is not shown");
    }
    // Approvals go only down the line to an engine started here, with the key the passphrase made.
    let line = match (own.as_mut(), client.desk_key()) {
        (Some(engine), Some(key)) if keeper && !listing => engine.line(key.to_owned()),
        _ => None,
    };
    let approver = line.is_some();
    let key = client.desk_key().map(str::to_owned);
    let (mut asks, mut answers) = match link::spawn(client, line) {
        Ok(v) => v,
        Err(m) => return fail(&m),
    };
    if listing {
        return match plain(&asks, &answers, &mut io::stdout(), desk) {
            Ok(()) => exit::OK,
            Err(m) if o.app => fail(&format!(
                "{m} Without `--app`, aive-cli runs its own engine."
            )),
            Err(m) => fail(&m),
        };
    }
    term::install_panic_hook(Arc::new(term::restore_real_terminal));
    let mut guard = match TerminalGuard::new(CrosstermBackend) {
        Ok(g) => g,
        Err(e) => {
            term::restore_real_terminal();
            return fail(&format!("cannot enter terminal mode: {e}"));
        }
    };
    let mut app = Live::new(desk, guard.backend().size(), o.cell_aspect);
    app.keeper = keeper;
    app.owned = own.is_some();
    app.approver = approver;
    let mut renderer = Renderer::new(RenderConfig::default().with_cell_aspect(o.cell_aspect));
    let mode = color_mode(output_depth(o, profile, true));
    let started = Instant::now();
    let mut now = move || started.elapsed().as_millis() as u64;
    let result = loop {
        let ran = drive(
            guard.backend(),
            &mut app,
            (&asks, &answers),
            (&mut renderer, mode, o.cell_aspect),
            &mut now,
        );
        if ran.is_err() || !app.restart {
            break ran;
        }
        // Only an engine started here is ever started again.
        let Some(engine) = launcher.as_ref() else {
            break ran;
        };
        drop(own.take());
        match again(engine, &home, key.as_deref()) {
            Ok((engine, sent, received)) => {
                app.owned = engine.is_some();
                app.approver = engine.is_some() && key.is_some();
                own = engine;
                (asks, answers) = (sent, received);
                app.restarted();
            }
            Err(why) => break Err(io::Error::other(why)),
        }
    };
    let _ = guard.restore();
    if let Some(bye) = app.farewell() {
        if asks.send(bye).is_ok() {
            while let Ok(a) = answers.recv_timeout(FAREWELL) {
                if a.tag == Tag::Farewell {
                    break;
                }
            }
        }
    }
    if own.is_some() {
        eprintln!("aive-cli: stopping the engine...");
    }
    drop(own);
    match result {
        Ok(()) => exit::OK,
        Err(e) => fail(&e.to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::{Input, Key};
    use crate::term::FakeBackend;
    use serde_json::json;
    use std::sync::mpsc::channel;

    #[test]
    fn the_loop_draws_asks_and_quits() {
        let mut fake = FakeBackend {
            size: (80, 24),
            ..FakeBackend::default()
        };
        fake.queue.push_back(Input::Key(Key::Char('2')));
        fake.quit_after_polls = 6;
        let (asks, sent) = channel();
        let (back, answers) = channel();
        back.send(Answer {
            tag: Tag::Hives,
            result: Ok(json!([{"id": "h", "name": "Site"}])),
        })
        .unwrap();
        let mut app = Live::new(false, (80, 24), 2.0);
        let mut clock = 0;
        let mut now = || {
            clock += 10;
            clock
        };
        drive(
            &mut fake,
            &mut app,
            (&asks, &answers),
            (
                &mut Renderer::new(RenderConfig::default()),
                ColorMode::Mono,
                2.0,
            ),
            &mut now,
        )
        .unwrap();
        assert!(app.quit);
        let paths: Vec<String> = sent.try_iter().map(|a: Ask| a.path).collect();
        assert!(paths.iter().any(|p| p == "/hives"), "{paths:?}");
        assert!(String::from_utf8_lossy(&fake.written).contains("Site"));
    }

    #[test]
    fn the_plain_listing_has_no_escapes() {
        let (asks, _sent) = channel();
        let (back, answers) = channel();
        for (tag, result) in [
            (Tag::Hives, json!([{"id": "h", "name": "a\u{1b}b"}])),
            (Tag::Swarms, json!([])),
            (Tag::Approvals, json!({})),
        ] {
            back.send(Answer {
                tag,
                result: Ok(result),
            })
            .unwrap();
        }
        let mut out = Vec::new();
        plain(&asks, &answers, &mut out, false).unwrap();
        let text = String::from_utf8(out).unwrap();
        assert!(text.contains("Hives") && text.contains("a b"));
        assert!(!text.contains('\u{1b}'));
    }
}
