# 1.0 readiness plan

Goal (the keeper): reach 1.0 before MINOR passes 99 (now 0.92), production-ready on **every** platform: Android, desktop (Linux, Windows, macOS) and the web app.
Budget: about nine feature merges. Fixes, tests, docs and CI work are patches and cost none. Anything that is a feature needs the keeper's OK first.

Source: five read-only audits on 2026-11-19, trimmed on 2026-12-02 after the old UI was deleted (the 3D world is the only interface; see `tasks/consolidation-plan.md`). They were fast passes and have gaps (see "Not audited"). Every item is **agent-reported and unverified** unless marked **verified**. Check an item before building it. Items that cited a screen that no longer exists were removed or rewritten; file references are by name only because line numbers have moved.

## Done
- [x] **verified** `research.ResearchTest` failed on main: #878 made the queen skip research for tutorial goals and the test used "teach me this app". The objective is now non-tutorial. (A red `:shared:desktopTest` stops every merge's release build.)
- [x] Web app published: `multiplatform.yml` assembles the bundle with `index.html`, styles and `manifest.webmanifest` and `deploy-pages` serves it under `/app/` (the puppet-rig editor stays at the root and `/apps/` links the installers). First real run: check the next merge to main.
- [x] First run with no reachable Source: a failed launch leaves a **Sources** action beside the notice, which opens Settings > Sources (CHANGELOG 0.91).
- [x] Decided 2026-11-20: CI on merge to main only; keyless free Sources on by default; TLS with a pinned self-signed certificate for the desktop A2A server (docs/A2A.md); English only for 1.0; web app on GitHub Pages.

## Needs the keeper (decisions and secrets)
- [ ] **Apple Developer ID and notarization** for the .dmg. Gatekeeper blocks an unsigned .dmg. Needs your certificate and Apple secrets in CI.
- [ ] **Windows code signing** for the .msi (SmartScreen "unknown publisher"). Needs a certificate or Azure Trusted Signing.
- [ ] **Play production track.** The central workflow only reaches the internal track (`publish_play`, default false). Confirm it can promote, or plan a manual promotion in the Play Console. The Data safety form is drafted in `store-assets/google-play/DATA_SAFETY.md`.
- [ ] **How a repository is attached to a goal from the world.** The world launches with `repository = null`; the repository search and local-folder pickers have no surface (consolidation plan, "Repositories on a goal").

## Blockers
Release
- [ ] Web app offline and install: no service worker; check the manifest's icons exist (`webApp/src/webMain/resources`).
- [ ] macOS signing, notarization, hardened runtime and entitlements (secrets above); Windows signing step after `packageMsi`.
- [ ] MSI version guard (`desktopApp/build.gradle.kts`): it accepts public MAJOR 0..2, MINOR 0..99 and BUILD 0..65535 and encodes `1.(MAJOR*100+MINOR).BUILD`; check the result stays within the installer's field limits (255 for the second part) when MAJOR is 1, and that BUILD (the GitHub run number) stays at or below 65535.

Tests and CI
- [ ] Desktop installer legs in `multiplatform.yml` run no tests on Windows or macOS.

Data safety
- [ ] The 0.x to 1.0 memory-store split has only been run on web (`TODO.md`, Persistence and recovery). Run it on an Android device and a desktop install holding an old store before release.

## Major
Correctness
- [ ] Run blockers are half-built (`queen/Blockers.kt`): the queen and the Nanny add them and a continuation carries unmet ones forward, but the keeper cannot add, mark done or drop one from the world. Finish or hide.
- [ ] Desktop code that throws where a user can reach it: `LocalTestRunnerClient.kt`, `DesktopOrchestrationAgentRuntime.kt`, `DesktopOrtMemoryRuntime.kt` (unknown OS or arch crashes on start).
- [ ] Android Play flavor: confirm the stubbed `InstalledGeminiTextGenerationApi` Source is hidden, not a dead option.

