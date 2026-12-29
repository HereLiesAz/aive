//! Deterministic, non-judging contrast detection.
//!
//! A memory's **frame** is what it is about; its **filler** is what it says in that slot. Two memories with the same
//! frame and different fillers are a contrast: not similar, neither ranked as right. Detecting one is a text diff:
//! align the two token sequences by longest common subsequence, and read a contrast when the shared part carries
//! content and an aligned slot holds different content words on both sides, at least one of which looks like a filler.
//!
//! WordNet refines a slot when it is loaded ([`ContrastLexicon`]); with `None` the detector runs as it does before the
//! lexicon has loaded, which is what the frozen fixtures pin.

use std::collections::{BTreeSet, HashMap};

use super::kt::{self, is_digit, is_lower, is_upper, lowercase, units};

/// What contrast detection asks of WordNet (`MemoryContrastLexicon`): synonymy and sibling concepts, over the most
/// frequent senses only.
pub trait ContrastLexicon {
    /// Each side's content words pair one to one with the other side's, identical or synonymous.
    fn same_words(&self, left: &[String], right: &[String]) -> bool;
    /// Some word of `left` and some word of `right` are different concepts under one parent.
    fn siblings(&self, left: &[String], right: &[String]) -> bool;
}

/// A filler slot: the aligned gap where the two texts say different things.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Slot {
    pub left: Vec<String>,
    pub right: Vec<String>,
}

/// Two memories that differ in a filler, and where.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Contrast {
    /// Normalized frame: the shared tokens with `_` where a slot differs.
    pub frame_key: String,
    /// The frame as readable text (original casing of the left text, `_` for slots).
    pub frame_text: String,
    /// Leading shared tokens before the first slot (approximate subject).
    pub subject: String,
    pub slots: Vec<Slot>,
    pub left_filler: String,
    pub right_filler: String,
    pub left_filler_text: String,
    pub right_filler_text: String,
}

/// One word of a memory, as written and as compared.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Token {
    pub raw: String,
    pub norm: String,
    pub content: bool,
    pub filler: bool,
    pub negation: bool,
}

/// The two sides of one gap in the alignment.
type SlotPair<'a> = (&'a [Token], &'a [Token]);

const MAX_ALIGNED_TOKENS: usize = 512;
const SLOT_SEPARATOR: &str = " | ";

const NEGATIONS: &[&str] = &[
    "not", "never", "no", "none", "cannot", "can't", "don't", "doesn't", "isn't", "won't",
    "without", "nor",
];

/// Whether a word, in lower case, turns round what is said.
pub(super) fn turns(key: &str) -> bool {
    NEGATIONS.contains(&key) || key.ends_with("n't")
}

/// Words that carry structure, not content: they can be shared but never make a slot a contrast.
pub(super) const FUNCTION_WORDS: &[&str] = &[
    "a", "an", "the", "of", "to", "in", "on", "at", "for", "with", "and", "or", "is", "are", "was",
    "were", "be", "been", "being", "by", "as", "it", "its", "that", "this", "these", "those",
    "from", "into", "than", "then", "so", "do", "does", "did", "has", "have", "had", "will",
    "would", "can", "could", "should", "may", "might", "must", "we", "you", "i", "they", "he",
    "she", "them", "our", "your", "their", "my", "me", "us", "if", "but", "also", "just", "only",
    "very", "any", "all", "each", "some", "more", "most", "other", "such", "about", "over",
    "under", "after", "before", "when", "where", "which", "who", "what", "why", "how", "there",
    "here", "now", "still", "yet", "via", "per", "out", "up", "down", "off", "instead", "again",
    "too",
];

/// Sentence-initial capitals that are ordinary words, not names.
const COMMON_SENTENCE_STARTERS: &[&str] = &[
    "use", "used", "using", "chose", "choose", "set", "fixed", "fix", "added", "add", "removed",
    "remove", "switched", "moved", "changed", "decided", "build", "built", "run", "ran", "test",
    "tests", "keep", "kept", "please", "next", "then", "first", "finally", "yes", "ok", "okay",
    "memory", "after", "before",
];

