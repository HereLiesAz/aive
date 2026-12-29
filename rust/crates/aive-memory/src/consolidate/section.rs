//! Structure-first sectioning for the Sectioner. Sections are consecutive pieces of the text itself: nothing is rewritten or left out.
//!
//! 1. Typed blocks, CommonMark-style: headings, fenced code (an unclosed fence closes at the end), stack traces, unified-diff hunks, log
//!    runs (3+ timestamped or levelled lines), lists, tables, block quotes, paragraphs. A heading joins the block after it.
//! 2. A block over the limit is cut: logs, traces, lists, tables and quotes between lines, diffs between hunks and then lines, prose where the
//!    topic changes (TextTiling, Hearst 1997, when it is long enough to measure), then between paragraphs, sentences, lines, clauses and
//!    words. A fence is never cut.
//! 3. Neighbours that fit one section together share it.
//!
//! The patterns read ASCII classes, `.` stops at any line terminator (`\n \r U+0085 U+2028 U+2029`), and `$` also matches before a final one.
//! Lengths are UTF-16 units, as Kotlin's are.

use std::collections::{BTreeSet, HashMap};
use std::sync::LazyLock;

use fancy_regex::Regex;

use super::kt::{is_not_blank, len16, lowercase, trim};
use super::sentences::{memory_sentences, WS};

/// `MemoryBlockType`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum BlockType {
    Heading,
    Fence,
    StackTrace,
    Diff,
    Log,
    ListItems,
    Table,
    Quote,
    Paragraph,
}

/// `MemoryBlock`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Block {
    pub kind: BlockType,
    pub text: String,
}

/// Java's `.`: anything but a line terminator.
const DOT: &str = r"[^\n\r\u{85}\u{2028}\u{2029}]";
/// Java's `$` (no MULTILINE): the end, or before a final line terminator.
const EOL: &str = r"(?=[\n\r\u{85}\u{2028}\u{2029}]?\z)";
/// Java's `\S` and `\w`/`\d` classes.
const NS: &str = r"[^ \t\n\x0B\f\r]";
const W: &str = "A-Za-z0-9_";

fn re(pattern: String) -> Regex {
    Regex::new(&pattern).expect("the sectioning pattern compiles")
}

fn found(re: &Regex, text: &str) -> bool {
    re.is_match(text).unwrap_or(false)
}

static FENCE_OPEN: LazyLock<Regex> = LazyLock::new(|| re(format!(r"\A(?:```+|~~~+){DOT}*\z")));
static HEADING: LazyLock<Regex> =
    LazyLock::new(|| re(format!(r"^[{WS}]{{0,3}}#{{1,6}}[{WS}]+{NS}")));
static TRACE_HEADER: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"^[{WS}]*(?:Exception in thread {DOT}*|[{W}.$]*(?:Exception|Error)(?::{DOT}*)?|Traceback \(most recent call last\):)[{WS}]*{EOL}"
    ))
});
static TRACE_LINE: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r#"^[{WS}]+at[{WS}]+{NS}+|^[{WS}]*File "{DOT}*", line [0-9]+|^[{WS}]*Caused by:|^[{WS}]*\.\.\. [0-9]+ more"#
    ))
});
static DIFF_START: LazyLock<Regex> = LazyLock::new(|| {
    re(r"^diff --git |^@@ -[0-9]+(?:,[0-9]+)? \+[0-9]+|^--- a/|^\+\+\+ b/".to_string())
});
static DIFF_HUNK: LazyLock<Regex> = LazyLock::new(|| re(r"^@@ -[0-9]+".to_string()));
static DIFF_LINE: LazyLock<Regex> =
    LazyLock::new(|| re(r"^[+\- ]|^@@ |^index [0-9a-f]|^\\ No newline".to_string()));
static LOG_LINE: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"^[{WS}]*\[?[0-9]{{4}}-[0-9][0-9]-[0-9][0-9][T ][0-9][0-9]:[0-9][0-9]|^[{WS}]*\[?(?:TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|E|W|I|D)\]?[{WS}/:]|^[{WS}]*[0-9][0-9]:[0-9][0-9]:[0-9][0-9]|^> Task :"
    ))
});
static TABLE_LINE: LazyLock<Regex> =
    LazyLock::new(|| re(format!(r"^[{WS}]*\|{DOT}*\|[{WS}]*{EOL}")));
static QUOTE_LINE: LazyLock<Regex> = LazyLock::new(|| re(format!(r"^[{WS}]*>")));
static LIST_LINE: LazyLock<Regex> =
    LazyLock::new(|| re(format!(r"^[{WS}]*(?:[-*+]|[0-9]+[.)])[{WS}]+{NS}")));
