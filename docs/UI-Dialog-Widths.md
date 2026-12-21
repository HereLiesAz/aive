# Dialog and panel widths

Every dialog and floating panel takes its width from `DialogWidths` (`shared/.../DialogWidths.kt`). No two share a width, so each is easy to tell apart if they ever overlap. `DialogWidthsTest` asserts distinctness. All corners are square: the Material theme's `Shapes` are all `RectangleShape`, and no `RoundedCornerShape` remains (round dots for the mailbox badge and creature state stay).

| Surface | Constant | dp |
|---|---|---|
| Desktop side column | SideColumn | 320 |
| Desktop side card | SideCard | 328 |
| Dependency editor (wide) | DependencyWide | 384 |
| Startup notice | Startup | 440 |
| Dependency editor (narrow) | DependencyNarrow | 464 |
| Dock: Place | Place | 480 |
| Dock: Queen | Queen | 488 |
| Dock: Note | Note | 496 |
| Dock: Creature | Creature | 504 |
| Dock: View | View | 512 |
| Dock: Search | Search | 520 |
| Dock: Fork (the timeline's fork form) | Fork | 472 |
| Tour closing card | TourClosing | 528 |
| Tour step card | TourStep | 536 |
| Mailbox | Mailbox | 568 |
| Chat panel | Chat | 640 |
| HUD rail | Rail | 648 |

Docked widths are caps (`min(available, cap)`), so phones are unchanged.

## No handles on dialogs

No dialog or card carries a drag handle; only the chat sheet has one (`ChatDetentHandle`). A dialog is as tall as its content, and when the
room above the prompts is short it shrinks (`dialogHeights` / `shareRoom`), sharing that room with the other open dialogs and the chat at its
current detent. The creature card (`CreatureCardSheet`) is a plain sheet: no peek, no handle. A sideways sweep on a docked dialog still dismisses it.
