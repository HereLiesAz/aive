# Workflow Add-Ons Architecture

Status: the engine described here is built (repository client, package verification, installers, the model registry, the mediator). The Store's screen was deleted in the consolidation (0.91) and returned as a **Store** section of Settings (`StoreSection.kt`): on Android, `AndroidAzphaltHost` builds an `AzphaltStoreService` and hands `App(...)` the service and any `.azp` file the system opened (`ACTION_VIEW` / `ACTION_SEND`). The section searches workflow and role packages; a tap *prepares* one (`prepareInstall`: downloaded, verified, read) and shows who signed it, what it adds, what it lets the package use and what it needs first, and only **Install** installs it (**Install anyway** where the signer is not trusted, **Accept the new publisher** where it changed). A package file the system hands over opens Evolve on the Store and is prepared the same way (`prepareLocalInstall`). Model packages are in it too (`prepareModelInstall`, the same reading of who signed it and how big it is, then `installModel`; an installed model has a **Remove**). Language-model packages (`prepareLlmInstall`, with their key taken under Sources), and plain text-data packages (the Bisociation seed pack and lexicon, role kits), are listed too. A workflow or role package can be removed: its hives are deleted and its roles stay. Where this document says "the Store", it means that engine. See [`tasks/consolidation-plan.md`](../archive/consolidation-plan.md).

The Aive consumes Azphalt `kind:"workflow"` and `kind:"role"` packages so workflows and reusable
roles can be installed without exposing Aive internals to third-party packages. The Store also
discovers `kind:"asset"` packages in Azphalt's `model` media domain so compatible ONNX, TFLite,
LiteRT, task, and speech-model assets can be offered by The Aive.
It also lists `kind:"llm"` packages that it can call directly (see **Language models from the
Store** below).

## Host identity and catalog discovery

The current Azphalt host ID is `com.hereliesaz.aive`, with the `aive.workflow.v1` and `aive.role.v1`
manifest formats. A package is accepted only when it is global or targets that host ID and uses those formats.

The Store requests workflow and role packages plus model-domain asset packages from the Repository API using the current Aive host ID.
If an app-scoped search incorrectly returns an empty first page while the unscoped repository catalog
is healthy, the client performs one defensive unscoped retry and filters the returned summaries
locally using `targetApps`. Only packages that are global or target `com.hereliesaz.aive` survive that fallback.

This fallback is a resilience mechanism, not a replacement for correct repository indexing. The
centralized Azphalt deployment workflow verifies both the generated catalog and the live
`azphalt.store/packages` endpoint contain known Aive workflow/role packages after deployment.

Model assets have their own install lifecycle and are never sent through the workflow/role installer.

## Language models from the Store

Azphalt `kind:"llm"` packages describe an off-device language model or model-backed agent endpoint.
The Aive uses `endpoint`-tier packages for which it has a direct protocol adapter. `openai-chat`
remains the common one-shot text path; `moyai-session` maps a durable self-hosted Moyai workspace
onto Aive's existing `AgentProvider` lifecycle. Direct endpoint URLs must resolve to HTTPS and every
package must disclose `dataHandling`. `sandbox-weights` packages and runner-only packages are not
listed because The Aive does not provision their GitHub sandbox.

- **Install:** the Store downloads the `.azp` and verifies its integrity, signature, publisher pin,
  revocation and `compat`. It reads the `llm` block from the signed manifest, not from the
  repository's summary, and shows where prompts go (`dataHandling`) and whether a key is needed. The
  package's setup script never runs, and no GitHub access is used.
- **Provider:** an installed package is recorded in `StoreLlmProviders` (settings key
  `aive.azphalt.installed-llms.v1`) as provider `azphalt:<package id>`. `ProviderCatalog.entries`
  and `HostedLlmProviders.entries` append these after the built-in providers. The protocol chooses
  the adapter: `openai-chat` uses `TextLlmProvider`; `moyai-session` uses the native
  `MoyaiProvider`. Role routing, memory stages, planning, approvals, and workflow state remain
  provider-neutral. Built-in ids cannot be shadowed.
- **Connect:** an installed package is linked like any other Source (Settings, Sources). A key-optional package links with a blank
  value stored as the `anonymous` credential. API keys and optional connection passwords live only
  in the platform credential store. Moyai's model/provider keys remain on the self-hosted Moyai
  server; Aive stores only its HTTPS endpoint and, when required, the Moyai workspace password.
- **Remove:** disconnects the provider (deleting its key) and forgets the package.

Only Android builds the Store service today, so installs can only happen there.
On Android, The Aive currently accepts every model asset type defined by Azphalt:
`onnx`, `tflite`, `litert`, `task`, `sherpa-bundle`, `vosk-bundle`, and generic `model`.
Generic model packages are routed from their materialized contents when a known concrete format is
detectable.