static TILING_WORD: LazyLock<Regex> = LazyLock::new(|| re("[a-z][a-z0-9_]+".to_string()));

static SEP_PARAGRAPH: LazyLock<Regex> = LazyLock::new(|| re(format!(r"\n[{WS}]*\n")));
static SEP_LINE: LazyLock<Regex> = LazyLock::new(|| re(r"\n".to_string()));
static SEP_SEMICOLON: LazyLock<Regex> = LazyLock::new(|| re(format!(r"(?<=;)[{WS}]+")));
static SEP_COMMA: LazyLock<Regex> = LazyLock::new(|| re(format!(r"(?<=,)[{WS}]+")));
static SEP_SPACE: LazyLock<Regex> = LazyLock::new(|| re(format!(r"[{WS}]+")));

const TEXTTILING_MIN_CHARS: usize = 2_000;
const WINDOW_WORDS: usize = 20;
const TILING_STOPWORDS: &[&str] = &[
    "the", "and", "for", "with", "that", "this", "from", "was", "were", "are", "but", "not", "you",
    "have", "has", "had", "will", "would", "can", "could", "should", "its", "into", "than", "then",
    "there", "their", "they", "them", "which", "what", "when", "where", "who", "how", "all", "any",
    "also", "just", "only", "very", "about", "after", "before", "because", "been", "being",
];

/// The lines of `text` without their ends, and where each starts; the text's length closes the list of starts.
fn lines_of(text: &str) -> (Vec<&str>, Vec<usize>) {
    let mut lines = Vec::new();
    let mut starts = Vec::new();
    let bytes = text.as_bytes();
    let mut from = 0;
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'\n' || bytes[i] == b'\r' {
            lines.push(&text[from..i]);
            starts.push(from);
            if bytes[i] == b'\r' && bytes.get(i + 1) == Some(&b'\n') {
                i += 1;
            }
            from = i + 1;
        }
        i += 1;
    }
    lines.push(&text[from..]);
    starts.push(from);
    starts.push(text.len());
    (lines, starts)
}

fn run(lines: &[&str], from: usize, matches: impl Fn(&str) -> bool) -> usize {
    let mut n = 0;
    while from + n < lines.len() && matches(lines[from + n]) {
        n += 1;
    }
    n
}

fn starts_block(line: &str) -> bool {
    let trimmed = trim(line);
    found(&FENCE_OPEN, &trimmed)
        || found(&HEADING, line)
        || found(&DIFF_START, line)
        || found(&TABLE_LINE, line)
        || found(&QUOTE_LINE, line)
        || found(&LIST_LINE, line)
        || found(&TRACE_LINE, line)
}

/// A block and the bytes of the text it covers, from its first line to the end of its last.
struct Span {
    kind: BlockType,
    from: usize,
    until: usize,
}

