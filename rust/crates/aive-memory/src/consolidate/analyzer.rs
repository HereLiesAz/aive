//! What the tag clerks read in a text: its names and noun phrases (entities), its verbs (actions), and which verb is said of which entity.
//! Everything is the text's own words as it writes them: no base forms, no synonyms, no broader terms and nothing implied.
//!
//! Pipeline, per text: code first (fenced blocks and stack-trace lines are read for the names in them; in prose, backtick spans,
//! identifiers, paths, URLs, `#123` references, commit hashes, versions, flags and Gradle task paths become single tokens, masked from the
//! tagger as `CODE_TOKEN`); sentences; part-of-speech tags from a [`PosTagger`]; noun phrases and verbs; and verb-object pairs with
//! pronoun resolution. A verb the sentence negates keeps the negating words in what its pair says ("don't delete the cache").
//!
//! WordNet answers two questions only: whether an adjective belongs to the noun after it ("public key"), and whether a verb and a particle
//! are one verb ("roll back").
//!
//! Offsets are byte offsets into the sentence unit being read.

use std::collections::{HashMap, VecDeque};
use std::sync::LazyLock;

use fancy_regex::Regex;
use indexmap::IndexMap;

use super::code_semantics::extract_code_semantic_hints;
use super::kt::{is_blank, is_not_blank, lowercase, take, trim};
use super::language::{Pos, PosTagger, WordNetLexicon, CODE_TOKEN};
use super::salience::kt_lines;
use super::sentences::{WB, WS};
use super::synthesis::memory_semantic_key;

/// Whether a concept names something or something done.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ConceptKind {
    Entity,
    Action,
}

/// A name, a noun phrase or a verb of the text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Concept {
    /// `n:` or `v:` and the words in lower case: mentions with one key are one tag.
    pub key: String,
    /// The words as the text first writes them.
    pub text: String,
    pub kind: ConceptKind,
}

impl Concept {
    fn new(text: &str, kind: ConceptKind) -> Self {
        let prefix = match kind {
            ConceptKind::Entity => "n",
            ConceptKind::Action => "v",
        };
        Concept {
            key: format!("{prefix}:{}", memory_semantic_key(text)),
            text: text.to_string(),
            kind,
        }
    }
}

/// A verb and what the text says it of.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct VerbObject {
    pub action_key: String,
    pub entity_key: String,
    /// The text's words from the one to the other, with the words that negate the verb. Where the object is a pronoun, the verb and the
    /// words the pronoun stands for.
    pub text: String,
}

/// What a text holds.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Analysis {
    pub concepts: Vec<Concept>,
    pub verb_objects: Vec<VerbObject>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum TokKind {
    Word,
    Code,
    Url,
    Ref,
    Path,
    Hash,
    Flag,
    Version,
    Task,
    Number,
    Punct,
}

#[derive(Debug, Clone, PartialEq)]
struct Tok {
    text: String,
    kind: TokKind,
    start: usize,
    end: usize,
}

impl Tok {
    fn masked(&self) -> bool {
        !matches!(
            self.kind,
            TokKind::Word | TokKind::Number | TokKind::Punct | TokKind::Version
        )
    }
}

struct Sentence {
    source: String,
    tokens: Vec<Tok>,
}

impl Sentence {
    /// The source from token `start` up to token `end` (not included).
    fn said(&self, start: usize, end: usize) -> &str {
        &self.source[self.tokens[start].start..self.tokens[end - 1].end]
    }
}

#[derive(Debug, Clone, PartialEq)]
struct Chunk {
    start: usize,
    end: usize,
    concept: Concept,
    plural: bool,
    code: bool,
    subject: bool,
    /// The chunk is a pronoun that stands for `concept`.
    pronoun: bool,
}

struct VerbHit {
    /// Where the words that negate it start, else where it does.
    from: usize,
    start: usize,
    end: usize,
    concept: Concept,
    tag: String,
}

const W: &str = "A-Za-z0-9_";
/// Java's `.`.
const DOT: &str = r"[^\n\r\u{85}\u{2028}\u{2029}]";
/// Java's `$`.
const EOL: &str = r"(?=[\n\r\u{85}\u{2028}\u{2029}]?\z)";

fn re(pattern: String) -> Regex {
    Regex::new(&pattern).expect("the analyzer pattern compiles")
}

fn found(re: &Regex, text: &str) -> bool {
    re.is_match(text).unwrap_or(false)
}

