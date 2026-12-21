# UI conventions: text size, separation, tappable controls

Status: current. Code: `TextScale.kt`, `SectionKit.kt`, `WorldControls.kt`.

## Text size

One keeper setting, Settings > This device > Text size: 85, 100 (default), 115, 130, 150 percent, defined once in `TextScaleSteps`, kept on this device (`TextScale`, key `aive.appearance.textScalePercent.v1`). `GeministratorTheme` (App.kt) provides a `Density` whose `fontScale` is the platform's times the keeper's, so every `sp` follows it and `dp` layout does not move. The row shows the five steps and a preview line.

## Separation

Items in a section page are drawn with `SectionItem` (12dp above and below, a full-width `SectionDivider` after). A group starts with `SectionHeader` (20dp of room above). The section index rows are `NavRow`. Nothing is rounded.

## Tappable controls

- `tappable` modifier: 48dp minimum height, a tint while pressed, a heavy edge while focused, the click label for screen readers.
- `HudAction`: a bordered button (1.5dp edge at 90% ink, 3:1 or better against the glass; `SectionRulesTest`).
- `HudIconButton`: a hairline edge round the glyph.
- `HudSwitch`: tinted track when on, and the word On or Off beside it.
- `NavRow`: a bold chevron at the right. `ChoiceRow` and the text-size cells: a filled, checked mark when chosen.

Converted: the Settings, Colony, Evolve and Memory indexes; This device (switches, models, motion, text size); Memory models, engines, policy and recall switches; every `HudAction`, `HudSwitch` and `HudIconButton` caller. Not converted (still plain `clickable`/own layout): WorldLog, WorldMailbox, SourcesPanel, ComputeSection, CreatureCard, ToolsSection, SchedulesSection, StoreSection, RepositoryPickerPanel, ChatDetents, the Memory habits/import/bank/queue panels' own rows (they gain only the shared button and switch styles).
