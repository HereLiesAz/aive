//! Structure-first sectioning for the programmatic Sectioner (`MemorySectioning.kt`).
//!
//! 1. Typed blocks, CommonMark-style: headings, fenced code (an unclosed fence closes at the end), stack traces, unified-diff hunks, log
//!    runs (3+ timestamped or levelled lines), lists, tables, block quotes, paragraphs. A heading joins the block after it.
//! 2. Typed blocks stay whole. Oversized logs, traces and diffs split only between lines (diffs between hunks); fences never split.
//! 3. Prose over the limit: TextTiling (Hearst 1997) proposes topic boundaries when the prose is long enough to measure, then a recursive
//!    split (paragraphs, lines, sentences, clauses, words) guarantees the limit, and neighbours merge back up to the minimum.
//!
//! The Kotlin patterns run on `java.util.regex`: `\s \S \w \d \b` are ASCII there, `.` stops at any line terminator (`\n \r U+0085 U+2028
//! U+2029`), and `$` also matches before a final one. They are written out that way below. Lengths are UTF-16 units, as Kotlin's are.

use std::collections::{BTreeSet, HashMap};
use std::sync::LazyLock;

use fancy_regex::Regex;

use super::kt::{is_not_blank, len16, lowercase, trim, trim_end, units};
use super::salience::kt_lines;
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

/// Kotlin `String.lines()` of the `\r\n`/`\r`-normalized text.
fn lines_of(text: &str) -> Vec<String> {
    kt_lines(&text.replace("\r\n", "\n").replace('\r', "\n"))
        .into_iter()
        .map(String::from)
        .collect()
}

