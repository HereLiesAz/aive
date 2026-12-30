//! Text from a run made safe to show on a line of the queen's, and the ids of her notes.
//!
//! Lengths are counted in UTF-16 units, as the screens that show the line count them.

use std::sync::LazyLock;

use regex::Regex;
use serde::Deserialize;

use crate::{read, unknown, write};

/// A link: a web address up to the next ASCII space or line break.
pub(crate) static LINK: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"(?:[Hh][Tt][Tt][Pp][Ss]?://|[Ww]{3}\.)[^ \t\n\x0B\x0C\r]+")
        .expect("the link pattern is fixed and valid")
});

#[derive(Deserialize)]
struct Line {
    raw: String,
    max: i64,
}

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "line" => {
            let ask: Line = read(json)?;
            write(&line(&ask.raw, ask.max))
        }
        "noteId" => {
            let parts: Vec<String> = read(json)?;
            write(&note_id(&parts))
        }
        _ => Err(unknown(op)),
    }
}

/// Characters that change the direction of text, or take no width.
fn hidden(c: char) -> bool {
    matches!(c, '\u{200B}'..='\u{200F}' | '\u{202A}'..='\u{202E}' | '\u{2060}'..='\u{2064}' | '\u{2066}'..='\u{2069}' | '\u{FEFF}')
}

fn markup(c: char) -> bool {
    matches!(
        c,
        '`' | '*' | '_' | '~' | '#' | '[' | ']' | '<' | '>' | '|' | '\\'
    )
}

/// One line of `raw`: control and hidden direction characters gone, markup and links neutralised, at most `max`
/// UTF-16 units with an ellipsis when it was cut.
pub(crate) fn line(raw: &str, max: i64) -> String {
    let mut flat = String::new();
    for c in LINK.replace_all(raw, "link").chars() {
        if hidden(c) {
            continue;
        }
        let c = if c.is_control() || markup(c) { ' ' } else { c };
        if c == ' ' && flat.ends_with(' ') {
            continue;
        }
        flat.push(c);
    }
    let flat = flat.trim();
    let units = |s: &str| s.encode_utf16().count() as i64;
    if units(flat) <= max {
        return flat.to_owned();
    }
    let room = max.saturating_sub(1).max(0);
    let mut used = 0i64;
    let cut: String = flat
        .chars()
        .take_while(|c| {
            used += c.len_utf16() as i64;
            used <= room
        })
        .collect();
    format!("{}…", cut.trim_end())
}

/// A stable id from the state a note stands for: 64-bit FNV-1a over the UTF-16 units of the parts joined by `|`, so it
/// takes no clock and no randomness.
pub(crate) fn note_id<S: AsRef<str>>(parts: &[S]) -> String {
    let joined: Vec<&str> = parts.iter().map(AsRef::as_ref).collect();
    let hash = joined
        .join("|")
        .encode_utf16()
        .fold(0xcbf2_9ce4_8422_2325_u64, |h, unit| {
            (h ^ u64::from(unit)).wrapping_mul(0x0100_0000_01b3)
        });
    format!("q{hash:x}")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn control_characters_markup_and_links_are_stripped() {
        let text = line(
            "# Heading\n**bold** `code` [x](http://evil.example/a)\u{0}\u{202E} tail",
            200,
        );
        assert_eq!(text, "Heading bold code x (link tail");
    }

    #[test]
    fn a_long_line_is_capped_with_an_ellipsis_and_no_half_character() {
        let text = line(&"x".repeat(500), 160);
        assert_eq!(text.encode_utf16().count(), 160);
        assert!(text.ends_with('…'));
        assert_eq!(line("ab😀cd", 4), "ab…");
        assert_eq!(line("abc", 0), "…");
    }

    #[test]
    fn note_ids_are_stable_and_depend_on_state() {
        assert_eq!(note_id(&["r1", "a"]), note_id(&["r1", "a"]));
        assert_ne!(note_id(&["r1", "a"]), note_id(&["r1", "b"]));
        assert_eq!(note_id::<&str>(&[]), "qcbf29ce484222325");
    }

    #[test]
    fn a_call_crosses_as_json() {
        assert_eq!(
            call("line", r#"{"raw":"a  *b*","max":40}"#),
            Ok("\"a b\"".to_owned())
        );
    }
}
