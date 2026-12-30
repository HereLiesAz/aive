# Rust and Kotlin float parity: the tolerance rule

How far a Rust function's floats may sit from the Kotlin original's, and why. Every float parity test asserts this rule.

## What was measured

Kotlin's `sin(Float)` is `Math.sin(x.toDouble()).toFloat()`. Rust's `f32::sin` is not the same call, and the libraries differ underneath: HotSpot's `Math.sin` is an intrinsic, `StrictMath.sin` is fdlibm, Rust calls the platform's libm (glibc on Linux, bionic on Android; ART's `Math.sin` is also libm).

| Measurement | Result | How |
|---|---|---|
| JVM `Math.sin` against `StrictMath.sin`, 2,000,000 arguments in ±200 | 66,660 results differ (3.3%), by at most 1 ulp of `f64` | a one-off Java probe, JDK on the CI image |
| JVM `Math` against `StrictMath` through `substrateNoise` (`sin(seed * 999.0) * 43758.5453`, fractional part, as `f32`), 2,000,000 seeds | 41 differ (0.002%) | same probe |
| Rust `f64::sin`/`cos` against `StrictMath`, 3,000 arguments | never more than 1 ulp apart | `rust/crates/aive-core/tests/jvm_float_parity.rs` |
| Rust `substrate_noise` against `StrictMath`, 3,000 seeds | at least 99.9% bit-equal, none further apart than 1e-6 | same test |

The fixture the Rust test reads is `rust/crates/aive-core/tests/data/jvm_trig_fixture.txt`, checked and written by `RustFixtureTest` (desktop tests) from `StrictMath` (the same on every JVM, so the fixture does not depend on the machine that made it).

Two more fixtures cover the other Kotlin numbers the mesh depends on. `tests/kotlin_random.rs` checks `KotlinRandom` (Kotlin's `Random(seed)`) against the first four `nextFloat()` of five seeds printed by `kotlin-stdlib` 2.4.21: bit-equal. `tests/data/jvm_hypha_fixture.txt` (from the app's own `spatialHyphaPoints`, by the same test) holds 400 strands, some degenerate; `hypha_points` agrees with every point within the tolerance below.

## The rule

1. **Bit-for-bit equality with the JVM is not a goal, and could not be one**: the JVM does not agree with itself (`Math` against `StrictMath`).
2. **`f64` `sin`/`cos` agree to 1 ulp.** The Rust test fails if any sample is further apart. `substrate_noise` uses them; the mesh builders use the `f32` functions ([de-Java](RUST-DE-JAVA.md#mesh-builders-f32-order-and-vectorisation)).
3. **A Rust function that replaces a Kotlin one does the `f32` arithmetic in the same order**, so every difference between them comes from the trigonometry, never from reassociation. (No fused multiply-add; the Rust build does not enable it and neither does the JVM.)
4. **The parity test compares a result to what Kotlin answered (a frozen fixture, or the Kotlin itself where it is still in the app) with a relative tolerance of `2e-5` (floor 1)** and requires the same shape (same number of vertices, same indices). A value 1 ulp of `f32` away is `1.2e-7`, so the tolerance is two orders of magnitude of slack and still catches any real mistake.
5. **Discrete decisions** (a threshold such as `substrateNoise(n) > .93`, `(at * 100f).toInt()`, a loop that ends when `at < span`) can flip when the noise rounds to the neighbouring `f32`. That is a rate of about `2e-5` a call, and a flip moves one bead or tuft, not the mesh. The parity tests use fixed seeds, so a test either passes or fails every time on a machine; a failure there is to be read, not retried: if it is one flipped decision, the fix is a different seed or a stated exception, never a looser tolerance.
6. **Once a function is in Rust it is the only implementation on Android and the desktop** (no fallback), and its Kotlin copy is deleted. Where Kotlin still works a value out for itself (`spatialHyphaPoints`), tests hold the two together.

## Where the rule applies

- `spatialMotionPoint` (the camera's gaze and focus, two calls a frame, plus `pick` on a tap) stays in Kotlin (`SpatialHiveMotion.kt`). It would be exact enough in Rust, but two points a frame are far below the cost of a crossing; it is worth moving only batched with something else per frame.
- The mesh builder uses `sin`/`cos` of fixed angles (`2π j / sides`, `π/2 k`) and `substrateNoise`; the rule above is what its parity tests assert.

## Instances

The mycelium is not built as vertices (`aive_core::mesh::mycelium`): its beads and tube segments are instances of small templates, so there is no vertex to compare. The rule above applies to the instance floats (a bead's place and radius, a segment's ring frames): `NativeMeshParityTest` holds a strand made in Rust from its ends and seed to the one made from its Kotlin points, and a bead expanded the way the vertex shader does it to the vertices `SpatialMeshBuilder.speck` writes. The one operation the GPU does that the JVM does not is `centre + normal * radius` in `f32`, which can be fused into one rounding; that is below the tolerance.