fn run(lines: &[String], from: usize, matches: impl Fn(&str) -> bool) -> usize {
    let mut n = 0;
    while from + n < lines.len() && matches(&lines[from + n]) {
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

fn starts_with_unit(line: &str, prefix: &str) -> bool {
    line.starts_with(prefix)
}

/// `String.typedBlocks`: paragraph-level typed blocks; headings are attached to the block that follows them.
pub fn typed_blocks(text: &str) -> Vec<Block> {
    let lines = lines_of(text);
    let mut raw: Vec<Block> = Vec::new();
    let take = |raw: &mut Vec<Block>, kind: BlockType, from: usize, until: usize| {
        let joined = trim_end(&lines[from..until].join("\n"));
        if is_not_blank(&joined) {
            raw.push(Block {
                kind,
                text: joined.trim_start_matches('\n').to_string(),
            });
        }
    };
    let mut i = 0;
    while i < lines.len() {
        let line = lines[i].as_str();
        let trimmed = trim(line);
        if trimmed.is_empty() {
            i += 1;
        } else if found(&FENCE_OPEN, &trimmed) {
            let marker: String = trimmed
                .chars()
                .take_while(|&c| c == '`' || c == '~')
                .collect();
            let mut j = i + 1;
            while j < lines.len() && !starts_with_unit(&trim(&lines[j]), &marker) {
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
            && found(&TRACE_LINE, &lines[i + 1]))
            || found(&TRACE_LINE, line)
        {
            let mut j = i + 1;
            while j < lines.len()
                && (found(&TRACE_LINE, &lines[j]) || found(&TRACE_HEADER, &lines[j]))
            {
                j += 1;
            }
            take(&mut raw, BlockType::StackTrace, i, j);
            i = j;
        } else if found(&DIFF_START, line) {
            let mut j = i + 1;
            while j < lines.len() && (found(&DIFF_LINE, &lines[j]) || found(&DIFF_START, &lines[j]))
            {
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
            while j < lines.len() && is_not_blank(&lines[j]) && !starts_block(&lines[j]) {
                j += 1;
            }
            take(&mut raw, BlockType::Paragraph, i, j);
            i = j;
        }
    }
    // Headings join the block after them (consecutive headings stack).
    let mut out: Vec<Block> = Vec::new();
    let mut pending: Option<String> = None;
    for block in raw {
        if block.kind == BlockType::Heading {
            pending = Some(match pending {
                Some(p) => format!("{p}\n{}", block.text),
                None => block.text,
            });
        } else {
            out.push(match pending.take() {
                Some(p) => Block {
                    kind: block.kind,
                    text: format!("{p}\n{}", block.text),
                },
                None => block,
            });
        }
    }
    if let Some(p) = pending {
        out.push(Block {
            kind: BlockType::Heading,
            text: p,
        });
    }
    out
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

/// `String.sectionBlocks`: blocks of at most `max_chars` (fences excepted), in source order.
pub fn section_blocks(text: &str, max_chars: usize, min_chars: usize) -> Vec<Block> {
    let mut out = Vec::new();
    for block in typed_blocks(text) {
        let pieces: Vec<String> =
            if len16(&block.text) <= max_chars || block.kind == BlockType::Fence {
                vec![block.text.clone()]
            } else if block.kind == BlockType::Diff {
                split_lines(&block.text, max_chars, |l| found(&DIFF_HUNK, l))
            } else if is_line_block(block.kind) {
                split_lines(&block.text, max_chars, |_| true)
            } else {
                split_prose(&block.text, max_chars, min_chars)
            };
        out.extend(pieces.into_iter().map(|text| Block {
            kind: block.kind,
            text,
        }));
    }
    out
}

/// `String.structuralBlocks`: the block texts at the default minimum.
pub fn structural_blocks(text: &str, max_chars: usize) -> Vec<String> {
    section_blocks(text, max_chars, 160)
        .into_iter()
        .map(|b| b.text)
        .collect()
}

/// Splits between lines only, preferring lines where `boundary` holds, packing up to `max_chars`.
fn split_lines(text: &str, max_chars: usize, boundary: impl Fn(&str) -> bool) -> Vec<String> {
    let mut out = Vec::new();
    let mut current = String::new();
    let mut current_len = 0usize;
    for line in kt_lines(text) {
        let line = line.to_string();
        let line_len = len16(&line);
        if current_len > 0
            && current_len + line_len + 1 > max_chars
            && (boundary(&line) || current_len > max_chars * 2)
        {
            out.push(std::mem::take(&mut current));
            current_len = 0;
        }
        if current_len > 0 {
            current.push('\n');
            current_len += 1;
        }
        current.push_str(&line);
        current_len += line_len;
    }
    if current_len > 0 {
        out.push(current);
    }
    out
}

/// `splitProse`: topic boundaries first (when measurable), then a recursive split that guarantees `max_chars`.
pub fn split_prose(text: &str, max_chars: usize, min_chars: usize) -> Vec<String> {
    let sentences = memory_sentences(text);
    let topics = if len16(text) >= TEXTTILING_MIN_CHARS {
        text_tiling(&sentences)
    } else {
        vec![sentences]
    };
    let pieces: Vec<String> = topics
        .iter()
        .flat_map(|group| recursive_split(&group.join(" "), max_chars, 0))
        .collect();
    merge_small(pieces, max_chars, min_chars)
}

fn split_on(re: &Regex, text: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut from = 0;
    for m in re.find_iter(text).flatten() {
        out.push(text[from..m.start()].to_string());
        from = m.end();
    }
    out.push(text[from..].to_string());
    out
}

/// `text.chunked(maxChars)`: pieces of `max_chars` UTF-16 units.
fn chunked(text: &str, max_chars: usize) -> Vec<String> {
    units(text)
        .chunks(max_chars)
        .map(String::from_utf16_lossy)
        .collect()
}

fn recursive_split(text: &str, max_chars: usize, level: usize) -> Vec<String> {
    if len16(text) <= max_chars {
        let t = trim(text);
        return if t.is_empty() { Vec::new() } else { vec![t] };
    }
    if level >= 6 {
        return chunked(text, max_chars);
    }
    let raw = match level {
        0 => split_on(&SEP_PARAGRAPH, text),
        1 => split_on(&SEP_LINE, text),
        2 => memory_sentences(text),
        3 => split_on(&SEP_SEMICOLON, text),
        4 => split_on(&SEP_COMMA, text),
        _ => split_on(&SEP_SPACE, text),
    };
    let parts: Vec<String> = raw
        .iter()
        .map(|p| trim(p))
        .filter(|p| !p.is_empty())
        .collect();
    if parts.len() <= 1 {
        return recursive_split(text, max_chars, level + 1);
    }
    let joiner = match level {
        0 => "\n\n",
        1 => "\n",
        _ => " ",
    };
    let mut out = Vec::new();
    let mut current = String::new();
    let mut current_len = 0usize;
    for part in &parts {
        let part_len = len16(part);
        if part_len > max_chars {
            if current_len > 0 {
                out.push(std::mem::take(&mut current));
                current_len = 0;
            }
            out.extend(recursive_split(part, max_chars, level + 1));
            continue;
        }
        if current_len > 0 && current_len + joiner.len() + part_len > max_chars {
            out.push(std::mem::take(&mut current));
            current_len = 0;
        }
        if current_len > 0 {
            current.push_str(joiner);
            current_len += joiner.len();
        }
        current.push_str(part);
        current_len += part_len;
    }
    if current_len > 0 {
        out.push(current);
    }
    out
}

fn merge_small(pieces: Vec<String>, max_chars: usize, min_chars: usize) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for piece in pieces {
        let merge = out.last().is_some_and(|last| {
            (len16(last) < min_chars || len16(&piece) < min_chars)
                && len16(last) + len16(&piece) < max_chars + 1
        });
        if merge {
            let last = out.last_mut().expect("checked above");
            last.push(' ');
            last.push_str(&piece);
        } else {
            out.push(piece);
        }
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
                    text: "# Title\nSome prose here.".into()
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
        let blocks = section_blocks(&log, 300, 160);
        assert!(blocks.len() > 3 && blocks.iter().all(|b| b.kind == BlockType::Log));
        assert!(blocks.iter().all(|b| len16(&b.text) <= 300));
    }

    #[test]
    fn blank_text_has_no_blocks() {
        assert!(typed_blocks("  \n\n ").is_empty());
        assert!(is_blank("  "));
    }
}
