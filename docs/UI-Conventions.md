# UI conventions: text size, separation, tappable controls

Status: current. Code: `TextScale.kt`, `SectionKit.kt`, `WorldControls.kt`.

## Text size

One keeper setting, Settings > This device > Text size: 85, 100 (default), 115, 130, 150 percent, defined once in `TextScaleSteps`, kept on this device (`TextScale`, key `aive.appearance.textScalePercent.v1`). `GeministratorTheme` (App.kt) provides a `Density` whose `fontScale` is the platform's times the keeper's, so every `sp` follows it and `dp` layout does not move. The row shows the five steps and a preview line.

## Separation

Items in a section page are drawn with `SectionItem` (12dp above and below, a full-width `SectionDivider` after). A group starts with `SectionHeader` (20dp of room above). The section index rows are `NavRow`. Nothing is rounded.

## Chat log and the keyboard

The chat log (`WorldLogView`, `ChatSpacing`) keeps 16dp between the panel edge and the text on each side, 16dp above and below each message, and a 12dp gap between the paragraphs of one message (split at line breaks; blank pieces are not drawn). A line with no text is not drawn. Dialogs carry no handle (only the chat sheet keeps its own). The prompt box is anchored to the bottom: it and the dialog dock are inset by `promptsInsetPx` (keyboard when open, else the rail over the system bars) and the box keeps a fixed 16dp above it; chat and dialogs share only the room above the box.

## Tappable controls

- `tappable` modifier: 48dp minimum height, a tint while pressed, a heavy edge while focused, the click label for screen readers.
- `HudAction`: a bordered button (1.5dp edge at 90% ink, 3:1 or better against the glass; `SectionRulesTest`).
- `HudIconButton`: a hairline edge round the glyph.
- `HudSwitch`: tinted track when on, and the word On or Off beside it.
- `NavRow`: a bold chevron at the right. `ChoiceRow` and the text-size cells: a filled, checked mark when chosen.

Converted (all in the shared UI): the Settings, Colony, Evolve and Memory indexes; This device; every Memory page (models, engines, policy, recall, habits, import, banks, queue, write, export/backup, inspect, responsibilities); agents' notes (claims, specialists, peer threads, retention, dissent, mechanism proposals, bisociate); WorldLog, WorldMailbox, SourcesPanel, ComputeSection, CreatureCard, ToolsSection, SchedulesSection, StoreSection, RepositoryPickerPanel, ChatDetents, QueenSection, the stable's creature rows, WorldPlaces, the HUD's icon buttons, view panel and rail, `RefText` links, agent question choices, the memory web link and search rows; every `HudAction`, `HudSwitch` and `HudIconButton` caller. Two more kit pieces: `TapItem` (a tappable item with a chevron) and `ChoiceItem` (a selectable item with a check mark).

Remaining, and why:
- `WorldMailbox.kt` scrim: a full-screen `clickable` that shuts the dialog, and the card's `clickable(enabled = false)` that swallows taps. A dimmed backdrop is not a control; a pressed tint and 48dp would be wrong there. `AffordanceLintTest` allows exactly these two.
- HUD rail place tabs (`WorldHud.kt`): `selectable` tabs with an underline for the lit one, already 48dp with the Tab role.
- `androidApp/.../WebSignInActivity.kt`: two native Android `Button` views in the sign-in window (not Compose); the platform draws them.
- `androidApp/src/github/.../InstalledGeminiBridgeDisclosure.kt`: Material 3 buttons, kept (the file says why) but square with a visible edge.
- Nothing uses a circle: the state dot and the mailbox count badge are squares.

`AffordanceLintTest` holds this: no `RoundedCornerShape`/`CircleShape`, no Material button, switch, checkbox or radio button, and `clickable` only on the scrim.
