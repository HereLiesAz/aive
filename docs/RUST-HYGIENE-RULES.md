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

## The bridge (not Kotlin behavior)

Kotlin never acts on a septic or starved creature automatically (septic quarantine is documented as not built). The port adds a mapping onto the lifecycle so the simulation has something to do with the numbers:

- `flag_for_echo`: Echo of 85 points or more (septic) maps to `HygieneFlag::CircularReasoning`.
- `cull_trigger_for_trophic`: a reserve of exactly 0 maps to `LifecycleTrigger::BeginCull`.

These are proposals for the owner to confirm. They are tested but not yet called by `sim::step`, whose own trust-floor rule (`Rules::trust_floor`, cycle detection) is a stand-in.
