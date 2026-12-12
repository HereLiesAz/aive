<p align="center"><img src="branding/aive_banner.png" alt="The Aive: living swarm orchestration" width="100%"></p>

# The Aive

Living swarm orchestration. You say what you want done; the queen breaks it into work, a creature hatches for each piece in a 3D world drawn from what the work is actually doing, and you are asked only what is yours to decide. A piece of work can be done by a model, a person, or a system such as GitHub Actions, a test runner or a deployment job: progress belongs to the work, not to whoever does it.

One screen, no flowchart: the world, with a thin HUD over it (the wordmark, a view button, a mailbox for what waits on you, and a rail of places along the bottom: Colony, Train, Memory, Evolve, Settings).

Targets: Android (`com.hereliesaz.aive`, Google Play and GitHub-release builds), Desktop JVM, a headless JVM engine (CLI and daemon), and the web (WebAssembly).

## Building

Requirements: JDK 21, the Android SDK (the project reads `local.properties` or `ANDROID_HOME`), and for the Android and desktop builds a Rust toolchain with `cargo-ndk`, because `native/` is compiled during the build.

~~~
./gradlew test                              # unit tests, all targets that run on the host
./gradlew :androidApp:assemblePlayDebug     # or assembleGithubDebug
./gradlew :desktopApp:run                   # desktop app
./gradlew :cliApp:installDist               # headless engine: cliApp/build/install/aive/bin/aive
npm --prefix relay test                     # relay Worker tests (Node 20+, no install step)
~~~

## Documentation

Everything, including the repository map, release signing and the privacy policy, is indexed, and marked current, design or archive, in [`docs/README.md`](docs/README.md).

## License

Open source under the [Apache License, Version 2.0](LICENSE), commercial use included. Path-by-path layout: [LICENSING](LICENSING). Third-party notices: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
