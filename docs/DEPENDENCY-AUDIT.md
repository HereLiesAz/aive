# Dependency audit (Gradle build)

Owner rule: every library, module, dependency and toolchain is on the **latest stable release that Android can handle** ("like Kotlin"). Never alpha, beta, RC, nightly or snapshot. "Android can handle" means it builds here and the app's Android constraints still hold: `minSdk 26`, `compileSdk`/`targetSdk 37`, the AGP / Gradle / Kotlin / Compose matrix, R8-minified release builds, Java 21 sources desugared by D8, and no core-library desugaring (not configured).

Looked up on 2026-12-19 from Maven Central `maven-metadata.xml`, Google Maven `group-index.xml` / `maven-metadata.xml`, and `services.gradle.org/versions`. The "Status" column is kept current by each upgrade PR (see [`../CHANGELOG.md`](../CHANGELOG.md) for what each compiled and ran).

Scope: everything the Gradle build resolves (`gradle/libs.versions.toml`, the Gradle wrapper, plugin versions, hard-coded coordinates in `*.gradle.kts`, `buildSrc`, and the floors in `gradle/security-floors.settings.gradle.kts`). The npm, Cargo and GitHub Actions ecosystems are covered by Dependabot, not by this table.

## Toolchain

| Item | Was | Latest stable | Decision | Reason |
|---|---|---|---|---|
| Gradle wrapper | 9.9.3 | 9.9.4 | **upgrade** (cluster 1) | Patch release; the wrapper's SHA-256 is updated with it. 9.10 and 10.0 exist only as milestone / nightly. |
| Android Gradle Plugin (`agp`) | 9.5.3 | 9.5.3 | stay | Already the newest stable; 9.7.0-alpha01 is the only newer build. |
| Kotlin (`kotlin`, KGP, compose compiler, serialization plugin) | 2.4.21 | 2.5.0 | **upgraded** (cluster 2, done) | 2.5.0 is final (2.5.0-RC2 preceded it). |
| Compose Multiplatform (`compose`) | 1.12.2 | 1.13.0 | **upgraded** (cluster 2, done) | Stable; 1.14.0-alpha01 is not taken. |
| JDK / `jvmTarget` / Java source level | 21 | 25 (LTS) | stay | JDK 21 is the documented build JDK (`docs/BUILDING.md`); AGP/D8 desugaring of Java 25 sources is not something this audit could verify on API 26. Not a regression risk worth taking for no feature need. |
| `compileSdk` / `targetSdk` | 37 | 37 | stay | Already the newest platform. |
| `minSdk` | 26 | n/a | stay | A product constraint, not a version to chase. |
| foojay toolchain resolver plugin | 1.0.0 | 1.0.0 | stay | Newest stable. |

## Libraries (`libs.versions.toml`)

| Item | Was | Latest stable | Decision | Reason |
|---|---|---|---|---|
| `androidx.activity:activity-compose` | 1.13.0 | 1.13.1 | **upgraded** (cluster 3, done) | Stable patch. 1.14.0-alpha03 not taken. |
| `androidx.fragment:fragment` | 1.9.1 | 1.9.2 | **upgraded** (cluster 3, done) | Stable patch. |
| `androidx.work:work-runtime-ktx` | 2.10.1 | 2.12.0 | **upgraded** (cluster 3, done) | Stable; needs compileSdk 36+ (we use 37). |
| `androidx.core:core` (hard-coded in `androidApp`) | 1.19.1 | 1.20.0 | **upgraded** (cluster 3, done) | Stable. |
| `androidx.javascriptengine` | 1.1.1 | 1.1.1 | stay | 1.2.0-alpha01 is the only newer build. |
| `androidx.webkit` | — | 1.18.0 | added | User-agent client hints for the web sign-in views. 1.19.0-alpha not taken. |
| `androidx.test:runner` | 1.7.0 | 1.7.0 | stay | 1.8.0-alpha04 is the only newer build. |
| `kotlinx-coroutines` (core, guava, test) | 1.11.0 | 1.11.0 | stay | Newest stable; 1.12.0-rc01 is a release candidate. |
| `kotlinx-serialization-json` | 1.13.0 | 1.13.0 | stay | Newest stable. |
| `ktor` (client, server, serialization) | 3.6.2 | 3.6.3 | **upgraded** (cluster 4, done) | Stable patch. |
| `multiplatform-settings` | 1.3.0 | 1.3.0 | stay | Newest stable. |
| `sqldelight` (runtime, drivers, plugin) | 2.4.1 | 2.4.1 | stay | Newest stable. |
| `onnxruntime` (JVM, GPU, Android) | 1.32.0 | 1.32.0 | stay | Newest stable on Maven. |
| `litertlm` (LiteRT-LM) | 0.20.0 | 0.21.0 | **upgraded** (cluster 4, done) | Stable on Google Maven; Android minSdk 24, ours is 26. |
| `play-billing` | 9.1.0 | 9.2.1 | **upgraded** (cluster 3, done) | Stable on Google Maven. |
| `commons-compress` | 1.28.0 | 1.28.0 | stay | Newest stable. |
| `djl` (tokenizers) | 0.40.0 | 0.41.0 | **upgraded** (cluster 4, done) | Stable; the Rust JNI library it ships is unchanged in role. |
| `kmp-zip` | 2.1.0 | 3.0.0 | **upgraded** (cluster 4, done) | Major version; compiled unchanged and the Azphalt package tests passed. |
| `cryptography` (whyoleg) | 0.6.0 | 0.6.0 | stay | Newest stable. |
| `bouncycastle` | 1.87 | 1.87 | stay | Newest stable. |
| `quickjs4j` | 0.1.1 | 0.2.0 | **upgraded** (cluster 4, done) | Pre-1.0 minor; `QuickJsScriptSandboxTest` and the HostBridge tests pass. Since 2026-12-25 the artifact is `quickjs4j-core` (no Jackson), on desktop and Android; Endive (Java 11+) calls some API 30–33 members, so Android offers the sandbox from API 33. |
| `jna` (`net.java.dev.jna`, jar for the desktop, AAR for Android) | none | 5.19.1 | **added** | Newest stable on Maven Central (read 2026-12-20). The UniFFI Kotlin bindings of `rust/crates/aive-ffi` load through it; the AAR carries `libjnidispatch.so`. |
| `jogamp` (JOGL, GlueGen) | 2.6.0 | 2.6.0 | stay | Newest stable. |
| `conveyance`, `conveyance-h2g2` | 0.5.2 / 0.7.6 | JitPack (own account) | stay | Own libraries resolved from JitPack, not versioned against a public index; bump with their releases. |
| `AzNavRail` updates-compat (hard-coded commit hash) | `7052fed…` | n/a | stay | A commit-pinned artifact published to the `update-maven` branch, not a release; there is no stable version number to compare. |

