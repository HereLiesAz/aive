# aive-cli

The native, in-process terminal front end for The Aive swarm. Pure Rust,
`#![forbid(unsafe_code)]`, no ncurses, no OpenSSL, no JNI. It shows your hives
and swarms and runs them with nothing else running: the engine is the one in the
same package (`aive`, `docs/CLI.md`), which `aive-cli` starts and stops itself.
It can attach to the desktop app instead, plays a simulation, and
`aive-cli mcp` serves the desktop app to an MCP client (`docs/MCP.md`).

~~~sh
aive-cli                                   # your hives and swarms; starts the engine
aive-cli --app                             # the desktop app's, with its control API on
aive-cli --set-passphrase                  # change the terminal passphrase, then go on
aive-cli --headless                        # hives, swarms and what waits, once
aive-cli --scenario hygiene_cascade        # the simulation
aive-cli --scenario hygiene_cascade --seed 424242 --record run.aive-replay.jsonl
aive-cli --replay run.aive-replay.jsonl --verify --headless
aive-cli --replay run.aive-replay.jsonl --from-tick 116
aive-cli --replay run.aive-replay.jsonl --from-tick 80 --fork other.jsonl --rule trust_floor=0.7
aive-cli mcp                               # MCP over stdin and stdout, for a client that starts it
aive-cli --help
~~~

## Your swarms

With no simulation option (`--scenario`, `--seed`, `--record`, `--replay`),
`aive-cli` works with the headless engine over its control API on this computer
(`docs/MCP.md`).

- **An engine already running** (`aive serve`, found as `aive desk` finds it) is
  attached to and left running.
- **Otherwise one is started:** the package `aive-cli` is in (its own Java), else
  `aive` beside it, else `aive` on `PATH`. It is stopped when `aive-cli` leaves,
  and stops by itself if `aive-cli` is killed or the terminal closes. Swarms at
  work or waiting stop with it and go on at the next start, so `q` asks first;
  saved schedules run only while it is up. To keep them going without a screen,
  run `aive serve` (as a service, say) and open `aive-cli` on it.
- A second `aive-cli` attaches to the first one's engine, and loses it when the
  first leaves.
- **A listing** (`--headless`, or output into a pipe) that has to start an engine
  starts one that only reads: no swarm is resumed and nothing is scheduled.

`--app` attaches to the desktop app instead (turn **Settings → Advanced →
Control API** on) and starts nothing.

| Key | Screen | There |
|---|---|---|
| `1` | World | The swarm still going (or the one you opened), a creature per step, joined by what waits on what. `h j k l` orbit, `+ -` zoom, `Tab` or a click picks a creature. |
| `2` | Hives | `s` starts one with what you type, `S` with text files or a repository too. `n` makes one, `d` has the queen draft one (nothing is saved until you send it), `e` renames it, `D` deletes it. `Enter` opens it: its creatures, with `a` add, `e` change, `D` remove. |
| `3` | Swarms | `Enter` opens one: its steps (attempt, Source, tokens), what they left and said, its events. `x` stops it, after a `y`. On the open one, `p` pauses or resumes, `g` or `b` judges it good or poor once it has ended, and `a` answers what a creature asks. `m` lists what it remembers (`Enter` reads one, `/` searches, `n` adds one, `m` reads more, `Esc` back); `t` trains a role from it. |
| `4` | Creatures | Under the chosen one: what it does, its instructions, and why its Source is failing. `Enter` sets the Source it uses. |
| `5` | Waiting | What asks for you. `Enter` reads it in full, `j k` or `Space` scroll, and `y` works only once all of it has been drawn. A creature waiting for approval is approved by `y` (on an engine `aive-cli` started, with your passphrase). What another program asks of the engine is allowed by `y` (only if all of it can be drawn) or declined by `n`. |
| `6` | More | Proposals, schedules, packages, repositories, local agents and settings, to look at. `/` searches the Store; `Enter` on a repository reads how it stands. Desk sessions too, where it holds the desk; `D` removes one. `o` switches a schedule, `n` runs it now; `e` changes a spend cap or a Source's model; `c` checks an MCP server, `D` removes it; `o` switches compute sharing. Each Source too: `o` switches it, `e` keeps a key for it (typed hidden), `D` forgets the key; `e` and `D` on the GitHub and GitLab token rows. |

