# Persistence

A workflow must survive Android process death, a desktop restart, or a provider session that outlives the app. Durable workflow state is therefore part of the engine's contract, not UI state.

## The workflow store

`WorkflowPersistenceFactory.durable` is the one store in a process. It is `SqlWorkflowPersistence`: SQLite through SQLDelight, one row per project, definition, run, event, role, artifact and approval gate (`shared/src/commonMain/sqldelight-workflow`).

- Android: `aive-workflows.db`. `AndroidWorkflowPersistence.install(context)` must run first; `MainActivity` does it.
- Desktop: `~/.aive/workflows.db`.

One writer works at a time, and a change to several rows is one transaction. A decision on an escalated failure updates the gate, the run and the event together, so they cannot come back in a split state.

**Damaged rows.** A row that cannot be decoded is set aside, not treated as a damaged store. Reads skip it, its payload is kept in the `meta` table under a `quarantine:` key, and `quarantinedRecords` lists it. One bad row therefore never leads to `recoverFromCorruption()`, which clears every record. Where the store itself cannot be read, the startup card offers **Try again**, **Save a copy** (`exportDamaged()`: every record that can be read, as raw text, in one JSON file the keeper places; it is not sealed) and **Start fresh**.

**The JSON format.** Rows hold the JSON defined with `SettingsWorkflowPersistence`, and whole-store snapshots and `.ive` files use the same (`PersistenceSnapshots.kt`). `SettingsWorkflowPersistence` is also a complete store, one snapshot in platform settings with a journal of events for each run. The apps do not use it as their store.

### Why SQL and not one snapshot

A settings snapshot is rewritten and decoded whole on every write and read, so its cost follows the user's history and not the active run. `StorageScaleMeasurementTest` keeps N runs of a 15-task workflow with three texts of about 4 KB for each task and times one `runs.put` and one `runs.get` (median of nine, desktop JVM):

| Runs kept | Settings snapshot | put | get |
|---|---|---|---|
| 10 | 1.9 MB | 16 ms | 6 ms |
| 50 | 9.6 MB | 83 ms | 40 ms |
| 150 | 28.8 MB | 313 ms | 115 ms |
| 300 | 57.6 MB | 754 ms | 249 ms |

An ordinary test run does a small sweep. `AIVE_STORAGE_SCALE=full ./gradlew :shared:desktopTest --tests '*StorageScaleMeasurementTest*'` repeats the full one, which takes most of an hour, and writes both stores side by side to `shared/build/reports/storage-scale.txt`.

## Schema versions

The schema is **3**.

- `2` made task definitions and task runs executor-neutral. A stored task or run from schema `1` with a role and no executor becomes `TaskExecutor.RoleAgent`.
- `3` puts the task attempt in provider and GitHub artifact IDs, so evidence from a failed attempt cannot collide with the current one.

A migration keeps IDs, statuses, attempts, provider run IDs, artifacts, blocking reasons and progress, and is written back at once. A reader refuses a snapshot from a newer schema and leaves its bytes alone. An incompatible change needs an explicit migration, never a silent reinterpretation or an empty snapshot in its place.

## Resuming

A task that already has an external or provider run ID reconnects to that run. A restart must not create the same external work twice.

`TaskRun` keeps these apart, so a build, a deployment or an approval can resume without posing as an agent session:

- `executor`: the resolved `TaskExecutor`
- `assignedRoleId`: the optional responsibility
- `assignedProviderId`, `providerRunId`: agent work
- `externalRunId`: a system executor's run

One stored definition is repaired on resume. A `node-creature-rig-pipeline` whose **only** validation error is the `batch-review → qc-audit → rig-01` cycle loses the wrong dependency of `batch-review` on `qc-audit`. The corrected definition is stored before the run reconnects, and nothing else in the run changes. No other invalid graph is rewritten.

## Project files

A project file has the extension **`.ive`**. It is a versioned wrapper around the workflow format for one project: its definitions, runs, events, artifacts, gates and the roles it needs. It never holds credentials.