fn full(re: &Regex, text: &str) -> bool {
    re.find(text)
        .ok()
        .flatten()
        .is_some_and(|m| m.start() == 0 && m.end() == text.len())
}

static TOKEN: LazyLock<Regex> = LazyLock::new(|| {
    let mut extensions = EXTENSIONS.to_vec();
    extensions.sort_by_key(|k| std::cmp::Reverse(k.len()));
    re([
        format!(r"({WB}(?i:e\.g\.|i\.e\.|a\.m\.|p\.m\.|etc\.|vs\.))"),
        "(`[^`\\n]+`)".to_string(),
        format!("(https?://[^{WS}<>\"'`]+)"),
        format!(r"((?:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)?#[0-9]+{WB})"),
        format!(r"((?<![{W}:]):[A-Za-z][{W}-]*(?::[A-Za-z][{W}-]*)+)"),
        format!(
            r"((?:~|\.{{1,2}})?/?(?:[{W}.@-]+/)+[{W}.@-]*[{W}@-]|{WB}[{W}-]+\.(?:{}){WB})",
            extensions.join("|")
        ),
        format!(
            r"({WB}v?[0-9]+\.[0-9]+(?:\.[0-9]+){{1,3}}(?:-[{W}.]+)?{WB}|{WB}v[0-9]+(?:\.[0-9]+)?{WB})"
        ),
        format!(r"({WB}[0-9a-f]{{7,40}}{WB})"),
        format!(r"((?<![^{WS}])--?[A-Za-z][{W}-]*)"),
        format!(
            r"([A-Za-z_$][{W}$]*(?:\.[A-Za-z_$][{W}$]*)+(?:\(\))?|[A-Za-z_$][{W}$]*\(\))"
        ),
        format!(
            r"({WB}[a-z]+[A-Z][{W}]*{WB}|{WB}[A-Z][a-z0-9]+[A-Z][{W}]*{WB}|{WB}[A-Z][{W}]*(?:Exception|Error){WB}|{WB}[A-Za-z][A-Za-z0-9]*_[{W}]+{WB})"
        ),
        r"([\p{L}][\p{L}\p{M}]*(?:-\p{L}[\p{L}\p{M}]*)*(?:['’]\p{L}+)?)".to_string(),
        "([0-9]+(?:[.,][0-9]+)?%?)".to_string(),
        format!("([^{WS}{W}])"),
    ]
    .join("|"))
});
const TOKEN_KINDS: [TokKind; 13] = [
    TokKind::Word,
    TokKind::Code,
    TokKind::Url,
    TokKind::Ref,
    TokKind::Task,
    TokKind::Path,
    TokKind::Version,
    TokKind::Hash,
    TokKind::Flag,
    TokKind::Code,
    TokKind::Code,
    TokKind::Word,
    TokKind::Number,
];
static CLITIC: LazyLock<Regex> = LazyLock::new(|| re("[a-z]+'(?:s|re|ll|ve|m|d)".into()));
static PARAGRAPH: LazyLock<Regex> = LazyLock::new(|| re(format!(r"\n[{WS}]*\n")));
static LINE_ENDS_UNIT: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"[.!?:][{WS}]*{EOL}|^[{WS}]*(?:[-*+]|[0-9]+[.)])[{WS}]|^#"
    ))
});
static LIST_ITEM: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"^[{WS}]*(?:[-*+]|[0-9]+[.)])[{WS}]|^[{WS}]*#|^[{WS}]*[A-Z]"
    ))
});
static MARKDOWN_PREFIX: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"^[{WS}]*(?:#{{1,6}}[{WS}]+|[-*+][{WS}]+|[0-9]+[.)][{WS}]+|>[{WS}]*)"
    ))
});
static STACK_FRAME: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r#"^[{WS}]+at[{WS}]+[{W}$.<>]+\(|^[{WS}]*File "{DOT}*", line [0-9]+|^[{WS}]*Caused by:|^[{WS}]*\.\.\. [0-9]+ more"#
    ))
});
static EXCEPTION_NAME: LazyLock<Regex> =
    LazyLock::new(|| re(format!(r"{WB}[A-Z][{W}$]*(?:Exception|Error){WB}")));

