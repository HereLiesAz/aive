<p align="center"><img src="branding/aive_banner.png" alt="The Aive: living swarm orchestration" width="100%"></p>

# The Aive

---

Back when ChatGPT hit the stage, before it was something OpenAI offered themselves, curious about hacking an LLM to get it to do things it wasn't supposed to, I remember being amazed by all the pseudo-GPTs and what they were able to do. Gemini popped out shortly after, having been called Bard, and it's what I had access to. Google's Agent Development Kit wasn't even heard of back then, and this project started as a way to get LLMs to legitimately talk to themselves. And with those pseudo-GPTs in mind, the idea of chaining them together to follow a production workflow came out.

This project was abandoned until TMux Orchestrator hit the scene, and I realized I'd missed out on bringing that idea to life. Then the ADK hit (weirdly softly) and I picked it up again, under the name Geministrator. And Google released Jules, so I assumed there wasn't much need for this idea, turning it into what became IDEaz. But I guess I'm just slow, because immediately after I restarted, all sorts of apps like IDEaz came out, so that was abandoned too.

Come to find out, both are now entire markets of their own, with very valuable companies in both. Shoulda stuck with it. So I've begun again--no time like the present and all--first building Geministrator into The Aive, and later I'll pick up IDEaz again.

---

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
