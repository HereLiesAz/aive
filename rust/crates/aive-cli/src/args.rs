//! Command-line parsing and exit codes.

use aive_core::Rules;

/// Process exit codes.
pub mod exit {
    /// Success.
    pub const OK: i32 = 0;
    /// Runtime or I/O failure.
    pub const FAILURE: i32 = 1;
    /// Usage error or malformed replay file.
    pub const USAGE: i32 = 2;
    /// Replay verification found a divergent tick.
    pub const DIVERGED: i32 = 3;
}

/// Parsed options.
#[derive(Clone, Debug, PartialEq)]
pub struct Options {
    /// Scenario name (`hygiene_cascade`).
    pub scenario: String,
    /// PRNG seed.
    pub seed: u64,
    /// Replay journal to write.
    pub record: Option<String>,
    /// Replay journal to read.
    pub replay: Option<String>,
    /// Verify the replay and exit.
    pub verify: bool,
    /// No TTY, no sleeping.
    pub headless: bool,
    /// Fast-forward to this tick.
    pub from_tick: Option<u64>,
    /// Disable colour.
    pub no_color: bool,
    /// Active fps override.
    pub fps: Option<u32>,
    /// Cell height/width ratio.
    pub cell_aspect: f32,
    /// Print the resolved profile and exit.
    pub print_profile: bool,
    /// The simulation's rules, as changed by `--rule`.
    pub rules: Rules,
    /// Replay journal to branch the replay into.
    pub fork: Option<String>,
    /// Attach to the desktop app instead of running the engine.
    pub app: bool,
    /// Set or change the terminal passphrase, then go on.
    pub set_passphrase: bool,
}

impl Default for Options {
    fn default() -> Self {
        Self {
            scenario: "hygiene_cascade".into(),
            seed: 424_242,
            record: None,
            replay: None,
            verify: false,
            headless: false,
            from_tick: None,
            no_color: false,
            fps: None,
            cell_aspect: 2.0,
            print_profile: false,
            rules: Rules::default(),
            fork: None,
            app: false,
            set_passphrase: false,
        }
    }
}

/// What the command line asks for.
#[derive(Clone, Debug, PartialEq)]
pub enum Command {
    /// Run the simulation with options.
    Run(Options),
    /// Show the running app.
    Live(Options),
    /// Serve MCP over standard input and output.
    Mcp,
    /// Print help.
    Help,
    /// Print version.
    Version,
}

/// Help text.
pub const HELP: &str = "\
aive-cli - native terminal front end for The Aive swarm

USAGE:
  aive-cli [--app | --set-passphrase]
                      your hives and swarms. Nothing else need be running: the
                      engine is started here and stopped on leaving
  aive-cli [--scenario NAME] [--seed N] [--record FILE]   the simulation
  aive-cli --replay FILE [--verify] [--headless] [--from-tick N]
  aive-cli --replay FILE --from-tick N --fork NEW [--rule NAME=VALUE]...
  aive-cli mcp       serve The Aive on this computer to an MCP client, over
                     standard input and output (docs/MCP.md)

OPTIONS:
  --app              with no simulation option: attach to the desktop app
                     (with its control API on) and start no engine
  --set-passphrase   set or change the terminal passphrase first (offered by
                     itself while none is set)
  --scenario NAME    synthetic scenario (default: hygiene_cascade)
  --seed N           PRNG seed (default: 424242)
  --record FILE      write an .aive-replay.jsonl journal while running
  --replay FILE      play back a journal
  --verify           with --replay: check every tick hash, no UI
  --headless         never touch the terminal; no frame-rate sleeps
  --from-tick N      with --replay: restore nearest checkpoint, fast-forward
                     to tick N, then open the interactive view
  --fork NEW         with --from-tick: branch the replay there into NEW
  --rule NAME=VALUE  change a simulation rule (repeatable): trust_floor,
                     cycle_flux_min, spawn_ticks, flux_ramp_per_sec,
                     wave_speed, wave_start_radius, node_radius,
                     cycle_echo_per_tick, resonance_drain_per_tick. A file made
                     with --rule verifies and plays with the same --rule
  --no-color         disable colour (also honours NO_COLOR)
  --fps N            active frame rate (default 60 desktop / 24 Termux)
  --cell-aspect F    terminal cell height/width ratio (default 2.0)
  --print-profile    print the resolved runtime profile and exit
  -h, --help         this text
  -V, --version      version

KEYS (your swarms):
  1-5                World, Hives, Swarms, Creatures, Waiting
  j k / arrows       move; Enter opens; Esc closes
  s                  start the chosen hive (type what it should do)
  x                  stop the chosen swarm (asks first)
  [ ]                scroll what is under a list
  Enter, then y n    read a waiting request, then answer it
  r                  read again      q / Ctrl-C   quit