const SENTENCE_PUNCT: &[&str] = &[".", "!", "?"];
const CLAUSE_PUNCT: &[&str] = &[",", ";", ":", "(", ")"];
const CLAUSE_WORDS: &[&str] = &[
    "but", "however", "although", "though", "whereas", "while", "because", "so", "which", "that",
];
const ABBREVIATIONS: &[&str] = &[
    "e.g", "i.e", "etc", "vs", "approx", "cf", "fig", "no", "mr", "mrs", "dr", "st", "jr", "sr",
    "inc", "ltd", "eg", "ie", "al",
];
const NEGATION_TRIGGERS: &[&str] = &[
    "not", "n't", "never", "no", "cannot", "without", "neither", "nor",
];
const PARTICLES: &[&str] = &[
    "up", "down", "out", "back", "off", "over", "in", "on", "away", "through", "around",
];
const DETERMINERS: &[&str] = &["DT", "PDT", "PRP$", "WP$", "POS"];
const HAVE_FORMS: &[&str] = &["has", "have", "had", "having", "'ve"];
const BE_FORMS: &[&str] = &[
    "is", "was", "were", "are", "be", "been", "being", "got", "gets", "get", "'s", "'re",
];
const RESOLVABLE_PRONOUNS: &[&str] = &["it", "them", "they"];
/// Words that carry tense, mood or voice, not something done.
const AUXILIARIES: &[&str] = &[
    "am", "is", "are", "was", "were", "be", "been", "being", "'m", "'s", "'re", "have", "has",
    "had", "having", "'ve", "do", "does", "did", "doing", "will", "would", "shall", "should",
    "may", "might", "must", "can", "could", "ca", "wo", "'ll", "'d", "let",
];
/// The file names that need no folder to be read as one.
const EXTENSIONS: &[&str] = &[
    "kt",
    "kts",
    "java",
    "scala",
    "groovy",
    "py",
    "ipynb",
    "rb",
    "go",
    "rs",
    "c",
    "h",
    "cc",
    "cpp",
    "hpp",
    "m",
    "swift",
    "cs",
    "fs",
    "js",
    "mjs",
    "cjs",
    "jsx",
    "ts",
    "tsx",
    "vue",
    "svelte",
    "php",
    "dart",
    "lua",
    "r",
    "jl",
    "sh",
    "bash",
    "zsh",
    "ps1",
    "sql",
    "sq",
    "html",
    "htm",
    "css",
    "scss",
    "md",
    "mdx",
    "rst",
    "txt",
    "json",
    "jsonc",
    "jsonl",
    "yaml",
    "yml",
    "toml",
    "xml",
    "gradle",
    "properties",
    "proto",
    "graphql",
    "dockerfile",
    "tf",
    "gz",
    "zip",
    "jar",
    "aar",
    "apk",
    "onnx",
    "png",
    "jpg",
    "svg",
    "wasm",
];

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

/// Reads texts with a loaded WordNet and tagger.
#[allow(missing_debug_implementations)]
pub struct Analyzer<'a> {
    pub word_net: &'a dyn WordNetLexicon,
    pub tagger: &'a dyn PosTagger,
}

