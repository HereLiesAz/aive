# Rust and Kotlin float parity: the tolerance rule

**Status: current.** Settles the question the Rust port left open: can Rust's `f64` `sin`/`cos` stand in for the JVM's, so that `spatialMotionPoint`, the picking test and the mesh builder can move to Rust and be tested against their Kotlin originals?

## What was measured

Kotlin's `sin(Float)` is `Math.sin(x.toDouble()).toFloat()`. Rust's `f32::sin` is not the same call, so the port writes `(x as f64).sin() as f32` (`sinf`, `cosf` in `aive_core::mesh`). The libraries differ underneath: HotSpot's `Math.sin` is an intrinsic, `StrictMath.sin` is fdlibm, Rust calls the platform's libm (glibc on Linux, bionic on Android; ART's `Math.sin` is also libm).

| Measurement | Result | How |
|---|---|---|
| JVM `Math.sin` against `StrictMath.sin`, 2,000,000 arguments in ±200 | 66,660 results differ (3.3%), by at most 1 ulp of `f64` | a one-off Java probe, JDK on the CI image |
| JVM `Math` against `StrictMath` through `substrateNoise` (`sin(seed * 999.0) * 43758.5453`, fractional part, as `f32`), 2,000,000 seeds | 41 differ (0.002%) | same probe |
| Rust `f64::sin`/`cos` against `StrictMath`, 3,000 arguments | never more than 1 ulp apart | `rust/crates/aive-core/tests/jvm_float_parity.rs` |
| Rust `substrate_noise` against `StrictMath`, 3,000 seeds | at least 99.9% bit-equal, none further apart than 1e-6 | same test |

The fixture the Rust test reads is `rust/crates/aive-core/tests/data/jvm_trig_fixture.txt`, written by `scripts/gen-jvm-trig-fixture.java` from `StrictMath` (the same on every JVM, so the fixture does not depend on the machine that made it).

Two more fixtures cover the other Kotlin numbers the mesh depends on. `tests/kotlin_random.rs` checks `KotlinRandom` (Kotlin's `Random(seed)`) against the first four `nextFloat()` of five seeds printed by `kotlin-stdlib` 2.4.21: bit-equal. `tests/data/jvm_hypha_fixture.txt` (from `scripts/gen-jvm-hypha-fixture.java`, a Java transcription of `spatialHyphaPoints` drawing from the real Kotlin `Random`) holds 400 strands, some degenerate; `hypha_points` agrees with every point within the tolerance below.

## The rule

1. **Bit-for-bit equality with the JVM is not a goal, and could not be one**: the JVM does not agree with itself (`Math` against `StrictMath`).
2. **`f64` `sin`/`cos` agree to 1 ulp.** The Rust test fails if any sample is further apart.
3. **A Rust function that replaces a Kotlin one does the `f32` arithmetic in the same order**, so every difference between them comes from `sin`/`cos`, never from reassociation. (No fused multiply-add; the Rust build does not enable it and neither does the JVM.)
4. **The parity test compares a result to the Kotlin oracle with a relative tolerance of `2e-5` (floor 1)** and requires the same shape (same number of vertices, same indices). A value 1 ulp of `f32` away is `1.2e-7`, so the tolerance is two orders of magnitude of slack and still catches any real mistake.
5. **Discrete decisions** (a threshold such as `substrateNoise(n) > .93`, `(at * 100f).toInt()`, a loop that ends when `at < span`) can flip when the noise rounds to the neighbouring `f32`. That is a rate of about `2e-5` a call, and a flip moves one bead or tuft, not the mesh. The parity tests use fixed seeds, so a test either passes or fails every time on a machine; a failure there is to be read, not retried: if it is one flipped decision, the fix is a different seed or a stated exception, never a looser tolerance.
6. **Once a function is in Rust it is the only implementation on Android and the desktop** (no fallback). The Kotlin version stays for the browser and as the oracle, and the Rust answer is the reference where they differ within the tolerance.

## What this settles for the other candidates

- `spatialMotionPoint` (the camera's gaze and focus, two calls a frame, plus `pick` on a tap) is exact enough in Rust under this rule, but it is **not** a worthwhile crossing: two points a frame is far below the cost of a crossing. It becomes worthwhile only batched with something else per frame. It is not ported yet; this document is why it can be.
- The mesh builder uses `sin`/`cos` of fixed angles (`2π j / sides`, `π/2 k`) and `substrateNoise`; the rule above is what its parity tests assert.

## Instances

The mycelium is not built as vertices any more (`aive_core::mesh::mycelium`): its beads and tube segments are instances of small templates, so there is no vertex to compare. The rule above applies to the instance floats (a bead's place and radius, a segment's ring frames) between the Rust and Kotlin builders, and a further test expands the instances the way the vertex shader does and compares the result with the vertices `SpatialMeshBuilder.tube` and `speck` write (`NativeMeshParityTest`). The one operation the GPU does that the JVM does not is `centre + normal * radius` in `f32`, which can be fused into one rounding; that is below the tolerance.