KEYS (simulation):
  h j k l / arrows   orbit          + - / scroll   zoom
  Tab                cycle focus (flagged and culling first)
  1-4                isolate layer (nodes, edges, pulses, hygiene); again = all
  Space              pause the sim clock (orbit continues)
  [ ]                scrub back or on by one checkpoint
  ?                  help overlay      q / Esc / Ctrl-C   quit

ENVIRONMENT:
  NO_COLOR, COLORTERM, TERM   colour depth
  TERMUX_VERSION              Termux profile (24/10 fps)
  AIVE_THREADS                worker thread cap (single-thread below 4800 cells)
  TMPDIR, PREFIX              temp dir (TMPDIR, then $PREFIX/tmp, then cwd)
  AIVE_CONTROL_URL, AIVE_CONTROL_TOKEN_FILE, AIVE_CONTROL_TOKEN
                              --app: where the app is, when not found by itself
  AIVE_HEADLESS_HOME, AIVE_HEADLESS_CONTROL_URL, AIVE_HEADLESS_TOKEN_FILE,
  AIVE_HEADLESS_DESK_CHECK_FILE
                              where the engine keeps its state and answers
  (your terminal passphrase is asked for, never read from the environment)

EXIT CODES:
  0  success
  1  runtime or I/O failure
  2  usage error or malformed replay file
  3  replay verification found a divergent tick (printed)
";

fn value<'a>(args: &'a [String], i: &mut usize, flag: &str) -> Result<&'a str, String> {
    *i += 1;
    args.get(*i)
        .map(String::as_str)
        .ok_or_else(|| format!("{flag} needs a value"))
}

/// Applies one `--rule name=value`.
fn set_rule(rules: &mut Rules, text: &str) -> Result<(), String> {
    let (name, value) = text
        .split_once('=')
        .ok_or_else(|| "--rule is NAME=VALUE".to_string())?;
    let bad = || format!("--rule {name}: `{value}` is not a usable value");
    let real = || value.parse::<f32>().ok().filter(|v| v.is_finite());
    match name {
        "trust_floor" => rules.trust_floor = real().ok_or_else(bad)?,
        "cycle_flux_min" => rules.cycle_flux_min = real().ok_or_else(bad)?,
        "spawn_ticks" => rules.spawn_ticks = value.parse().map_err(|_| bad())?,
        "flux_ramp_per_sec" => rules.flux_ramp_per_sec = real().ok_or_else(bad)?,
        "wave_speed" => rules.wave_speed = real().ok_or_else(bad)?,
        "wave_start_radius" => rules.wave_start_radius = real().ok_or_else(bad)?,
        "node_radius" => rules.node_radius = real().ok_or_else(bad)?,
        "cycle_echo_per_tick" => rules.cycle_echo_per_tick = value.parse().map_err(|_| bad())?,
        "resonance_drain_per_tick" => {
            rules.resonance_drain_per_tick = value.parse().map_err(|_| bad())?;
        }
        other => return Err(format!("unknown rule: {other}")),
    }
    Ok(())
}

