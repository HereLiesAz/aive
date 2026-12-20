//! Salience features for the programmatic salience clerk (`MemorySalienceFeatures.kt`). Every part of the score is recorded so a score
//! can be audited term by term. None of it judges whether a section is true: it measures kind, cue words, relevance to the user's own
//! prompt, specificity, repetition and recency (position within the episode).
//!
//! The patterns are the Kotlin ones with Java 21's ASCII `\b \w \d \s` written out (see [`super::sentences`]).

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use fancy_regex::Regex;

use super::kt::{len16, lowercase, trim, units};
use super::sentences::{WB, WS};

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
        r"https?://[^{WS}]+|(?:[{W}.-]+/)+[{W}.-]+|{WB}[a-z]+[A-Z][{W}]*{WB}|{WB}[{W}]+_[{W}]+{WB}|`[^`]+`|{WB}[0-9]+(?:\.[0-9]+)*{WB}"
    ))
});
static TIMESTAMP: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"[0-9]{{4}}-[0-9][0-9]-[0-9][0-9][T ][0-9][0-9]:[0-9][0-9](?::[0-9][0-9](?:[.,][0-9]+)?)?(?:Z|[+-][0-9][0-9]:?[0-9][0-9])?|{WB}[0-9][0-9]:[0-9][0-9]:[0-9][0-9](?:[.,][0-9]+)?"
    ))
});
static QUOTED: LazyLock<Regex> = LazyLock::new(|| re(r#""[^"]*"|'[^']*'"#.to_string()));
static PATHISH: LazyLock<Regex> = LazyLock::new(|| re(format!(r"(?:[{W}.@-]+/)+[{W}.@-]+")));
static HEX: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"{WB}(?:0x)?[0-9a-fA-F]{{6,}}{WB}|{WB}[0-9a-f]{{8}}-[0-9a-f]{{4}}-[0-9a-f]{{4}}-[0-9a-f]{{4}}-[0-9a-f]{{12}}{WB}"
    ))
});
static NUMBER: LazyLock<Regex> = LazyLock::new(|| re(r"[0-9]+(?:\.[0-9]+)?".to_string()));
static TOOL_NOISE: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i)^[{WS}]*> Task :[^{WS}]+ (?:UP-TO-DATE|NO-SOURCE|SKIPPED|FROM-CACHE)[{WS}]*$|^[{WS}]*(?:Downloading|Download|Downloaded|Resolving|Fetching|Progress){WB}.*[0-9]+[{WS}]*%|^[{WS}]*\[[=#>\-. ]{{5,}}\]|^[{WS}]*[0-9]+%[{WS}]*[|\[]"
    ))
});
static DECISION: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){WB}(?:decid[{W}]*|chose|choose|prefer[{W}]*|must|never|always|should|instead|because|agreed|requirement|will use|going with){WB}"
    ))
});
static ERROR: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){WB}(?:error|exception|fail[{W}]*|crash[{W}]*|bug|FAIL){WB}|error:"
    ))
});
static ACTION_ITEM: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){WB}(?:TODO|FIXME|next step|follow[- ]up|need(?:s)? to|remaining|blocked on){WB}"
    ))
});
static TERM: LazyLock<Regex> = LazyLock::new(|| re(r"[a-z][a-z0-9_]+".to_string()));
static SPACES: LazyLock<Regex> = LazyLock::new(|| re(format!(r"[{WS}]+")));
static TECHNICAL_PATH: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?:^|[{WS}])(?:[A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)"
    ))
});
static TECHNICAL_IDENTIFIER: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"{WB}(?:[a-z]+[A-Z][A-Za-z0-9]*|[A-Za-z][A-Za-z0-9]*_[A-Za-z0-9_]+){WB}"
    ))
});
static TECHNICAL_COMMAND: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){WB}(?:git|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|GET|POST|PUT|PATCH|DELETE){WB}"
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
    re.is_match(text).unwrap_or(false)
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