A LiteRT-LM model (`.litertlm`, the container the on-device runtime runs; it starts with the bytes `LITERTLM`, not a TFLite
header) installs as a generic `model` asset that declares `requirements.runtime: "litert-lm"` (or whose file is named
`*.litertlm`). The installer checks the container header and registers the backend `litertlm-android`. The asset's `params`
tell the runtime how to talk to it: `chatFormat`, `toolFormat`, `contextTokens`, `modalities`. A model whose
`modelLicense.commercialUse` is anything but `true` shows its licence terms and must be accepted before the install
proceeds. The two LFM3 packages (`lfm3-1-7b`, `lfm3-vl-2b`, in `docs/azphalt-packages/`) are examples; see
[`docs/Liquid-LFM3.md`](../Liquid-LFM3.md). Installing one does not yet make it run: nothing reads a store-installed model.

Model installation:
- verifies the signed `.azp` package and revocation state before mutation;
- verifies every remote model member against its declared SHA-256 digest and supports resumable downloads;
- materializes bundled and remote multi-file assets into app-private storage;
- validates ONNX graphs through the bundled ONNX Runtime, validates TFLite/LiteRT flatbuffer headers,
  validates task bundles, and checks the required Sherpa/Vosk bundle structure;
- records the concrete installed artifact path, backend, role, package/version, and digest in the
  durable inference-model registry;
- replaces updates transactionally with rollback to the previous files and registry entries on failure;
- removes both files and registry entries on uninstall;
- receives Android ACTION_VIEW/ACTION_SEND imports (the manifest declares them and `MainActivity` passes the request to `App`) for the same trust/install path, which opens Evolve on the Store.

Model-license metadata is surfaced in the install review before mutation. Model files remain owned by
the Azphalt model installer; the inference registry stores identity and resolution metadata rather than
duplicating weights.

A failed repository request must surface as an error. A legitimately empty compatible catalog is
reported separately from transport/server failure; whatever surface draws the Store must not quietly translate a failed refresh
into "0 installed" or "no packages."

Store failures are observable. `AzphaltStoreService.snapshot()` runs each phase (catalogue index, search,
installed packages, updates, withdrawn-package check) under `storeStep`, which logs the exception class,
message and stack through `platformDebugLog` and rethrows an `AzphaltStoreStepException` that names the
phase and keeps the original cause. A surface for it should show a plain-language message that names the step
and offer the exception class, message and causes as details, so
a failure with no message of its own is never shown as a bare generic (`AzphaltStoreDiagnostics.kt`). Cancellation is never reported as a
failure. The repository publishes package size as `bytes`; `AzphaltPackageSummary.sizeInBytes` reads
`bytes` or the older `byteSize`.

Azphalt package verification checks the exact archived `manifest.json` bytes against the detached Ed25519 signature before considering publisher trust. On Android, the verifier explicitly selects the bundled BouncyCastle JDK provider (`AzphaltCryptographyProvider.android.kt`), as Android's default provider is not a portable Ed25519 implementation across the supported API levels. `AzphaltPackageRuntimeTest` checks the published independent Azphalt signature vector and rejects even a one-byte manifest change. The release R8 rules preserve BouncyCastle's reflectively registered EdEC mapping and signature/key factories rather than removing the verifier's implementation. Signature verification remains mandatory; publisher pinning and revocation checks are unchanged.

On Android the Store and model downloads use Ktor's OkHttp engine (the platform TLS stack and system
trust), not CIO's own TLS implementation, and `androidApp/proguard-rules.pro` keeps the
kotlinx.serialization serializers, Ktor, and the `azphalt` models that release builds decode from JSON.

## NEVER EXPOSE

The following internal platform capabilities MUST NEVER be exposed to the add-on layer:

- The Memory layer (`MemoryMicroAgent`, `MemoryMicroAgentDeploymentManifest`, embeddings, etc.)
- Provider credentials and platform credentials
- Raw filesystem paths
- Internal persistence implementations
- Raw `AgentProvider` or `TaskExecutorIntegration` instances

## Mediated Contracts

All operations exposed to add-ons are strictly mediated. Add-ons request operations symbolically
(for example via symbolic UI actions), and The Aive interprets and executes those requests only when
the package has the corresponding granted `HostPermission`.

Workflow/role installation materializes validated definitions into Aive's normal workflow/role
repositories. The add-on does not receive direct access to those repositories.

## Native Declarative Screens

Add-ons can provide declarative UI structures such as `AddonScreen` (`addons/AddonScreen.kt`), which The Aive is meant to render
natively. Nothing in the world draws an `AddonScreen` today. Add-ons never load arbitrary HTML/JS or custom bytecode into the host.