/// Lowercase words that are values or choices rather than topic words.
const VALUE_WORDS: &[&str] = &[
    "true",
    "false",
    "on",
    "off",
    "enabled",
    "disabled",
    "yes",
    "no",
    "always",
    "never",
    "required",
    "optional",
    "allowed",
    "forbidden",
    "public",
    "private",
    "sync",
    "async",
    "tabs",
    "spaces",
    "debug",
    "release",
    "dark",
    "light",
    "left",
    "right",
    "monday",
    "tuesday",
    "wednesday",
    "thursday",
    "friday",
    "saturday",
    "sunday",
    "january",
    "february",
    "march",
    "april",
    "may",
    "june",
    "july",
    "august",
    "september",
    "october",
    "november",
    "december",
];

/// `MemoryAliases`: spellings of one name fold to the first of their group.
const ALIAS_GROUPS: &[&[&str]] = &[
    &["postgresql", "postgres", "psql", "pgsql"],
    &["mysql", "my-sql"],
    &["sqlite", "sqlite3"],
    &["mongodb", "mongo"],
    &["javascript", "js", "ecmascript"],
    &["typescript", "ts"],
    &["python", "py", "python3"],
    &["kubernetes", "k8s"],
    &["github", "gh"],
    &["macos", "osx", "os-x"],
    &["windows", "win32"],
    &["webassembly", "wasm"],
    &["nodejs", "node.js"],
    &["dotnet", ".net"],
    &["redis", "redis-server"],
    &["ok", "okay"],
];

/// `MemoryAliases.canonical`.
pub fn canonical(lowercase_word: &str) -> String {
    ALIAS_GROUPS
        .iter()
        .find(|group| group.contains(&lowercase_word))
        .map_or_else(|| lowercase_word.to_string(), |group| group[0].to_string())
}

fn is_word_char(c: char) -> bool {
    c.is_ascii_alphanumeric() || c == '_'
}

/// The middle characters of a word token: `[A-Za-z0-9_./+#'-]`.
fn is_middle(c: char) -> bool {
    is_word_char(c) || matches!(c, '.' | '/' | '+' | '#' | '\'' | '-')
}

/// The last character of a word token: `[A-Za-z0-9_+#]`.
fn is_last(c: char) -> bool {
    is_word_char(c) || matches!(c, '+' | '#')
}

