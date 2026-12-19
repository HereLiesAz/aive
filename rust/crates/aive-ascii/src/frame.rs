//! The cell buffer the renderer writes and the diff writer reads.

use std::fmt::Write as _;

/// Bold / bright.
pub const FLAG_BOLD: u8 = 1;
/// Dim / faint.
pub const FLAG_DIM: u8 = 2;
/// Reverse video (selection).
pub const FLAG_SELECTED: u8 = 4;

/// One terminal cell.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Cell {
    /// The glyph (always printable ASCII from the renderer).
    pub ch: char,
    /// Foreground colour `0x00RRGGBB`.
    pub fg_rgb: u32,
    /// `FLAG_*` bits.
    pub flags: u8,
}

impl Cell {
    /// An empty background cell. Spaces carry no colour so they always compare
    /// equal frame to frame.
    pub const BLANK: Cell = Cell {
        ch: ' ',
        fg_rgb: 0,
        flags: 0,
    };

    /// Marks "never drawn": equal to no real cell, so the first frame (or a
    /// forced redraw) repaints everything.
    pub const UNKNOWN: Cell = Cell {
        ch: '\0',
        fg_rgb: 0,
        flags: 0,
    };

    /// Builds a cell, normalising spaces to [`Cell::BLANK`].
    pub fn new(ch: char, fg_rgb: u32, flags: u8) -> Cell {
        if ch == ' ' {
            Cell::BLANK
        } else {
            Cell { ch, fg_rgb, flags }
        }
    }
}

/// Packs 8-bit channels into `0x00RRGGBB`.
#[inline]
pub const fn pack_rgb(r: u8, g: u8, b: u8) -> u32 {
    ((r as u32) << 16) | ((g as u32) << 8) | b as u32
}

/// Splits `0x00RRGGBB`.
#[inline]
pub const fn unpack_rgb(c: u32) -> (u8, u8, u8) {
    ((c >> 16) as u8, (c >> 8) as u8, c as u8)
}

/// Double-buffered cell grid: the renderer fills `curr`, the diff writer
/// compares it with `prev` and swaps.
#[derive(Clone, Debug)]
pub struct FrameBuffer {
    w: usize,
    h: usize,
    curr: Vec<Cell>,
    prev: Vec<Cell>,
}

impl FrameBuffer {
    /// A `w x h` buffer; `prev` starts "unknown" so the first diff is a full paint.
    pub fn new(w: usize, h: usize) -> Self {
        Self {
            w,
            h,
            curr: vec![Cell::BLANK; w * h],
            prev: vec![Cell::UNKNOWN; w * h],
        }
    }

    /// Resizes, reusing capacity. Forces a full repaint on the next diff.
    pub fn resize(&mut self, w: usize, h: usize) {
        if w == self.w && h == self.h {
            return;
        }
        self.w = w;
        self.h = h;
        self.curr.clear();
        self.curr.resize(w * h, Cell::BLANK);
        self.invalidate();
    }

    /// Forgets what the terminal shows; the next diff repaints every cell.
    pub fn invalidate(&mut self) {
        self.prev.clear();
        self.prev.resize(self.w * self.h, Cell::UNKNOWN);
    }

    /// Width in cells.
    pub fn width(&self) -> usize {
        self.w
    }

    /// Height in cells.
    pub fn height(&self) -> usize {
        self.h
    }

    /// The frame being drawn.
    pub fn curr(&self) -> &[Cell] {
        &self.curr
    }

    /// Mutable access to the frame being drawn.
    pub fn curr_mut(&mut self) -> &mut [Cell] {
        &mut self.curr
    }

    /// What the terminal currently shows.
    pub fn prev(&self) -> &[Cell] {
        &self.prev
    }

    /// Both buffers at once (diff writer).
    pub fn pair_mut(&mut self) -> (&mut [Cell], &mut [Cell]) {
        (&mut self.curr, &mut self.prev)
    }

    /// Swaps `curr` and `prev`. After a swap `curr` holds stale data: the
    /// renderer overwrites every cell each frame.
    pub fn swap(&mut self) {
        std::mem::swap(&mut self.curr, &mut self.prev);
    }

    /// Sets every current cell to [`Cell::BLANK`].
    pub fn clear(&mut self) {
        self.curr.fill(Cell::BLANK);
    }

    /// The current frame as plain UTF-8: rows joined with `\n`, trailing
    /// spaces trimmed when `trim` is set. For non-TTY output and golden tests.
    pub fn plain_text(&self, trim: bool) -> String {
        let mut s = String::with_capacity((self.w + 1) * self.h);
        self.write_plain(&mut s, trim);
        s
    }

    /// Appends [`FrameBuffer::plain_text`] to `out`.
    pub fn write_plain(&self, out: &mut String, trim: bool) {
        for y in 0..self.h {
            let row = &self.curr[y * self.w..(y + 1) * self.w];
            let mut end = row.len();
            if trim {
                while end > 0 && row[end - 1].ch == ' ' {
                    end -= 1;
                }
            }
            for c in &row[..end] {
                out.push(c.ch);
            }
            if y + 1 < self.h {
                let _ = out.write_char('\n');
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plain_text_trims_and_joins() {
        let mut fb = FrameBuffer::new(4, 2);
        fb.curr_mut()[0] = Cell::new('a', 1, 0);
        fb.curr_mut()[5] = Cell::new('b', 1, 0);
        assert_eq!(fb.plain_text(true), "a\n b");
        assert_eq!(fb.plain_text(false), "a   \n b  ");
    }

    #[test]
    fn resize_invalidates() {
        let mut fb = FrameBuffer::new(2, 2);
        fb.swap();
        fb.resize(3, 3);
        assert_eq!(fb.curr().len(), 9);
        assert!(fb.prev().iter().all(|c| *c == Cell::UNKNOWN));
    }

    #[test]
    fn rgb_round_trip() {
        assert_eq!(unpack_rgb(pack_rgb(1, 2, 3)), (1, 2, 3));
        assert_eq!(Cell::new(' ', 5, 1), Cell::BLANK);
    }
}
