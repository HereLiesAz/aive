//! The Kotlin/Java text behaviour the passes lean on, reproduced exactly: strings compare by UTF-16 code unit,
//! `Char` predicates see one UTF-16 unit (a supplementary character is two surrogates, neither a letter), and
//! the two hashes the bank format fixes (FNV-1a over UTF-16 units, and `String.hashCode`).

use std::cmp::Ordering;

/// The UTF-16 units of `s`: what a Kotlin `String` is made of.
pub fn units(s: &str) -> Vec<u16> {
    s.encode_utf16().collect()
}

/// `String.compareTo`: lexicographic over UTF-16 units (Rust's `str` order is by code point, which differs above U+D800).
pub fn cmp_utf16(a: &str, b: &str) -> Ordering {
    a.encode_utf16().cmp(b.encode_utf16())
}

/// `String.length`: the number of UTF-16 units.
pub fn len16(s: &str) -> usize {
    s.encode_utf16().count()
}

fn as_char(unit: u16) -> Option<char> {
    char::from_u32(unit as u32)
}

/// Kotlin `Char.isWhitespace`: `Character.isWhitespace || Character.isSpaceChar`.
pub fn is_whitespace(unit: u16) -> bool {
    matches!(unit, 0x09..=0x0D | 0x1C..=0x1F | 0x20 | 0xA0 | 0x1680 | 0x2000..=0x200A | 0x2028 | 0x2029 | 0x202F | 0x205F | 0x3000)
}

/// Kotlin `String.isBlank`.
pub fn is_blank(s: &str) -> bool {
    s.encode_utf16().all(is_whitespace)
}

/// Kotlin `String.trim()`: strips the units `isWhitespace` accepts from both ends.
pub fn trim(s: &str) -> String {
    let u = units(s);
    let start = u.iter().position(|&c| !is_whitespace(c)).unwrap_or(u.len());
    let end = u
        .iter()
        .rposition(|&c| !is_whitespace(c))
        .map_or(start, |e| e + 1);
    String::from_utf16_lossy(&u[start..end])
}

/// Kotlin `String.trimEnd()`: strips the units `isWhitespace` accepts from the end.
pub fn trim_end(s: &str) -> String {
    let u = units(s);
    let end = u
        .iter()
        .rposition(|&c| !is_whitespace(c))
        .map_or(0, |e| e + 1);
    String::from_utf16_lossy(&u[..end])
}

/// Kotlin `String.take(n)` (n UTF-16 units; a cut through a surrogate pair becomes U+FFFD here, where Kotlin keeps a lone surrogate).
pub fn take(s: &str, n: usize) -> String {
    let u = units(s);
    String::from_utf16_lossy(&u[..n.min(u.len())])
}

/// Kotlin `String.isNotBlank`.
pub fn is_not_blank(s: &str) -> bool {
    !is_blank(s)
}

/// Kotlin `Char.isUpperCase` (a surrogate is not).
pub fn is_upper(unit: u16) -> bool {
    as_char(unit).is_some_and(char::is_uppercase)
}

/// Kotlin `Char.isLowerCase` (a surrogate is not).
pub fn is_lower(unit: u16) -> bool {
    as_char(unit).is_some_and(char::is_lowercase)
}

/// The first code point of every run of ten decimal digits (general category Nd) in the BMP, from the JDK's tables.
const ND_STARTS: [u16; 37] = [
    0x0030, 0x0660, 0x06F0, 0x07C0, 0x0966, 0x09E6, 0x0A66, 0x0AE6, 0x0B66, 0x0BE6, 0x0C66, 0x0CE6,
    0x0D66, 0x0DE6, 0x0E50, 0x0ED0, 0x0F20, 0x1040, 0x1090, 0x17E0, 0x1810, 0x1946, 0x19D0, 0x1A80,
    0x1A90, 0x1B50, 0x1BB0, 0x1C40, 0x1C50, 0xA620, 0xA8D0, 0xA900, 0xA9D0, 0xA9F0, 0xAA50, 0xABF0,
    0xFF10,
];

/// Kotlin `Char.isDigit` (`Character.isDigit`: category Nd).
pub fn is_digit(unit: u16) -> bool {
    ND_STARTS
        .iter()
        .any(|&start| (start..start + 10).contains(&unit))
}

/// Kotlin `String.lowercase()` (`toLowerCase(Locale.ROOT)`).
pub fn lowercase(s: &str) -> String {
    s.to_lowercase()
}

/// `MemoryVariantRegister.stableHash`: FNV-1a 64 over the UTF-16 units, lowercase hex without padding.
pub fn stable_hash(text: &str) -> String {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for unit in text.encode_utf16() {
        hash ^= unit as u64;
        hash = hash.wrapping_mul(0x0000_0100_0000_01b3);
    }
    format!("{hash:x}")
}