/// The paragraph-level blocks of `text`; a heading belongs to the block that follows it.
fn typed_spans(text: &str) -> Vec<Span> {
    let (lines, starts) = lines_of(text);
    let mut raw: Vec<Span> = Vec::new();
    let take = |raw: &mut Vec<Span>, kind: BlockType, from: usize, until: usize| {
        raw.push(Span {
            kind,
            from: starts[from],
            until: starts[until - 1] + lines[until - 1].len(),
        });
    };
    let mut i = 0;
    while i < lines.len() {
        let line = lines[i];
        let trimmed = trim(line);
        if trimmed.is_empty() {
            i += 1;
        } else if found(&FENCE_OPEN, &trimmed) {
            let marker: String = trimmed
                .chars()
                .take_while(|&c| c == '`' || c == '~')
                .collect();
            let mut j = i + 1;
            while j < lines.len() && !trim(lines[j]).starts_with(&marker) {
                j += 1;
            }
            let end = if j < lines.len() { j + 1 } else { lines.len() };
            take(&mut raw, BlockType::Fence, i, end);
            i = end;
        } else if found(&HEADING, line) {
            take(&mut raw, BlockType::Heading, i, i + 1);
            i += 1;
        } else if (found(&TRACE_HEADER, line)
            && i + 1 < lines.len()
            && found(&TRACE_LINE, lines[i + 1]))
            || found(&TRACE_LINE, line)
        {
            let mut j = i + 1;
            while j < lines.len()
                && (found(&TRACE_LINE, lines[j]) || found(&TRACE_HEADER, lines[j]))
            {
                j += 1;
            }
            take(&mut raw, BlockType::StackTrace, i, j);
            i = j;
        } else if found(&DIFF_START, line) {
            let mut j = i + 1;
            while j < lines.len() && (found(&DIFF_LINE, lines[j]) || found(&DIFF_START, lines[j])) {
                j += 1;
            }
            take(&mut raw, BlockType::Diff, i, j);
            i = j;
        } else if found(&LOG_LINE, line) && run(&lines, i, |l| found(&LOG_LINE, l)) >= 3 {
            let j = i + run(&lines, i, |l| {
                found(&LOG_LINE, l) || (l.starts_with(' ') && is_not_blank(l))
            });
            take(&mut raw, BlockType::Log, i, j);
            i = j;
        } else if found(&TABLE_LINE, line) {
            let j = i + run(&lines, i, |l| found(&TABLE_LINE, l));
            take(&mut raw, BlockType::Table, i, j);
            i = j;
        } else if found(&QUOTE_LINE, line) {
            let j = i + run(&lines, i, |l| found(&QUOTE_LINE, l));
            take(&mut raw, BlockType::Quote, i, j);
            i = j;
        } else if found(&LIST_LINE, line) {
            // Items plus their indented continuation lines.
            let j = i + run(&lines, i, |l| {
                found(&LIST_LINE, l) || (l.starts_with("  ") && is_not_blank(l))
            });
            take(&mut raw, BlockType::ListItems, i, j);
            i = j;
        } else {
            let mut j = i + 1;
            while j < lines.len() && is_not_blank(lines[j]) && !starts_block(lines[j]) {
                j += 1;
            }
            take(&mut raw, BlockType::Paragraph, i, j);
            i = j;
        }
    }
    // Headings join the block after them (consecutive headings stack).
    let mut out: Vec<Span> = Vec::new();
    let mut heading: Option<Span> = None;
    for block in raw {
        if block.kind == BlockType::Heading {
            heading = Some(Span {
                from: heading.map_or(block.from, |h| h.from),
                ..block
            });
        } else {
            out.push(Span {
                from: heading.take().map_or(block.from, |h| h.from),
                ..block
            });
        }
    }
    out.extend(heading);
    out
}

/// The paragraph-level blocks of `text`, each as the text writes it.
pub fn typed_blocks(text: &str) -> Vec<Block> {
    typed_spans(text)
        .into_iter()
        .map(|b| Block {
            kind: b.kind,
            text: text[b.from..b.until].to_string(),
        })
        .collect()
}

fn is_line_block(kind: BlockType) -> bool {
    matches!(
        kind,
        BlockType::Log
            | BlockType::StackTrace
            | BlockType::Table
            | BlockType::ListItems
            | BlockType::Quote
    )
}

/// `text` as consecutive pieces of at most `max_chars` (a fence stays whole, however long): together they are the text, nothing left out
/// but the blank space around them. Neighbours that fit one section together share it.
pub fn sections(text: &str, max_chars: usize) -> Vec<&str> {
    let mut pieces: Vec<(usize, usize)> = Vec::new();
    for block in typed_spans(text) {
        let body = &text[block.from..block.until];
        let mut from = 0;
        for cut in cuts(body, block.kind, max_chars) {
            pieces.push((block.from + from, block.from + cut));
            from = cut;
        }
        pieces.push((block.from + from, block.until));
    }
    let mut packed: Vec<(usize, usize)> = Vec::new();
    for (from, until) in pieces {
        if let Some(last) = packed.last_mut() {
            if len16(&text[last.0..until]) <= max_chars {
                last.1 = until;
                continue;
            }
        }
        packed.push((from, until));
    }
    packed
        .into_iter()
        .map(|(from, until)| text[from..until].trim())
        .filter(|s| !s.is_empty())
        .collect()
}

/// Where the text may be cut at one level, in order.
type Level = fn(&str) -> Vec<usize>;

const PROSE: &[Level] = &[
    topic_starts,
    |t| after(&SEP_PARAGRAPH, t),
    sentence_starts,
    |t| after(&SEP_LINE, t),
    |t| after(&SEP_SEMICOLON, t),
    |t| after(&SEP_COMMA, t),
    |t| after(&SEP_SPACE, t),
];
const LINES: &[Level] = &[|t| after(&SEP_LINE, t), |t| after(&SEP_SPACE, t)];
const DIFF: &[Level] = &[
    hunk_starts,
    |t| after(&SEP_LINE, t),
    |t| after(&SEP_SPACE, t),
];

