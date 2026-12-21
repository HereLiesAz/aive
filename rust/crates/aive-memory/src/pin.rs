//! Pin on touch: while a finger, pointer or focus ring is on a node or a bridge card, the notes around it do not move. A streamed card or a new
//! layout would otherwise slide the target from under the finger. Pure: [`hold`] freezes the notes within a radius of the target at where they
//! are, [`resolve`] says where every note stands for a new layout while the hold lasts (the frozen ones where they were) and, after the hold is
//! released, eases the frozen ones from where they were to where the layout puts them over [`Pin::settle_ms`] (a smoothstep), after which the
//! pin is [`settled`](Pin::settled) and the layout is simply the layout.

/// One note's place in the layout plane.
#[derive(Debug, Clone, PartialEq)]
pub struct PinPoint {
    pub id: String,
    pub x: f32,
    pub y: f32,
}

/// A hold on the notes around a target.
#[derive(Debug, Clone, PartialEq)]
pub struct Pin {
    /// The notes frozen, at where they were when the hold began.
    pub frozen: Vec<PinPoint>,
    /// When the hold was released; `None` while it lasts.
    pub released_at: Option<i64>,
    /// How long the frozen notes take to ease to the layout after the release.
    pub settle_ms: i64,
}

/// Freezes every note of `current` within `radius` of (`cx`, `cy`) (the edge counts), at where it is. A non-finite centre or radius, or a
/// negative radius, freezes nothing.
pub fn hold(cx: f32, cy: f32, radius: f32, settle_ms: i64, current: &[PinPoint]) -> Pin {
    let valid = cx.is_finite() && cy.is_finite() && radius.is_finite() && radius >= 0.0;
    let frozen = if valid {
        current
            .iter()
            .filter(|p| p.x.is_finite() && p.y.is_finite())
            .filter(|p| {
                let (dx, dy) = (f64::from(p.x - cx), f64::from(p.y - cy));
                dx * dx + dy * dy <= f64::from(radius) * f64::from(radius)
            })
            .cloned()
            .collect()
    } else {
        Vec::new()
    };
    Pin {
        frozen,
        released_at: None,
        settle_ms: settle_ms.max(0),
    }
}

impl Pin {
    /// Ends the hold at `now_ms` (the first release stands; a second changes nothing).
    pub fn release(&mut self, now_ms: i64) {
        self.released_at.get_or_insert(now_ms);
    }

    /// True once the hold was released and the easing is over: from then on [`resolve`] returns the layout unchanged.
    pub fn settled(&self, now_ms: i64) -> bool {
        self.released_at
            .is_some_and(|at| now_ms - at >= self.settle_ms)
    }

    /// Whether `incoming` would move any frozen note while it is held or easing: false when the pin changes nothing, so no re-layout is owed.
    pub fn moves_anything(&self, incoming: &[PinPoint]) -> bool {
        self.frozen.iter().any(|f| {
            incoming
                .iter()
                .any(|i| i.id == f.id && (i.x != f.x || i.y != f.y))
        })
    }
}