Robustness
- [ ] No `CoroutineExceptionHandler`; many `.launch {` calls. Add one on the UI scope that logs and shows an error.
- [ ] Raw exception text shown to users (`App.kt`, `HallMonitorActions.kt`): route through `UserFacingError`.
- [ ] Silent catches (`App.kt`, `WorkspaceAgentMode.kt`).
- [ ] Startup failure: confirm the world offers retry, export and reset. Corrupt store: keep the blob aside and say so (`SettingsWorkflowPersistence.kt`).
- [ ] No desktop or web crash reporting; Android has opt-in (Settings > This device > Send crash reports). Add a local crash log at least.
- [ ] No desktop auto-update.

Security (from THREAT_MODEL.md open items)
- [ ] CI files (`.github/workflows/`, `.gitlab-ci.yml`) not blocked in workspace-agent change sets. Add a path denylist. S.
- [ ] Workspace agents write branches without a `HumanApproval` task (invariant 4). Make plan approval the default.
- [ ] Stored secrets fall back to plaintext on desktop (relay node keys) and on web (`WebCredentialStore.kt`, http origins). Refuse or warn.
- [ ] Android `allowBackup="true"`: confirm backup and extraction rules exclude secrets and the run store.
- [ ] Trace-export headers stored as plain settings (`TraceExportSettings.kt`): move to the secret store before any control for trace export returns.
- [ ] Connector CORS on `/register` and `/token` (`connector/src/worker.js`): check the allowed origin.
- [ ] Imported `.ive` bundles: re-validate on restore and mark imported approvals unverified.
- [ ] computeRelay: one shared enrolment token, any node can revoke others, envelopes not end-to-end encrypted. Fix or keep computeRelay out of 1.0 (the Play build already hides it).

Tests and CI
- [ ] No web tests of any kind (`wasmJsBrowserTest`, a bundle smoke test, offline and manifest checks).
- [ ] No emulator smoke test for Android; JVM unit tests only.
- [ ] Rust and cargo-ndk installs are `continue-on-error`; `cliApp`, `mcpBridge` and `relay` tests are not run in the release workflow; `cancel-in-progress` on main can leave a commit unverified; release is not gated on lint.

Accessibility and UX
- [ ] Re-audit the HUD (`WorldHud.kt`, `WorldPlaces.kt`, `WorldAsks.kt`, `SettingsPanel.kt`): roles on clickable rows, icon-only buttons, 48dp targets, 200% font scale, reduced motion. The earlier counts were taken on screens that are gone.
- [ ] Hard-coded `Text("...")` literals in the HUD (the Settings sections and `SourcesPanel.kt` use literals, not string resources).
- [ ] Desktop has no OS reduced-motion signal.

## Minor and docs
- versionCode scheme: confirm the central Play run matches `multiplatform.yml` and record it in VERSIONING.md. 0.x releases are GitHub prereleases and 1.0 is not, so check the Android update check.
- Release runbook (who bumps MAJOR, Play promotion, store assets, secret rotation); record the Windows `upgradeUuid` as never-change.
- `includeAllModules = true` bloats installers; trim after 1.0.
- Hatched children are born disabled and nothing in the world adopts them (consolidation C6); `Hatchery.kt`.
- Step token allowance and the MCP "package" field are shown nowhere and not enforced or filled (`StepContract.kt`, `McpServers.kt`); `aive agents install|test` is unbuilt.
- Possible: main-thread store reads.
- Pin workflows and vendored checkouts to SHAs (the owner accepted `HereLiesAz/workflows` at `@main`; see THREAT_MODEL.md, Accepted risks).

## Not audited (do next)
Shell and process execution (CLI agent specs, the npm Install button, local git argv); mcpBridge auth; secrets in logs; constant-time token compare in the relay; Play build steps in `HereLiesAz/workflows`; the `github` flavor's accessibility service; the desktop crash path. (Whether PRIVACY.md matches what is sent was checked against the code on 2026-12-02 and corrected.)

## Order
1. The keeper's decisions and secrets above.
2. Blockers, release first (they need the secrets and the longest lead).
3. Robustness and correctness majors (small, safe, patches).
4. Security majors; tests and CI.
5. Run every platform for real: Android device, desktop installers on each OS, the web app in a browser with touch. Record the result in this file.
6. Bump MAJOR to 1 (owner-managed).
