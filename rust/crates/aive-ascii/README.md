# aive-ascii

The 3D ASCII SDF shader engine (`docs/RUST-CENTRIC-BLUEPRINT.md` section 4,
`docs/FULL-UI-CLI.md` section 4). `#![forbid(unsafe_code)]`; depends only on
`aive-core`'s read-only `RenderSnapshot`. No tokio, HTTP, stdin or stdout, so a
frame is a pure function of `(snapshot, camera, layer, size)` and can be
snapshot-tested as UTF-8.

## Pipeline

| Stage | Module | What it does |
|---|---|---|
| Camera | `camera` | Orbit camera; screen units are cell widths, rows are `cell_aspect` tall, so a world circle is round. |
| Scene / LOD / bins | `scene` | Top 96 nodes, top 160 flux edges, older idle nodes collapse to spores; fixed-capacity per-tile `u16` lists (8x4 cells) in reused buffers. Thin strands are inflated to the width the cell grid needs to stay connected. |
| March | `march` | Smooth-min spheres, tapered capsules with a traveling sine pulse, analytic immunity shells, trig-lattice culling erosion plus Bayer 4x4 dithering; 28 steps (configurable 8..=64), distance-scaled eps, 4-tap tetrahedron normals, ambient + diffuse + Blinn-Phong + Fresnel rim into the ramp ` .,:;i1tfLCG08@`. |
| Edges | `edge` | `detect_edges` (depth + normal score, hysteresis, aspect-corrected Sobel) and `pick_directional_glyph` (+-20 / +-70 degree buckets). Filaments bypass Sobel with the projected capsule vector. |
| Cells | `frame`, `render` | `Cell{ch, fg_rgb, flags}` in a curr/prev `FrameBuffer`; `FrameBuffer::plain_text` for non-TTY dumps. |
| Output | `ansi` | `DiffWriter`: dirty-run merging, one `ESC[row;colH` per run, pen tracking, one reused `Vec<u8>`. `ColorMode::{TrueColor, Ansi256, Mono}` from the same cells (`ColorMode::detect` honours `NO_COLOR`/`COLORTERM`). |

```rust
let mut r = Renderer::new(RenderConfig::default());
let mut fb = FrameBuffer::new(100, 30);
let mut out = DiffWriter::new();
r.render(&snapshot, &Camera::default(), Layer::All, &mut fb);
let bytes: &[u8] = out.encode(&mut fb, ColorMode::TrueColor); // caller writes them
```

Layers: `All`, `Filaments`, `Waves`, `Culling` (CLI keys 1-4).

## Threads

`--features parallel` adds a dedicated rayon pool (default up to 3 workers;
`AIVE_THREADS` overrides, `RenderConfig::threads` wins over both). Frames of
4800 cells or fewer, and builds without the feature, march on the calling
thread. Parallel output is identical to serial. The single-threaded steady
state allocates nothing (`tests/alloc.rs`).

## Termux / Android notes

Pure Rust, no native dependencies (rayon is optional and pure Rust). Termux
terminals are narrow (often 40-60 columns) and cells are about 2.0-2.2 tall:
set `RenderConfig::with_cell_aspect`. Many Termux sessions advertise 256
colours only; use `ColorMode::detect`. Prefer `AIVE_THREADS=2` on phones.

## Tests

`cargo test -p aive-ascii` (also `--features parallel`). Golden frames live in
`tests/golden`; `AIVE_UPDATE_GOLDEN=1 cargo test -p aive-ascii` rewrites them.
Goldens depend on `f32::sin`/`cos` from the platform libm. The timing smoke test
is ignored: `cargo test -p aive-ascii --release --test perf -- --ignored --nocapture`.

Binned-versus-brute-force equality holds exactly (hit mask) only with a generous
step budget (`max_steps = 64`); at the default 28 steps about 0.3% of cells
differ on grazing silhouettes because the two paths take different step
sequences.