`j k`/arrows move, `[` `]` scroll what is under a list, `Esc` closes, `r` reads
again, `q` quits. The screen is read
again every two seconds (Sources only when you open Creatures or press `r`, and
More only when you open it or press `r`).

In a form, up/down or `Tab` picks a field, left/right a choice, `Space` ticks,
`Enter` sends and `Esc` leaves. A refused form comes back as you filled it in,
once the keys are free. Anything taken away is asked first, and a `y` typed
before the question was drawn counts for nothing. A new or drafted hive gets the
queen, without whom it cannot start.

`S`, `p`, `g`, `b`, `a`, `m`, `t`, `:` and the More screen's `e`, `o`, `n`, `c` are yours alone: they
need your terminal passphrase. While none is set, `aive-cli` offers to set one
as it starts, and `aive-cli --set-passphrase` changes it (with `--app`, it is set
in the app under This device, Control API). `aive-cli` asks for it when it
starts; Enter on nothing only looks. The key it makes from it is never given to
connected agents and is kept nowhere. `aive serve` keeps its own scores and
memory; the spend caps, each Source's model and the MCP servers are the app's
too. A question the app draws as a form is answered in the app. What training
produced is adopted by approving its offer step. A cap raised or cleared does not
lift a stop already made.

**Menus.** With the engine started here and your passphrase typed, `:` opens
what can be done. On a chosen swarm: read it, its creatures, what is still
missing, continue it with a new goal, export its project, archive it. On a
creature: read everything it was asked and left, say something to it, retry or
stop one that gave up, reject its plan, rewind to it, run again from it (as it
was, with a new objective, or from an output you type), hold or release its
output. Elsewhere: start from a bare goal (the reviewed plan comes back for your
yes), list swarms, decide the queen's suggestions, bring in a project file. What
needs a yes is shown in full first.

**Devices.** On the More screen, with the engine started here: on "Remote", `o`
lets a paired app reach this engine through the relay, or stops it, and `n` makes
a new code; the code is in the pane under the list. On "Pool", `e` joins a compute
pool or changes it and `D` leaves; `e` on "pair a device" takes its node id and
code, and `D` on a paired device unpairs it. The engine takes these up when it
next starts.

**MCP.** On the More screen, with the engine started here: `e` on "add a server"
adds one (an address, with a token typed hidden, or a command), `o` lets one run
unasked or stops it, `c` checks it and `D` removes it. A call to a server you have
not allowed shows on Waiting as "Tool asks": `y` for that swarm, `a` from now on,
`n` to refuse, once you have seen all of it.

A draft can take minutes; the rest of the screen carries on meanwhile. It waits
for `d` and survives `Esc`. It lists every creature with its role, what it does,
what it waits on and whether it asks you first; a creature drafted with a role
that cannot be used here needs another picked.

What the app keeps to itself it refuses here too: hives it shipped or installed,
roles that run scripts or change repositories, and removing a human approval. A
field the app cut short or masked a key in is shown, not edited.
A cell holds one narrow left-to-right character; others (emoji, CJK, right-to-left
scripts) show as `?`.

A swarm started here is treated as started by a program: steps that change
things wait for your approval.

**Keys and Sources.** No key in the environment is needed: on the More screen a
key typed in `aive-cli` is kept in this computer's protected store (macOS
Keychain, the Secret Service, Windows DPAPI), the one the app uses, so a key
saved in either is used by both; one in the environment wins. The engine takes up
the change by starting again, at once if no swarm is unfinished, otherwise the
next time. Where the computer has no protected store (a server without a Secret
Service), keys come from the environment. Like approving, this needs the engine
`aive-cli` started and your passphrase.

**Approving** works on an engine `aive-cli` started, after your passphrase: it
goes down that engine's input, never over the API, and covers creatures waiting
in a live swarm. Where `aive-cli` only attached to an engine, use `aive desk` or
that engine's terminal; a step waiting inside a nested workflow, and everything
under `--app`, is decided in the app. Installing agents and secrets are not here
(`aive` and the app do them). While
`aive-cli` is open on the headless engine with your passphrase, it holds the
keeper desk, and lets go on leaving.

