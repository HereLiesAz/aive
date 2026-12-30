# `aive-cli`: edges and terminals

**Status: current.** Why the terminal renderer picks the characters it does, and the rules for running in a terminal, Termux above all. Flags, keys and exit codes are in [`../rust/crates/aive-cli/README.md`](../rust/crates/aive-cli/README.md).

## 1. Cells are twice as tall as wide

A 45 degree edge in the world crosses two columns for each row, which on the grid looks like 27 degrees. Read from raw cell differences, the shoulders of a sphere turn into `-`. So one column counts as 1 unit and one row as `cell_aspect` (2.0 by default, `--cell-aspect` to change it), and the vertical derivative is divided by it.

## 2. What counts as an edge

Depth alone misses the crease where two fused nodes meet at the same distance. Normals alone miss the outline against empty space. The score is the larger of the two:

- **Depth jump:** the greatest depth difference to the four neighbours, divided by the cell's own depth (at least 0.25), over 0.14. An empty neighbour is a full jump.
- **Crease:** the greatest `1 - max(0, n · n')` to the four neighbours, over 0.55.

A cell is an edge at a score of 1.0, or at 0.78 when a neighbour already reached 1.0. That band keeps a thin strand from breaking into dots.

## 3. Terminals

- Raw mode, the alternate screen, the hidden cursor and mouse capture are undone by a `Drop` guard and by a panic hook.
- When output is not a terminal there are no escape codes at all.
- The same cells are written as 24-bit colour, 256 colours or none.
- Every queued event is read before a frame is drawn, so a burst of touch drags does not queue stale frames.
- A touch becomes a drag after 2 cells; a shorter one is a tap. Horizontal motion is scaled by the cell's aspect, so a round gesture orbits evenly.
- **Termux.** The soft keyboard sends bursts of resizes: they settle for 50 ms and buffers only grow. Frames of 4,800 cells or fewer are marched on one thread, because waking a phone's slow cores costs more than it saves. The rate is 24 frames a second, 10 when idle. There is no `/tmp`, so files go to `$TMPDIR`, then `$PREFIX/tmp`, then the working directory.
- No ncurses and no OpenSSL, so it builds on Termux with the stock `rust` package.

## 4. Choosing the character

The depth gradient comes from a 3x3 Sobel kernel over the neighbours, with far and empty depths clamped so they do not swamp it, and is corrected for the aspect. Turned by 90 degrees it is the direction the edge runs, folded into -90 to +90 degrees (positive is down to the right):

| Angle | Character |
|---|---|
| -20 to +20 | `-` |
| +20 to +70 | `\` |
| -70 to -20 | `/` |
| beyond ±70 | `\|` |

The cuts are at 20 and 70 degrees, not at equal thirds, because in common monospace fonts the ink of `/` and `\` runs at about 58 to 66 degrees from the horizontal. The narrower `-` keeps the sides of a sphere from becoming a staircase of dashes.

A filament does not go through Sobel: rays can step past a strand thinner than a cell. Its projected direction picks the character directly, so it stays unbroken at any zoom.
