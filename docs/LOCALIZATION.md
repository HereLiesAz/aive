# Localization

The Aive ships in English only. Most of its user-facing UI text lives in string resources so another language can be added without touching Kotlin; the exceptions are under "Literals the test still allows" and "Intentionally not localized".

## Where strings live

| Code | Resource file | Accessed with |
| --- | --- | --- |
| Shared Compose UI (`shared/src/commonMain`, Android and desktop) | `shared/src/commonMain/composeResources/values/strings*.xml` (`strings.xml` and one file per larger feature) | `stringResource(Res.string.key)` in composables, `getString(Res.string.key)` in coroutines, `pluralStringResource(Res.plurals.key, count, count)` for counts |
| Android-only UI (`androidApp/src/main`) | `androidApp/src/main/res/values/strings.xml` | `androidx.compose.ui.res.stringResource(R.string.key)` |
| GitHub-flavor Android UI (`androidApp/src/github`) | `androidApp/src/github/res/values/strings.xml` | same as above |

`Res` is generated in `com.hereliesaz.geministrator.resources` (`compose.resources { packageOfResClass = ... }` in `shared/build.gradle.kts`). Each key is imported individually, e.g. `import com.hereliesaz.geministrator.resources.hud_place_swarm`.

## Key naming

`<area>_<words of the English text>`, lowercase with underscores, for example `hud_place_swarm` or `mcp_consent_allow_run`. The area prefix is where the text is drawn in the world: `hud` (the HUD and its places), `world` (the log, prompts and the Swarm and Train panels), `hive`, `queen`, `mcp` (the consent and input asks), `compute`, `memory`, `repository`, `settings`, `tour`, `app`. Text used by three or more places uses `common_`. A numeric suffix (`_2`) separates different texts that would otherwise share a key.

Rules:

- Use positional arguments (`%1$s`, `%2$s`; `%1$d` in plurals) instead of string concatenation, so a translation can reorder them.
- Use `<plurals>` when text depends on a count.
- Compose resources process only `\n`, `\t`, `\uXXXX` and `\\` escapes; apostrophes and quotes are written literally. Android `res/values` files still need `\'` and `\"`.
- Keep wording identical when moving a string; tests and screenshots depend on it.
- Remove a key together with the last thing that draws it.

## Adding a language

1. Copy every `strings*.xml` in `shared/src/commonMain/composeResources/values/` to `values-<lang>/` (e.g. `values-es`) and translate the values; keep the keys and the `%N$s` placeholders.
2. Do the same for `androidApp/src/main/res/values/strings.xml` and `androidApp/src/github/res/values/strings.xml` (`values-<lang>/`).
3. Missing keys fall back to English, so a partial translation is safe.

## Vocabulary

The app's own words (Source, Rest, Wake, Nanny, Memory, Neighborhood) are fixed in every language; [Vocabulary](Vocabulary.md) maps them to the code's terms. Translate them consistently, and do not reintroduce the English words they replaced (Timeline, Provider, Inbox, Hall Monitor, Drifter): `VocabularyInStringsTest` scans the English resources for them.

## Literals the test still allows

`shared/localization-literals-baseline.txt` lists every file that still passes a literal to `Text(`, `HudAction(`, `HudCaption(`, `HudField(` or `HudIconButton(`, with its count: 7 in all, most of them not UI text.

`LocalizationLiteralsTest` keeps the count from growing: a literal with a letter in it passed to one of those calls, in a file not in the baseline or above its count, fails the test; so does a file whose count fell without its baseline line being lowered. After moving strings to `strings.xml`, run `UPDATE_LOCALIZATION_BASELINE=1 ./gradlew :shared:desktopTest --tests '*LocalizationLiteralsTest'` and commit the rewritten baseline (or edit its lines by hand). This count sees only the call's own line (or the next, when the call ends its line).

The same test checks the names of controls, with no baseline (`controlNamesComeFromResources`). In every file with a composable it reads the whole call, however many lines it takes, of each control (`HudAction(`, `HudSwitch(`, `ChoiceRow(`, `NavRow(`, `ConfirmAction(`, `DeviceSwitch(` and the rest of its list), of `tappable(` and `clickable(`, every argument named `label`, `onClickLabel`, `contentDescription`, `title` and the like, and every `clickLabel` function. A literal there that has a letter and is not shaped like a test tag (`lower-case-words`) fails the test. Add a new control to the list when you make one. Text passed through a variable is still not seen, and still belongs in resources.

## Intentionally not localized

- Prompts, system prompts and objectives sent to models, workflow/role definitions and demo workflow data, the `⟦memory⟧` marker and memory-clerk text.
- Log messages (`platformDebugLog`), exception messages from `error(...)`/`require(...)`, protocol strings, metadata keys, IDs, file names, animation labels and composable seeds.
- Catalog display names that are data (`ProviderCatalog`, `RepositoryServiceCatalog`, Azphalt package metadata), the theme ground names (`Mustard`, `Navy`, ...; also used as a persisted key), and the app name `The Aive` in the desktop window title.
- Workflow engine text shown in the UI but produced outside the UI layer (task/artifact labels, run step messages in `workflow/` and `ApplicationRuntime*`).

## Locale-sensitive formatting

Byte sizes and other numbers use fixed English units and `toString()`; there are no hardcoded date patterns in the UI. They stay English in any locale added.
