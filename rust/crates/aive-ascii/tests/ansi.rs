//! ANSI diff writer: round trips through a terminal model, minimal output,
//! pen-state tracking and colour-depth fallbacks.

mod common;
use aive_ascii::ansi::{ansi256_to_rgb, luminance};
use aive_ascii::frame::pack_rgb;
use aive_ascii::{
    rgb_to_ansi256, Camera, Cell, ColorMode, DiffWriter, FrameBuffer, Layer, RenderConfig,
    Renderer, FLAG_BOLD, FLAG_DIM,
};
use common::*;

const MODES: [ColorMode; 3] = [ColorMode::TrueColor, ColorMode::Ansi256, ColorMode::Mono];

fn count(hay: &[u8], needle: &[u8]) -> usize {
    hay.windows(needle.len()).filter(|w| *w == needle).count()
}

#[test]
fn animated_frames_round_trip_through_a_terminal_model() {
    let snap0 = random_scene(21, 40, 70, 2);
    for mode in MODES {
        let (w, h) = (80, 24);
        let mut r = Renderer::new(RenderConfig {
            threads: Some(1),
            ..RenderConfig::default()
        });
        let mut fb = FrameBuffer::new(w, h);
        let mut wr = DiffWriter::new();
        let mut term = MiniTerm::new(w, h);
        let mut snap = snap0.clone();
        let mut total_bytes = 0;
        for frame in 0..14 {
            snap.sim_time_sec = frame as f32 * 0.05;
            let cam = Camera {
                distance: 14.0,
                yaw: frame as f32 * 0.08,
                ..Camera::default()
            };
            r.render(&snap, &cam, Layer::All, &mut fb);
            let expect = fb.curr().to_vec();
            let bytes = wr.encode(&mut fb, mode).to_vec();
            term.feed(&bytes);
            term.assert_matches(&expect, mode);
            total_bytes += bytes.len();
            if frame == 0 {
                assert_eq!(wr.stats().dirty_cells, w * h, "first frame repaints all");
            } else {
                assert!(wr.stats().dirty_cells < w * h);
            }
        }
        assert!(total_bytes > 0);
    }
}

#[test]
fn unchanged_frame_emits_nothing_and_one_change_emits_one_run() {
    let (w, h) = (20, 5);
    let mut fb = FrameBuffer::new(w, h);
    let mut wr = DiffWriter::new();
    let paint = |fb: &mut FrameBuffer, extra: bool| {
        fb.clear();
        for x in 2..9 {
            fb.curr_mut()[w + x] = Cell::new('#', pack_rgb(10, 200, 30), 0);
        }
        if extra {
            fb.curr_mut()[3 * w + 15] = Cell::new('@', pack_rgb(250, 250, 250), FLAG_BOLD);
        }
    };
    paint(&mut fb, false);
    wr.encode(&mut fb, ColorMode::TrueColor);
    paint(&mut fb, false);
    assert!(wr.encode(&mut fb, ColorMode::TrueColor).is_empty());
    paint(&mut fb, true);
    let out = wr.encode(&mut fb, ColorMode::TrueColor).to_vec();
    assert_eq!(wr.stats().runs, 1);
    assert_eq!(wr.stats().dirty_cells, 1);
    let s = String::from_utf8(out).unwrap();
    // One jump to row 4, col 16, then SGR bold + colour, the glyph, then reset.
    assert_eq!(s, "\x1b[4;16H\x1b[0;1m\x1b[38;2;250;250;250m@\x1b[0m");
}

#[test]
fn runs_merge_across_small_gaps_but_not_large_ones() {
    let w = 40;
    let mut fb = FrameBuffer::new(w, 1);
    let mut wr = DiffWriter::new();
    wr.encode(&mut fb, ColorMode::Mono); // first full paint of blanks
    fb.clear();
    let c = Cell::new('x', 0xFFFFFF, 0);
    // dirty at 2 and 5 (gap of 2 clean cells: merged), and at 20 (far: separate)
    for x in [2, 5, 20] {
        fb.curr_mut()[x] = c;
    }
    let out = wr.encode(&mut fb, ColorMode::Mono).to_vec();
    assert_eq!(wr.stats().runs, 2);
    assert_eq!(String::from_utf8(out).unwrap(), "\x1b[1;3Hx  x\x1b[1;21Hx");
}

