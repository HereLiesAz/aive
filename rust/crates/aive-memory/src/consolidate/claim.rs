//! `memoryClaimSignature`: the values a memory's text asserts (its numbers and quoted strings) and whether it negates.
//! Two texts with different signatures make different claims however similar they read.
//!
//! The three Kotlin regexes are matched by hand with the semantics of `java.util.regex` on Java 21: `\d` and `\b` are
//! ASCII, `[^"]` takes any code point, `IGNORE_CASE` carries Kotlin's implicit `UNICODE_CASE`.

use std::collections::BTreeSet;

/// `MemoryClaimSignature`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ClaimSignature {
    pub values: BTreeSet<String>,
    pub negated: bool,
}

fn is_word(c: char) -> bool {
    c.is_ascii_alphanumeric() || c == '_'
}

fn boundary(chars: &[char], at: usize) -> bool {
    let before = at > 0 && is_word(chars[at - 1]);
    let after = at < chars.len() && is_word(chars[at]);
    before != after
}

/// `\b\d+(?:[.,]\d+)?\b`, every non-overlapping match, leftmost first.
fn numbers(chars: &[char]) -> Vec<String> {
    let mut found = Vec::new();
    let mut i = 0;
    while i < chars.len() {
        if !chars[i].is_ascii_digit() || !boundary(chars, i) {
            i += 1;
            continue;
        }
        let mut whole = i;
        while whole < chars.len() && chars[whole].is_ascii_digit() {
            whole += 1;
        }
        let mut end = None;
        if whole + 1 < chars.len()
            && (chars[whole] == '.' || chars[whole] == ',')
            && chars[whole + 1].is_ascii_digit()
        {
            let mut fraction = whole + 1;
            while fraction < chars.len() && chars[fraction].is_ascii_digit() {
                fraction += 1;
            }
            if boundary(chars, fraction) {
                end = Some(fraction);
            }
        }
        if end.is_none() && boundary(chars, whole) {
            end = Some(whole);
        }
        match end {
            Some(end) => {
                found.push(chars[i..end].iter().collect());
                i = end;
            }
            None => i += 1,
        }
    }
    found
}

/// `"[^"]{1,80}"|'[^'\s][^']{0,79}'`, every non-overlapping match, leftmost first.
fn quoted(chars: &[char]) -> Vec<String> {
    let mut found = Vec::new();
    let mut i = 0;
    while i < chars.len() {
        let mut matched = None;
        if chars[i] == '"' {
            let mut j = i + 1;
            while j < chars.len() && chars[j] != '"' {
                j += 1;
            }
            if j < chars.len() && (1..=80).contains(&(j - i - 1)) {
                matched = Some(j + 1);
            }
        } else if chars[i] == '\'' && i + 1 < chars.len() {
            let first = chars[i + 1];
            if first != '\'' && !matches!(first, ' ' | '\t' | '\n' | '\u{0B}' | '\u{0C}' | '\r') {
                let mut j = i + 2;
                while j < chars.len() && chars[j] != '\'' {
                    j += 1;
                }
                if j < chars.len() && j - i - 2 <= 79 {
                    matched = Some(j + 1);
                }
            }
        }
        match matched {
            Some(end) => {
                found.push(chars[i..end].iter().collect());
                i = end;
            }
            None => i += 1,
        }
    }
    found
}

const NEGATIONS: [&str; 11] = [
    "not", "never", "no", "none", "cannot", "can't", "don't", "doesn't", "isn't", "won't",
    "without",
];

fn fold(c: char) -> char {
    match c {
        // U+017F (long s) folds to `s` under UNICODE_CASE; the ASCII letters fold by case.
        '\u{17F}' => 's',
        c => c.to_ascii_lowercase(),
    }
}

/// `\b(not|never|no|none|cannot|can't|don't|doesn't|isn't|won't|without)\b`, ignoring case, anywhere in the text.
fn negates(chars: &[char]) -> bool {
    (0..chars.len()).any(|i| {
        boundary(chars, i)
            && NEGATIONS.iter().any(|word| {
                let w: Vec<char> = word.chars().collect();
                i + w.len() <= chars.len()
                    && w.iter().zip(&chars[i..]).all(|(a, b)| *a == fold(*b))
                    && boundary(chars, i + w.len())
            })
    })
}

/// `memoryClaimSignature(text)`.
pub fn claim_signature(text: &str) -> ClaimSignature {
    let chars: Vec<char> = text.chars().collect();
    let values = numbers(&chars)
        .into_iter()
        .chain(quoted(&chars))
        .map(|v| v.to_lowercase())
        .collect();
    ClaimSignature {
        values,
        negated: negates(&chars),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn values(text: &str) -> Vec<String> {
        claim_signature(text).values.into_iter().collect()
    }

    #[test]
    fn numbers_and_quoted_strings_are_the_values() {
        assert_eq!(values("Port 8080 and 1.5 and 2,5"), ["1.5", "2,5", "8080"]);
        assert_eq!(
            values("a \"Foo Bar\" and 'baz' b"),
            ["\"foo bar\"", "'baz'"]
        );
        assert_eq!(values("1.5a"), ["1"]);
        assert!(values("v1 12a x2y").is_empty());
    }

    #[test]
    fn negation_is_a_whole_word() {
        assert!(claim_signature("Port 8080 is NOT exposed").negated);
        assert!(claim_signature("it can't run").negated);
        assert!(!claim_signature("a notable knot").negated);
    }
}
