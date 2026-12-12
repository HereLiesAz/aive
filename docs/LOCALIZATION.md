# Localization

The Aive ships in English only. Most of its user-facing UI text lives in string resources so another language can be added without touching Kotlin; the exceptions are listed under "Not yet localized".

## Where strings live

| Code | Resource file | Accessed with |
| --- | --- | --- |
| Shared Compose UI (`shared/src/commonMain`) — Android, desktop and web | `shared/src/commonMain/composeResources/values/strings.xml` | `stringResource(Res.string.key)` in composables, `getString(Res.string.key)` in coroutines, `pluralStringResource(Res.plurals.key, count, count)` for counts |
| Android-only UI (`androidApp/src/main`) | `androidApp/src/main/res/values/strings.xml` | `androidx.compose.ui.res.stringResource(R.string.key)` |
| GitHub-flavor Android UI (`androidApp/src/github`) | `androidApp/src/github/res/values/strings.xml` | same as above |

`Res` is generated in `com.hereliesaz.geministrator.resources` (`compose.resources { packageOfResClass = ... }` in `shared/build.gradle.kts`). Each key is imported individually, e.g. `import com.hereliesaz.geministrator.resources.settings_save_role`.

## Key naming

`<area>_<words of the English text>`, lowercase with underscores, for example `hud_place_work` or `mcp_consent_allow_run`. The area prefix is where the text is drawn in the world: `hud` (the HUD and its places), `world` (the log, prompts and the Work and Train panels), `hive`, `queen`, `mcp` (the consent and input asks), `compute`, `memory`, `repository`, `settings`, `tour`, `app`. Text used by three or more places uses `common_`. A numeric suffix (`_2`) separates different texts that would otherwise share a key.

Rules:

- Use positional arguments (`%1$s`, `%2$s`; `%1$d` in plurals) instead of string concatenation, so a translation can reorder them.
- Use `<plurals>` when text depends on a count.
- Compose resources process only `\n`, `\t`, `\uXXXX` and `\\` escapes; apostrophes and quotes are written literally. Android `res/values` files still need `\'` and `\"`.
- Keep wording identical when moving a string; tests and screenshots depend on it.
- The keys of the screens removed in the consolidation (`runs_`, `inbox_`, `library_`, `swarm_`, `store_`, `keeper_`, `overview_` and others) are gone: 2,337 of the shared module's 2,744 string keys had no caller and were removed, and `strings_templates.xml` with them. Every key left has a caller; check that before adding one back for a returning feature, which brings its own strings.

## Adding a language

1. Copy `shared/src/commonMain/composeResources/values/strings.xml` to `values-<lang>/strings.xml` (e.g. `values-es`) and translate the values; keep the keys and the `%N$s` placeholders.
2. Do the same for `androidApp/src/main/res/values/strings.xml` and `androidApp/src/github/res/values/strings.xml` (`values-<lang>/`).
3. Missing keys fall back to English, so a partial translation is safe.

## Vocabulary

The app's own words (Source, Rest, Wake, Nanny, Orphan, Memory, Breed) are fixed in every language; [Vocabulary](Vocabulary.md) maps them to the code's terms. Translate them consistently, and do not reintroduce the English words they replaced (Timeline, Provider, Inbox, Hall Monitor, Drifter): `VocabularyInStringsTest` scans the English resources for them.

## Not yet localized

Done: the Store section (`StoreSection.kt`) and the Sources panel (`SourcesPanel.kt`), apart from `failureLabel`/`failureLabelFor` and the Sources tab titles, which unit tests read as English. Still literals, per file, in `shared/localization-literals-baseline.txt` (218 string literals in `Text(`, `HudAction(`, `HudCaption(`, `HudField(` and `HudIconButton(` calls; a few are not text, such as the `"free"` comparison in the Store list): the Settings panels `SettingsMore.kt` (the largest; its strings include retired words such as "runs" and "project" that need a vocabulary ruling first), `DeviceSection.kt`, `ComputeSection.kt`, `RepositoriesSection.kt`, `SettingsPanel.kt`, the creature card (`CreatureCard.kt`: tab names, Capabilities, measure names, Needs you, the Role tab), `HiveDependencyEditor.kt`, `SchedulesSection.kt`, `WorldPlaces.kt`, `StartupNotice.kt`, and a few verbs of the prompts and the Work panel. Moving them is open work, and it comes before a second language ships.

`LocalizationLiteralsTest` keeps the count from growing: a literal with a letter in it passed to one of those calls, in a file not in the baseline or above its count, fails the test; so does a file whose count fell without its baseline line being lowered. After moving strings to `strings.xml`, run `UPDATE_LOCALIZATION_BASELINE=1 ./gradlew :shared:desktopTest --tests '*LocalizationLiteralsTest'` and commit the rewritten `shared/localization-literals-baseline.txt` (or edit its lines by hand). The scan sees only the call's own line (or the next, when the call ends its line), so a literal passed through a variable, a `label =` argument or a `DeviceSwitch(` is not counted; it still belongs in resources.

## Intentionally not localized

- Prompts, system prompts and objectives sent to models, workflow/role definitions and demo workflow data, the `⟦memory⟧` marker and memory-clerk text.
- Log messages (`platformDebugLog`), exception messages from `error(...)`/`require(...)`, protocol strings, metadata keys, IDs, file names, animation labels and composable seeds.
- Catalog display names that are data (`ProviderCatalog`, `RepositoryServiceCatalog`, Azphalt package metadata), the theme ground names (`Mustard`, `Navy`, ...; also used as a persisted key), and the app name `The Aive` in the desktop window title.
- Enum labels (`HudPlace` reads resources, but `SettingsSection`, `SourceTab` and `CardTab` titles are literals) and mascot activity labels (covered by exact-text unit tests).
- Workflow engine text shown in the UI but produced outside the UI layer (task/artifact labels, run step messages in `workflow/` and `ApplicationRuntime*`).

## Locale-sensitive formatting

Byte sizes and other numbers use fixed English units and `toString()`; there are no hardcoded date patterns in the UI. Revisit these when a non-English locale ships.