impl Analyzer<'_> {
    /// The concepts and verb-object pairs of `text`, in the order it says them.
    pub fn analyze(&self, text: &str) -> Analysis {
        if is_blank(text) {
            return Analysis::default();
        }
        let mut out: IndexMap<String, Concept> = IndexMap::new();
        let (prose, code) = separate_code(text);
        // Code blocks and stack traces: the names in them.
        if is_not_blank(&code) {
            let names = extract_code_semantic_hints(&code).noun_candidates;
            let exceptions = EXCEPTION_NAME.find_iter(&code).flatten();
            for name in names
                .iter()
                .map(|n| trim(n))
                .chain(exceptions.map(|m| m.as_str().to_string()))
            {
                add(&mut out, &Concept::new(&name, ConceptKind::Entity));
            }
        }
        let mut history: VecDeque<Vec<Chunk>> = VecDeque::new();
        let mut mentions: HashMap<String, i32> = HashMap::new();
        let mut pairs: IndexMap<(String, String, String), VerbObject> = IndexMap::new();
        for sentence in &sentences(&prose) {
            let tags = self.tag(&sentence.tokens);
            let chunks = self.noun_phrases(sentence, &tags);
            for c in &chunks {
                add(&mut out, &c.concept);
                *mentions.entry(c.concept.key.clone()).or_insert(0) += 1;
            }
            let first_verb = tags.iter().position(|t| t.starts_with("VB"));
            let subjects: Vec<Chunk> = chunks
                .iter()
                .filter(|c| first_verb.is_none_or(|v| c.end <= v))
                .cloned()
                .collect();
            for verb in self.verbs(sentence, &tags, &chunks) {
                add(&mut out, &verb.concept);
                let object = object_of(&verb, sentence, &tags, &chunks)
                    .or_else(|| {
                        pronoun_object(
                            &verb, sentence, &tags, &chunks, &subjects, &history, &mentions,
                        )
                    })
                    .or_else(|| passive_subject(&verb, sentence, &chunks));
                let Some(object) = object else {
                    continue;
                };
                let text = if object.pronoun {
                    let action = if verb.from < verb.start {
                        sentence.said(verb.from, verb.end)
                    } else {
                        &verb.concept.text
                    };
                    format!("{action} {}", object.concept.text)
                } else {
                    let end = verb.end.max(object.end);
                    sentence.said(verb.from.min(object.start), end).to_string()
                };
                let pair = VerbObject {
                    action_key: verb.concept.key.clone(),
                    entity_key: object.concept.key.clone(),
                    text,
                };
                let key = (
                    pair.action_key.clone(),
                    pair.entity_key.clone(),
                    memory_semantic_key(&pair.text),
                );
                pairs.entry(key).or_insert(pair);
            }
            history.push_back(
                chunks
                    .iter()
                    .map(|c| Chunk {
                        subject: subjects.contains(c),
                        ..c.clone()
                    })
                    .collect(),
            );
            if history.len() > 3 {
                history.pop_front();
            }
        }
        Analysis {
            concepts: out.into_values().collect(),
            verb_objects: pairs.into_values().collect(),
        }
    }

    fn tag(&self, tokens: &[Tok]) -> Vec<String> {
        let words: Vec<String> = tokens
            .iter()
            .map(|t| {
                if t.masked() {
                    CODE_TOKEN.to_string()
                } else {
                    t.text.clone()
                }
            })
            .collect();
        self.tagger
            .tag(&words)
            .into_iter()
            .enumerate()
            .map(|(i, tag)| {
                if tokens[i].masked() {
                    "NNP".to_string()
                } else {
                    tag
                }
            })
            .collect()
    }

    /// Every run of nouns and names, cut into phrases of a head and at most three nouns before it.
    fn noun_phrases(&self, sentence: &Sentence, tags: &[String]) -> Vec<Chunk> {
        let tokens = &sentence.tokens;
        let in_phrase =
            |k: usize| is_nominal(&tags[k], &tokens[k]) || is_modifier(&tags[k], &tokens[k]);
        let mut chunks = Vec::new();
        let mut i = 0;
        while i < tokens.len() {
            if !in_phrase(i) {
                i += 1;
                continue;
            }
            let until = (i..tokens.len())
                .find(|&k| !in_phrase(k))
                .unwrap_or(tokens.len());
            // From the last noun back, so no name before the last head is lost.
            let mut run = Vec::new();
            let mut end = until;
            while let Some(head) = (i..end).rev().find(|&k| is_nominal(&tags[k], &tokens[k])) {
                let chunk = self.chunk_at(i, head, sentence, tags);
                end = chunk.start;
                run.push(chunk);
            }
            chunks.extend(run.into_iter().rev());
            i = until;
        }
        chunks
    }

    fn chunk_at(&self, from: usize, head: usize, sentence: &Sentence, tags: &[String]) -> Chunk {
        let tokens = &sentence.tokens;
        let single = |k: usize| tokens[k].masked() || tokens[k].kind == TokKind::Version;
        let mut start = head;
        if !single(head) {
            while start > from
                && head - start < 3
                && is_nominal(&tags[start - 1], &tokens[start - 1])
                && !single(start - 1)
            {
                start -= 1;
            }
            // An adjective belongs to the phrase when the two are one known term ("public key").
            if start > from
                && tags[start - 1].starts_with("JJ")
                && self
                    .word_net
                    .contains(&lowercase(sentence.said(start - 1, head + 1)), Pos::Noun)
            {
                start -= 1;
            }
        }
        // A code token's text is what stands between its backticks.
        let text = if single(head) {
            tokens[head].text.as_str()
        } else {
            sentence.said(start, head + 1)
        };
        Chunk {
            start,
            end: head + 1,
            concept: Concept::new(text, ConceptKind::Entity),
            plural: tags[head] == "NNS" || tags[head] == "NNPS",
            code: single(head),
            subject: false,
            pronoun: false,
        }
    }

    fn verbs(&self, sentence: &Sentence, tags: &[String], chunks: &[Chunk]) -> Vec<VerbHit> {
        let tokens = &sentence.tokens;
        let mut in_chunk = vec![false; tokens.len()];
        for c in chunks {
            in_chunk[c.start..c.end].fill(true);
        }
        let mut hits: Vec<VerbHit> = Vec::new();
        for (i, tok) in tokens.iter().enumerate() {
            if !tags[i].starts_with("VB") || tok.kind != TokKind::Word || in_chunk[i] {
                continue;
            }
            let lower = lowercase(&tok.text);
            if AUXILIARIES.contains(&lower.as_str()) {
                continue;
            }
            // Participles directly before a noun inside a phrase are modifiers, not actions.
            let before_noun =
                i + 1 < tokens.len() && (tags[i + 1].starts_with("NN") || tokens[i + 1].masked());
            let lower_prev = if i > 0 {
                lowercase(&tokens[i - 1].text)
            } else {
                String::new()
            };
            let after_auxiliary = i > 0
                && (BE_FORMS.contains(&lower_prev.as_str())
                    || HAVE_FORMS.contains(&lower_prev.as_str()));
            if tags[i] == "VBG"
                && before_noun
                && i > 0
                && DETERMINERS.contains(&tags[i - 1].as_str())
            {
                continue;
            }
            if tags[i] == "VBN" && before_noun && !after_auxiliary {
                continue;
            }
            // "removed deprecated APIs": an -ed form between a verb (or determiner) and a noun modifies it.
            if tags[i] == "VBD"
                && before_noun
                && tok.text.ends_with("ed")
                && i > 0
                && (tags[i - 1].starts_with("VB")
                    || DETERMINERS.contains(&tags[i - 1].as_str())
                    || tags[i - 1] == "IN"
                    || tags[i - 1].starts_with("JJ"))
            {
                continue;
            }
            // A base form after a preposition or determiner is a noun the tagger misread ("on commit abc").
            if tags[i] == "VB"
                && i > 0
                && (DETERMINERS.contains(&tags[i - 1].as_str()) || tags[i - 1] == "IN")
            {
                continue;
            }
            // A particle right after, or after one pronoun ("roll it back").
            let base = self
                .word_net
                .base_forms(&lower, Pos::Verb)
                .into_iter()
                .next()
                .unwrap_or(lower);
            let particle = [i + 1, i + 2].into_iter().find(|&p| {
                p < tokens.len()
                    && (p == i + 1 || tags[i + 1] == "PRP")
                    && PARTICLES.contains(&lowercase(&tokens[p].text).as_str())
                    && self
                        .word_net
                        .contains(&format!("{base} {}", lowercase(&tokens[p].text)), Pos::Verb)
            });
            let (text, end) = match particle {
                Some(p) if p == i + 1 => (sentence.said(i, p + 1).to_string(), p + 1),
                Some(p) => (format!("{} {}", tok.text, tokens[p].text), i + 1),
                None => (tok.text.clone(), i + 1),
            };
            hits.push(VerbHit {
                from: negated_from(i, tokens, tags).unwrap_or(i),
                start: i,
                end,
                concept: Concept::new(&text, ConceptKind::Action),
                tag: tags[i].clone(),
            });
        }
        hits
    }
}

