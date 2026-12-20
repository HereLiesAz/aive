//! Small helpers that reproduce what Kotlin's standard library does, where a stored value depends on it.

/// `String.hashCode()`: 31-based over the UTF-16 code units, wrapping in 32 bits.
pub fn string_hash(text: &str) -> i32 {
    text.encode_utf16()
        .fold(0i32, |h, u| h.wrapping_mul(31).wrapping_add(i32::from(u)))
}

/// `hashCode().toUInt().toString(16)`.
pub fn hash_hex(text: &str) -> String {
    format!("{:x}", string_hash(text) as u32)
}

/// Kotlin's `Char.isWhitespace` for the characters a regex `\s` also means in Java (ASCII whitespace).
pub fn is_java_space(c: char) -> bool {
    matches!(c, ' ' | '\t' | '\n' | '\u{b}' | '\u{c}' | '\r')
}

/// `text.split(Regex("\\s+"))`: the pieces between runs of ASCII whitespace, with the empty edge pieces
/// Kotlin keeps when the text starts or ends with whitespace.
pub fn split_spaces(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut start = 0;
    let mut in_gap = false;
    let mut gap_start = 0;
    for (i, c) in text.char_indices() {
        if is_java_space(c) {
            if !in_gap {
                in_gap = true;
                gap_start = i;
            }
        } else if in_gap {
            out.push(&text[start..gap_start]);
            start = i;
            in_gap = false;
        }
    }
    if in_gap {
        out.push(&text[start..gap_start]);
        out.push("");
    } else {
        out.push(&text[start..]);
    }
    out
}

/// The text with every run of ASCII whitespace as one space, trimmed (`replace(Regex("\\s+"), " ").trim()`).
pub fn squash_spaces(text: &str) -> String {
    text.split(is_java_space)
        .filter(|p| !p.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
        .ktrim()
        .to_string()
}

/// Compares strings the way Kotlin's `String.compareTo` does: by UTF-16 code unit.
pub fn cmp_utf16(a: &str, b: &str) -> std::cmp::Ordering {
    a.encode_utf16().cmp(b.encode_utf16())
}

/// `groupBy`: groups in the order their keys first appear, each group in input order.
pub fn group_by<K: Eq + std::hash::Hash + Clone, T>(
    items: impl IntoIterator<Item = T>,
    key: impl Fn(&T) -> K,
) -> Vec<(K, Vec<T>)> {
    let mut index: std::collections::HashMap<K, usize> = std::collections::HashMap::new();
    let mut groups: Vec<(K, Vec<T>)> = Vec::new();
    for item in items {
        let k = key(&item);
        match index.get(&k) {
            Some(&i) => groups[i].1.push(item),
            None => {
                index.insert(k.clone(), groups.len());
                groups.push((k, vec![item]));
            }
        }
    }
    groups
}

/// `maxByOrNull`: the first element with the greatest key (Rust's `max_by_key` takes the last).
pub fn first_max_by_key<T, K: Ord>(
    items: impl IntoIterator<Item = T>,
    key: impl Fn(&T) -> K,
) -> Option<T> {
    let mut best: Option<(K, T)> = None;
    for item in items {
        let k = key(&item);
        if best.as_ref().is_none_or(|(bk, _)| k > *bk) {
            best = Some((k, item));
        }
    }
    best.map(|(_, t)| t)
}

/// `text.take(n)`: the first `n` UTF-16 code units. A cut that would split a surrogate pair drops the half.
pub fn take_utf16(text: &str, n: usize) -> String {
    let mut out = String::new();
    let mut used = 0;
    for c in text.chars() {
        let w = c.len_utf16();
        if used + w > n {
            break;
        }
        out.push(c);
        used += w;
    }
    out
}

/// `text.length`: the number of UTF-16 code units.
pub fn len_utf16(text: &str) -> usize {
    text.encode_utf16().count()
}

/// `lineSequence()`: lines split on `\r\n`, `\n` or `\r`.
pub fn lines(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let bytes = text.as_bytes();
    let mut start = 0;
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'\n' => {
                out.push(&text[start..i]);
                i += 1;
                start = i;
            }
            b'\r' => {
                out.push(&text[start..i]);
                i += if bytes.get(i + 1) == Some(&b'\n') {
                    2
                } else {
                    1
                };
                start = i;
            }
            _ => i += 1,
        }
    }
    out.push(&text[start..]);
    out
}

/// `text.split(regex)`: the pieces between matches, empty ones kept.
pub fn split_regex<'a>(re: &fancy_regex::Regex, text: &'a str) -> Vec<&'a str> {
    let mut out = Vec::new();
    let mut last = 0;
    for m in re.find_iter(text).flatten() {
        if m.end() == m.start() {
            continue;
        }
        out.push(&text[last..m.start()]);
        last = m.end();
    }
    out.push(&text[last..]);
    out
}