#[test]
fn pen_colour_is_emitted_only_on_change() {
    let w = 30;
    let mut fb = FrameBuffer::new(w, 2);
    let mut wr = DiffWriter::new();
    wr.encode(&mut fb, ColorMode::TrueColor);
    fb.clear();
    let a = pack_rgb(1, 2, 3);
    let b = pack_rgb(9, 8, 7);
    for x in 0..10 {
        fb.curr_mut()[x] = Cell::new('a', a, 0);
    }
    for x in 10..14 {
        fb.curr_mut()[x] = Cell::new('b', b, 0);
    }
    for x in 14..18 {
        fb.curr_mut()[x] = Cell::new('a', a, 0);
    }
    // Next row repeats the last colour: no new SGR after the jump.
    for x in 0..5 {
        fb.curr_mut()[w + x] = Cell::new('a', a, 0);
    }
    let out = wr.encode(&mut fb, ColorMode::TrueColor).to_vec();
    assert_eq!(
        count(&out, b"\x1b[38;2;"),
        3,
        "a, b, a (row 2 reuses the pen)"
    );
    assert_eq!(wr.stats().runs, 2);
    let mut term = MiniTerm::new(w, 2);
    // Prime the model with the blank first frame then apply the diff.
    term.feed(&out);
    let cells = {
        let mut v = vec![Cell::BLANK; w * 2];
        for c in &mut v[0..10] {
            *c = Cell::new('a', a, 0);
        }
        for c in &mut v[10..14] {
            *c = Cell::new('b', b, 0);
        }
        for c in &mut v[14..18] {
            *c = Cell::new('a', a, 0);
        }
        for c in &mut v[w..w + 5] {
            *c = Cell::new('a', a, 0);
        }
        v
    };
    term.assert_matches(&cells, ColorMode::TrueColor);
}

#[test]
fn flag_changes_reset_and_reapply_the_colour() {
    let mut fb = FrameBuffer::new(4, 1);
    let mut wr = DiffWriter::new();
    let c = pack_rgb(5, 6, 7);
    fb.curr_mut()[0] = Cell::new('a', c, FLAG_DIM);
    fb.curr_mut()[1] = Cell::new('b', c, 0);
    fb.curr_mut()[2] = Cell::new('c', c, FLAG_BOLD);
    let out = String::from_utf8(wr.encode(&mut fb, ColorMode::TrueColor).to_vec()).unwrap();
    assert!(out.starts_with(
        "\x1b[1;1H\x1b[0;2m\x1b[38;2;5;6;7ma\x1b[0m\x1b[38;2;5;6;7mb\x1b[0;1m\x1b[38;2;5;6;7mc"
    ));
}

#[test]
fn mono_mode_writes_no_colour_at_all() {
    let snap = random_scene(3, 30, 40, 1);
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        ..RenderConfig::default()
    });
    let mut fb = FrameBuffer::new(80, 24);
    r.render(
        &snap,
        &Camera {
            distance: 14.0,
            ..Camera::default()
        },
        Layer::All,
        &mut fb,
    );
    let mut wr = DiffWriter::new();
    let out = wr.encode(&mut fb, ColorMode::Mono).to_vec();
    // Every escape sequence is a cursor jump; nothing sets colour or attributes.
    let mut i = 0;
    let mut jumps = 0;
    while i < out.len() {
        if out[i] == 0x1b {
            let mut j = i + 2;
            while !(0x40..=0x7e).contains(&out[j]) {
                j += 1;
            }
            assert_eq!(out[j], b'H', "only cursor jumps in mono mode");
            jumps += 1;
            i = j + 1;
        } else {
            i += 1;
        }
    }
    assert!(jumps > 0);
    // Glyphs still make an image: more than a handful of distinct characters.
    let distinct: std::collections::BTreeSet<_> = out.iter().copied().collect();
    assert!(distinct.len() > 10);
}

