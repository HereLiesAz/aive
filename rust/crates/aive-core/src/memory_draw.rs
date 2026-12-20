//! Which memory spores and links the 3D world draws when there are more than its budget.
//!
//! Ports `drawnMemory` (`shared/.../SpatialMemoryDraw.kt`), which the world calls every time it
//! builds a render frame over a memory of tens of thousands of notes. Pure and deterministic:
//! ties break on id in UTF-16 order, as Kotlin's `String.compareTo` does. The functions work on
//! indices into the caller's lists, so the caller keeps its own objects and one batch crosses
//! the boundary each way.

use crate::hygiene::utf16_cmp;
use std::cmp::Ordering;
use std::collections::HashMap;

/// The share of the spore budget given to what lies nearest the focus (`3f / 5f` in Kotlin).
pub const NEAR_FOCUS_SHARE: f32 = 3.0 / 5.0;

/// One spore, as the world sees it.
#[derive(Clone, Debug, PartialEq)]
pub struct Spore {
    /// Stable id; the tie-break.
    pub id: String,
    /// Strength.
    pub weight: f32,
    /// World position.
    pub position: [f32; 3],
}

/// One link between two spores.
#[derive(Clone, Debug, PartialEq)]
pub struct Association {
    /// Stable id; the tie-break.
    pub id: String,
    /// Spore id at one end.
    pub from: String,
    /// Spore id at the other end.
    pub to: String,
    /// Strength.
    pub weight: f32,
}

/// Indices into the input lists, in drawing order.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Drawn {
    /// Chosen spores, strongest first.
    pub spores: Vec<usize>,
    /// Chosen links, strongest first.
    pub associations: Vec<usize>,
}

/// Kotlin's `Float.compareTo`: a total order where `-0.0 < 0.0` and NaN is greatest.
fn kotlin_float_cmp(a: f32, b: f32) -> Ordering {
    match (a.is_nan(), b.is_nan()) {
        (true, true) => Ordering::Equal,
        (true, false) => Ordering::Greater,
        (false, true) => Ordering::Less,
        (false, false) => a.total_cmp(&b),
    }
}

fn squared_distance(a: [f32; 3], b: [f32; 3]) -> f32 {
    let dx = a[0] - b[0];
    let dy = a[1] - b[1];
    let dz = a[2] - b[2];
    dx * dx + dy * dy + dz * dz
}

