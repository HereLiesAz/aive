# CI

What runs on GitHub. Gradle never runs locally; CI is the check.

- **In this repository:** Android CI (`android-ci.yml`), Build and Deploy (`multiplatform.yml`), BITCOS Engine, Dependency Submission and Termux proot watch.
- **Centrally, in `HereLiesAz/workflows`:** the Rust workspace, every release (Android GitHub Release, Desktop Release, Android Play Release), the relay and connector deploys, Live Runtime Verification and Orchestration Specialist Training. Their files here only hand off, so a green hand-off is not a green run.

Outcomes and logs: [`.github/workflows/README.md`](../.github/workflows/README.md).

## Runs are not cancelled on the default branch

`android-ci.yml` and `multiplatform.yml` use one concurrency group per pull request and one per commit for every other run, with `cancel-in-progress: false`. A run that has started always finishes. In a pull request, a newer push replaces only a run that is still waiting. On `main` each commit has its own group: one group per branch would let GitHub replace the older waiting run, and a burst of merges would leave commits with no finished run.

## Desktop installer legs

Windows and macOS run `:shared:desktopTest :desktopApp:test` before packaging. `FfmpegFilmPlanTest` needs a real `ffmpeg`, which those legs install.
