//! Salience features for the programmatic salience clerk (`MemorySalienceFeatures.kt`). Every part of the score is recorded so a score
//! can be audited term by term. None of it judges whether a section is true: it measures kind, cue words, relevance to the user's own
//! prompt, specificity, repetition and recency (position within the episode).
//!
//! The patterns are the Kotlin ones with Java 21's ASCII `\b \w \d \s` written out (see [`super::sentences`]).

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use regex::Regex;

use super::kt::{len16, lowercase};
use super::sentences::{AWB, WS};

/// The score and the parts it is the sum of.
#[derive(Debug, Clone, PartialEq)]
pub struct Score {
    pub score: f32,
    pub parts: Vec<(&'static str, f32)>,
}

const W: &str = "A-Za-z0-9_";

fn re(pattern: String) -> Regex {
    Regex::new(&pattern).expect("the salience pattern compiles")
}

static SPECIFIC: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"https?://[^{WS}]+|(?:[{W}.-]+/)+[{W}.-]+|{AWB}[a-z]+[A-Z][{W}]*{AWB}|{AWB}[{W}]+_[{W}]+{AWB}|`[^`]+`|{AWB}[0-9]+(?:\.[0-9]+)*{AWB}"
    ))
});
static TOOL_NOISE: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i)^[{WS}]*> Task :[^{WS}]+ (?:UP-TO-DATE|NO-SOURCE|SKIPPED|FROM-CACHE)[{WS}]*$|^[{WS}]*(?:Downloading|Download|Downloaded|Resolving|Fetching|Progress){AWB}.*[0-9]+[{WS}]*%|^[{WS}]*\[[=#>\-. ]{{5,}}\]|^[{WS}]*[0-9]+%[{WS}]*[|\[]"
    ))
});
static DECISION: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){AWB}(?:decid[{W}]*|chose|choose|prefer[{W}]*|must|never|always|should|instead|because|agreed|requirement|will use|going with){AWB}"
    ))
});
static ERROR: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){AWB}(?:error|exception|fail[{W}]*|crash[{W}]*|bug|FAIL){AWB}|error:"
    ))
});
static ACTION_ITEM: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){AWB}(?:TODO|FIXME|next step|follow[- ]up|need(?:s)? to|remaining|blocked on){AWB}"
    ))
});
static TERM: LazyLock<Regex> = LazyLock::new(|| re(r"\p{L}[\p{L}\p{M}\p{N}_]+".to_string()));
static TECHNICAL_PATH: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?:^|[{WS}])(?:[A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)"
    ))
});
static TECHNICAL_IDENTIFIER: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"{AWB}(?:[a-z]+[A-Z][A-Za-z0-9]*|[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+){AWB}"
    ))
});
static TECHNICAL_COMMAND: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){AWB}(?:git|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|GET|POST|PUT|PATCH|DELETE){AWB}"
    ))
});

const STOPWORDS: &[&str] = &[
    "the", "and", "for", "with", "that", "this", "from", "was", "were", "are", "but", "not", "you",
    "have", "has", "had", "will", "would", "can", "could", "should", "its", "into", "than", "then",
    "there", "their", "they", "them", "which", "what", "when", "where", "who", "how", "all", "any",
    "also", "just", "only", "very", "about", "after", "before", "because", "been", "being", "our",
    "your", "please", "make", "let", "use",
];

fn is_match(re: &Regex, text: &str) -> bool {
    re.is_match(text)
}

/// `String.looksStronglyTechnical` (`MemoryLexicalSemantics.kt`).
pub fn looks_strongly_technical(text: &str) -> bool {
    let lower = lowercase(text);
    text.contains(['`', '(', '{'])
        || text.contains("::")
        || lower.contains("http://")
        || lower.contains("https://")
        || is_match(&TECHNICAL_PATH, text)
        || is_match(&TECHNICAL_IDENTIFIER, text)
        || is_match(&TECHNICAL_COMMAND, text)
}

/// The text's lowercase words of three or more characters, stop words out.
pub fn terms(text: &str) -> Vec<String> {
    TERM.find_iter(&lowercase(text))
        .map(|m| m.as_str().to_string())
        .filter(|t| len16(t) > 2 && !STOPWORDS.contains(&t.as_str()))
        .collect()
}

