# UI conventions

The rules every surface of the world's HUD follows, and the code and test that hold each one. The look itself (face, glass, ink, glyphs) is in [BRANDING.md](BRANDING.md#the-hud).

## Text size

One keeper setting, Settings > This device > Appearance > Text size: 85, 100 (default), 115, 130, 150 percent, defined once in `TextScaleSteps`, kept on this device (`TextScale`, key `aive.appearance.textScalePercent.v1`). `GeministratorTheme` (App.kt) provides a `Density` whose `fontScale` is the platform's times the keeper's, so every `sp` follows it and `dp` layout does not move. The row shows the five steps and a preview line.

## Separation

Items in a section page are drawn with `SectionItem` (12dp above and below, a full-width `SectionDivider` after). A group starts with `SectionHeader` (20dp of room above). Each navigation destination is side tabs (`TabScreens`: the rail at the left, the chosen screen beside it); a menu inside one is `NavRow`s. The nav bar's labels are one fixed 8dp size. Nothing is rounded.

## Chat log and the keyboard

The chat log (`WorldLogView`, `ChatMargins`, `ChatSpacing`) is a dialog surface (`dialogSurface()`: the one translucent glass, hairline, square) like the prompt box and the Rest/Stop footer (both `HudCard`s), with no background of its own. `ChatMargins` holds every margin once: `OUTER` 16dp from the screen's left, right, top (below `hudBandTop`) and bottom edge for all three, `PANEL_GAP` 8dp between them, `INNER` (= `DIALOG_PAD`) between a panel's edge and its text (the panel pads it once; tree rows add none), `CONTROL_GAP` between controls, `INDENT` per depth of the chat tree. The log keeps 16dp between the panel edge and the text on each side, 16dp above and below each message, and a 12dp gap between the paragraphs of one message (split at line breaks; blank pieces are not drawn). A line with no text is not drawn.  The prompt box is anchored to the bottom: it and the dialog dock are inset by `promptsInsetPx` (keyboard when open, else the rail over the system bars) and the box keeps a fixed 16dp above it; chat and dialogs share only the room above the box. The keyboard is counted once, by that inset alone (`promptsBottomInsets`): MainActivity declares `android:windowSoftInputMode="adjustResize"` so the system does not also pan the window, which would lift the box and chat by a second keyboard's height. `PromptsLayoutTest` runs the measurement pass 50 times and asserts it stops changing after two.

## Chat tree

The chat (`ChatTreeView`, `ChatTree.kt`) is a tree over the same log lines, grouped as the world draws the swarm: the Queen at the top, each step under the step it builds on (its first dependency; a loop is cut), and every line under the step it is about (its link, else the one step its speaker names). Lines with no owner (yours, the Queen's, the app's, saved lines) stand under the Queen. Nothing is removed from the log and a line is in exactly one node (`ChatTreeTest`). The mailbox has no list of its own: it is a link into this tree (below).

