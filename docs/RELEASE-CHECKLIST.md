# Release checklist: Android 1.0 on Google Play

Only what the owner must do, in order. Everything else is in the repository or in CI.

## How a release flows (so the steps make sense)

1. A push to `main` that changes the app runs the central Play release (the repo's `.github/workflows/android-play-release.yml` is only a hand-off stub; its `paths-ignore` lists what does not start one). It builds `:androidApp:bundlePlayRelease`, signs it with the keystore secrets, checks the 16 KB alignment of the arm64-v8a and x86_64 libraries and that the merged Play manifest has no accessibility bridge, installer permission, FileProvider or updater, uploads the bundle and its R8 `mapping.txt`, and releases it to the **internal** track (completed) and the **alpha** track (completed, that is, closed testing is live to its testers). It never touches production.
2. The version code is the highest Play already holds plus one (`version.properties` `versionCode=`, bot-maintained).
3. "What's new" comes from `fastlane/metadata/android/en-US/changelogs/whatsnew-en-US` (500 characters; the pre-build commit list in `default.txt` is used only if that file is absent).
4. Production is promoted by the owner in the Console. No workflow does it.

## The account, the keys and the secrets

- The app is in the Play Console. Its package name, `com.hereliesaz.aive`, is permanent.
- If the developer account is a personal one created after November 2023, Play requires a closed test with the minimum number of testers for the minimum days before it allows production: keep the alpha track's testers opted in for that period.
- The key in the `KEYSTORE_*` secrets is the *upload* key; Google holds the app signing key (App integrity).
- The central run reads its secrets from `HereLiesAz/workflows`: `KEYSTORE_*` / `KEY_ALIAS` / `KEY_PASSWORD` (also used by the GitHub APK) in the `aive` GitHub environment, and `PLAY_SERVICE_ACCOUNT_JSON` as a repository-level secret. One service account serves every app, so do not restrict it to the `aive` environment.

## Before the first production release (owner only)

1. **Dashboard declarations** (Policy → App content), answers drafted in [`store-assets/google-play/`](../store-assets/google-play):
   - Privacy policy URL `https://hereliesaz.github.io/aive/privacy` (confirm it loads after the Pages deploy).
   - Data safety: [`DATA_SAFETY.md`](../store-assets/google-play/DATA_SAFETY.md).
   - Content rating questionnaire, Target audience (18+), Ads (none), App access, Financial features, Government, Health: [`LISTING.md`](../store-assets/google-play/LISTING.md).
   - Foreground services: none declared (the Play build has none).
2. **Store listing**: paste the text from `LISTING.md`; upload `play-icon-512.png` and `feature-graphic-1024x500.png`; capture the screenshots and run `tools/play_store_assets.py` as `store-assets/google-play/README.md` says; upload them.
3. **Contact details**: a support email (and phone/website per the Console).

## Per release

1. Edit `whatsnew-en-US` if wording should change. Merge to `main`; wait for the central run's commit status `.github/workflows/android-play-release.yml` to turn green.
2. On a real phone: install from the internal test link and run one complete workflow. Nothing in CI proves the app works on a device.
3. Read Play Console → Release → Pre-launch report and App bundle explorer: confirm the permission list matches [`PERMISSIONS.md`](../store-assets/google-play/PERMISSIONS.md), no 16 KB warning, and the device catalogue excludes 32-bit-only phones (the app packages arm64-v8a and x86_64 only).
4. **Promote**: Release → Testing → Closed testing → Promote release → Production; set the rollout percentage; **Send changes for review**. Review can take days.

## Choices the owner can change

- **Downloaded executable code.** The Play build has no Linux runtime: `CLI_RUNTIME_AVAILABLE = false` in `androidApp/src/play`, no proot in the bundle (the `github` source set carries it), no Local agents, no "Run on this device" for GGUF models (the Store's LiteRT-LM models run inside the app and need nothing downloaded but the model file), one line under This device (`PlatformLimits.localAgents`). The GitHub build keeps it. To ship it in Play anyway, set the constant to `true` and move the proot `jniLibs` source back to `main` in `androidApp/build.gradle.kts`.
- **AI-generated content policy.** The Play build has a Report link under what a creature said in the log; it opens the share sheet with the output, the speaker and the creature id pre-filled (`AiOutputReporting`, `LocalAiOutputReport`). It is addressed to `AiOutputReporting.SUPPORT_EMAIL`; keep that the same as the Console's contact email. Parity: [`Platform-Parity.md`](Platform-Parity.md).
- **Keyless gateways are on in the Play build.** Data safety stays "Shared" (see `DATA_SAFETY.md`).
- **GPL proot in an Apache app** (the open decision in `docs/Local-CLI-Agents.md`) concerns the GitHub build only: the Play bundle carries no proot.
- **Target API.** `targetSdk` and `compileSdk` are 37 (`gradle/libs.versions.toml`). Play requires API 36 for new apps and updates from 2026-08-31 and has announced 37 for August 2027, so no change is needed.
