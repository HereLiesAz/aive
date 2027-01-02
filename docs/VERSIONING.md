# The Aive Versioning

The Aive uses four-part numeric versions:

`MAJOR.MINOR.PATCH.BUILD`

For example `0.105.53.3847`. The current line is `0.125` (see `versionName` in `version.properties`).

The first three components describe the product release line. The fourth component identifies the
exact build. Every release build therefore has a unique immutable version even when several builds
belong to the same patch line.

GitHub and desktop builds: CI replaces only the fourth component with `github.run_number`. Play builds are different: the central release run passes its own whole version name (the `version.properties` line, for example `0.60.7.1`) as `app.versionName`, so a Play install carries that number, not `gradle.properties`'s. The world shows no version of its own; Android's App info, the installer metadata and the file names carry the version the build was given. Re-running the same
workflow run keeps the same build identity; a new workflow run receives a new build number.

Maturity is encoded by the version number itself, not by prerelease suffixes:

- `0.x` — alpha-stage development.
- `1.0` through `1.3` — beta-stage stabilization and bug squashing.
- `1.4+` — stable line unless explicitly revised later.

Do not append `-alpha`, `-beta`, `-rc`, or similar labels to `app.versionName`, Git tags,
release titles, or installer names.

## Where the version is defined

There is one source of truth for the product version: `versionName` in the root `version.properties`,
advanced on every merge to `main` by the central version contract in `HereLiesAz/workflows`
(MAJOR is owner-managed, MINOR rises for features, PATCH for other source changes, the file's BUILD
is a counter). The contract counts a merge as a feature only when a line of its commit message starts `feat:`, or it
carries `[minor]` or `version-impact: minor`; without one the merge is a patch. Both release channels read it:

- Every published build (Google Play, the GitHub APK, the installers, the terminal programs) is built centrally in
  `HereLiesAz/workflows`, which passes the contract's version as `app.versionName`. Runs started by one merge share one version.

BUILD never goes down. It was lifted to 4950 when publishing moved to the central runs, above the `github.run_number` that
the releases up to `0.140.8.4906` carry: the installers and the desktop update check order builds by BUILD, not by PATCH.

`app.versionName` in `gradle.properties` is only the default for a local build that was given no
version (it carries build `0`), and `app.versionCode` (Android-only) is a local default too: published
builds are given their own. Keep the `gradle.properties` MAJOR.MINOR.PATCH near the current line so a
local build does not look older than a release; nothing checks that automatically.

The CHANGELOG headings name the release line a set of changes began in; they are history, not a
version input.

`.github/scripts/verify_release_immutability.py` enforces the `gradle.properties` format (four parts,
BUILD `0`) in CI.

## Immutable build identity and patch-grouped GitHub Releases

Every published build keeps its own permanent four-part Git tag:

- exact build tag: `<major>.<minor>.<patch>.<build>`
- grouped release tag: `<major>.<minor>.<patch>`
- grouped release title: `The Aive <major>.<minor>.<patch>`

Each merge to `main` advances PATCH, so it gets its own Release holding that build's APK, DEB, MSI, DMG and terminal program
archives. Releases up to `0.140` were grouped by `<major>.<minor>` and stay as they are.

Asset filenames always include the full four-part version. A grouped release may gain new assets and refreshed release notes,
but an existing asset name may never be replaced with different bytes. Exact build tags are never moved.

## Centralized release policy

Version allocation and GitHub Release policy are owned by `HereLiesAz/workflows`, not by aive. Its version contract allocates
the four-part version and records it in `version.properties`; `android-github-release.yml` and `multi-platform-app-release.yml`
build with aive's profiles and publish through the shared `patch-grouped-release` action. The two files here
(`.github/workflows/android-github-release.yml` and `desktop-release.yml`) only start them.

## Platform package metadata

Android `versionName` uses the full four-part version. Android `versionCode` is a separate
monotonic integer required by Google Play. There is one scheme for both flavors (one application id): the counter
in `version.properties` (`versionCode=`), which the central release runs advance and record. The GitHub APK and the Play
bundle both take their code from it.

Native desktop packaging tools impose stricter three-part numeric-version rules. Installer metadata
therefore uses `1.(MAJOR×200+MINOR).BUILD`, preserving a monotonically increasing package version
for every CI build while leaving the public Aive version untouched. For example, public
`0.9.6.412` packages as native version `1.9.412`, and the `0.125` line as `1.125.<build>`. Downloadable filenames always use the full four-part public version. The GitHub Release is named by
`MAJOR.MINOR.PATCH`, while the exact build stays visible in the file names and the four-part Git tag.
