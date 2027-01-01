# Rust hygiene, trust and culling rules

Which Kotlin rule each function in `rust/crates/aive-core/src/hygiene.rs` ports, so the two can be compared.

The app uses one of them: `EchoHistory.advance` applies a run's Echo steps through `advance_echo` (`applyEchoSteps`, `aive-ffi`'s `advance_echo_balances`), and has no Kotlin copy of it. Everything else in the table is decided in Kotlin, and the Rust ports serve the simulation (`sim.rs`) and the tests.

## The rules

The app has no "hygiene flag" or "culling" lifecycle. The same ideas exist as **Echo** (unchallenged, circular, near-clone reasoning), **integrity**, and **Resonance**, whose exhaustion retires a role. `docs/Ecology-and-the-Swarm.md` and `docs/Node-Creature-Genome.md` describe them. Units are Kotlin's: Echo and Resonance in hundredths of a point, kinship `0..=100`.

| Rule | Kotlin (`CreatureNeeds.kt`, `EchoEffects.kt`, `Resonance.kt`) | Rust |
|---|---|---|
| Echo state thresholds 30 / 60 / 85 | `echoStateOf` | `echo_state_of` |
| Fevered 6000, septic 8500, contagion +300 | `ECHO_SEPTIC` in `EchoEffects.kt`; fevered and contagion are Rust's alone | `ECHO_*` |
| Kinship: provider 20, model 30, exact instructions 30, contract 20; unknown evidence is `None` | `configurationKinship` | `configuration_kinship` |
| Near-clone at 95 | `NEAR_CLONE_KINSHIP` | `NEAR_CLONE_KINSHIP` |
| Read rates: own role +60, near-clone +40, stranger below 85 gives `-4*(90-k)`, 85..94 neutral, reflex source scores 0 | `EchoHistory.advance` | `read_delta` |
| Memory the role wrote itself: +60, one step per task | `memoryEchoSteps` | `ECHO_SELF_READ`, `EchoStepKind::Memory` |
| Returned criticism: `-15*max(0, 90-k)`; nothing for a near-clone reviewer | `criticismEchoSteps` | `criticism_delta` |
| Step order `(time, a, b, kind)`; fevered ignores criticism; septic producer adds +300 to a read; clamp `0..=10000` | Rust's alone | `advance_echo` |
| Inherited Echo at hatching: solo copies, near-clone pair sums (capped), other hybrids take `sum/(n*4)`, either pair adds 1.5 for each point of match over 60, extra parents add nothing | `EchoBirthSeed.inherited` | `EchoBirthSeed::inherited` |
| Echo exposure: percent of delivered voices that are near-clones | `creatureNeeds` | `echo_exposure_percent` |
| Integrity: `100 - 15*(attempt-1) - 40 if failed - 2*septic - 2*synapse excess`, clamped | `creatureNeeds` | `integrity` |
| Resonance constants (start 5000, max 10000, read 400, approval 800, barren -1000, resonant 5000, faint 2000) | `RESONANCE_*` | `RESONANCE_*` |
| Resonance states Resonant / Faint / Fading / Silent | `resonanceStateOf` | `resonance_state_of` |
| Path outcome (Unknown, Ignored, Delivered, Consumed, Accepted, Rejected) | `resonanceOutcome` | `resonance_outcome` |
| A consumer's worth is shared among the producers it accepted, rounded down; barren only when every path is known-bad | `resonanceEvidence` | `resonance_evidence` |
| Resonance history; no evidence, no change. The queen's marks and both poor judgments are Kotlin's alone | `ResonanceHistory.advance` | `advance_resonance` |
| Retire only enabled, hatched, non-Antagonist agents at exactly 0 | `silentRoles` | `silent_roles` |

The Kotlin tests these were checked against are `EchoEffectsTest`, `ResonanceTest`, `CreatureNeedsTest` and `HatcheryTest`; the Rust ports are in `rust/crates/aive-core/tests/kotlin_port.rs` and name the Kotlin test each mirrors.

## What the Rust port does differently, and why

- **Inputs are already derived.** The Kotlin functions read whole `WorkflowRun` snapshots and provider journals to decide delivery, models and verdicts. The Rust functions take those derived facts (kinship, delivery, verdict, consumer status) directly. Reading a run and producing them stays in Kotlin.
- **Roles are numbers.** Kotlin tie-breaks `silentRoles` by the id's string; Rust sorts numeric ids.
- **Ambiguity kept as is.** A reflex (programmatic) source scores kinship 0 and so lowers Echo by 360 per read; a self read still needs known kinship; a single-parent child copies only when it is the sole contributor.

## New rules (not Kotlin ports): provisional

The owner has kept these rules and the two parameter values below as tuned, and expects them to be revised with use.

Kotlin has no flag or cull lifecycle, so nothing below ports Kotlin behavior. The rules run in `sim::step`, the simulation `aive-cli` shows, and nothing in the app reads them:

- `flag_for_echo`: Echo of 85 points or more (septic) flags a node `CircularReasoning`.
- `cull_trigger_for_resonance`: a Resonance of exactly 0 begins a cull (`BeginCull`) on a flagged node.
- Two simulation parameters feed them: `Rules::cycle_echo_per_tick` (400 hundredths gained per tick by an Active node on a closed loop of strong filaments, flux at least `cycle_flux_min`) and `Rules::resonance_drain_per_tick` (50 hundredths lost per tick by a flagged node). Kotlin derives Echo from delivered reads in settled runs, not from per-tick loops.
- `Rules::trust_floor` stays only as a `TrustDrift` flag for a node whose trust falls below it. It does not inspect cycles.

In the `hygiene_cascade` scenario the loop forms at tick 62 and culling starts at tick 166 (`rust/crates/aive-core/tests/scenario.rs`). `Node` holds `echo` and `resonance`, and both are in the state hash. No hashes are stored in the repository; replays are regenerated.
