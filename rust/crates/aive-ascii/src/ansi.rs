//! Dirty-cell ANSI diff writer and colour-depth fallbacks.
//!
//! One pre-allocated `Vec<u8>` holds the whole frame. Per row the writer walks
//! left to right, merges dirty runs separated by at most
//! [`DiffWriter::merge_gap`] clean cells, emits a single `ESC[row;colH` jump
//! per run, and writes an SGR colour sequence only when the *pen* (the colour
//! the terminal would draw with next) differs from the wanted colour.
//!
//! The same cell buffer feeds three colour depths: 24-bit, the 6x6x6 xterm
//! cube, and monochrome (`NO_COLOR`: only glyphs, no escape except cursor
//! jumps).

use crate::frame::{unpack_rgb, Cell, FrameBuffer, FLAG_BOLD, FLAG_DIM, FLAG_SELECTED};

/// Colour depth of the emitted stream.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum ColorMode {
    /// `ESC[38;2;r;g;bm`.
    TrueColor,
    /// `ESC[38;5;nm` with `n` in the 6x6x6 cube (16..=231).
    Ansi256,
    /// No SGR at all: the luminance ramp and directional glyphs carry the image.
    Mono,
}

impl ColorMode {
    /// Picks a mode from environment-style hints: `NO_COLOR` set (any value,
    /// empty excluded per the convention) gives [`ColorMode::Mono`]; a
    /// `COLORTERM` of `truecolor` / `24bit` gives [`ColorMode::TrueColor`];
    /// otherwise [`ColorMode::Ansi256`].
    pub fn detect(no_color: Option<&str>, colorterm: Option<&str>) -> ColorMode {
        if no_color.is_some_and(|v| !v.is_empty()) {
            return ColorMode::Mono;
        }
        match colorterm {
            Some(v) if v.eq_ignore_ascii_case("truecolor") || v.eq_ignore_ascii_case("24bit") => {
                ColorMode::TrueColor
            }
            _ => ColorMode::Ansi256,
        }
    }
}

const CUBE: [u8; 6] = [0, 95, 135, 175, 215, 255];

fn nearest_level(v: u8) -> usize {
    let mut best = 0;
    let mut best_d = i32::MAX;
    for (i, &l) in CUBE.iter().enumerate() {
        let d = (i32::from(v) - i32::from(l)).abs();
        if d < best_d {
            best_d = d;
            best = i;
        }
    }
    best
}

/// Nearest entry of the 6x6x6 colour cube (`16 + 36r + 6g + b`) to `rgb`.
pub fn rgb_to_ansi256(rgb: u32) -> u8 {
    let (r, g, b) = unpack_rgb(rgb);
    (16 + 36 * nearest_level(r) + 6 * nearest_level(g) + nearest_level(b)) as u8
}

/// The RGB value an [`rgb_to_ansi256`] index stands for (cube entries only).
pub fn ansi256_to_rgb(idx: u8) -> Option<u32> {
    if !(16..=231).contains(&idx) {
        return None;
    }
    let i = usize::from(idx) - 16;
    Some(crate::frame::pack_rgb(
        CUBE[i / 36],
        CUBE[(i / 6) % 6],
        CUBE[i % 6],
    ))
}

/// Rec. 601 luma of `rgb` in `0.0..=1.0`.
pub fn luminance(rgb: u32) -> f32 {
    let (r, g, b) = unpack_rgb(rgb);
    (0.299 * f32::from(r) + 0.587 * f32::from(g) + 0.114 * f32::from(b)) / 255.0
}

/// What the last [`DiffWriter::encode`] did.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct EncodeStats {
    /// Cells that differed from the terminal's known contents.
    pub dirty_cells: usize,
    /// Cursor jumps emitted (one per merged run).
    pub runs: usize,
    /// Bytes in the output buffer.
    pub bytes: usize,
}

/// Encodes the difference between `curr` and `prev` as ANSI bytes.
#[derive(Debug)]
pub struct DiffWriter {
    out: Vec<u8>,
    last_mode: Option<ColorMode>,
    stats: EncodeStats,
    /// Clean cells bridged between two dirty cells instead of a second jump.
    pub merge_gap: usize,
}