/// The first mention names the tag.
fn add(out: &mut IndexMap<String, Concept>, concept: &Concept) {
    if is_not_blank(&concept.text) && !out.contains_key(&concept.key) {
        out.insert(concept.key.clone(), concept.clone());
    }
}

/// Where the words that negate the verb at `verb` start, NegEx-style: a trigger within five tokens before it, with no clause boundary or
/// other verb between.
fn negated_from(verb: usize, tokens: &[Tok], tags: &[String]) -> Option<usize> {
    for k in (verb.saturating_sub(5)..verb).rev() {
        let word = lowercase(&tokens[k].text);
        if (tokens[k].kind == TokKind::Punct && CLAUSE_PUNCT.contains(&word.as_str()))
            || CLAUSE_WORDS.contains(&word.as_str())
        {
            return None;
        }
        if NEGATION_TRIGGERS.contains(&word.as_str()) {
            // "not only" is not a negation.
            if word == "not" && lowercase(&tokens[k + 1].text) == "only" {
                return None;
            }
            // "n't" is half of a word.
            return Some(if word == "n't" {
                k.saturating_sub(1)
            } else {
                k
            });
        }
        if matches!(word.as_str(), "failed" | "fails" | "fail" | "unable")
            && k + 1 < verb
            && lowercase(&tokens[k + 1].text) == "to"
        {
            return Some(k);
        }
        if tags[k].starts_with("VB") && k + 1 < verb && !AUXILIARIES.contains(&word.as_str()) {
            return None;
        }
    }
    None
}