/// Every match of `"[^"]{1,80}"|`[^`]{1,80}`|[A-Za-z0-9_][A-Za-z0-9_./+#'-]*[A-Za-z0-9_+#]|[A-Za-z0-9]|[.!?;]`, in order.
fn find_all(chars: &[char]) -> Vec<String> {
    let mut found = Vec::new();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        let mut end = None;
        if c == '"' || c == '`' {
            let mut j = i + 1;
            while j < chars.len() && chars[j] != c {
                j += 1;
            }
            if j < chars.len() && (1..=80).contains(&(j - i - 1)) {
                end = Some(j + 1);
            }
        }
        if end.is_none() && is_word_char(c) {
            let mut run = i;
            while run < chars.len() && (run == i || is_middle(chars[run])) {
                run += 1;
            }
            // The last character is the furthest one after the first that can end a token.
            end = (i + 1..run)
                .rev()
                .find(|&k| is_last(chars[k]))
                .map(|k| k + 1);
            if end.is_none() && c.is_ascii_alphanumeric() {
                end = Some(i + 1);
            }
        }
        if end.is_none() && matches!(c, '.' | '!' | '?' | ';') {
            end = Some(i + 1);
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

fn trim_quotes(s: &str) -> &str {
    s.trim_matches(['\'', '"', '`'])
}

/// The words of a memory.
pub fn tokens(text: &str) -> Vec<Token> {
    let chars: Vec<char> = text.chars().collect();
    let mut result = Vec::new();
    let mut sentence_start = true;
    for matched in find_all(&chars) {
        if matched.chars().count() == 1
            && matches!(matched.chars().next(), Some('.' | '!' | '?' | ';'))
        {
            sentence_start = true;
            continue;
        }
        let raw = trim_quotes(&matched);
        if kt::is_blank(raw) {
            continue;
        }
        let lower = lowercase(raw);
        let norm = canonical(&lower);
        let negation = NEGATIONS.contains(&lower.as_str());
        let function = FUNCTION_WORDS.contains(&lower.as_str()) || negation;
        let quoted = kt::len16(&matched) > kt::len16(raw)
            && matches!(matched.chars().next(), Some('\'' | '"' | '`'));
        let raw_units = units(raw);
        let identifier = raw_units.iter().any(|&u| is_digit(u))
            || raw.contains('_')
            || raw.contains('.')
            || raw.contains('/')
            || (raw_units.iter().skip(1).any(|&u| is_upper(u))
                && raw_units.iter().any(|&u| is_lower(u)));
        let first_upper = raw_units.first().is_some_and(|&u| is_upper(u));
        let name = first_upper
            && (!sentence_start
                || (raw_units.len() > 1 && raw_units.iter().skip(1).any(|&u| is_upper(u)))
                || !COMMON_SENTENCE_STARTERS.contains(&lower.as_str()));
        let filler = !function
            && (quoted
                || identifier
                || name
                || VALUE_WORDS.contains(&lower.as_str())
                || norm != lower);
        result.push(Token {
            raw: raw.to_string(),
            norm,
            content: !function,
            filler,
            negation,
        });
        sentence_start = false;
    }
    result
}

/// Longest common subsequence of `a` and `b` as index pairs, in order.
fn align(a: &[&str], b: &[&str]) -> Vec<(usize, usize)> {
    let (n, m) = (a.len(), b.len());
    let mut table = vec![vec![0usize; m + 1]; n + 1];
    for i in (0..n).rev() {
        for j in (0..m).rev() {
            table[i][j] = if a[i] == b[j] {
                table[i + 1][j + 1] + 1
            } else {
                table[i + 1][j].max(table[i][j + 1])
            };
        }
    }
    let mut pairs = Vec::new();
    let (mut i, mut j) = (0, 0);
    while i < n && j < m {
        if a[i] == b[j] {
            pairs.push((i, j));
            i += 1;
            j += 1;
        } else if table[i + 1][j] >= table[i][j + 1] {
            i += 1;
        } else {
            j += 1;
        }
    }
    pairs
}

fn norm_set(tokens: &[&Token]) -> BTreeSet<String> {
    tokens.iter().map(|t| t.norm.clone()).collect()
}

fn norms(tokens: &[&Token]) -> Vec<String> {
    tokens.iter().map(|t| t.norm.clone()).collect()
}

/// The content words of `text` that [`between`] aligns, each with how often it is said.
pub fn content_counts(text: &str) -> HashMap<String, usize> {
    let mut out = HashMap::new();
    for token in tokens(text).into_iter().take(MAX_ALIGNED_TOKENS) {
        if token.content {
            *out.entry(token.norm).or_insert(0) += 1;
        }
    }
    out
}

/// Whether two texts with `in_common` content words between them can share a frame: [`between`] finds none below this.
pub fn may_share_a_frame(
    in_common: usize,
    left: &HashMap<String, usize>,
    right: &HashMap<String, usize>,
) -> bool {
    let said = |words: &HashMap<String, usize>| words.values().sum::<usize>();
    in_common > 0 && in_common * 2 >= said(left).min(said(right))
}

/// The contrast between `left` and `right`, or `None` when they share no frame or differ in no filler.
pub fn between(left: &str, right: &str, lexicon: Option<&dyn ContrastLexicon>) -> Option<Contrast> {
    let mut a = tokens(left);
    let mut b = tokens(right);
    // The alignment is quadratic in the token counts, so very long texts are compared on their start.
    a.truncate(MAX_ALIGNED_TOKENS);
    b.truncate(MAX_ALIGNED_TOKENS);
    if a.is_empty() || b.is_empty() {
        return None;
    }
    let a_norm: Vec<&str> = a.iter().map(|t| t.norm.as_str()).collect();
    let b_norm: Vec<&str> = b.iter().map(|t| t.norm.as_str()).collect();
    let lcs = align(&a_norm, &b_norm);
    let shared_content = lcs.iter().filter(|(i, _)| a[*i].content).count();
    let content_a = a.iter().filter(|t| t.content).count();
    let content_b = b.iter().filter(|t| t.content).count();
    if shared_content == 0 || shared_content * 2 < content_a.min(content_b) {
        return None;
    }

    // Gaps between consecutive aligned pairs (and before the first / after the last) are slots.
    let mut slots: Vec<SlotPair<'_>> = Vec::new();
    let mut frame: Vec<String> = Vec::new();
    let mut frame_text: Vec<String> = Vec::new();
    let (mut pi, mut pj) = (0, 0);
    let mut gap = |to_i: usize,
                   to_j: usize,
                   pi: usize,
                   pj: usize,
                   frame: &mut Vec<String>,
                   frame_text: &mut Vec<String>| {
        let ga = &a[pi..to_i];
        let gb = &b[pj..to_j];
        if !ga.is_empty() || !gb.is_empty() {
            slots.push((ga, gb));
            frame.push("_".into());
            frame_text.push("_".into());
        }
    };
    for &(i, j) in &lcs {
        gap(i, j, pi, pj, &mut frame, &mut frame_text);
        frame.push(a[i].norm.clone());
        frame_text.push(a[i].raw.clone());
        pi = i + 1;
        pj = j + 1;
    }
    gap(a.len(), b.len(), pi, pj, &mut frame, &mut frame_text);

    // A slot is a filler contrast when both sides say something with content and the words differ and at least one
    // side's words look like a filler; a polarity slot (negation on one side only) is also a contrast.
    let contrasting: Vec<&SlotPair<'_>> = slots
        .iter()
        .filter(|(ga, gb)| {
            let ca: Vec<&Token> = ga.iter().filter(|t| t.content).collect();
            let cb: Vec<&Token> = gb.iter().filter(|t| t.content).collect();
            let substitution = !ca.is_empty()
                && !cb.is_empty()
                && norm_set(&ca) != norm_set(&cb)
                && lexicon.is_none_or(|l| !l.same_words(&norms(&ca), &norms(&cb)))
                && (ca.iter().any(|t| t.filler)
                    || cb.iter().any(|t| t.filler)
                    || lexicon.is_some_and(|l| l.siblings(&norms(&ca), &norms(&cb))));
            let polarity = ga.iter().any(|t| t.negation) != gb.iter().any(|t| t.negation);
            substitution || polarity
        })
        .collect();
    if contrasting.is_empty() {
        return None;
    }

    let first_slot = frame.iter().position(|f| f == "_");
    let subject = frame_text[..first_slot.unwrap_or(frame_text.len())].join(" ");
    let filler = |side: &dyn Fn(&SlotPair<'_>) -> Vec<Token>, raw: bool| {
        contrasting
            .iter()
            .map(|slot| {
                side(slot)
                    .iter()
                    .map(|t| if raw { t.raw.clone() } else { t.norm.clone() })
                    .collect::<Vec<_>>()
                    .join(" ")
            })
            .collect::<Vec<_>>()
            .join(SLOT_SEPARATOR)
    };
    let left_side = |s: &SlotPair<'_>| s.0.to_vec();
    let right_side = |s: &SlotPair<'_>| s.1.to_vec();
    Some(Contrast {
        frame_key: frame.join(" "),
        frame_text: frame_text.join(" "),
        subject,
        slots: contrasting
            .iter()
            .map(|(ga, gb)| Slot {
                left: ga.iter().map(|t| t.norm.clone()).collect(),
                right: gb.iter().map(|t| t.norm.clone()).collect(),
            })
            .collect(),
        left_filler: filler(&left_side, false),
        right_filler: filler(&right_side, false),
        left_filler_text: filler(&left_side, true),
        right_filler_text: filler(&right_side, true),
    })
}

/// Whether two memories contrast.
pub fn contrasts(left: &str, right: &str, lexicon: Option<&dyn ContrastLexicon>) -> bool {
    between(left, right, lexicon).is_some()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn two_names_in_one_frame_are_a_contrast() {
        let c = between(
            "I chose Postgres for the database.",
            "I chose MySQL for the database.",
            None,
        )
        .expect("a contrast");
        assert_eq!(c.frame_key, "i chose _ for the database");
        assert_eq!(
            (c.left_filler.as_str(), c.right_filler.as_str()),
            ("postgresql", "mysql")
        );
        assert_eq!(c.subject, "I chose");
    }

    #[test]
    fn a_repeat_an_aliased_spelling_or_an_added_word_is_not() {
        assert!(!contrasts(
            "We use Postgres for the database",
            "We use PostgreSQL for the database",
            None
        ));
        assert!(!contrasts(
            "The pen is blue.",
            "The pen is blue today.",
            None
        ));
        // Without WordNet two colour words are not fillers: the lexicon is what makes "blue" and "black" a pair.
        assert!(!contrasts("The pen is blue.", "The pen is black.", None));
    }
}