#[test]
fn ansi256_output_uses_only_cube_indices() {
    let snap = random_scene(4, 30, 40, 1);
    let mut r = Renderer::new(RenderConfig {
        threads: Some(1),
        ..RenderConfig::default()
    });
    let mut fb = FrameBuffer::new(80, 24);
    r.render(
        &snap,
        &Camera {
            distance: 14.0,
            ..Camera::default()
        },
        Layer::All,
        &mut fb,
    );
    let mut wr = DiffWriter::new();
    let out = String::from_utf8(wr.encode(&mut fb, ColorMode::Ansi256).to_vec()).unwrap();
    assert!(!out.contains("38;2;"));
    let mut seen = 0;
    for part in out.split("\x1b[38;5;").skip(1) {
        let n: u32 = part.split('m').next().unwrap().parse().unwrap();
        assert!((16..=231).contains(&n), "index {n}");
        seen += 1;
    }
    assert!(seen > 0);
}

#[test]
fn switching_colour_mode_repaints_everything() {
    let mut fb = FrameBuffer::new(10, 3);
    fb.curr_mut()[4] = Cell::new('q', 0xABCDEF, 0);
    let mut wr = DiffWriter::new();
    wr.encode(&mut fb, ColorMode::TrueColor);
    fb.curr_mut()[4] = Cell::new('q', 0xABCDEF, 0);
    for c in fb.curr_mut().iter_mut() {
        if c.ch == '\0' {
            *c = Cell::BLANK;
        }
    }
    wr.encode(&mut fb, ColorMode::Ansi256);
    assert_eq!(wr.stats().dirty_cells, 30);
}

#[test]
fn colour_fallback_mapping() {
    // Cube corners and ramp levels.
    assert_eq!(rgb_to_ansi256(pack_rgb(0, 0, 0)), 16);
    assert_eq!(rgb_to_ansi256(pack_rgb(255, 255, 255)), 231);
    assert_eq!(rgb_to_ansi256(pack_rgb(0, 255, 0)), 46);
    assert_eq!(rgb_to_ansi256(pack_rgb(0, 0, 255)), 21);
    // Midpoints round to the nearer level.
    assert_eq!(rgb_to_ansi256(pack_rgb(115, 115, 115)), 16 + 36 + 6 + 1); // 115 is nearer 95 than 135
    assert_eq!(
        rgb_to_ansi256(pack_rgb(116, 116, 116)),
        16 + 36 * 2 + 6 * 2 + 2
    );
    // The mapped colour is never farther than half a cube step per channel.
    for (r, g, b) in [
        (12u8, 99u8, 201u8),
        (250, 3, 140),
        (80, 80, 80),
        (177, 44, 9),
    ] {
        let idx = rgb_to_ansi256(pack_rgb(r, g, b));
        let back = ansi256_to_rgb(idx).unwrap();
        let (br, bg, bb) = aive_ascii::frame::unpack_rgb(back);
        for (x, y) in [(r, br), (g, bg), (b, bb)] {
            assert!((i32::from(x) - i32::from(y)).abs() <= 48, "{x} vs {y}");
        }
    }
    // Luminance orders colours the way a mono viewer would expect.
    assert!(luminance(0xFFFFFF) > luminance(0x808080));
    assert!(luminance(0x808080) > luminance(0x000000));
    assert!(luminance(pack_rgb(0, 255, 0)) > luminance(pack_rgb(0, 0, 255)));
}

#[test]
fn colour_mode_detection() {
    assert_eq!(ColorMode::detect(Some("1"), None), ColorMode::Mono);
    assert_eq!(
        ColorMode::detect(None, Some("truecolor")),
        ColorMode::TrueColor
    );
    assert_eq!(ColorMode::detect(None, Some("xterm")), ColorMode::Ansi256);
}