fn cuts(body: &str, kind: BlockType, max_chars: usize) -> Vec<usize> {
    let levels = if kind == BlockType::Fence {
        return Vec::new();
    } else if kind == BlockType::Diff {
        DIFF
    } else if is_line_block(kind) {
        LINES
    } else {
        PROSE
    };
    let mut out = Vec::new();
    cut_into(body, 0, levels, max_chars, &mut out);
    out
}

/// Cuts `text` (which starts at `at`) so that no piece is longer than `max_chars`: at the first level's places, as few of them as will do,
/// and at the next level's inside a piece that is still too long.
fn cut_into(text: &str, at: usize, levels: &[Level], max_chars: usize, out: &mut Vec<usize>) {
    if len16(text) <= max_chars {
        return;
    }
    let Some((level, finer)) = levels.split_first() else {
        let mut held = 0;
        for (i, c) in text.char_indices() {
            if held + c.len_utf16() > max_chars && held > 0 {
                out.push(at + i);
                held = 0;
            }
            held += c.len_utf16();
        }
        return;
    };
    let mut places = level(text);
    places.push(text.len());
    let mut from = 0;
    let mut until = 0;
    for place in places {
        if until > from && len16(text[from..place].trim_end()) > max_chars {
            out.push(at + until);
            from = until;
        }
        if len16(text[from..place].trim_end()) > max_chars {
            cut_into(&text[from..place], at + from, finer, max_chars, out);
            if place < text.len() {
                out.push(at + place);
            }
            from = place;
        }
        until = place;
    }
}

/// The places right after each match, inside the text.
fn after(separator: &Regex, text: &str) -> Vec<usize> {
    separator
        .find_iter(text)
        .flatten()
        .map(|m| m.end())
        .filter(|&at| at > 0 && at < text.len())
        .collect()
}

fn hunk_starts(text: &str) -> Vec<usize> {
    let (lines, starts) = lines_of(text);
    (1..lines.len())
        .filter(|&i| found(&DIFF_HUNK, lines[i]))
        .map(|i| starts[i])
        .collect()
}

/// Where each sentence but the first starts.
fn sentence_starts(text: &str) -> Vec<usize> {
    starts_of(text, &memory_sentences(text))
}

fn starts_of(text: &str, sentences: &[String]) -> Vec<usize> {
    let mut from = 0;
    let mut out = Vec::new();
    for sentence in sentences {
        let Some(at) = text[from..].find(sentence.as_str()) else {
            continue;
        };
        if from + at > 0 {
            out.push(from + at);
        }
        from += at + sentence.len();
    }
    out
}

/// Where each topic but the first starts, when the text is long enough to measure.
fn topic_starts(text: &str) -> Vec<usize> {
    if len16(text) < TEXTTILING_MIN_CHARS {
        return Vec::new();
    }
    let sentences = memory_sentences(text);
    let starts = starts_of(text, &sentences);
    if starts.len() + 1 != sentences.len() {
        return Vec::new();
    }
    let mut out = Vec::new();
    let mut n = 0;
    for topic in text_tiling(&sentences) {
        if n > 0 {
            out.push(starts[n - 1]);
        }
        n += topic.len();
    }
    out
}