- **Export:** Settings › Setup file writes the current project to a file, signed with this device's key (`ExportedBundleSignature`, HMAC-SHA256; the key never leaves the device's private settings). The same section exports and imports the app's setup, which is a different file.
- **Import:** when the app starts with no project, it looks at the project files in the platform's Aive project directory and the ones it remembers (`ProjectFileService.detected`). The first one this device signed, unchanged, is imported (`ApplicationRuntime.importProjectFile`). Any other is held: a startup card says that it is unsigned, signed on another device, or changed after it was signed, and the keeper opens it or leaves it (`HeldProjectCard`). Nothing from a held file is stored before that. The signature is symmetric, so only the device that made it can check it, and reinstalling the app makes a new key. **Settings › Setup file › Import a neighborhood** picks any other file (`ProjectFileService.chooseAndRead`), says what is in it and what its signature is worth (`previewProjectFile`) and brings in the parts the keeper leaves switched on: each hive (with the hives it runs and the roles it names), the past runs of those hives, and every other role (`ProjectFileChoice`, `partsToImport`).

An import merges the project into the local store and leaves other projects alone. At the first start the runtime is then rebuilt, so the imported roles and workflows are active before the project opens. An import the keeper chose never replaces a project, hive, run or role that is already here, and leaves the swarm on screen alone; with no project here, it opens the imported one. A past run of a hive that differs here carries the file's own validated hive, so it is drawn as it ran.

## Other durable state

| What | Where |
|---|---|
| Memory | one SQLite database for each run's bank: desktop `~/.aive/memory/banks/`, Android `aive-memory-w-*.db`. See [the memory layer](../Memory-layer.md#workflow-banks-and-lineage) |
| Habit replay ledger | desktop `~/.aive/habit-replay.db`, Android `aive-habit-replay.db` |
| The keeper's choices and drafts | `DurableUiStateStore` (`aive.ui-state.v1`): prompt history, tutorial progress, which Sources are on, the model and thinking chosen for each, proposals |
| The world | the camera scheme (`aive.view.pointer-scheme.v1`) and the layouts (`SpatialHiveLayoutStore`) |
| Secrets | the platform's credential store only |

When the running build's major or minor version differs from the one that last wrote the UI store, "where I was" keys are forgotten (`UiStateVersionGate`). Drafts and choices stay.

Settings keys start with `aive.` or `geministrator.`. Both are current names.

On Android, private settings, UI state and remembered text are separate preference files, and all three are excluded from backup.

### Android identity

An application ID defines the sandbox: change it and Android installs a different app with different data and Keystore access. Both flavors use `com.hereliesaz.aive`, and it must not change. Only the GitHub flavor's manifest asks for permission to install packages, to update itself from GitHub Releases. The Play flavor tells the user and links to Google Play.

## Secrets

`WorkflowPersistence` must never contain provider API keys, OAuth tokens, passwords, signing keys, keystore contents, service-account credentials or any other secret value. A workflow may carry the **name** of a secret, not the secret.

Saved secrets are written to the credential store before the UI says they are saved. Unsaved password or token text is never copied into settings.

Sources take keys. On Android a Source's page also offers its account sign-in (`SourceAccountSignIn`): OpenRouter's PKCE flow (`AndroidOpenRouterAccountAuthorization`), and a device-code flow for Hugging Face and Pollinations (`AndroidProviderDeviceAuthorization`). The last two are offered only in a build given the public client IDs `aive.huggingfaceOAuthClientId` and `aive.pollinationsOAuthClientId` as Gradle properties. Both store only the resulting credential, under the same Source as a typed key, and never a verifier or a code. The store keeps no expiry, so an expired token needs a new sign-in.

## Model downloads

Large model files on Android are staged in the app's private files, outside the workflow store. A failed transfer leaves a `.download` file, and a retry:

1. asks for the release address again, so an expired signed redirect is refreshed;
2. sends `Range: bytes=<partial-size>-` when there are partial bytes;
3. appends only on a matching `206 Partial Content`;
4. starts again from zero when the server ignores the range and answers `200`;
5. checks the size when it is known;
6. checks the whole file's SHA-256 before it can be installed.

A damaged, oversized or mismatched file never reaches the install directory.

## User control

Workflow data stays on the device until the app removes it or the user clears its storage. Data created at external providers is governed by those services. See the [privacy policy](../PRIVACY.md).
