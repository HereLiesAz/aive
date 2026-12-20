# Todo (mirror of `docs/roadmap.md`, "The complete list", 2026-12-20)

The roadmap is the one list; this is its short checklist. DONE has evidence in the roadmap; OWNER-ONLY names a step only the owner can take.

## 1.0 release blockers, in order
- [ ] `main` Gradle CI green (IN FLIGHT: branch `claude/main-green2`; also Android `checkGithubDebugDuplicateClasses` and `checkAndroidMainAarMetadata`, installer legs' brand asset)
- [ ] Play Console set-up and first upload (OWNER-ONLY: `docs/RELEASE-CHECKLIST.md` steps 1 to 9)
- [ ] Android on-device acceptance run (OWNER-ONLY: phone, accounts, GitHub test-repo token); then dispatch `android-live-acceptance` (OPEN)
- [ ] Live GitHub dispatch through the app (OWNER-ONLY: same token)
- [ ] Themed icon on launchers (OWNER-ONLY: device)
- [ ] Relay and connector Workers deployed (OWNER-ONLY: Cloudflare account)
- [ ] Screenshots, listing, support email in `AiOutputReporting.SUPPORT_EMAIL` (OWNER-ONLY)
- [ ] Internal test on a phone, Pre-launch report, promote to Production (OWNER-ONLY)
- [ ] Bump MAJOR to 1 (OWNER-ONLY)
- [x] Distributed compute hidden in Play; no downloaded runtime in Play; Report link on AI output; crash reporting opt-in

## `main` CI health
- [ ] 20 failing `:shared:desktopTest` tests (IN FLIGHT: `claude/main-green2`)
- [ ] 2 failing `:desktopApp:test` on Linux; Windows and macOS test legs; installer brand-asset step (OPEN)
- [ ] Android CI: `emulator-smoke` duplicate classes, release lint AAR metadata (OPEN)
- [x] Rust workspace CI green

## Rust migration, ranked
- [ ] Creature builders: primitives done (#1720), memory clerk in flight (#1718), agent builder next
- [ ] Instance the mycelium's tubes and tufts (OPEN)
- [x] The world's render frame (`SpatialHiveScene.renderFrame`) built in Rust, one crossing per build (`aive_core::frame`)
- [ ] Live-swarm `RenderSnapshot` per tick (the per-frame light crosses already: `aive_core::lights`), thin snapshot consumers, delete duplicated state in `shared`, wasm32 binding (OPEN)
- [ ] Kotlin calls `aive-runtime` (nothing does yet) (OPEN)
- [ ] Measure Kotlin against Rust (`:shared:benchAiveFfi`) (BLOCKED on a green Gradle run)
- [ ] Memory layer to Rust: stays Kotlin for the app; plugin question is OWNER-ONLY

## Memory layer
- [ ] RAM: bounded associator candidates, Memory Web top-K before layout, derived tables whole, subgraph recall on a device, record CI counts in `BOUNDED_MEMORY.md`
- [ ] Macro maker: slotted multi-step macros; Codex JSONL actions; owner decisions on secret-looking arguments, operation naming, when a body is written
- [ ] Responsibilities: Deep-REM long-term passes (`allowsLongTerm` unread); device runs of the idle responsibilities
- [x] Macro capture, fold, replay, launch, cues, slots, CLI actions, sequences (#1677, #1678, #1692, #1707, #1710, #1714, #1716, #1719)
- [x] Bounded memory slices (#1671, #1681, #1694, #1699, #1706, #1709, #1711, #1715, #1717)
- [x] Responsibilities: `habit-review`, `memory-recollection-link`, `memory-sort`, `procedure-review`, `semantic-associator`
- [x] Receipts kept forever, habit read keyed (#1686)

## Store and Play
- [ ] Data safety form, content rating, privacy URL check (OWNER-ONLY)
- [ ] Merged Play manifest against `PERMISSIONS.md` (OPEN, after the first bundle)
- [ ] Apple notarization, Windows signing (OWNER-ONLY, not 1.0)

## Security and the threat model
- [ ] Prompt-injection scan of artifacts; signed run bundles; response hashing against replay
- [ ] Distributed compute: run the sealing on two devices (OWNER-ONLY), signed approvals, enrolment beyond the shared token
- [ ] Approvals inside nested child runs; web credential protection
- [ ] Unaudited areas (shell execution, mcpBridge auth, logs, relay token compare, Play build steps, accessibility service, desktop crash path)
- [ ] `rustls-graviola` unaudited (watch)

## Verification debt
- [ ] First completed Gradle run covering #1699 and #1701 to #1721 (BLOCKED on `main` CI)
- [ ] Android compile since #1611, web build, a device for everything above
- [ ] Never run: on-device acceptance, live GitHub dispatch, Local GGUF, web-session Sources, AI Mode, host plugins and the tie-in, `aive desk`, Lean creatures on a phone, HUD at 200% font, web in a browser
- [ ] Live-provider checks behind ticked collective-cognition boxes

## Rulings the owner can overrule
- [ ] Fold rulings and the slotted body's choices; vector index per lineage view; Hermes skills satisfied by the macro maker; keyless on Play; AI-report link; no downloaded runtime in Play; mycelium instancing; plan approval default; macro launch and chat rules

## Closed this pass
- [x] Real lens (`SpatialLens.kt`; GPU not run); its faked highlights stay for later