## Fork

`--fork` branches a recording at `--from-tick` into a new file, replaying the same
inputs under the `--rule` values given, and prints the first tick where the two
differ. The new file plays from its branch tick, and verifies with the same
`--rule` flags. Rules are named in `--help`.

## Exit codes

| Code | Meaning |
|---|---|
| 0 | success |
| 1 | runtime or I/O failure (cannot open a file, cannot enter terminal mode) |
| 2 | usage error, or a malformed replay file |
| 3 | `--verify` (or `--from-tick`) found a divergent tick; it is printed |

## Behaviour

- **TTY:** raw mode, alternate screen, hidden cursor and mouse capture, all
  undone by a `Drop` guard and by a panic hook (also from other threads).
- **Not a TTY, or `--headless`:** no escapes at all. One `progress tick=… hash=…`
  line every 20 ticks and a final plain-text frame.
- **Colour:** `NO_COLOR` wins, then `COLORTERM=truecolor|24bit`, then `TERM`
  (`*256color`, `dumb`). `--no-color` forces none.
- **Loop:** drains every queued event before rendering; resizes settle after
  50 ms (trailing edge) and buffers only grow; a press becomes a drag at a
  Manhattan distance of 2 cells (horizontal motion scaled by `1/--cell-aspect`,
  0.5 for the usual 2:1 cell); a tap picks the nearest node.
- **Pacing:** desktop 60 fps active / 20 idle; Termux (`TERMUX_VERSION`) 24 / 10.
  `--fps` overrides the active rate. At most 5 sim ticks per frame, so a stall
  never bursts. `AIVE_THREADS` caps workers, and frames under 4800 cells stay
  single-threaded.
- **Temp files:** `$TMPDIR`, then `$PREFIX/tmp`, then the working directory.
  Never a hardcoded `/tmp`.

Simulation keys: `h j k l`/arrows orbit, `+ -`/scroll zoom, `Tab` focus (flagged and
culling first), `1`-`4` isolate a layer, `Space` pause the sim (orbit keeps
working), `[` `]` scrub back or on by one checkpoint (40 ticks), `?` help, `q`/`Esc`/`Ctrl-C` quit.

## Built on

- Rendering and the ANSI diff writer are `aive-ascii`'s (`Renderer`,
  `FrameBuffer`, `DiffWriter`, `ColorMode`), with its `parallel` feature on
  (`AIVE_THREADS` caps workers). `src/render.rs` is only glue: orbit view,
  picking projection, selection/focus markers, status line and help overlay.
- The simulation is `aive-core`'s: `src/sim.rs` steps `State` from the seeded
  `hygiene_cascade` generator (or a recorded replay) and writes the same
  `.aive-replay.jsonl` that `aive_core::replay` reads, with checkpoints every
  40 ticks. `--verify` and `--from-tick` call `aive_core::replay::{verify, rewind}`.
- `mcp` is `aive-runtime`'s `McpServer` over the app's control API: `src/mcp.rs`
  reads the lines and writes the replies.
- `src/live/` is the client of that API, through `aive-runtime`'s
  `ControlClient`: `app.rs` (state, keys, what to read), `edit.rs` (making and
  changing hives and creatures), `engine.rs` (finding, starting and stopping the
  engine), `form.rs` (fields and the request they make),
  `more.rs` (the More screen), `keeper.rs` (what needs the second key),
  `recall.rs` (a swarm's memories and training), `link.rs` (requests on their own threads),
  `screen.rs` (drawing; everything the app sends is stripped of control
  characters), `world.rs` (a swarm laid out as a picture).

## Termux build notes

~~~sh
pkg install rust          # provides cargo and rustc
cd rust
cargo build --release -p aive-cli
./target/release/aive-cli --help
~~~

- Nothing needs OpenSSL or ncurses.
- Termux has no `/tmp`; `TMPDIR` and `PREFIX` are honoured instead.
- Use `AIVE_THREADS=2` on thermally limited phones. The profile defaults
  (24/10 fps, single thread under 4800 cells) already keep the CPU low.
- `aive-cli --print-profile` shows what was detected.