fn is_nominal(tag: &str, tok: &Tok) -> bool {
    tok.masked()
        || tok.kind == TokKind::Version
        || (tok.kind != TokKind::Punct && matches!(tag, "NN" | "NNS" | "NNP" | "NNPS" | "FW"))
}

fn is_modifier(tag: &str, tok: &Tok) -> bool {
    tok.kind == TokKind::Word && matches!(tag, "JJ" | "JJR" | "JJS" | "VBG" | "VBN")
}

// -------------------------------------------------------------------------------------------
// Code separation, sentences, tokens
// -------------------------------------------------------------------------------------------

fn separate_code(text: &str) -> (String, String) {
    let mut prose = String::new();
    let mut code = String::new();
    let mut fence: Option<String> = None;
    for line in kt_lines(text) {
        let trimmed = trim(line);
        if let Some(f) = &fence {
            if trimmed.starts_with(f.as_str()) {
                fence = None;
            } else {
                code.push_str(line);
                code.push('\n');
            }
        } else if trimmed.starts_with("```") || trimmed.starts_with("~~~") {
            fence = Some(take(&trimmed, 3));
            prose.push('\n');
        } else if found(&STACK_FRAME, line) {
            code.push_str(line);
            code.push('\n');
        } else {
            prose.push_str(&MARKDOWN_PREFIX.replace(line, ""));
            prose.push('\n');
        }
    }
    (prose, code)
}

fn sentences(prose: &str) -> Vec<Sentence> {
    let mut out: Vec<Sentence> = Vec::new();
    for paragraph in split_on(&PARAGRAPH, prose) {
        let mut units: Vec<String> = Vec::new();
        for line in kt_lines(&paragraph).into_iter().filter(|l| is_not_blank(l)) {
            let joins = units.last().is_some_and(|previous| {
                !found(&LINE_ENDS_UNIT, previous) && !found(&LIST_ITEM, line)
            });
            if joins {
                let last = units.last_mut().expect("checked above");
                *last = format!("{last} {}", trim(line));
            } else {
                units.push(trim(line));
            }
        }
        for unit in units {
            let tokens = tokenize(&unit);
            let mut from = 0;
            for i in 0..tokens.len() {
                let tok = &tokens[i];
                let ends = tok.kind == TokKind::Punct
                    && SENTENCE_PUNCT.contains(&tok.text.as_str())
                    && !(tok.text == "."
                        && i > 0
                        && ABBREVIATIONS.contains(&lowercase(&tokens[i - 1].text).as_str()));
                if ends {
                    if i + 1 > from {
                        out.push(Sentence {
                            source: unit.clone(),
                            tokens: tokens[from..=i].to_vec(),
                        });
                    }
                    from = i + 1;
                }
            }
            if from < tokens.len() {
                out.push(Sentence {
                    source: unit.clone(),
                    tokens: tokens[from..].to_vec(),
                });
            }
        }
    }
    out.into_iter()
        .filter(|s| s.tokens.iter().any(|t| t.kind != TokKind::Punct))
        .collect()
}