- One row per node, one line: status glyph (`○` waiting to start, `●` working, `?` waits on you, `✓` done, `✕` failed, `–` stopped), name, a short summary of what it last said while folded, and its time at the right (a folded parent shows the time of everything under it, from the attempt's own clock; no new data). The active node is bold; the node selected in the world is tinted.
- A node opens in place to its lines, then its child nodes, with a thin guide line and 16dp of indent per depth. Three or more lines of the same quiet voice (thinking, reports) in a row fold under one row with a square count badge.
- Folded by default, except the Queen, every node that waits on you, and the latest active node (the working step that spoke last), with the nodes above them.
- Two-way focus: opening a row selects that creature in the world (`WorldLog.select`); selecting a creature in the world (`WorldLog.selectedId`) opens its node and scrolls to it. The Queen's row opens her card. The Hive crumb lets go of what was opened by hand (`WorldLog.goLatest`) so the tree shows the live run again. Focusing the Queen (opening her card) reopens a closed chat, unfiltered.
- Spacing is `ChatMargins`' (side margin, depth indent) and `ChatSpacing`'s (entry and paragraph gaps); no handle, square corners, rows are `tappable`.

### The mailbox is a link into the chat, and the chat can be closed

The envelope (`MailboxButton`, `WorldMailbox.kt`) has no card or list. Its badge counts what waits on the keeper (`WorldMailbox.waiting`: the chat's asks, plus the creatures that wait). A tap (`WorldMailbox.tap`) opens a closed or folded chat, filtered to what waits (the label is **Alert**) when anything waits; on an open chat it turns the filter on only when something waits, and a tap while filtered returns to the full chat. While filtered the chat shows (`NeedsYouChip`) a back arrow at the top left (the dialogs' own `HudBackButton`) and the label "Alert N" (not a button); the arrow clears the filter. The filter is `chatFilter(tree) { it.asking }` over the one `ChatTreeView`: the nodes that wait on the keeper (`creatureNeedsYou`, or the Queen asking) keep their lines, the nodes above them stay as the way to them with none, and everything else is hidden. The asks' cards are drawn whatever the filter: in the chat's column on a phone or tablet, in the right column of a desktop window.

The chat's open state is one value, `WorldMailbox.detent`: a height detent, `ChatDetents.COLLAPSED` (the log folded, the handle stays) or `ChatDetents.HIDDEN` (closed: no log, handle, prompt box or footer is drawn, the world and the HUD use the room, and the timeline rail runs down to a gap above the bars, `timelineBounds`). It closes by dragging the handle down past the lowest detent (`ChatDetents.settle`) or by the close glyph at the end of the handle's row. It reopens by the envelope, when an ask or a waiting creature arrives (`ChatDetents.afterAsk`; not on a desktop window, whose asks have a column of their own), and when the Queen is focused (`WorldMailbox.focusQueen`: unfiltered, at the default; the Queen's card and the chat share the room through `DialogManager`). Selecting any other creature, or opening a place, does not reopen it. On a phone or tablet Settings opens in the chat's column, so it shows a closed chat's column. Nothing is persisted.

## The Queen's options: one place each

Everything that acts on or for the Queen has one home (`QueenCard.kt`, `WorldPrompts.kt`); never add a second control for the same action.

| Action | Lives in |
|---|---|
| Rest / Wake, Stop (asks once), Lift the spend stop | the chat's footer while a swarm runs |
| Go ahead / No thanks on a suggestion | the suggestion's card |
| Let it take over / No | the takeover card |
| Fix the Sources | the button above the chat while a Source has failed (the spend-stop line in the log keeps its own link: no button covers it) |
| How much she says (Quiet, Helpful) | the Queen card's row of that name (its other row is About) |
| An update's way in (open the release or the store; on the desktop, download it, then open the installer) | its log line |

## One home for memory, and no 'now'

All memory controls, settings and statuses live in the Memory place's section list and nowhere else (see [Navigation-Map.md](Navigation-Map.md#sections-and-pages)); anything else that needs one links to its page with `Ref.MemorySection` or `WorldPlaceState.openMemory`, never a second copy. The word "now" does not appear in interface text (Run it, Later, Current: a name, not "Now: a name"). A string resource needs no backslash before an apostrophe: the resource reader prints it.

## Removals ask first

Nothing that removes or erases something goes on one tap: the control shows its question under itself, with the word for yes and **Cancel** (`ConfirmAction`, `ConfirmPrompt`, `ConfirmRemoval.kt`). What can be undone on the spot (the hive editor's Undo, a habit switched off and on) needs no question. What a tap came to is said beside the control that was tapped, not at the foot of the page.

## One dialog style

Every dialog and section page is `DialogFrame` (`DialogFrame.kt`) over `dialogSurface()`: ONE translucent frosted glass (`frosted()` in FrostedGlass.kt: the blurred world under `FrostTint`, dark teal at 20% with a faint white sheen at the top; `FrostTintFlat`, 70%, only where the platform cannot sample the world), a 1dp hairline (`HudLine`), square corners, 16dp padding, a fixed header (back where a parent page stands behind, the title, the window's own actions, close) and one scrolling body under it, so a header never scrolls away. The world shows through; text on it is the cream `HudInk`, secondary `HudDim`, and the scroll chevrons are white. There is no scrim, no opaque or near-black fill and no dark gradient behind a dialog or the chat: the chat log, the prompt box, the Rest/Stop footer, `HudCard`, `NotePanel`, the creature cards, the view panel and the tour strip are the same `dialogSurface()`; the places, the Memory and Settings menus (`SectionMenu` with a way to close is a frame), and the queen's card are `DialogFrame`s. A page draws no background of its own. The tint is defined once; nothing tints per component, except the [mood ring](BRANDING.md), the one wash `dialogSurface(wash)` lays over the glass of a creature's card, the queen's and the chat. `ActionButton`'s `0x22FFFFFF` wash is a white lift on this glass. Widths come from `DialogWidths` ([below](#dialog-and-panel-widths)), heights from `DialogManager`; a sideways sweep dismisses. `GlassContrastTest` composites both tints over eight backdrops from black to white: ink clears 4.5:1 over the blurred world's own range (black to mid teal; dim over the three darkest) and, on the flat tint, over all eight; a 20% tint cannot hold 4.5:1 over grey, a yellow burst, foam or white, so there the text shadow carries it. `OneDialogStyleTest` scans for glass outside the surface, for a background under it, and for scrim names or opaque near-black fills. The owner's ruling: dialogs are translucent glass, not dark and not white.

## The top band is reserved

The wordmark, the breadcrumbs and the mailbox icon form a band at the top (`hudBandBottom`, `HudLayoutRules.kt`: `HUD_TOP_RESERVE` on a phone, `DESKTOP_COLUMN_TOP` on a wide window, both measured below the status bar and cutout). Nothing draws above its bottom edge: the dock, the side columns, the timeline rail, the creature card (`CreatureCardSheet`, capped by `sheetHeight`), the tour card and the chat (its room takes the safe top off, `WorldPrompts`) all take their top from that one function. `HudLayoutRulesTest` states it.

## The bottom edge is one number

The prompts' top edge, measured up from the screen's bottom, is `LocalHudBottomInset` (`SpatialWorld.kt`): the bars and the rail of places, or the keyboard when it is open and covers them, plus the prompt box, measured at layout. The prompt box stands on `promptsBottomInsets` (`PromptsLayout.kt`); the dialog dock, the HUD, the timeline and the tour all stand on that one number (`Modifier.abovePrompts()` for the HUD and the tour), and none of them adds a safe-drawing bottom or a rail of its own, so the rail is never counted above a keyboard that covers it. `PromptsLayoutTest` states it (the fixed-point loop and `topEdgePx`).

## The chat has one drag, one room and one open state

The handle is read by one `pointerInput` in the screen's frame (`ChatDetentHandle`, `ChatDetents.fingerDy`): the chat follows the finger live and settles at the nearest detent along the fling (`ChatDetents.settle`). Its room is one sum in `WorldPrompts.kt`: the box parent's height less `hudBandTop()` and `ChatDetents.CHROME`; `ChatDetents.ceiling` is the one limit for the detents and the drag. What is open in the chat tree is one `ChatTreeState` (`TimelineModel.kt`), read by the chat and the timeline rail alike; neither keeps a map or a default rule of its own. A window that wants more than the chosen detent leaves it steps the chat down to one that leaves it all (`ChatDetents.height`), else to the lowest; the chosen detent is kept and returns when the window closes.

## One outline

Every dialog and panel is edged by one thin line, `DialogOutline` at `DialogOutlineWidth` (DialogFrame.kt), drawn by `dialogSurface()` and by nothing else: the chat log panel, the prompt box and its footer card, the places, Settings and Memory dialogs (`DialogFrame`), the Queen's card, creature cards (sheet and side column), the note and view panels, the tour strip and closing card, ask cards and every `HudCard`. `frosted()` is glass only and draws no edge. A card inside a surface that already has the outline (the dialog body, the chat panel: `LocalInsideSurface`) is parted by a separation line along its top, never edged a second time. The timeline rail (`RunTimeline.kt`) is bare line work with no outline and does not use `dialogSurface`. Controls keep their own `controlEdge` (a button, not a surface). `OneDialogStyleTest` scans for any other draw of the outline colour and for the timeline using it.

## One back control

Every back is `HudBackButton` (`DialogFrame.kt`): a borderless left-pointing chevron (`HudGlyph.ChevronLeft`, the expander chevron turned) in a 48dp square slot (`BACK_SLOT`) at the top-left of its frame, first in the header. The title is laid out after the slot (`dialogTitleStart`), so nothing is drawn under it, and the frame stands below the HUD's top band (`hudBandBottom`), so the breadcrumbs and mailbox row never overlap it. A pane inside a window puts it first in a Row with its title; no screen draws its own arrow, and no file but `DialogFrame.kt` uses the glyph (`OneBackControlTest`). The close X stays top-right. `BackControlLayoutTest` states the layout.

## Tappable controls

- `tappable` modifier: 48dp minimum height, a tint while pressed, a heavy edge while focused, the click label for screen readers.
- `HudAction`: a bordered button (1.5dp edge at 90% ink, 3:1 or better against the glass; `SectionRulesTest`).
- `HudIconButton`, and the HUD's own icon buttons: the glyph alone, never an edge, in a 48dp target (`AffordanceLintTest`). A lone symbol (×, +, −) is an icon button, not a `HudAction`.
- `HudSwitch`: tinted track when on, and the word On or Off beside it.
- `NavRow`: a bold chevron at the right. `ChoiceRow` and the text-size cells: a filled, checked mark when chosen.

- `TapItem`: a tappable item with a chevron. `ChoiceItem`: a selectable item with a check mark.
- Nothing uses a circle: the state dot and the mailbox count badge are squares.

What does not use the kit, and why:

- The rail's place tabs (`WorldHud.kt`) are `selectable` tabs with an underline for the lit one, 48dp or more, with the Tab role.
- `androidApp/.../WebSignInActivity.kt` has two native Android `Button` views in the sign-in window (not Compose); the platform draws them.
- `androidApp/src/github/.../InstalledGeminiBridgeDisclosure.kt` keeps Material 3 buttons (the file says why), square with a visible edge.

`AffordanceLintTest` holds this: no `RoundedCornerShape`/`CircleShape`, no Material button, switch, checkbox or radio button, and `clickable` only in `SectionKit.kt`, where `tappable` is made.

## Dialog and panel widths

Every dialog and floating panel takes its width from `DialogWidths` (`DialogWidths.kt`), the only place the numbers are kept. No two share a width, so each is easy to tell apart if they ever overlap; `DialogWidthsTest` holds that. They run from 320dp (the desktop's side column) to 648dp (the rail). Docked widths are caps (`min(available, cap)`), so a phone is unaffected.

No dialog or card carries a drag handle; only the chat sheet has one (`ChatDetentHandle`). A dialog is as tall as its content, and when the room above the prompts is short it shrinks (`dialogHeights` / `shareRoom`), sharing that room with the other open dialogs and the chat at its current detent. The creature card (`CreatureCardSheet`) is a plain sheet: no peek, no handle.