/// Java `String.hashCode`.
pub fn java_hash_code(text: &str) -> i32 {
    text.encode_utf16()
        .fold(0i32, |h, u| h.wrapping_mul(31).wrapping_add(u as i32))
}

/// Kotlin `Int.toString(16)`: signed, lowercase.
pub fn int_to_hex(value: i32) -> String {
    if value < 0 {
        format!("-{:x}", (value as i64).unsigned_abs())
    } else {
        format!("{value:x}")
    }
}

/// `memoryJoin`: `1 - (1 - a)(1 - b)` with both clamped to `0..=1`.
pub fn memory_join(a: f64, b: f64) -> f64 {
    1.0 - (1.0 - a.clamp(0.0, 1.0)) * (1.0 - b.clamp(0.0, 1.0))
}

/// Kotlin `Iterable<Float>.sum()`: a sequential `f32` sum from zero.
pub fn sum_f32(values: impl IntoIterator<Item = f32>) -> f32 {
    values.into_iter().fold(0.0f32, |a, b| a + b)
}

/// `Float.compareTo` (a total order; the weights here are never NaN).
pub fn cmp_f32(a: f32, b: f32) -> Ordering {
    a.total_cmp(&b)
}

/// `Double.compareTo`.
pub fn cmp_f64(a: f64, b: f64) -> Ordering {
    a.total_cmp(&b)
}

/// Java `Float.toString` (what Kotlin's `Float.toString()` prints; JDK 19 and later print the shortest digits that identify the value):
/// plain decimal from `1e-3` up to `1e7` with at least one fractional digit, otherwise `d.dddE±n`.
pub fn java_f32_string(value: f32) -> String {
    if value.is_nan() {
        return "NaN".into();
    }
    if value.is_infinite() {
        return if value > 0.0 { "Infinity" } else { "-Infinity" }.into();
    }
    if value == 0.0 {
        return if value.is_sign_negative() {
            "-0.0"
        } else {
            "0.0"
        }
        .into();
    }
    let sign = if value < 0.0 { "-" } else { "" };
    // Rust's `{:e}` gives the shortest round-trip digits as `d.ddde±n`.
    let sci = format!("{:e}", value.abs());
    let (mantissa, exponent) = sci.split_once('e').expect("exponent");
    let exponent: i32 = exponent.parse().expect("exponent digits");
    let digits: String = mantissa.chars().filter(|c| *c != '.').collect();
    let abs = value.abs();
    if (1e-3..1e7).contains(&abs) {
        let point = exponent + 1;
        let body = if point <= 0 {
            format!("0.{}{}", "0".repeat((-point) as usize), digits)
        } else if point as usize >= digits.len() {
            format!("{}{}.0", digits, "0".repeat(point as usize - digits.len()))
        } else {
            format!(
                "{}.{}",
                &digits[..point as usize],
                &digits[point as usize..]
            )
        };
        format!("{sign}{body}")
    } else {
        let frac = if digits.len() > 1 { &digits[1..] } else { "0" };
        format!("{sign}{}.{frac}E{exponent}", &digits[..1])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strings_compare_by_utf16_unit() {
        // U+FF5E is one unit 0xFF5E; U+1F600 is the pair D83D DE00, which sorts BELOW it in UTF-16 but above in code points.
        assert_eq!(cmp_utf16("\u{1F600}", "\u{FF5E}"), Ordering::Less);
        assert_eq!("\u{1F600}".cmp("\u{FF5E}"), Ordering::Greater);
    }

    #[test]
    fn hashes_match_the_kotlin_values() {
        assert_eq!(java_hash_code("hello"), 99_162_322);
        assert_eq!(int_to_hex(java_hash_code("hello")), "5e918d2");
        assert_eq!(int_to_hex(-255), "-ff");
        assert_eq!(stable_hash(""), "cbf29ce484222325");
        assert_eq!(stable_hash("a"), "af63dc4c8601ec8c");
    }

    #[test]
    fn whitespace_is_kotlins() {
        assert!(
            is_whitespace(0xA0)
                && is_whitespace(0x1C)
                && !is_whitespace(0x85)
                && !is_whitespace(b'a' as u16)
        );
        assert!(is_blank("") && is_blank(" \u{a0}\t") && !is_blank(" x"));
    }

    #[test]
    fn java_float_strings() {
        for (v, s) in [
            (1.0f32, "1.0"),
            (0.5, "0.5"),
            (0.001, "0.001"),
            (0.000_1, "1.0E-4"),
            (1.0e7, "1.0E7"),
            (9_999_999.0, "9999999.0"),
            (123_456.7, "123456.7"),
            (0.88, "0.88"),
            (-2.5, "-2.5"),
            (0.0, "0.0"),
            (3.4028235e38, "3.4028235E38"),
            (1.0e-10, "1.0E-10"),
        ] {
            assert_eq!(super::java_f32_string(v), s, "{v}");
        }
    }
}