impl Default for DiffWriter {
    fn default() -> Self {
        Self::new()
    }
}

#[inline]
fn push_dec(out: &mut Vec<u8>, mut n: u32) {
    let mut buf = [0u8; 10];
    let mut i = buf.len();
    loop {
        i -= 1;
        buf[i] = b'0' + (n % 10) as u8;
        n /= 10;
        if n == 0 {
            break;
        }
    }
    out.extend_from_slice(&buf[i..]);
}

fn same(mode: ColorMode, a: Cell, b: Cell) -> bool {
    if a.ch != b.ch {
        return false;
    }
    if a.ch == ' ' {
        return true;
    }
    match mode {
        ColorMode::Mono => true,
        ColorMode::Ansi256 => {
            a.flags == b.flags && rgb_to_ansi256(a.fg_rgb) == rgb_to_ansi256(b.fg_rgb)
        }
        ColorMode::TrueColor => a.flags == b.flags && a.fg_rgb == b.fg_rgb,
    }
}

impl DiffWriter {
    /// A writer with a modest pre-allocated buffer.
    pub fn new() -> Self {
        Self::with_capacity(16 * 1024)
    }

    /// A writer whose output buffer starts at `cap` bytes (it grows once, then
    /// is reused).
    pub fn with_capacity(cap: usize) -> Self {
        Self {
            out: Vec::with_capacity(cap),
            last_mode: None,
            stats: EncodeStats::default(),
            merge_gap: 3,
        }
    }

    /// Statistics of the last encode.
    pub fn stats(&self) -> EncodeStats {
        self.stats
    }

    /// Bytes of the last encode.
    pub fn bytes(&self) -> &[u8] {
        &self.out
    }

    /// Emits the changes between `fb.curr` and `fb.prev`, then swaps the
    /// buffers. An unchanged frame produces zero bytes.
    pub fn encode(&mut self, fb: &mut FrameBuffer, mode: ColorMode) -> &[u8] {
        self.out.clear();
        self.stats = EncodeStats::default();
        if self.last_mode != Some(mode) {
            fb.invalidate();
            self.last_mode = Some(mode);
        }
        let (w, h) = (fb.width(), fb.height());
        let gap = self.merge_gap;
        let mut pen_fg: Option<u32> = None;
        let mut pen_flags = 0u8;
        let mut runs = 0usize;
        let mut dirty = 0usize;
        {
            let (curr, prev) = fb.pair_mut();
            let out = &mut self.out;
            for y in 0..h {
                let row = y * w;
                let mut x = 0;
                while x < w {
                    if same(mode, curr[row + x], prev[row + x]) {
                        x += 1;
                        continue;
                    }
                    let start = x;
                    let mut end = x + 1; // exclusive
                    dirty += 1;
                    let mut scan = end;
                    while scan < w {
                        if same(mode, curr[row + scan], prev[row + scan]) {
                            scan += 1;
                            if scan - end > gap {
                                break;
                            }
                        } else {
                            dirty += 1;
                            scan += 1;
                            end = scan;
                        }
                    }
                    // Cursor jump, 1-indexed.
                    out.extend_from_slice(b"\x1b[");
                    push_dec(out, (y + 1) as u32);
                    out.push(b';');
                    push_dec(out, (start + 1) as u32);
                    out.push(b'H');
                    runs += 1;
                    for c in &curr[row + start..row + end] {
                        emit_cell(out, mode, *c, &mut pen_fg, &mut pen_flags);
                    }
                    x = end;
                }
            }
            if mode != ColorMode::Mono && (pen_fg.is_some() || pen_flags != 0) {
                out.extend_from_slice(b"\x1b[0m");
            }
        }
        self.stats = EncodeStats {
            dirty_cells: dirty,
            runs,
            bytes: self.out.len(),
        };
        fb.swap();
        &self.out
    }
}