/// `regex.replace(text, with)` for a literal replacement.
pub fn replace_all(re: &fancy_regex::Regex, text: &str, with: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut last = 0;
    for m in re.find_iter(text).flatten() {
        out.push_str(&text[last..m.start()]);
        out.push_str(with);
        last = m.end();
    }
    out.push_str(&text[last..]);
    out
}

/// `Char.isDigit()`: a decimal digit of any script (Unicode category Nd, Unicode 15.1).
pub fn is_digit(c: char) -> bool {
    const ND: &[(u32, u32)] = &[
        (0x30, 0x39),
        (0x660, 0x669),
        (0x6F0, 0x6F9),
        (0x7C0, 0x7C9),
        (0x966, 0x96F),
        (0x9E6, 0x9EF),
        (0xA66, 0xA6F),
        (0xAE6, 0xAEF),
        (0xB66, 0xB6F),
        (0xBE6, 0xBEF),
        (0xC66, 0xC6F),
        (0xCE6, 0xCEF),
        (0xD66, 0xD6F),
        (0xDE6, 0xDEF),
        (0xE50, 0xE59),
        (0xED0, 0xED9),
        (0xF20, 0xF29),
        (0x1040, 0x1049),
        (0x1090, 0x1099),
        (0x17E0, 0x17E9),
        (0x1810, 0x1819),
        (0x1946, 0x194F),
        (0x19D0, 0x19D9),
        (0x1A80, 0x1A89),
        (0x1A90, 0x1A99),
        (0x1B50, 0x1B59),
        (0x1BB0, 0x1BB9),
        (0x1C40, 0x1C49),
        (0x1C50, 0x1C59),
        (0xA620, 0xA629),
        (0xA8D0, 0xA8D9),
        (0xA900, 0xA909),
        (0xA9D0, 0xA9D9),
        (0xA9F0, 0xA9F9),
        (0xAA50, 0xAA59),
        (0xABF0, 0xABF9),
        (0xFF10, 0xFF19),
        (0x104A0, 0x104A9),
        (0x10D30, 0x10D39),
        (0x11066, 0x1106F),
        (0x110F0, 0x110F9),
        (0x11136, 0x1113F),
        (0x111D0, 0x111D9),
        (0x112F0, 0x112F9),
        (0x11450, 0x11459),
        (0x114D0, 0x114D9),
        (0x11650, 0x11659),
        (0x116C0, 0x116C9),
        (0x11730, 0x11739),
        (0x118E0, 0x118E9),
        (0x11950, 0x11959),
        (0x11C50, 0x11C59),
        (0x11D50, 0x11D59),
        (0x11DA0, 0x11DA9),
        (0x11F50, 0x11F59),
        (0x16A60, 0x16A69),
        (0x16AC0, 0x16AC9),
        (0x16B50, 0x16B59),
        (0x1D7CE, 0x1D7FF),
        (0x1E140, 0x1E149),
        (0x1E2F0, 0x1E2F9),
        (0x1E4F0, 0x1E4F9),
        (0x1E950, 0x1E959),
        (0x1FBF0, 0x1FBF9),
    ];
    let cp = c as u32;
    ND.binary_search_by(|&(lo, hi)| {
        if cp < lo {
            std::cmp::Ordering::Greater
        } else if cp > hi {
            std::cmp::Ordering::Less
        } else {
            std::cmp::Ordering::Equal
        }
    })
    .is_ok()
}

/// `Char.isWhitespace()` of Kotlin/JVM: `Character.isWhitespace(c) || Character.isSpaceChar(c)`.
pub fn is_whitespace(c: char) -> bool {
    matches!(c, '\t' | '\n' | '\u{b}' | '\u{c}' | '\r' | '\u{1c}'..='\u{1f}' | ' ' | '\u{a0}' | '\u{1680}' | '\u{2000}'..='\u{200a}' | '\u{2028}' | '\u{2029}' | '\u{202f}' | '\u{205f}' | '\u{3000}')
}

/// Kotlin's `String.trim()` and `isBlank()`, by [`is_whitespace`].
pub trait KotlinStr {
    fn ktrim(&self) -> &str;
    fn kblank(&self) -> bool;
}

impl KotlinStr for str {
    fn ktrim(&self) -> &str {
        self.trim_matches(is_whitespace)
    }

    fn kblank(&self) -> bool {
        self.chars().all(is_whitespace)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn matches_the_jvm() {
        assert_eq!(string_hash("hello"), 99_162_322);
        assert_eq!(hash_hex(""), "0");
        assert_eq!(split_spaces(" a  b "), vec!["", "a", "b", ""]);
        assert_eq!(squash_spaces("  x \n y "), "x y");
    }
}
