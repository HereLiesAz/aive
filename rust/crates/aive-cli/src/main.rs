//! `aive-cli`: the native terminal front end for The Aive swarm.
#![forbid(unsafe_code)]
#![allow(unreachable_pub)] // binary crate: modules are internal

mod app;
mod args;
mod input;
mod live;
mod mcp;
mod profile;
mod render;
mod runner;
mod sim;
mod term;

use args::{exit, Command};
use profile::Profile;
use std::io::Write;
use std::sync::Arc;
use std::time::Instant;

fn real_env(k: &str) -> Option<String> {
    std::env::var(k).ok()
}

fn main() {
    let argv: Vec<String> = std::env::args().skip(1).collect();
    std::process::exit(real_main(&argv));
}

fn real_main(argv: &[String]) -> i32 {
    let o = match args::parse(argv) {
        Ok(Command::Help) => {
            print!("{}", args::HELP);
            return exit::OK;
        }
        Ok(Command::Version) => {
            println!("aive-cli {}", env!("CARGO_PKG_VERSION"));
            return exit::OK;
        }
        Ok(Command::Mcp) => {
            return match mcp::serve(std::io::stdin().lock(), std::io::stdout().lock()) {
                Ok(()) => exit::OK,
                Err(m) => {
                    eprintln!("aive-cli: {m}");
                    exit::FAILURE
                }
            };
        }
        Ok(Command::Live(o)) => {
            return live::run(&o, &Profile::detect(&real_env));
        }
        Ok(Command::Run(o)) => o,
        Err(m) => {
            eprintln!("aive-cli: {m}\ntry `aive-cli --help`");
            return exit::USAGE;
        }
    };
    let profile = Profile::detect(&real_env);
    let (mut out, mut err) = (std::io::stdout(), std::io::stderr());
    if o.print_profile {
        let avail = std::thread::available_parallelism().map_or(1, usize::from);
        let _ = writeln!(out, "{profile:#?}");
        let _ = writeln!(
            out,
            "threads(80x24)={} threads(200x60)={}",
            profile.threads_for(80 * 24, avail),
            profile.threads_for(200 * 60, avail)
        );
        return exit::OK;
    }
    if o.verify {
        let path = o.replay.as_deref().unwrap_or_default();
        return runner::run_verify(path, &o.rules, &mut out, &mut err);
    }
    if o.fork.is_some() {
        return runner::run_fork(&o, &mut out, &mut err);
    }
    let tty = term::is_tty();
    let start = o.from_tick.unwrap_or(0);
    if o.headless || !tty {
        return runner::run_plain(&o, start, &mut out, &mut err);
    }
    interactive(&o, &profile)
}

fn interactive(o: &args::Options, profile: &Profile) -> i32 {
    let (mut session, start, cfg) = match runner::prepare(o) {
        Ok(v) => v,
        Err((code, m)) => {
            eprintln!("aive-cli: {m}");
            return code;
        }
    };
    term::install_panic_hook(Arc::new(term::restore_real_terminal));
    let backend = term::CrosstermBackend;
    let mut guard = match term::TerminalGuard::new(backend) {
        Ok(g) => g,
        Err(e) => {
            term::restore_real_terminal();
            eprintln!("aive-cli: cannot enter terminal mode: {e}");
            return exit::FAILURE;
        }
    };
    let size = {
        use term::Backend;
        guard.backend().size()
    };
    let mut app = app::App::new(cfg, size, start);
    let lc = runner::LoopConfig {
        fps_active: o.fps.unwrap_or(profile.fps_active),
        fps_idle: profile.fps_idle.min(o.fps.unwrap_or(profile.fps_idle)),
        depth: runner::output_depth(o, profile, true),
        cell_aspect: o.cell_aspect,
    };
    let mut renderer = aive_ascii::Renderer::new(
        aive_ascii::RenderConfig::default().with_cell_aspect(o.cell_aspect),
    );
    let t0 = Instant::now();
    let mut now = move || t0.elapsed().as_millis() as u64;
    let result = runner::run_loop(
        guard.backend(),
        &mut session,
        &mut app,
        &mut renderer,
        &lc,
        &mut now,
    );
    let _ = guard.restore();
    drop(guard);
    let fin = session.finish();
    match (result, fin) {
        (Ok(()), Ok(())) => exit::OK,
        (Err(e), _) | (_, Err(e)) => {
            eprintln!("aive-cli: {e}");
            exit::FAILURE
        }
    }
}
