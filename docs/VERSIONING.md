# The Aive Versioning

The Aive uses four-part numeric versions:

`MAJOR.MINOR.PATCH.BUILD`

For example `0.105.53.3847`. The current line is `0.105` (see `versionName` in `version.properties`).

The first three components describe the product release line. The fourth component identifies the
exact build. Every release build therefore has a unique immutable version even when several builds
belong to the same patch line.

The checked-in `app.versionName` uses build `0` (for example `0.105.0.0`) as the local/development
baseline. GitHub and desktop builds: CI replaces only the fourth component with `github.run_number`. Play builds are different: the central release run passes its own whole version name (the `version.properties` line, for example `0.60.7.1`) as `app.versionName`, so a Play install carries that number, not `gradle.properties`'s. The world shows no version of its own; Android's App info, the installer metadata and the file names carry the version the build was given. Re-running the same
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
is a counter). Both release channels read it:

- Google Play builds: the central `android-play-release` workflow passes it as `app.versionName`.
- GitHub, desktop and CI builds: `multiplatform.yml` resolves the four-part version from
  `version.properties` (`source-version-key: versionName`) and CI substitutes the BUILD component with
  `github.run_number`.

`app.versionName` in `gradle.properties` is only the default for a local build that was given no
version (it carries build `0`), and `app.versionCode` (Android-only) is a local default too: published
builds are given their own. Keep the `gradle.properties` MAJOR.MINOR.PATCH near the current line so a
local build does not look older than a release; nothing checks that automatically.

The CHANGELOG headings name the release line a set of changes began in; they are history, not a
version input.

`.github/scripts/verify_release_immutability.py` enforces the `gradle.properties` format (four parts,
BUILD `0`) in CI.

## Immutable build identity and minor-grouped GitHub Releases

Every published build keeps its own permanent four-part Git tag:

- exact build tag: `<major>.<minor>.<patch>.<build>`
- grouped release tag: `<major>.<minor>`
- grouped release title: `The Aive <major>.<minor>`

For example, `0.92.44.3364` and `0.92.46.3366` remain immutable exact-build tags, but their APK, DEB,
MSI, and DMG files are collected under the single GitHub Release `0.92`.

Asset filenames always include the full four-part version so several builds can coexist in one
release without clobbering each other. A grouped release may gain new build assets and refreshed
release notes, but an existing asset name may never be replaced with different bytes.

Older per-build GitHub Release objects are migrated into their minor release when the centralized
publisher encounters them. Migration moves their assets into the minor release and deletes only the
old Release object; the exact four-part Git tags remain intact.

The grouped tag is created when that minor line is first published and is not moved afterward. Exact
build tags are also never moved. (The workflow step that publishes it is still named "Publish grouped patch release" in `multiplatform.yml`; the grouping the changelog and the central `minor-grouped-release` action describe is per `MAJOR.MINOR`.)

## Centralized release policy

Version derivation and GitHub Release policy are owned by `HereLiesAz/workflows`, not by Aive-local
shell logic. The shared `four-part-version` action replaces only BUILD with the GitHub Actions run
number and exports the resulting version to build steps. The shared `minor-grouped-release` action
owns exact-build tags (best effort: GitHub refuses an Actions token creating a tag when workflow files changed since the last tag, which warns and does not block publishing), minor grouping (one GitHub Release per `MAJOR.MINOR`, e.g. `0.60`, holding every build's uniquely named assets without overwriting), legacy release migration, collision checks, prerelease state,
and idempotent asset publication.

Aive's workflow is responsible for producing and naming Aive-specific artifacts; it delegates
version/release semantics to the centralized workflow repository.

## Platform package metadata

Android `versionName` uses the full four-part version. Android `versionCode` is a separate
monotonic integer required by Google Play. There is one scheme for both flavors (one application id): the counter
in `version.properties` (`versionCode=`), which the central Play release increments by one per release. The GitHub
build in `multiplatform.yml` reads that same value.

Native desktop packaging tools impose stricter three-part numeric-version rules. Installer metadata
therefore uses `1.(MAJOR×200+MINOR).BUILD`, preserving a monotonically increasing package version
for every CI build while leaving the public Aive version untouched. For example, public
`0.9.6.412` packages as native version `1.9.412`, and the `0.105` line as `1.105.<build>`. Downloadable filenames always use the full four-part public version. The GitHub Release container
uses the two-part `MAJOR.MINOR` line while the exact build remains visible in the filename and immutable
four-part Git tag.

Known constraint: `desktopApp/build.gradle.kts` fails the build unless public MAJOR is `0..1`, MINOR is
`0..199`, `MAJOR×200+MINOR` is at most 255 (so 0.199 or 1.55 at most), and BUILD is `0..65535` (package-manager limits on
a version component). Because BUILD is
`github.run_number`, desktop packaging will stop building once the run number exceeds 65535 unless the
encoding is revised.

The running app reads its own version back from the installer's (`DesktopUpdateOffer.LINE_FACTOR`) to tell whether a release is newer.
`DesktopUpdateOfferEncodingTest` fails if the two factors ever differ.

## Saved runs and newer entries

`VerificationPolicy.Deterministic` (a step's compiled output check) is an additive entry of a stored type. A build that does not know it cannot read a saved swarm or run that holds one, so after a swarm that uses it has been saved, going back to an older build means starting that swarm again. `TaskDefinition.optional` and `TaskRun.lastFailure` are new fields with defaults and read as before in older data.