fn emit_cell(
    out: &mut Vec<u8>,
    mode: ColorMode,
    c: Cell,
    pen_fg: &mut Option<u32>,
    pen_flags: &mut u8,
) {
    if c.ch != ' ' && mode != ColorMode::Mono {
        if c.flags != *pen_flags {
            out.extend_from_slice(b"\x1b[0");
            if c.flags & FLAG_BOLD != 0 {
                out.extend_from_slice(b";1");
            }
            if c.flags & FLAG_DIM != 0 {
                out.extend_from_slice(b";2");
            }
            if c.flags & FLAG_SELECTED != 0 {
                out.extend_from_slice(b";7");
            }
            out.push(b'm');
            *pen_flags = c.flags;
            *pen_fg = None;
        }
        let want = match mode {
            ColorMode::Ansi256 => u32::from(rgb_to_ansi256(c.fg_rgb)),
            _ => c.fg_rgb,
        };
        if *pen_fg != Some(want) {
            if mode == ColorMode::Ansi256 {
                out.extend_from_slice(b"\x1b[38;5;");
                push_dec(out, want);
            } else {
                let (r, g, b) = unpack_rgb(want);
                out.extend_from_slice(b"\x1b[38;2;");
                push_dec(out, u32::from(r));
                out.push(b';');
                push_dec(out, u32::from(g));
                out.push(b';');
                push_dec(out, u32::from(b));
            }
            out.push(b'm');
            *pen_fg = Some(want);
        }
    }
    if c.ch.is_ascii() {
        out.push(c.ch as u8);
    } else {
        let mut b = [0u8; 4];
        out.extend_from_slice(c.ch.encode_utf8(&mut b).as_bytes());
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::frame::pack_rgb;

    #[test]
    fn cube_mapping_is_nearest() {
        assert_eq!(rgb_to_ansi256(0x000000), 16);
        assert_eq!(rgb_to_ansi256(0xFFFFFF), 231);
        assert_eq!(rgb_to_ansi256(pack_rgb(255, 0, 0)), 196);
        assert_eq!(rgb_to_ansi256(pack_rgb(95, 135, 175)), 16 + 36 + 12 + 3);
        // 47 is nearer 0 than 95, 48 nearer 95.
        assert_eq!(rgb_to_ansi256(pack_rgb(47, 0, 0)), 16);
        assert_eq!(rgb_to_ansi256(pack_rgb(48, 0, 0)), 16 + 36);
        for idx in 16..=231u8 {
            assert_eq!(rgb_to_ansi256(ansi256_to_rgb(idx).unwrap()), idx);
        }
        assert_eq!(ansi256_to_rgb(15), None);
    }

    #[test]
    fn detect_honours_no_color() {
        assert_eq!(
            ColorMode::detect(Some("1"), Some("truecolor")),
            ColorMode::Mono
        );
        assert_eq!(
            ColorMode::detect(Some(""), Some("truecolor")),
            ColorMode::TrueColor
        );
        assert_eq!(ColorMode::detect(None, Some("24bit")), ColorMode::TrueColor);
        assert_eq!(ColorMode::detect(None, None), ColorMode::Ansi256);
    }

    #[test]
    fn unchanged_frame_is_empty() {
        let mut fb = FrameBuffer::new(5, 2);
        fb.curr_mut()[1] = Cell::new('x', 0x10_20_30, 0);
        let mut w = DiffWriter::new();
        assert!(!w.encode(&mut fb, ColorMode::TrueColor).is_empty());
        // The renderer rewrites every cell each frame (curr is stale after a swap).
        fb.clear();
        fb.curr_mut()[1] = Cell::new('x', 0x10_20_30, 0);
        assert!(w.encode(&mut fb, ColorMode::TrueColor).is_empty());
    }

    #[test]
    fn push_dec_formats() {
        let mut v = Vec::new();
        push_dec(&mut v, 0);
        v.push(b' ');
        push_dec(&mut v, 255);
        v.push(b' ');
        push_dec(&mut v, 4_000_000_000);
        assert_eq!(v, b"0 255 4000000000");
    }
}
