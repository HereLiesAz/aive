# Todo

The plan of the work in hand. Everything else that is open is in [the roadmap](../docs/roadmap.md), the one list. When a plan is done, its open lines go there and it is deleted from here; the changelog keeps what shipped.

## Stage 0: retroactive scoring (*proposed*, awaiting the owner's go-ahead; nothing built)

Design: [Procedural-Ecosystem.md](../docs/Procedural-Ecosystem.md), section B. Ruled by the owner: scoring is retroactive. The steps below are proposed. `Q` is `shared/src/commonMain/kotlin/com/hereliesaz/geministrator/workflow/improvement`.

### First release
- [ ] Any ended swarm can be judged, and judged again; the latest verdict stands, earlier ones are kept, the same answer adds nothing. Revisions keep the `KeeperVerdict` signal so they are not counted as outcomes. `Q/QueenScoring.kt`, `ApplicationRuntime.kt`. Test: good, poor, good.
- [ ] Past hives shows the current verdict and lets you change it; the chat card still asks once. `WorldPlaces.kt`, `strings.xml`. Test: change an answered one.
- [ ] A poor verdict turns that swarm's successes into failures when the app chooses, unchecked steps included. `Q/QueenScoreLedger.kt`. Test: counts after good, fails after poor, flips back.

### Then
- [ ] The queen is told what was reversed.
- [ ] Re-judge value tuning when a verdict flips. `Q/ScoreValues.kt`.
- [ ] Creature reserves follow the verdict. `Trophic.kt`.
- [ ] Say when a hatchling came from a swarm now judged poor; disable nothing. `WorldPlaces.kt`, `CreatureCard.kt`.
- [ ] Leave poor swarms out of the training export. `workflow/refinement/LadderDataset.kt`.
- [ ] First later signal: a continuing swarm fails a test, so its parent is marked doubted, with no points.

### Decisions (recommendation first)
- [ ] Which swarms can be judged: all ended, stopped and unplanned included.
- [ ] Poor counts as failure, unchecked steps included: yes.
- [ ] A verdict can be withdrawn to none: no.
- [ ] Verdicts change creature reserves: yes.
- [ ] A later signal changes points: no, it only marks.