/// Chooses what to draw: the strongest spores, or with a `focus` and more spores than
/// `max_spores`, three fifths of the budget nearest the focus and the strongest anywhere for the
/// rest; links are kept only when both ends are drawn, strongest first. Same rules, order and
/// tie-breaks as the Kotlin function; duplicate spore ids keep the first occurrence.
pub fn drawn_memory(
    spores: &[Spore],
    associations: &[Association],
    focus: Option<[f32; 3]>,
    max_spores: usize,
    max_associations: usize,
) -> Drawn {
    let strongest_first = |a: &usize, b: &usize| {
        let (x, y) = (&spores[*a], &spores[*b]);
        kotlin_float_cmp(y.weight, x.weight).then_with(|| utf16_cmp(&x.id, &y.id))
    };
    // Insertion-ordered map keyed by id: Kotlin's LinkedHashMap. A later `set` replaces the value
    // and keeps the original position.
    let mut chosen: Vec<usize> = Vec::new();
    let mut slot: HashMap<&str, usize> = HashMap::new();
    if let Some(focus) = focus.filter(|_| spores.len() > max_spores) {
        let near_share = (max_spores as f32 * NEAR_FOCUS_SHARE) as usize;
        let mut order: Vec<usize> = (0..spores.len()).collect();
        order.sort_by(|a, b| {
            let (x, y) = (&spores[*a], &spores[*b]);
            kotlin_float_cmp(
                squared_distance(x.position, focus),
                squared_distance(y.position, focus),
            )
            .then_with(|| utf16_cmp(&x.id, &y.id))
        });
        for &i in order.iter().take(near_share) {
            match slot.get(spores[i].id.as_str()) {
                Some(&at) => chosen[at] = i,
                None => {
                    slot.insert(spores[i].id.as_str(), chosen.len());
                    chosen.push(i);
                }
            }
        }
    }
    let mut by_strength: Vec<usize> = (0..spores.len()).collect();
    by_strength.sort_by(strongest_first);
    for &i in &by_strength {
        if chosen.len() >= max_spores {
            break;
        }
        if !slot.contains_key(spores[i].id.as_str()) {
            slot.insert(spores[i].id.as_str(), chosen.len());
            chosen.push(i);
        }
    }
    chosen.sort_by(strongest_first);
    chosen.truncate(max_spores);
    let ids: std::collections::HashSet<&str> =
        chosen.iter().map(|&i| spores[i].id.as_str()).collect();
    let mut links: Vec<usize> = (0..associations.len())
        .filter(|&k| {
            ids.contains(associations[k].from.as_str()) && ids.contains(associations[k].to.as_str())
        })
        .collect();
    links.sort_by(|a, b| {
        let (x, y) = (&associations[*a], &associations[*b]);
        kotlin_float_cmp(y.weight, x.weight).then_with(|| utf16_cmp(&x.id, &y.id))
    });
    links.truncate(max_associations);
    Drawn {
        spores: chosen,
        associations: links,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn spore(id: &str, weight: f32, x: f32) -> Spore {
        Spore {
            id: id.into(),
            weight,
            position: [x, 0.0, 0.0],
        }
    }
    fn link(id: &str, from: &str, to: &str, weight: f32) -> Association {
        Association {
            id: id.into(),
            from: from.into(),
            to: to.into(),
            weight,
        }
    }
    fn row() -> Vec<Spore> {
        (0..10)
            .map(|i| spore(&format!("s{i}"), 1.0 + i as f32, i as f32))
            .collect()
    }
    fn ids(s: &[Spore], d: &Drawn) -> Vec<String> {
        d.spores.iter().map(|&i| s[i].id.clone()).collect()
    }

    // Each test mirrors a test of `SpatialMemoryDrawTest.kt`.

    #[test]
    fn without_a_focus_the_strongest_are_drawn() {
        let r = row();
        let d = drawn_memory(&r, &[], None, 4, 3000);
        assert_eq!(ids(&r, &d), ["s9", "s8", "s7", "s6"]);
    }

    #[test]
    fn under_the_budget_everything_is_drawn() {
        let r = row();
        let d = drawn_memory(&r, &[], Some([0.0; 3]), 10, 3000);
        assert_eq!(d.spores.len(), 10);
    }

    #[test]
    fn a_focus_gives_most_of_the_budget_to_what_lies_near_it() {
        let r = row();
        let d = drawn_memory(&r, &[], Some([0.0; 3]), 5, 3000);
        let got = ids(&r, &d);
        // 3 nearest (s0 s1 s2) plus the 2 strongest (s9 s8), strongest first.
        assert_eq!(got, ["s9", "s8", "s2", "s1", "s0"]);
    }

    #[test]
    fn links_need_both_ends_drawn_and_are_capped_strongest_first() {
        let r = row();
        let links = [
            link("a", "s9", "s8", 1.0),
            link("b", "s9", "s0", 5.0),
            link("c", "s9", "s7", 3.0),
            link("d", "s8", "s7", 3.0),
        ];
        let d = drawn_memory(&r, &links, None, 3, 2);
        // Drawn: s9 s8 s7. "b" lacks s0. c and d tie on 3.0, id breaks it.
        assert_eq!(d.associations, vec![2, 3]);
    }

    #[test]
    fn ties_break_on_id_whatever_the_input_order() {
        let a = vec![
            spore("b", 1.0, 0.0),
            spore("a", 1.0, 0.0),
            spore("c", 1.0, 0.0),
        ];
        let mut b = a.clone();
        b.reverse();
        let da = drawn_memory(&a, &[], Some([3.0, 0.0, 0.0]), 2, 10);
        let db = drawn_memory(&b, &[], Some([3.0, 0.0, 0.0]), 2, 10);
        assert_eq!(ids(&a, &da), ids(&b, &db));
        assert_eq!(ids(&a, &da), ["a", "b"]);
    }

    #[test]
    fn ids_order_by_utf16_like_kotlin() {
        // U+FF5E sorts after U+1F600 in UTF-16 (surrogate 0xD83D), before it by code point.
        let s = vec![spore("\u{FF5E}", 1.0, 0.0), spore("\u{1F600}", 1.0, 0.0)];
        let d = drawn_memory(&s, &[], None, 2, 10);
        assert_eq!(ids(&s, &d), ["\u{1F600}", "\u{FF5E}"]);
    }

    #[test]
    fn nan_weight_sorts_as_the_strongest_like_kotlin() {
        let s = vec![spore("a", 1.0, 0.0), spore("n", f32::NAN, 0.0)];
        let d = drawn_memory(&s, &[], None, 2, 10);
        assert_eq!(ids(&s, &d), ["n", "a"]);
    }
}