/// `MemorySalienceFeatures.terms`: lowercase words of three or more characters, stop words out.
pub fn terms(text: &str) -> Vec<String> {
    TERM.find_iter(&lowercase(text))
        .flatten()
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
    let count = SPECIFIC.find_iter(text).flatten().count();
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

/// Word 3-shingles for prose; character 5-grams for code and logs, where words repeat.
pub fn shingles(text: &str) -> HashSet<String> {
    let normalized = trim(&SPACES.replace_all(&lowercase(text), " "));
    let u = units(&normalized);
    if looks_strongly_technical(text) || u.iter().filter(|&&c| c == b' ' as u16).count() < 6 {
        (0..(u.len() as isize - 4).max(0) as usize)
            .map(|i| String::from_utf16_lossy(&u[i..i + 5]))
            .collect()
    } else {
        let words: Vec<&str> = normalized.split(' ').collect();
        (0..(words.len() as isize - 2).max(0) as usize)
            .map(|i| words[i..i + 3].join(" "))
            .collect()
    }
}

/// `MemorySalienceFeatures.jaccard`.
pub fn jaccard(left: &HashSet<String>, right: &HashSet<String>) -> f64 {
    if left.is_empty() || right.is_empty() {
        return 0.0;
    }
    let (small, large) = if left.len() <= right.len() {
        (left, right)
    } else {
        (right, left)
    };
    let shared = small.iter().filter(|s| large.contains(*s)).count();
    shared as f64 / (left.len() + right.len() - shared) as f64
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

/// A line with its timestamps, quoted values, paths, hex and numbers masked.
pub fn line_template(line: &str) -> String {
    let t = trim(line);
    let t = TIMESTAMP.replace_all(&t, "<t>");
    let t = QUOTED.replace_all(&t, "<q>");
    let t = PATHISH.replace_all(&t, "<p>");
    let t = HEX.replace_all(&t, "<h>");
    NUMBER.replace_all(&t, "<n>").into_owned()
}

const REPEAT_THRESHOLD: usize = 3;

/// Drain-style collapse of repeated tool output: lines whose template recurs keep their first and last instance; the rest are dropped
/// and counted. Kept lines are copied verbatim.
pub fn collapse_repeated_lines(text: &str) -> (String, usize) {
    let lines = kt_lines(text);
    if lines.len() < 4 {
        return (text.to_string(), 0);
    }
    let templates: Vec<String> = lines.iter().map(|l| line_template(l)).collect();
    let mut counts: HashMap<&str, usize> = HashMap::new();
    let mut last_index: HashMap<&str, usize> = HashMap::new();
    for (i, t) in templates.iter().enumerate() {
        *counts.entry(t).or_insert(0) += 1;
        last_index.insert(t, i);
    }
    let mut seen: HashSet<&str> = HashSet::new();
    let mut dropped = 0;
    let mut kept: Vec<&str> = Vec::new();
    for (i, line) in lines.iter().enumerate() {
        let t = templates[i].as_str();
        let repeats =
            counts.get(t).copied().unwrap_or(0) >= REPEAT_THRESHOLD && super::kt::is_not_blank(t);
        let keep = !repeats || seen.insert(t) || last_index.get(t) == Some(&i);
        if !keep {
            dropped += 1;
        }
        if keep || super::kt::is_blank(line) {
            kept.push(line);
        }
    }
    if dropped == 0 {
        (text.to_string(), 0)
    } else {
        (kept.join("\n"), dropped)
    }
}

/// Whole sections of build-tool bookkeeping: up-to-date tasks, download progress, bars.
pub fn is_tool_noise(text: &str) -> bool {
    let lines: Vec<&str> = kt_lines(text)
        .into_iter()
        .filter(|l| super::kt::is_not_blank(l))
        .collect();
    !lines.is_empty() && lines.iter().all(|l| is_match(&TOOL_NOISE, l))
}