fn tokenize(text: &str) -> Vec<Tok> {
    let mut out = Vec::new();
    for caps in TOKEN.captures_iter(text).flatten() {
        let whole = caps.get(0).expect("group 0");
        let kind = (1..=13)
            .find(|&g| caps.get(g).is_some())
            .map_or(TokKind::Punct, |g| TOKEN_KINDS[g - 1]);
        let mut value = whole.as_str().to_string();
        let mut end = whole.end();
        match kind {
            TokKind::Code => {
                if value.starts_with('`') {
                    value = trim(value.trim_matches('`'));
                }
            }
            TokKind::Url | TokKind::Path => {
                let trimmed = value
                    .trim_end_matches(['.', ',', ';', ':', '!', '?', ')'])
                    .to_string();
                end -= value.len() - trimmed.len();
                value = trimmed;
            }
            TokKind::Hash => {
                let has_digit = value.chars().any(|c| c.is_ascii_digit());
                let has_letter = value.chars().any(|c| c.is_ascii_alphabetic());
                if !has_digit || !has_letter {
                    out.push(Tok {
                        text: value,
                        kind: TokKind::Word,
                        start: whole.start(),
                        end,
                    });
                    continue;
                }
            }
            TokKind::Word => {
                // Penn Treebank contractions, as the tagger was trained on them.
                let lower = lowercase(&value);
                let split = if (lower.ends_with("n't") || lower.ends_with("n’t")) && lower.len() > 3
                {
                    if lower.starts_with("can'") || lower.starts_with("won'") {
                        2
                    } else {
                        value.len() - if lower.ends_with("n't") { 3 } else { 5 }
                    }
                } else if full(&CLITIC, &lower.replace('’', "'")) {
                    value
                        .rfind(['\'', '’'])
                        .expect("a clitic has an apostrophe")
                } else {
                    0
                };
                if split > 0 {
                    let first = whole.start();
                    out.push(Tok {
                        text: value[..split].to_string(),
                        kind: TokKind::Word,
                        start: first,
                        end: first + split,
                    });
                    out.push(Tok {
                        text: value[split..].to_string(),
                        kind: TokKind::Word,
                        start: first + split,
                        end,
                    });
                    continue;
                }
            }
            _ => {}
        }
        if !value.is_empty() {
            out.push(Tok {
                text: value,
                kind,
                start: whole.start(),
                end,
            });
        }
    }
    out
}

// -------------------------------------------------------------------------------------------
// Verb-object pairs and pronouns
// -------------------------------------------------------------------------------------------

fn object_of(
    verb: &VerbHit,
    sentence: &Sentence,
    tags: &[String],
    chunks: &[Chunk],
) -> Option<Chunk> {
    let tokens = &sentence.tokens;
    let mut preposition = false;
    for k in verb.end..tokens.len().min(verb.end + 5) {
        if let Some(c) = chunks.iter().find(|c| c.start == k) {
            return Some(c.clone());
        }
        let tag = tags[k].as_str();
        let word = lowercase(&tokens[k].text);
        if DETERMINERS.contains(&tag) || matches!(tag, "RB" | "RP" | "CD") {
        } else if (tag == "IN" || tag == "TO") && !preposition {
            preposition = true;
        } else {
            return None;
        }
        if CLAUSE_WORDS.contains(&word.as_str()) {
            return None;
        }
    }
    None
}

fn pronoun_object(
    verb: &VerbHit,
    sentence: &Sentence,
    tags: &[String],
    chunks: &[Chunk],
    subjects: &[Chunk],
    history: &VecDeque<Vec<Chunk>>,
    mentions: &HashMap<String, i32>,
) -> Option<Chunk> {
    let tokens = &sentence.tokens;
    let k = verb.end;
    if k >= tokens.len() {
        return None;
    }
    let pronoun = lowercase(&tokens[k].text);
    if !RESOLVABLE_PRONOUNS.contains(&pronoun.as_str()) || tags[k] != "PRP" {
        return None;
    }
    let plural = pronoun != "it";
    let mut candidates: Vec<(Chunk, i32)> = Vec::new();
    for (age, past) in history.iter().enumerate() {
        let distance = (history.len() - age) as i32;
        for c in past {
            candidates.push((
                c.clone(),
                100 - 30 * distance + if c.subject { 40 } else { 0 },
            ));
        }
    }
    // Same sentence: nearer is more salient, and a clause subject (a phrase right before a verb) more so.
    let before: Vec<&Chunk> = chunks.iter().filter(|c| c.end <= verb.start).collect();
    for (rank, chunk) in before.iter().enumerate() {
        let clause_subject = subjects.contains(chunk)
            || (chunk.end < tokens.len()
                && (tags[chunk.end].starts_with("VB") || tags[chunk.end] == "MD"));
        let boundaries = (chunk.end..verb.start)
            .filter(|&k| {
                let word = lowercase(&tokens[k].text);
                (tokens[k].kind == TokKind::Punct && CLAUSE_PUNCT.contains(&word.as_str()))
                    || CLAUSE_WORDS.contains(&word.as_str())
            })
            .count() as i32;
        candidates.push((
            (*chunk).clone(),
            100 + 5 * rank as i32 + if clause_subject { 40 } else { 0 } - 15 * boundaries,
        ));
    }
    let mut scored: Vec<(Chunk, i32)> = candidates
        .into_iter()
        .filter(|(chunk, _)| chunk.plural == plural || chunk.code)
        .map(|(chunk, base)| {
            let score = base
                + if chunk.code { 5 } else { 0 }
                + 10 * (mentions.get(&chunk.concept.key).copied().unwrap_or(1) - 1);
            (chunk, score)
        })
        .collect();
    scored.sort_by_key(|b| std::cmp::Reverse(b.1));
    let best = scored.first()?;
    let runner_up = scored
        .iter()
        .skip(1)
        .find(|(c, _)| c.concept.key != best.0.concept.key);
    if let Some(r) = runner_up {
        if f64::from(r.1) >= f64::from(best.1) * 0.9 {
            return None;
        }
    }
    Some(Chunk {
        start: k,
        end: k + 1,
        pronoun: true,
        ..best.0.clone()
    })
}

