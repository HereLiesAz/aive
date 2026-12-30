# Dependencies

What is pinned or held back, and why. Versions are in `gradle/libs.versions.toml` unless another file is named.

## The rule

Take the latest stable release that Android can run. Never take an alpha, beta, release candidate or nightly. The app supports Android API 26 (`minSdk`) without core-library desugaring, so a library that calls newer Java or Android methods can compile and then fail on an older phone.

## Held back

- **JGit 5.13.x.** Versions 6 and 7 call methods Android has only from API 31 to 34, such as `InputStream.readNBytes`, and fail on older phones. Dependabot skips JGit major versions. A major update needs API 26 device tests of local Git in a minified release first, or `minSdk` 33.
- **JDK 21.** JDK 25 is not verified with the Android build tools for API 26.
- **`tokenizers` 0.23.2** (`native/djl-tokenizer`). The library is built for DJL's Java interface, which needs offsets, word and sequence ids, the special-token mask and overflows. Version 1.0.0 does not have them.
- **quickjs4j: the core artifact only.** Its engine uses methods from API 30 to 33, so Android offers the script sandbox from API 33.

## Pinned for security

- **Bouncy Castle 1.87.** `cryptography-provider-jdk-bc` 0.6.0 brings in a vulnerable 1.83.
- **Floors for transitive libraries** are in `gradle/security-floors.settings.gradle.kts`: Jackson core and databind, Bouncy Castle, JDOM, jose4j, the Kotlin Gradle plugin, commons-lang3, HttpClient and Guava. Add a floor only there. The Kotlin Gradle plugin floor must not be below the project's own Kotlin version.
- **GitHub Actions** from other owners are pinned to a full commit SHA with the version in a comment. `HereLiesAz/workflows` stays at `@main` ([accepted risk](THREAT_MODEL.md#accepted-risks)).

## Platform limits

- LiteRT-LM's Android library has only `arm64-v8a` and `x86_64`.
- JGit and DJL bring in the JNA jar. On Android it is excluded, because the JNA AAR already holds the same classes.

## Tests only

- **Robolectric 4.18.1** runs the Android service tests in `androidApp`. It downloads Android's framework jar from Maven Central the first time a test needs it, so those tests need a network once.

## Our own libraries

Conveyance, H2G2 (`conveyance-h2g2`) and Otherwise come from JitPack ([Updating H2G2](BUILDING.md#updating-h2g2)). The AzNavRail update libraries are pinned to a commit in `androidApp/build.gradle.kts`.

## Python

The version ceilings in the training notebooks' `%pip` lines are deliberate. `tools/specialist_optimization` pins `dspy`.

## Automatic updates

`.github/dependabot.yml` covers Gradle, GitHub Actions, npm (`/`, `/connector`, `/relay`), Cargo (`/native/djl-tokenizer`, `/native/bitcos`, `/rust`) and pip (`/tools/specialist_optimization`).
