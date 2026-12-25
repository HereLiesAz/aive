# Release checklist: Android 1.0 on Google Play

Only what the owner must do, in order. Everything else is in the repository or in CI. Written 2026-12-20 from the code, the central `android-play-release.yml` in HereLiesAz/workflows (read at its `main`), and Google's current policy pages. Nothing here was run against a Play Console.

## How a release flows (so the steps make sense)

1. A push to `main` runs the central Play release (the repo's `.github/workflows/android-play-release.yml` is only a hand-off stub). It builds `:androidApp:bundlePlayRelease`, signs it with the keystore secrets, checks the 16 KB alignment of the arm64-v8a and x86_64 libraries and that the merged Play manifest has no accessibility bridge, installer permission, FileProvider or updater, uploads the bundle and its R8 `mapping.txt`, and releases it to the **internal** track (completed) and the **alpha** track (completed, that is, closed testing is live to its testers). It never touches production.
2. The version code is the highest Play already holds plus one (`version.properties` `versionCode=`, bot-maintained). Run it by hand with the `publish_play` input of `workflow_dispatch` (Actions → Android Play Release → Run workflow); a ref that is not `main` builds but never publishes.
3. "What's new" comes from `fastlane/metadata/android/en-US/changelogs/whatsnew-en-US` (500 characters; the pre-build commit list in `default.txt` is used only if that file is absent).
4. Production is promoted by the owner in the Console. No workflow does it.

## Before the first upload (owner only)

1. **Play Console account**: a developer account in good standing, identity and payment profile verified. If it is a personal account created after November 2023, Play requires a closed test with the minimum number of testers for the minimum days before it allows production: keep the alpha track's testers opted in for that period.
2. **Create the app** (All apps → Create app): name "The Aive", default language English (United States), App, Free. Package name `com.hereliesaz.aive`: it is permanent.
3. **Play App Signing**: accept it. The key in the `KEYSTORE_*` secrets is the *upload* key. Register that upload key's certificate in the Console if it asks (App integrity).
4. **Secrets** in HereLiesAz/workflows (the central run reads them; Claude cannot): `KEYSTORE_*` / `KEY_ALIAS` / `KEY_PASSWORD` (already used by the GitHub APK) in the `aive` GitHub environment, and `PLAY_SERVICE_ACCOUNT_JSON` as a repository-level secret: one service account serves every app, so do not restrict it to the `aive` environment.
5. **Service account**: Google Cloud → create a service account, enable the Google Play Android Developer API, create a JSON key; Play Console → Users and permissions → Invite the service account's email with release permissions on this app (Release to testing tracks, Release apps to production only if you want a workflow to ever do it; the central run does not). Put the JSON in `PLAY_SERVICE_ACCOUNT_JSON`.
6. **Dashboard declarations** (Policy → App content), answers drafted in [`store-assets/google-play/`](../store-assets/google-play):
   - Privacy policy URL `https://hereliesaz.github.io/aive/privacy` (confirm it loads after the Pages deploy).
   - Data safety: [`DATA_SAFETY.md`](../store-assets/google-play/DATA_SAFETY.md), including its "Added 2026-12-20" section.
   - Content rating questionnaire, Target audience (18+), Ads (none), App access, Financial features, Government, Health: [`LISTING.md`](../store-assets/google-play/LISTING.md).
   - **In-app products**: create consumable products named `breed_<breed id with dashes as underscores>` (`BreedPurchases.productId`) and activate them; set prices. Needs a merchant (payments) profile.
   - Foreground services: none declared (the Play build has none).
7. **Store listing**: paste the text from `LISTING.md`; upload `play-icon-512.png` and `feature-graphic-1024x500.png`; capture the screenshots and run `tools/play_store_assets.py` as `store-assets/google-play/README.md` says; upload them.
8. **Contact details**: a support email (and phone/website per the Console).
9. If Play refuses the very first API upload ("package not found" or "app not yet published"), download the signed `.aab` from the failed or built run's artifacts and upload it once by hand to **Internal testing → Create new release**; later pushes then work through the API.

## Per release

10. Edit `whatsnew-en-US` if wording should change. Merge to `main`; wait for the central run's commit status `.github/workflows/android-play-release.yml` to turn green.
11. On a real phone: install from the internal test link and run one complete workflow (the on-device acceptance in `docs/roadmap.md` "Release blockers" 1 and 2 has not been run by anyone: nothing in CI proves the app works on a device).
12. Read Play Console → Release → Pre-launch report and App bundle explorer: confirm the permission list matches [`PERMISSIONS.md`](../store-assets/google-play/PERMISSIONS.md), no 16 KB warning, and the device catalogue excludes 32-bit-only phones (the app packages arm64-v8a and x86_64 only).
13. **Promote**: Release → Testing → Closed testing → Promote release → Production; set the rollout percentage; **Send changes for review**. Review can take days.

## Open risks that only the owner can decide

- **Downloaded executable code: decided, done (overrulable).** The Play build has no Linux runtime: `CLI_RUNTIME_AVAILABLE = false` in `androidApp/src/play`, no proot in the bundle (the `github` source set carries it), no Local agents, no "Run on this phone", one line under This device (`PlatformLimits.localAgents`). The GitHub build keeps it. To ship it in Play anyway, set the constant to `true` and move the proot `jniLibs` source back to `main` in `androidApp/build.gradle.kts`.
- **AI-generated content policy: decided, done (overrulable).** The Play build has a Report link under what a creature said in the log; it opens the share sheet with the output, the speaker and the creature id pre-filled (`AiOutputReporting`, `LocalAiOutputReport`). Owner step: once the Console has a support address, put it in `AiOutputReporting.SUPPORT_EMAIL` so the report is addressed; until then the keeper picks the recipient. Parity: [`Platform-Parity.md`](Platform-Parity.md).
- **Keyless gateways stay on in the Play build (decided).** Data safety stays "Shared" (see `DATA_SAFETY.md`).
- **GPL proot in an Apache app** (the open decision in `docs/Local-CLI-Agents.md`) now concerns the GitHub build only: the Play bundle carries no proot.
- **Target API.** `targetSdk` and `compileSdk` are 37 (`gradle/libs.versions.toml`). Play requires API 36 for new apps and updates from 2026-08-31 and has announced 37 for August 2027, so no change is needed.
- **Main's Gradle CI is red (2026-12-20).** The central Play release itself built the bundle on `499bf8c8` and `b52917a6` (`android-play-release.yml` completed success), but Android CI and Build and Deploy fail on `main` (`docs/roadmap.md`, group 2); read the Console, not this file, for whether a build reached Internal testing.