fn passive_subject(verb: &VerbHit, sentence: &Sentence, chunks: &[Chunk]) -> Option<Chunk> {
    if verb.tag != "VBN" {
        return None;
    }
    let tokens = &sentence.tokens;
    let auxiliary = (verb.start.saturating_sub(3)..verb.start)
        .rev()
        .find(|&k| BE_FORMS.contains(&lowercase(&tokens[k].text).as_str()))?;
    chunks.iter().rfind(|c| c.end <= auxiliary).cloned()
}

#[cfg(test)]
pub(crate) mod tests {
    use super::super::pos_tagger::PerceptronTagger;
    use super::super::wordnet::PackedWordNet;
    use super::*;
    use std::sync::Arc;

    type Resources = (Arc<PackedWordNet>, PerceptronTagger<PackedWordNet>);

    /// The language resources the app ships.
    pub(crate) fn resources() -> &'static Resources {
        static LOADED: LazyLock<Resources> = LazyLock::new(|| {
            let root = concat!(env!("CARGO_MANIFEST_DIR"), "/../../..");
            let read = |name: &str| {
                std::fs::read(format!(
                    "{root}/shared/src/commonMain/composeResources/files/{name}"
                ))
                .expect("the resource is in the repository")
            };
            let word_net = Arc::new(
                PackedWordNet::from_gz(&read("aive-wordnet-v1.txt.gz")).expect("it loads"),
            );
            let tagger =
                PerceptronTagger::from_gz(&read("aive-pos-tagger-v1.txt.gz"), word_net.clone())
                    .expect("it loads");
            (word_net, tagger)
        });
        &LOADED
    }

    pub(crate) fn analyzer() -> Analyzer<'static> {
        let (word_net, tagger) = resources();
        Analyzer {
            word_net: word_net.as_ref(),
            tagger,
        }
    }

    fn texts(analysis: &Analysis, kind: ConceptKind) -> Vec<&str> {
        analysis
            .concepts
            .iter()
            .filter(|c| c.kind == kind)
            .map(|c| c.text.as_str())
            .collect()
    }

    #[test]
    fn every_tag_is_the_texts_own_words() {
        let text = "The nightly Gradle builds deleted the café menus. We didn't restore the backup, e.g. `menus.db`.";
        let analysis = analyzer().analyze(text);
        for concept in &analysis.concepts {
            assert!(text.contains(&concept.text), "{concept:?}");
        }
        let entities = texts(&analysis, ConceptKind::Entity);
        assert!(
            entities.iter().any(|t| t.contains("builds")),
            "{entities:?}"
        );
        assert!(entities.iter().any(|t| t.contains("café")), "{entities:?}");
        assert!(entities.contains(&"menus.db"), "{entities:?}");
        assert!(
            !entities.iter().any(|t| t.starts_with("e.g")),
            "{entities:?}"
        );
        assert!(texts(&analysis, ConceptKind::Action).contains(&"deleted"));
    }

    #[test]
    fn a_negated_pair_says_so_in_the_texts_words() {
        let analysis = analyzer().analyze("We didn't delete the cache.");
        let pair = analysis.verb_objects.first().expect("a pair");
        assert!(pair.text.starts_with("didn't delete"), "{pair:?}");
        assert!(texts(&analysis, ConceptKind::Action).contains(&"delete"));
    }

    #[test]
    fn a_pronoun_is_said_as_what_it_stands_for() {
        let analysis = analyzer().analyze("The migration failed. The team reverted it.");
        assert!(
            analysis
                .verb_objects
                .iter()
                .any(|p| p.text == "reverted migration"),
            "{:?}",
            analysis.verb_objects
        );
    }

    #[test]
    fn blank_text_has_no_concepts() {
        assert_eq!(analyzer().analyze(" \n "), Analysis::default());
    }
}