/// Parses arguments (without the program name).
pub fn parse(args: &[String]) -> Result<Command, String> {
    if args.first().is_some_and(|a| a == "mcp") {
        return match args.get(1).map(String::as_str) {
            None => Ok(Command::Mcp),
            Some("-h" | "--help") => Ok(Command::Help),
            Some(other) => Err(format!("mcp takes no options (found {other})")),
        };
    }
    let mut o = Options::default();
    let mut simulation = false;
    let mut i = 0;
    while i < args.len() {
        let a = args[i].as_str();
        simulation |= matches!(
            a,
            "--scenario"
                | "--seed"
                | "--record"
                | "--replay"
                | "--rule"
                | "--fork"
                | "--from-tick"
                | "--verify"
                | "--print-profile"
        );
        match a {
            "-h" | "--help" => return Ok(Command::Help),
            "-V" | "--version" => return Ok(Command::Version),
            "--scenario" => o.scenario = value(args, &mut i, a)?.to_string(),
            "--seed" => {
                o.seed = value(args, &mut i, a)?
                    .parse()
                    .map_err(|_| "--seed must be an unsigned integer".to_string())?;
            }
            "--record" => o.record = Some(value(args, &mut i, a)?.to_string()),
            "--replay" => o.replay = Some(value(args, &mut i, a)?.to_string()),
            "--verify" => o.verify = true,
            "--app" => o.app = true,
            "--set-passphrase" => o.set_passphrase = true,
            "--headless" => o.headless = true,
            "--from-tick" => {
                o.from_tick = Some(
                    value(args, &mut i, a)?
                        .parse()
                        .map_err(|_| "--from-tick must be an unsigned integer".to_string())?,
                );
            }
            "--fork" => o.fork = Some(value(args, &mut i, a)?.to_string()),
            "--rule" => set_rule(&mut o.rules, value(args, &mut i, a)?)?,
            "--no-color" => o.no_color = true,
            "--print-profile" => o.print_profile = true,
            "--fps" => {
                let n: u32 = value(args, &mut i, a)?
                    .parse()
                    .map_err(|_| "--fps must be an integer".to_string())?;
                if !(1..=240).contains(&n) {
                    return Err("--fps must be between 1 and 240".into());
                }
                o.fps = Some(n);
            }
            "--cell-aspect" => {
                let f: f32 = value(args, &mut i, a)?
                    .parse()
                    .map_err(|_| "--cell-aspect must be a number".to_string())?;
                if !(0.25..=8.0).contains(&f) {
                    return Err("--cell-aspect must be between 0.25 and 8".into());
                }
                o.cell_aspect = f;
            }
            other => return Err(format!("unknown argument: {other}")),
        }
        i += 1;
    }
    if o.verify && o.replay.is_none() {
        return Err("--verify requires --replay".into());
    }
    if o.from_tick.is_some() && o.replay.is_none() {
        return Err("--from-tick requires --replay".into());
    }
    if o.replay.is_some() && o.record.is_some() {
        return Err("--record cannot be combined with --replay".into());
    }
    if o.fork.is_some() && o.from_tick.is_none() {
        return Err("--fork requires --replay and --from-tick".into());
    }
    if o.verify && o.from_tick.is_some() {
        return Err("--verify cannot be combined with --from-tick".into());
    }
    if simulation && (o.app || o.set_passphrase) {
        return Err("--app and --set-passphrase do not go with the simulation".into());
    }
    if o.app && o.set_passphrase {
        return Err("the desktop app sets its own passphrase (This device, Control API)".into());
    }
    Ok(if simulation {
        Command::Run(o)
    } else {
        Command::Live(o)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn p(s: &str) -> Result<Command, String> {
        let v: Vec<String> = s.split_whitespace().map(String::from).collect();
        parse(&v)
    }

    #[test]
    fn defaults() {
        assert_eq!(p("").unwrap(), Command::Live(Options::default()));
        let Command::Live(o) = p("--app --headless").unwrap() else {
            panic!()
        };
        assert!(o.app && o.headless);
        assert!(p("--app --seed 1").is_err());
        assert!(p("--app --set-passphrase").is_err());
    }

    #[test]
    fn record_flags() {
        let Command::Run(o) = p("--scenario hygiene_cascade --seed 7 --record r.jsonl").unwrap()
        else {
            panic!()
        };
        assert_eq!(o.seed, 7);
        assert_eq!(o.record.as_deref(), Some("r.jsonl"));
    }

    #[test]
    fn replay_flags() {
        let Command::Run(o) = p("--replay r --verify --headless").unwrap() else {
            panic!()
        };
        assert!(o.verify && o.headless);
        let Command::Run(o) = p("--replay r --from-tick 116 --no-color --fps 30").unwrap() else {
            panic!()
        };
        assert_eq!(
            (o.from_tick, o.fps, o.no_color),
            (Some(116), Some(30), true)
        );
    }

    #[test]
    fn errors() {
        assert!(p("--verify").is_err());
        assert!(p("--from-tick 3").is_err());
        assert!(p("--seed x").is_err());
        assert!(p("--fps 0").is_err());
        assert!(p("--seed").is_err());
        assert!(p("--bogus").is_err());
        assert!(p("--replay a --record b").is_err());
        assert!(p("--replay a --verify --from-tick 1").is_err());
        assert!(p("--cell-aspect 100").is_err());
    }

    #[test]
    fn fork_and_rules() {
        let Command::Run(o) =
            p("--replay r --from-tick 80 --fork f --rule trust_floor=0.7 --rule spawn_ticks=4")
                .unwrap()
        else {
            panic!()
        };
        assert_eq!(o.fork.as_deref(), Some("f"));
        assert_eq!((o.rules.trust_floor, o.rules.spawn_ticks), (0.7, 4));
        assert!(p("--replay r --fork f").is_err());
        assert!(p("--rule bogus=1").is_err());
        assert!(p("--rule trust_floor").is_err());
        assert!(p("--rule trust_floor=nan").is_err());
    }

    #[test]
    fn mcp_stands_alone() {
        assert_eq!(p("mcp").unwrap(), Command::Mcp);
        assert_eq!(p("mcp --help").unwrap(), Command::Help);
        assert!(p("mcp --seed 1").is_err());
        assert!(p("--seed 1 mcp").is_err());
    }

    #[test]
    fn help_and_version() {
        assert_eq!(p("--help").unwrap(), Command::Help);
        assert_eq!(p("-V").unwrap(), Command::Version);
        assert!(HELP.contains("EXIT CODES"));
    }
}
