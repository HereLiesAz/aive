# aive-cli

The native, in-process terminal front end for The Aive swarm. Pure Rust,
`#![forbid(unsafe_code)]`, no ncurses, no OpenSSL, no JNI. It shows the
simulation, and `aive-cli mcp` serves a running app to an MCP client
(`docs/MCP.md`). The `aive` command that works with real workflows is the
Kotlin CLI (`docs/CLI.md`).

~~~sh
aive-cli                                   # run hygiene_cascade interactively
aive-cli --scenario hygiene_cascade --seed 424242 --record run.aive-replay.jsonl
aive-cli --replay run.aive-replay.jsonl --verify --headless
aive-cli --replay run.aive-replay.jsonl --from-tick 116
aive-cli --replay run.aive-replay.jsonl --from-tick 80 --fork other.jsonl --rule trust_floor=0.7
aive-cli mcp                               # MCP over stdin and stdout, for a client that starts it
aive-cli --help
~~~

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

Keys: `h j k l`/arrows orbit, `+ -`/scroll zoom, `Tab` focus (flagged and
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
  reads the lines and writes the replies. The simulation view starts no agent.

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
