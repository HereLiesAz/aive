//! What the memory layer means by white space, a digit, a line and a length. Every function borrows: a piece of a text is a `&str` into it.
//!
//! Lengths are UTF-16 units ([`len16`]), as the app's limits are.

use unicode_general_category::{get_general_category, GeneralCategory};

/// Unicode's white space without U+0085 (a line end), and the four ASCII separators U+001C to U+001F.
pub fn is_space(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || matches!(c, '\u{1c}'..='\u{1f}')
}

/// Space, tab, line feed, vertical tab, form feed or carriage return.
pub fn is_ascii_space(c: char) -> bool {
    matches!(c, ' ' | '\t'..='\r')
}

/// A decimal digit of any script.
pub fn is_digit(c: char) -> bool {
    get_general_category(c) == GeneralCategory::DecimalNumber
}

/// A letter or a decimal digit of any script; not a letter-like number ("Ⅷ").
pub fn is_letter_or_digit(c: char) -> bool {
    matches!(
        get_general_category(c),
        GeneralCategory::UppercaseLetter
            | GeneralCategory::LowercaseLetter
            | GeneralCategory::TitlecaseLetter
            | GeneralCategory::ModifierLetter
            | GeneralCategory::OtherLetter
            | GeneralCategory::DecimalNumber
    )
}

/// `text` without the [`is_space`] at its ends.
pub fn trim(text: &str) -> &str {
    text.trim_matches(is_space)
}

/// Whether `text` is empty or all [`is_space`].
pub fn is_blank(text: &str) -> bool {
    text.chars().all(is_space)
}

/// The number of UTF-16 units of `text`.
pub fn len16(text: &str) -> usize {
    text.chars().map(char::len_utf16).sum()
}

/// The start of `text`, at most `most` UTF-16 units long; a character is never cut in two.
pub fn take16(text: &str, most: usize) -> &str {
    let mut length = 0;
    let end = text.char_indices().find(|(_, c)| {
        length += c.len_utf16();
        length > most
    });
    &text[..end.map_or(text.len(), |(at, _)| at)]
}

/// The lines of `text`, ended by `\r\n`, `\n` or `\r`. A text that ends with a line end has an empty last line.
pub fn lines(text: &str) -> impl Iterator<Item = &str> + '_ {
    let mut rest = Some(text);
    std::iter::from_fn(move || {
        let text = rest?;
        let Some(at) = text.find(['\n', '\r']) else {
            return rest.take();
        };
        let ending = if text[at..].starts_with("\r\n") { 2 } else { 1 };
        rest = Some(&text[at + ending..]);
        Some(&text[..at])
    })
}

/// The pieces of `text` between its [`is_ascii_space`], none of them empty.
pub fn words(text: &str) -> impl Iterator<Item = &str> + '_ {
    text.split(is_ascii_space).filter(|word| !word.is_empty())
}

/// `text` with every run of [`is_ascii_space`] as one space, trimmed.
pub fn squash_spaces(text: &str) -> String {
    let squashed = words(text).collect::<Vec<_>>().join(" ");
    trim(&squashed).to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn white_space_is_unicodes_without_next_line() {
        for c in [
            '\t', '\u{b}', '\u{1c}', ' ', '\u{a0}', '\u{2003}', '\u{3000}',
        ] {
            assert!(is_space(c), "{c:?}");
        }
        assert!(!is_space('\u{85}') && !is_space('\u{200b}') && !is_space('a'));
        assert!(is_ascii_space('\u{b}') && !is_ascii_space('\u{a0}'));
        assert!(is_blank("") && is_blank(" \u{a0}\t") && !is_blank(" x"));
        assert_eq!(trim("\u{a0} a b \u{1f}"), "a b");
        assert_eq!(trim(" \n "), "");
    }

    #[test]
    fn a_digit_is_decimal_and_of_any_script() {
        assert!(is_digit('7') && is_digit('\u{663}') && is_digit('\u{1d7d8}'));
        assert!(!is_digit('\u{2167}') && !is_digit('\u{b2}'));
        assert!(is_letter_or_digit('é') && is_letter_or_digit('\u{10400}'));
        assert!(!is_letter_or_digit('\u{2167}') && !is_letter_or_digit('_'));
    }

    #[test]
    fn a_cut_never_splits_a_character() {
        assert_eq!(len16("a\u{1f600}b"), 4);
        assert_eq!(take16("a\u{1f600}b", 2), "a");
        assert_eq!(take16("a\u{1f600}b", 3), "a\u{1f600}");
        assert_eq!(take16("ab", 9), "ab");
        assert_eq!(take16("ab", 0), "");
    }

    #[test]
    fn lines_end_three_ways() {
        let of = |text| lines(text).collect::<Vec<_>>();
        assert_eq!(of("a\r\nb\rc\n"), ["a", "b", "c", ""]);
        assert_eq!(of("\n\r"), ["", "", ""]);
        assert_eq!(of(""), [""]);
    }

    #[test]
    fn words_have_no_empty_edges() {
        assert_eq!(words(" a \u{b} b\n").collect::<Vec<_>>(), ["a", "b"]);
        assert_eq!(squash_spaces("  x \n y "), "x y");
        assert_eq!(squash_spaces("\u{a0} x"), "x");
    }
}