/// Smoothed IDF over the packet's sections (BM25's form, floored at 0).
pub fn idf(texts: &[String]) -> HashMap<String, f64> {
    let mut df: HashMap<String, usize> = HashMap::new();
    for text in texts {
        let distinct: HashSet<String> = terms(text).into_iter().collect();
        for term in distinct {
            *df.entry(term).or_insert(0) += 1;
        }
    }
    let n = texts.len() as f64;
    df.into_iter()
        .map(|(term, count)| {
            (
                term,
                (((n - count as f64 + 0.5) / (count as f64 + 0.5) + 1.0).ln()).max(0.0),
            )
        })
        .collect()
}

fn relevance(text: &str, prompt_terms: &[String], idf: &HashMap<String, f64>) -> f32 {
    if prompt_terms.is_empty() {
        return 0.0;
    }
    let mine: HashSet<String> = terms(text).into_iter().collect();
    let weight = |t: &String| idf.get(t).copied().unwrap_or(1.0);
    let total: f64 = prompt_terms.iter().map(weight).sum();
    if total == 0.0 {
        return 0.0;
    }
    (prompt_terms
        .iter()
        .filter(|t| mine.contains(*t))
        .map(weight)
        .sum::<f64>()
        / total) as f32
}

/// Identifiers, paths, URLs and numbers per 100 characters, saturating at 3.
fn specificity(text: &str) -> f32 {
    if text.is_empty() {
        return 0.0;
    }
    let count = SPECIFIC.find_iter(text).count();
    1.0f32.min(count as f32 * 100.0 / len16(text) as f32 / 3.0)
}

/// `MemorySalienceFeatures.score`. `position` is the section's place in its episode, 0 (first) to 1 (last): later sections carry outcomes.
/// `prompt_terms` is a set; it is taken in first-seen order, which only matters to the last bit of the relevance when it holds three or more.
pub fn score(
    text: &str,
    source_kind: Option<&str>,
    prompt_terms: &[String],
    idf: &HashMap<String, f64>,
    duplicates: usize,
    position: f32,
) -> Score {
    let mut parts: Vec<(&'static str, f32)> = Vec::new();
    parts.push((
        "kind",
        match source_kind {
            Some("AgentNote") => 0.8,
            Some("UserPrompt") | Some("Objective") => 0.75,
            Some("Failure") => 0.7,
            Some("Plan") => 0.6,
            _ => 0.5,
        },
    ));
    if looks_strongly_technical(text) {
        parts.push(("technical", 0.1));
    }
    if is_match(&DECISION, text) {
        parts.push(("decision", 0.15));
    }
    if is_match(&ERROR, text) {
        parts.push(("error", 0.1));
    }
    if is_match(&ACTION_ITEM, text) {
        parts.push(("actionItem", 0.08));
    }
    let relevant = relevance(text, prompt_terms, idf);
    if relevant > 0.0 {
        parts.push(("promptRelevance", 0.15 * relevant));
    }
    let specific = specificity(text);
    if specific > 0.0 {
        parts.push(("specificity", 0.05 * specific));
    }
    if duplicates > 0 {
        parts.push(("repeated", 0.05 * 1.0f32.min(duplicates as f32 / 2.0)));
    }
    if position > 0.0 {
        parts.push(("recency", 0.05 * position.clamp(0.0, 1.0)));
    }
    let total = (parts.iter().map(|p| p.1 as f64).sum::<f64>() as f32).clamp(0.0, 1.0);
    Score {
        score: (total * 100.0).round() as i32 as f32 / 100.0,
        parts,
    }
}

/// Kotlin `String.lines()`: split on `\r\n`, `\n` or `\r`.
pub fn kt_lines(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut start = 0;
    let bytes = text.as_bytes();
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'\n' => {
                out.push(&text[start..i]);
                start = i + 1;
            }
            b'\r' => {
                out.push(&text[start..i]);
                if bytes.get(i + 1) == Some(&b'\n') {
                    i += 1;
                }
                start = i + 1;
            }
            _ => {}
        }
        i += 1;
    }
    out.push(&text[start..]);
    out
}

/// Whole sections of build-tool bookkeeping: up-to-date tasks, download progress, bars.
pub fn is_tool_noise(text: &str) -> bool {
    let lines: Vec<&str> = kt_lines(text)
        .into_iter()
        .filter(|l| super::kt::is_not_blank(l))
        .collect();
    !lines.is_empty() && lines.iter().all(|l| is_match(&TOOL_NOISE, l))
}