## JGit (the Android floor)

| Item | Was | Latest stable | Decision | Reason |
|---|---|---|---|---|
| `org.eclipse.jgit` | 5.13.5.202508271544-r | 7.8.1.202611041320-r (6.10.1 is the last 6.x) | **stay** | Evidence below. 5.13.5 is the newest 5.13 release. |

Evidence (2026-12-19). Class-file level is not the obstacle: 6.x is Java 11 (class version 55) and 7.x is Java 17 (class version 61), which D8 reads. The obstacle is library API. Every `java.*`/`javax.*` member referenced by the JGit 5.13.5, 6.10.1 and 7.8.1 jars was extracted with `javap` and looked up in the Android 36 `api-versions.xml` (`since` per member). The 5.13.5 jar has no reference newer than API 26 (the only hits are overloads of `Integer.parseInt`, `Arrays.equals`, `Deflater.setInput` and the like whose `byte[]` / `CharSequence` forms older than 26 are the ones called). The 6.10.1 and 7.8.1 jars add real references to members that do not exist on API 26: `InputStream.readAllBytes`, `InputStream.readNBytes`, `InputStream.transferTo`, `OutputStream.nullOutputStream` (API 33), `String.strip`, `String.stripTrailing` (33; 7.x also `String.isBlank`), `Optional.isEmpty` (33; 7.x also `Optional.orElseThrow()`), `Collectors.toUnmodifiableList` (33), `Byte.compareUnsigned` and `Duration.toMillisPart` (31), and in 7.x `Stream.toList` (34), `List.copyOf` (31). D8 backports some static helpers but cannot add instance methods to platform classes such as `InputStream`, and core-library desugaring is not configured and does not cover `InputStream`. Loose-ref reading (`RefDirectory`) goes through `readNBytes`, so a JGit 6/7 clone or fetch on API 26 to 32 would throw `NoSuchMethodError`. The `.github/dependabot.yml` ignore for major updates therefore stays. Revisit when `minSdk` reaches 33.

## Security floors (`gradle/security-floors.settings.gradle.kts`)

These are minimum versions forced onto transitive requests, not pins to the newest release. They are raised to the newest stable when that is a compile-checked change (cluster 5).

| Item | Was | Latest stable | Decision | Reason |
|---|---|---|---|---|
| `kotlin-gradle-plugin` | 2.4.21 | 2.5.0 | **raised** with Kotlin (cluster 2, done) | The floor must not sit below the project's own Kotlin. |
| `jackson-core` / `jackson-databind` | 2.22.4 | 2.23.1 | **raised** (cluster 5, done) | Arrives only transitively. |
| `bcprov-jdk18on` / `bcpkix-jdk18on` | 1.86 | 1.87 | **raised** (cluster 5, done) | Library already uses 1.87. |
| `commons-lang3` | 3.21.0 | 3.22.0 | **raised** (cluster 5, done) | Transitive only. |
| `jdom2` | 2.0.6.1 | 2.0.6.1 | stay | Newest stable. |
| `jose4j` | 0.9.7 | 0.9.7 | stay | Newest stable. |
| `httpclient` (4.x) | 4.5.14 | 4.5.14 | stay | Newest 4.x. |
| `guava` | 33.7.2 | 33.8.0 | **raised** (cluster 5, done) | Both `-jre` and `-android` flavours exist at 33.8.0. |

## `buildSrc`

Uses only the `kotlin-dsl` plugin (its version follows the Gradle wrapper) and no external coordinates. Nothing to upgrade.
