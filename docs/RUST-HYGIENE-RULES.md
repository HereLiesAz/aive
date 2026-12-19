# Rust hygiene, trust and culling rules

**Status: current for `rust/crates/aive-core/src/hygiene.rs`.** The Kotlin app is unchanged and remains the behavior of record; this document says which Kotlin rule each Rust function ports, so the two can be compared.

## What the Kotlin app has

Kotlin has no "hygiene flag" or "culling" lifecycle. The same ideas exist as **Echo** (unchallenged, circular, near-clone reasoning), **integrity**, and a **trophic reserve** whose exhaustion retires a role. `docs/Ecology-and-the-Swarm.md` and `docs/Node-Creature-Genome.md` describe them. Units are Kotlin's: Echo and reserve in hundredths of a point, kinship `0..=100`.

| Rule | Kotlin source | Rust |
|---|---|---|
| Echo state thresholds 30 / 60 / 85 | `CreatureNeeds.kt:75-80` | `echo_state_of` |
| Fevered 6000, septic 8500, contagion +300 | `EchoEffects.kt:29,32,35` | `ECHO_*` |
| Kinship: provider 20, model 30, exact instructions 30, contract 20; unknown evidence is `None` | `CreatureNeeds.kt:201-216` | `configuration_kinship` |
| Near-clone at 95 | `CreatureNeeds.kt:219` | `NEAR_CLONE_KINSHIP` |
| Read rates: own role +60, near-clone +40, stranger below 85 gives `-4*(90-k)`, 85..94 neutral, reflex source scores 0 | `CreatureNeeds.kt:305-315` | `read_delta` |
| Memory the role wrote itself: +60, one step per task | `EchoEffects.kt:44-65` | `ECHO_SELF_READ`, `EchoStepKind::Memory` |
| Returned criticism: `-15*max(0, 90-k)`; nothing for a near-clone reviewer | `EchoEffects.kt:100` | `criticism_delta` |
| Step order `(time, a, b, kind)`; fevered ignores criticism; septic producer adds +300 to a read; clamp `0..=10000` | `CreatureNeeds.kt:329-338` | `advance_echo` |
| Inherited Echo at hatching: solo copies, near-clone pair sums (capped), other hybrids take `sum/(n*4)`, extra parents add nothing | `CreatureNeeds.kt:229-244` | `EchoBirthSeed::inherited` |
| Echo exposure: percent of delivered voices that are near-clones | `CreatureNeeds.kt:405` | `echo_exposure_percent` |
| Integrity: `100 - 15*(attempt-1) - 40 if failed - 2*septic - 2*synapse excess`, clamped | `CreatureNeeds.kt:420` | `integrity` |
| Trophic constants (start 5000, max 10000, read 400, approval 800, barren -1000, fed 5000, hungry 2000) | `Trophic.kt:166-183` | `TROPHIC_*` |
| Trophic states Fed / Hungry / Starving / Starved | `Trophic.kt:156-163` | `trophic_state_of` |
| Path outcome (Unknown, Ignored, Delivered, Consumed, Accepted, Rejected) | `Trophic.kt:23-76` | `trophic_outcome` |
| A consumer's supply is shared among the producers it accepted, rounded down; barren only when every path is known-bad | `Trophic.kt:131-145` | `trophic_evidence` |
| Reserve history; no evidence, no change | `Trophic.kt:193-203` | `advance_trophic` |
| Retire only enabled, hatched, non-Antagonist agents at exactly 0 | `Trophic.kt:211-215` | `starved_roles` |

The Kotlin tests these were checked against are `EchoEffectsTest`, `TrophicTest`, `CreatureNeedsTest` and `HatcheryTest`; the Rust ports are in `rust/crates/aive-core/tests/kotlin_port.rs` and name the Kotlin test each mirrors.

## What the Rust port does differently, and why

- **Inputs are already derived.** The Kotlin functions read whole `WorkflowRun` snapshots and provider journals to decide delivery, models and verdicts. The Rust functions take those derived facts (kinship, delivery, verdict, consumer status) directly. Reading a run and producing them is the job of the runtime that feeds `aive-core`; it is not ported here.
- **Roles are numbers.** Kotlin tie-breaks `starvedRoles` by the id's string; Rust sorts numeric ids.
- **Ambiguity kept as is.** A reflex (programmatic) source scores kinship 0 and so lowers Echo by 360 per read; a self read still needs known kinship; a single-parent child copies only when it is the sole contributor.

## New rules (not Kotlin ports) — provisional

**Provisional.** The owner has kept these rules and the two parameter values below as tuned, and expects them to be revised with use.

**These are new rules. Kotlin has no flag or cull lifecycle** (septic quarantine is documented there as not built), so nothing below ports Kotlin behavior. They give the ported numbers something to do, are wired into `sim::step`, and need the keeper's confirmation as design:

- `flag_for_echo`: Echo of 85 points or more (septic) flags a node `CircularReasoning`.
- `cull_trigger_for_trophic`: a trophic reserve of exactly 0 begins a cull (`BeginCull`) on a flagged node.
- Two simulation parameters feed them, also new: `Rules::cycle_echo_per_tick` (400 hundredths gained per tick by an Active node on a closed loop of strong filaments, flux at least `cycle_flux_min`) and `Rules::trophic_drain_per_tick` (50 hundredths lost per tick by a flagged node). Kotlin derives Echo from delivered reads in settled runs, not from per-tick loops.
- `Rules::trust_floor` stays only as a `TrustDrift` flag for a node whose trust falls below it. It no longer inspects cycles; the earlier stand-in that labeled looped nodes `CircularReasoning` from trust is replaced by Echo.

`hygiene_cascade` still reaches its documented states (loop forms at tick 62, all three nodes flagged `CircularReasoning` at tick 83, culling from the scripted advances at 166). Its replay hashes changed in this step: `Node` gained `echo` and `trophic`, both are in the state hash, and the flagging tick moved from 90 to 83. No hashes are stored in the repository; replays are regenerated.
