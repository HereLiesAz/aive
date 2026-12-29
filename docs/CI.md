# CI

Current. What runs on GitHub, and what keeps `main` readable. Gradle never runs locally; CI is the check.

## Runs are not cancelled on the default branch

`android-ci.yml`, `multiplatform.yml` (Build and Deploy) and `rust.yml` use a concurrency group per pull-request ref (a newer push cancels the older PR run) and a group per commit for every other run. A group per ref with `cancel-in-progress: false` is not enough: GitHub keeps one pending run per group and replaces the older pending one, so a burst of merges left no commit with a finished run. The central controller in `HereLiesAz/workflows` already leaves default-branch runs alone, so nothing there changes.

## Desktop installer legs

Windows and macOS run `:shared:desktopTest :desktopApp:test` before packaging. `FfmpegFilmPlanTest` needs a real `ffmpeg`, which those legs now install. The package step failed on the Linux leg because `desktopApp/build.gradle.kts` limited the encoded installer version to MINOR 0..99 and the line is 0.101; the middle part is now `MAJOR * 200 + MINOR` (at most 255).