/// TextTiling over sentences: lexical cohesion between adjacent windows of `WINDOW_WORDS`-word pseudo-sentences, cut where the depth score
/// exceeds mean - sd/2, snapped to sentence ends.
fn text_tiling(sentences: &[String]) -> Vec<Vec<String>> {
    if sentences.len() < 6 {
        return vec![sentences.to_vec()];
    }
    // Pseudo-sentence index at the end of each real sentence.
    let mut words: Vec<String> = Vec::new();
    let mut sentence_ends: Vec<usize> = Vec::new();
    for sentence in sentences {
        for m in TILING_WORD.find_iter(&lowercase(sentence)).flatten() {
            let w = m.as_str();
            if !TILING_STOPWORDS.contains(&w) && len16(w) > 2 {
                words.push(w.strip_suffix('s').unwrap_or(w).to_string());
            }
        }
        sentence_ends.push(words.len());
    }
    let gaps = words.len() / WINDOW_WORDS;
    if gaps < 4 {
        return vec![sentences.to_vec()];
    }
    let pseudo: Vec<&[String]> = (0..gaps)
        .map(|g| &words[g * WINDOW_WORDS..words.len().min((g + 1) * WINDOW_WORDS)])
        .collect();
    let block = 6.min(2.max(gaps / 3));
    let counts = |from: usize, to: usize| -> HashMap<&str, u32> {
        let mut m = HashMap::new();
        for window in &pseudo[from..to] {
            for w in window.iter() {
                *m.entry(w.as_str()).or_insert(0) += 1;
            }
        }
        m
    };
    let scores: Vec<f64> = (1..pseudo.len())
        .map(|gap| {
            let left = counts(gap.saturating_sub(block), gap);
            let right = counts(gap, pseudo.len().min(gap + block));
            // The counts are whole numbers, so these sums are exact in any order.
            let dot: f64 = left
                .iter()
                .map(|(word, &count)| count as f64 * right.get(word).copied().unwrap_or(0) as f64)
                .sum();
            let norm = left
                .values()
                .map(|&c| c as f64 * c as f64)
                .sum::<f64>()
                .sqrt()
                * right
                    .values()
                    .map(|&c| c as f64 * c as f64)
                    .sum::<f64>()
                    .sqrt();
            if norm == 0.0 {
                0.0
            } else {
                dot / norm
            }
        })
        .collect();
    let depths: Vec<f64> = (0..scores.len())
        .map(|k| {
            let mut left_peak = scores[k];
            let mut l = k;
            while l > 0 && scores[l - 1] >= left_peak {
                l -= 1;
                left_peak = scores[l];
            }
            let mut right_peak = scores[k];
            let mut r = k;
            while r + 1 < scores.len() && scores[r + 1] >= right_peak {
                r += 1;
                right_peak = scores[r];
            }
            (left_peak - scores[k]) + (right_peak - scores[k])
        })
        .collect();
    let mean = depths.iter().fold(0.0, |s, d| s + d) / depths.len() as f64;
    let sd =
        (depths.iter().fold(0.0, |s, d| s + (d - mean) * (d - mean)) / depths.len() as f64).sqrt();
    let cut_words: Vec<usize> = (0..depths.len())
        .filter(|&i| depths[i] > mean - sd / 2.0 && depths[i] > 0.0)
        .map(|i| (i + 1) * WINDOW_WORDS)
        .collect();
    if cut_words.is_empty() {
        return vec![sentences.to_vec()];
    }
    // Snap each cut to the nearest sentence end.
    let cuts: BTreeSet<usize> = cut_words
        .iter()
        .map(|&cut| {
            (0..sentence_ends.len())
                .min_by_key(|&i| sentence_ends[i].abs_diff(cut))
                .expect("there are sentences")
                + 1
        })
        .filter(|&c| c >= 1 && c < sentences.len())
        .collect();
    let mut out = Vec::new();
    let mut from = 0;
    for cut in cuts {
        if cut > from {
            out.push(sentences[from..cut].to_vec());
        }
        from = cut;
    }
    if from < sentences.len() {
        out.push(sentences[from..].to_vec());
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::consolidate::kt::is_blank;

    #[test]
    fn headings_join_the_block_after_them_and_fences_stay_whole() {
        let blocks = typed_blocks(
            "# Title\n\nSome prose here.\n\n```kt\nfun a() {}\n\nfun b() {}\n```\n\n- one\n- two\n",
        );
        assert_eq!(
            blocks,
            vec![
                Block {
                    kind: BlockType::Paragraph,
                    text: "# Title\n\nSome prose here.".into()
                },
                Block {
                    kind: BlockType::Fence,
                    text: "```kt\nfun a() {}\n\nfun b() {}\n```".into()
                },
                Block {
                    kind: BlockType::ListItems,
                    text: "- one\n- two".into()
                },
            ]
        );
    }

    #[test]
    fn long_logs_split_between_lines() {
        let log: String = (0..80)
            .map(|i| format!("2026-01-01 10:00:{:02} INFO line {i} of the log\n", i % 60))
            .collect();
        let pieces = sections(&log, 300);
        assert!(pieces.len() > 3);
        assert!(pieces
            .iter()
            .all(|p| p.starts_with("2026") && len16(p) <= 300));
    }

    #[test]
    fn the_sections_are_the_text_with_nothing_left_out() {
        let prose = "Größe matters 🎉 to\nthe line it is on; every word, too. ".repeat(60);
        let unbroken = "🎉".repeat(900);
        let text = format!("# Title\r\n\r\n{prose}\n\n```\nlet a = 1;\n\nlet b = 2;\n```\n- one\n- two\n\n{unbroken}");
        let pieces = sections(&text, 200);
        assert!(pieces.iter().all(|p| text.contains(p) && len16(p) <= 200));
        let solid = |s: &str| s.split_whitespace().collect::<String>();
        assert_eq!(solid(&pieces.concat()), solid(&text));
    }

    #[test]
    fn blank_text_has_no_blocks() {
        assert!(typed_blocks("  \n\n ").is_empty());
        assert!(is_blank("  "));
    }
}
