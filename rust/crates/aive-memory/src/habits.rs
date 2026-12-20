//! Habits and the macro maker, ported from Kotlin (`memory/procedural/` and the macro code, the parity
//! oracle until this replaces it). Pure logic over plain structs: nothing here performs I/O except
//! [`store`], which is the procedure store (SQLite, the schema Kotlin's `Procedure.sq` defines).
//!
//! Rulings the code keeps (docs/architecture/HABITS_AS_MEMORY.md, sections 9 and 10): a text habit
//! replays with no approval; an effect habit needs continued-use approval through the gates that already
//! exist; a decline restarts the count and never disqualifies for good; an executable body stays in the
//! sidecar and memory holds only its address; nothing is deduplicated and nothing is deleted.

/// A regex compiled once, matching a whole string (Kotlin's `Regex.matches`). The pattern is read as
/// `java.util.regex` reads it (see [`java_pattern`]).
macro_rules! full {
    ($p:expr) => {{
        static C: ::std::sync::OnceLock<::fancy_regex::Regex> = ::std::sync::OnceLock::new();
        C.get_or_init(|| {
            ::fancy_regex::Regex::new(&format!("^(?:{})\\z", $crate::habits::java_pattern($p)))
                .expect("pattern compiles")
        })
    }};
}

/// A regex compiled once, for searching (Kotlin's `Regex.find`, `containsMatchIn`).
macro_rules! find {
    ($p:expr) => {{
        static C: ::std::sync::OnceLock<::fancy_regex::Regex> = ::std::sync::OnceLock::new();
        C.get_or_init(|| {
            ::fancy_regex::Regex::new(&$crate::habits::java_pattern($p)).expect("pattern compiles")
        })
    }};
}

/// Reads a `java.util.regex` pattern (what Kotlin/JVM's `Regex` is) for the `fancy-regex` engine, keeping
/// Java's meanings where the two differ on text outside ASCII: `\s`, `\d`, `\w` and `\b` are ASCII-only
/// (JDK 19 and later), `.` stops at every line terminator (`\n \r \u0085 \u2028 \u2029`), and `^` and `$`
/// are Java's, with and without `(?m)`: `$` also matches before a final line terminator, and neither
/// matches between `\r` and `\n`. Case-insensitive matching is Unicode in `fancy-regex` and ASCII in Java;
/// no pattern here has a letter that folds across the two, and a test pins that.
pub(crate) fn java_pattern(pattern: &str) -> String {
    const SPACE: &str = " \\t\\n\\x0B\\x0C\\r";
    const TERMINATORS: &str = "\\n\\r\\x{85}\\x{2028}\\x{2029}";
    let mut chars = pattern.chars().peekable();
    let mut multiline = false;
    let mut icase = false;
    let mut out = String::new();
    // Leading flags: `m` is replaced by the translated anchors below.
    if pattern.starts_with("(?") {
        if let Some(end) = pattern.find(')') {
            let flags = &pattern[2..end];
            if !flags.is_empty() && flags.chars().all(|c| c.is_ascii_lowercase()) {
                multiline = flags.contains('m');
                icase = flags.contains('i');
                // Case folding is done below, ASCII only, as Java does; `fancy-regex` would fold Unicode
                // (`ſ` to `s`, the Kelvin sign to `k`).
                let kept: String = flags.chars().filter(|&c| c != 'm' && c != 'i').collect();
                if !kept.is_empty() {
                    out.push_str(&format!("(?{kept})"));
                }
                for _ in 0..=end {
                    chars.next();
                }
            }
        }
    }
    let mut in_class = 0usize;
    while let Some(c) = chars.next() {
        match c {
            '\\' => {
                let Some(e) = chars.next() else {
                    out.push('\\');
                    break;
                };
                match (e, in_class > 0) {
                    ('s', false) => out.push_str(&format!("[{SPACE}]")),
                    ('s', true) => out.push_str(SPACE),
                    ('S', false) => out.push_str(&format!("[^{SPACE}]")),
                    ('d', false) => out.push_str("[0-9]"),
                    ('d', true) => out.push_str("0-9"),
                    ('w', false) => out.push_str("[A-Za-z0-9_]"),
                    ('w', true) => out.push_str("A-Za-z0-9_"),
                    ('W', false) => out.push_str("[^A-Za-z0-9_]"),
                    ('b', false) => out.push_str(
                        "(?:(?<=[A-Za-z0-9_])(?![A-Za-z0-9_])|(?<![A-Za-z0-9_])(?=[A-Za-z0-9_]))",
                    ),
                    _ => {
                        out.push('\\');
                        out.push(e);
                    }
                }
            }
            '[' => {
                // `[\s\S]` is any character at all.
                if chars.clone().take(6).collect::<String>() == "\\s\\S]" && in_class == 0 {
                    for _ in 0..6 {
                        chars.next();
                    }
                    out.push_str("(?s:.)");
                } else {
                    in_class += 1;
                    out.push('[');
                }
            }
            ']' if in_class > 0 => {
                in_class -= 1;
                out.push(']');
            }
            '.' if in_class == 0 => out.push_str(&format!("[^{TERMINATORS}]")),
            '^' if in_class == 0 => out.push_str(&if multiline {
                "(?:\\A|(?<=[\\n\\x{85}\\x{2028}\\x{2029}](?!\\z))|(?<=\\r)(?!\\n)(?!\\z))"
                    .to_string()
            } else {
                "\\A".to_string()
            }),
            '$' if in_class == 0 => out.push_str(&if multiline {
                "(?:\\z|(?=[\\x{85}\\x{2028}\\x{2029}\\r])|(?=\\n)(?<!\\r))".to_string()
            } else {
                format!("(?:\\z|(?=(?:\\r\\n|[{TERMINATORS}])\\z))")
            }),
            c if icase && c.is_ascii_alphabetic() && in_class > 0 => {
                // A range `a-z` takes its other case too; a single letter takes both.
                let mut ahead = chars.clone();
                if ahead.next() == Some('-')
                    && ahead.next().is_some_and(|e| e.is_ascii_alphabetic())
                {
                    chars.next();
                    let end = chars.next().expect("a range end");
                    out.push_str(&format!("{c}-{end}{}-{}", swap_case(c), swap_case(end)));
                } else {
                    out.push(c);
                    out.push(swap_case(c));
                }
            }
            c if icase && c.is_ascii_alphabetic() => {
                out.push_str(&format!("[{c}{}]", swap_case(c)))
            }
            other => out.push(other),
        }
    }
    out
}

fn swap_case(c: char) -> char {
    if c.is_ascii_lowercase() {
        c.to_ascii_uppercase()
    } else {
        c.to_ascii_lowercase()
    }
}

/// Whether `re` matches; a matcher that gives up (backtrack limit) counts as no match.
fn hit(re: &fancy_regex::Regex, text: &str) -> bool {
    re.is_match(text).unwrap_or(false)
}

/// Group `n` of a match, or the empty string when it did not take part.
fn cap<'a>(caps: &fancy_regex::Captures<'a, str>, n: usize) -> &'a str {
    caps.get(n).map_or("", |m| m.as_str())
}

pub mod action;
pub mod archives;
pub mod caution;
pub mod codex;
pub mod cues;
pub mod decisions;
pub mod executor;
pub mod formation;
pub mod invocation;
pub mod json;
pub mod kotlin;
pub mod log;
pub mod macros;
pub mod observers;
pub mod offers;
pub mod redact;
pub mod redactor;
pub mod replay;
pub mod sequences;
pub mod store;
pub mod trace;

#[cfg(test)]
mod testkit;