fn smoothstep(t: f32) -> f32 {
    let t = t.clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// Where every note of `incoming` (the new layout) stands at `now_ms`, in its order. A frozen note keeps its frozen place while the hold lasts
/// and eases to the layout's after the release; notes that were not frozen, and notes the pin never saw, take the layout's. A frozen note the
/// layout no longer has is gone. Nothing is invented: every returned note is one of `incoming`.
pub fn resolve(pin: &Pin, incoming: &[PinPoint], now_ms: i64) -> Vec<PinPoint> {
    let progress = match pin.released_at {
        None => 0.0,
        Some(_) if pin.settle_ms == 0 => 1.0,
        Some(at) => smoothstep((now_ms - at) as f32 / pin.settle_ms as f32),
    };
    incoming
        .iter()
        .map(|i| match pin.frozen.iter().find(|f| f.id == i.id) {
            Some(f) if progress < 1.0 => PinPoint {
                id: i.id.clone(),
                x: f.x + (i.x - f.x) * progress,
                y: f.y + (i.y - f.y) * progress,
            },
            _ => i.clone(),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn p(id: &str, x: f32, y: f32) -> PinPoint {
        PinPoint {
            id: id.into(),
            x,
            y,
        }
    }

    fn field() -> Vec<PinPoint> {
        vec![
            p("target", 0.0, 0.0),
            p("near", 3.0, 4.0),
            p("far", 30.0, 0.0),
        ]
    }

    #[test]
    fn a_hold_freezes_the_notes_within_the_radius_edge_included() {
        let pin = hold(0.0, 0.0, 5.0, 300, &field());
        let ids: Vec<&str> = pin.frozen.iter().map(|f| f.id.as_str()).collect();
        assert_eq!(ids, vec!["target", "near"]);
        assert_eq!(pin.released_at, None);
    }

    #[test]
    fn while_held_the_frozen_stand_still_and_the_rest_follow_the_layout() {
        let pin = hold(0.0, 0.0, 5.0, 300, &field());
        let layout = vec![
            p("target", 9.0, 9.0),
            p("near", -9.0, 1.0),
            p("far", 31.0, 2.0),
            p("new", 1.0, 1.0),
        ];
        let out = resolve(&pin, &layout, 10_000);
        assert_eq!(out[0], p("target", 0.0, 0.0));
        assert_eq!(out[1], p("near", 3.0, 4.0));
        assert_eq!(out[2], p("far", 31.0, 2.0));
        assert_eq!(out[3], p("new", 1.0, 1.0));
    }

    #[test]
    fn after_release_the_frozen_ease_to_the_layout_and_then_are_it() {
        let mut pin = hold(0.0, 0.0, 5.0, 400, &field());
        pin.release(1_000);
        let layout = vec![
            p("target", 10.0, 0.0),
            p("near", 3.0, 4.0),
            p("far", 30.0, 0.0),
        ];
        assert_eq!(resolve(&pin, &layout, 1_000)[0], p("target", 0.0, 0.0));
        let mid = resolve(&pin, &layout, 1_200)[0].clone();
        assert!(mid.x > 0.0 && mid.x < 10.0, "{mid:?}");
        assert_eq!(mid.x, 5.0, "smoothstep is half way at half the time");
        assert!(!pin.settled(1_399));
        assert!(pin.settled(1_400));
        assert_eq!(resolve(&pin, &layout, 1_400), layout);
        assert_eq!(resolve(&pin, &layout, 9_999), layout);
    }

    #[test]
    fn the_first_release_stands_and_a_zero_settle_is_immediate() {
        let mut pin = hold(0.0, 0.0, 5.0, 0, &field());
        pin.release(5);
        pin.release(99);
        assert_eq!(pin.released_at, Some(5));
        let layout = vec![p("target", 10.0, 0.0), p("near", 3.0, 4.0)];
        assert_eq!(resolve(&pin, &layout, 5), layout);
        assert!(pin.settled(5));
    }

    #[test]
    fn a_frozen_note_the_layout_dropped_is_gone_and_nothing_is_invented() {
        let pin = hold(0.0, 0.0, 5.0, 300, &field());
        let out = resolve(&pin, &[p("far", 1.0, 1.0)], 0);
        assert_eq!(out, vec![p("far", 1.0, 1.0)]);
    }

    #[test]
    fn a_bad_centre_or_radius_freezes_nothing_and_non_finite_notes_are_never_frozen() {
        for pin in [
            hold(f32::NAN, 0.0, 5.0, 1, &field()),
            hold(0.0, 0.0, -1.0, 1, &field()),
            hold(0.0, 0.0, f32::INFINITY, 1, &field()),
        ] {
            assert!(pin.frozen.is_empty());
        }
        let pin = hold(
            0.0,
            0.0,
            5.0,
            1,
            &[p("bad", f32::NAN, 0.0), p("ok", 1.0, 0.0)],
        );
        assert_eq!(pin.frozen, vec![p("ok", 1.0, 0.0)]);
    }

    #[test]
    fn it_says_whether_a_new_layout_would_move_a_frozen_note() {
        let pin = hold(0.0, 0.0, 5.0, 300, &field());
        assert!(!pin.moves_anything(&field()));
        assert!(pin.moves_anything(&[p("near", 3.5, 4.0)]));
        assert!(!pin.moves_anything(&[p("far", 99.0, 99.0)]));
    }
}
