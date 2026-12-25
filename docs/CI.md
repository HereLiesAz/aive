# CI

Current. What runs on GitHub, and the three rules that keep `main` readable. Gradle never runs locally; CI is the check.

## Runs are not cancelled on the default branch

`android-ci.yml`, `multiplatform.yml` (Build and Deploy) and `rust.yml` use a concurrency group per pull-request ref (a newer push cancels the older PR run) and a group per commit for every other run. A group per ref with `cancel-in-progress: false` is not enough: GitHub keeps one pending run per group and replaces the older pending one, so a burst of merges left no commit with a finished run. The central controller in `HereLiesAz/workflows` already leaves default-branch runs alone, so nothing there changes.

## Kotlin parity-oracle tests (informational)

The Kotlin memory, habit and macro code is being ported to Rust and its Kotlin tests are the parity oracle, so they are never deleted, skipped or weakened. A few pin superseded behaviour and stay red on purpose. They would turn the gating step red, so they move out of it and still run:

- `.github/parity-oracle-tests.txt` is the one list (`Class` or `Class.method` per line).
- `:shared:desktopTest` (the gate; Android CI names it beside `./gradlew test`, which does not run it) excludes exactly those entries.
- `:shared:desktopParityOracleTest` runs exactly those entries. CI runs it as a `continue-on-error` step ("Kotlin parity-oracle tests (informational)"), writes its outcome to the job summary and to the `ci-report` summary, and uploads its XML with the shared test reports.

When a Rust port supersedes a Kotlin test, delete the test together with its Kotlin code and remove its line from the file. Never add a line for a test that is red for any other reason.

## Desktop installer legs

Windows and macOS run `:shared:desktopTest :desktopApp:test` before packaging. `FfmpegFilmPlanTest` needs a real `ffmpeg`, which those legs now install. The package step failed on the Linux leg because `desktopApp/build.gradle.kts` limited the encoded installer version to MINOR 0..99 and the line is 0.101; the middle part is now `MAJOR * 200 + MINOR` (at most 255).
