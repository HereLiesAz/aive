//! `MemoryTextAnalyzer.kt`: deterministic entity and action analysis for the programmatic noun and verb clerks.
//!
//! Pipeline, per text: code first (fenced blocks and stack-trace lines are read for code entities only; in prose backtick spans, identifiers,
//! paths, URLs, `#123` references, commit hashes, versions, flags and Gradle task paths become single tokens, masked from the tagger as
//! `CODE_TOKEN`); sentences; part-of-speech tags from a [`PosTagger`]; noun-phrase chunks and actions with NegEx-style negation; the sense
//! (the technical overlay first, then WordNet); implied entities; and verb-object pairs with pronoun resolution. Nothing here judges truth.
//!
//! The tagger and WordNet are traits ([`super::language`]): the Rust crate loads neither, so the analyzer runs only where a caller supplies
//! them (the clerks then take the keyphrase rules, as Kotlin does before `MemoryLanguageResources` loads).
//!
//! The patterns are the Kotlin ones with `java.util.regex` classes written out (ASCII `\s \w \d \S \b`, `.` stops at any line terminator,
//! `$` also matches before a final one). Offsets are byte offsets into the unit being tokenized; every token the offsets are used on is ASCII
//! punctuation at its edges, so they slice as Kotlin's UTF-16 indices do.

use std::collections::{HashMap, VecDeque};
use std::sync::LazyLock;

use fancy_regex::Regex;
use indexmap::IndexMap;

use super::code_semantics::extract_code_semantic_hints;
use super::kt::{is_blank, is_not_blank, is_upper, len16, lowercase, take, trim};
use super::language::{Pos, PosTagger, WordNetLexicon, CODE_TOKEN};
use super::lexicon;
use super::salience::{kt_lines, looks_strongly_technical};
use super::sentences::{WB, WS};
use super::text_clerks::is_letter_or_digit;

/// `MemoryConceptKind`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ConceptKind {
    Entity,
    Action,
}

/// `MemoryImpliedBy`: why an implied concept was added; explicit concepts have none.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum ImpliedBy {
    Broader,
    CompoundHead,
    Identifier,
    Language,
    Host,
    Reference,
    Commit,
    Version,
    Option,
    Task,
    Exception,
    Acronym,
    Derivation,
}

impl ImpliedBy {
    /// The Kotlin enum constant name.
    pub fn name(self) -> &'static str {
        match self {
            ImpliedBy::Broader => "Broader",
            ImpliedBy::CompoundHead => "CompoundHead",
            ImpliedBy::Identifier => "Identifier",
            ImpliedBy::Language => "Language",
            ImpliedBy::Host => "Host",
            ImpliedBy::Reference => "Reference",
            ImpliedBy::Commit => "Commit",
            ImpliedBy::Version => "Version",
            ImpliedBy::Option => "Option",
            ImpliedBy::Task => "Task",
            ImpliedBy::Exception => "Exception",
            ImpliedBy::Acronym => "Acronym",
            ImpliedBy::Derivation => "Derivation",
        }
    }
}

/// `MemoryConcept`.
#[derive(Debug, Clone, PartialEq)]
pub struct Concept {
    /// Grouping key: concepts with one key are one tag.
    pub key: String,
    pub text: String,
    pub kind: ConceptKind,
    pub aliases: Vec<String>,
    pub implied_by: Option<ImpliedBy>,
    pub negated: bool,
    pub confidence: f32,
    /// `tech:<canonical>` or `wn:<synset>` when a sense was chosen.
    pub sense: Option<String>,
}

impl Concept {
    fn new(key: &str, text: &str, kind: ConceptKind) -> Self {
        Concept {
            key: key.to_string(),
            text: text.to_string(),
            kind,
            aliases: Vec::new(),
            implied_by: None,
            negated: false,
            confidence: 1.0,
            sense: None,
        }
    }
}

/// `MemoryVerbObject`.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct VerbObject {
    pub action_key: String,
    pub entity_key: String,
    /// `<action> <entity>`, as the tags display them.
    pub text: String,
    /// The source text the pair was read from.
    pub span: String,
    pub negated: bool,
    /// The whole sentence the pair came from, verbatim.
    pub sentence: String,
}

/// `MemoryTextAnalysis`.
#[derive(Debug, Clone, PartialEq, Default)]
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

#[derive(Debug, Clone, PartialEq)]
struct Chunk {
    start: usize,
    end: usize,
    concept: Concept,
    plural: bool,
    code: bool,
    subject: bool,
}

struct VerbHit {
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
    let mut extensions: Vec<&str> = lexicon::EXTENSIONS.iter().map(|(k, _)| *k).collect();
    extensions.sort_by_key(|k| std::cmp::Reverse(k.len()));
    re([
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
        "([A-Za-z]+(?:-[A-Za-z]+)*(?:'[A-Za-z]+)?)".to_string(),
        "([0-9]+(?:[.,][0-9]+)?%?)".to_string(),
        format!("([^{WS}{W}])"),
    ]
    .join("|"))
});
const TOKEN_KINDS: [TokKind; 12] = [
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
static PATH_LIKE: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?:[{W}.@-]+/)+[{W}.@-]+|[{W}-]+\.[A-Za-z]{{1,10}}"
    ))
});
static GITHUB: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"github\.com/([{W}.-]+)/([{W}.-]+?)(?:\.git)?(?:/(pull|issues)/([0-9]+))?(?:[/?#]|{EOL})"
    ))
});
static ACRONYM_DEFINITION: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"([A-Za-z][{W}-]*(?:[{WS}]+[{W}-]+){{0,9}})[{WS}]*\(([A-Za-z][A-Za-z0-9-]{{1,9}})\)"
    ))
});
static NOMINAL_SUFFIX: LazyLock<Regex> =
    LazyLock::new(|| re(format!("(?:tion|sion|ment|ance|ence|ure|al){EOL}")));
static PLURAL_ACRONYM: LazyLock<Regex> = LazyLock::new(|| re("[A-Z]{2,6}s".into()));
static IDENTIFIER_BOUNDARY: LazyLock<Regex> =
    LazyLock::new(|| re(r"(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|[_\-.$]+".into()));
static WHITESPACE: LazyLock<Regex> = LazyLock::new(|| re(format!("[{WS}]+")));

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
const AUXILIARY_VERBS: &[&str] = &[
    "be", "have", "do", "will", "shall", "may", "might", "must", "can", "could", "would", "should",
    "let", "seem", "become",
];
const LIGHT_VERBS: &[&str] = &[
    "get", "go", "come", "want", "try", "need", "keep", "start", "stop", "help",
];
const STOP_NOUNS: &[&str] = &[
    "thing",
    "things",
    "way",
    "lot",
    "bit",
    "something",
    "anything",
    "nothing",
    "everything",
    "stuff",
    "one",
    "ones",
    "time",
    "kind",
    "sort",
    "part",
    "case",
    "point",
];
const ABSTRACT_TOPS: &[&str] = &[
    "entity",
    "physical entity",
    "abstraction",
    "abstract entity",
    "object",
    "whole",
    "thing",
    "act",
    "event",
    "psychological feature",
    "attribute",
    "measure",
    "group",
    "relation",
    "communication",
    "state",
    "matter",
    "artifact",
    "instrumentality",
    "human action",
    "change",
    "cognition",
    "content",
    "location",
];
const NON_TECHNICAL_LEXNAMES: &[&str] = &[
    "noun.animal",
    "noun.plant",
    "noun.food",
    "noun.body",
    "noun.person",
    "noun.feeling",
    "noun.motive",
    "verb.body",
    "verb.consumption",
    "verb.emotion",
    "verb.weather",
];
const JARGON_SUFFIXES: &[(&str, &str)] = &[
    ("ing", ""),
    ("ing", "e"),
    ("ed", ""),
    ("ed", "e"),
    ("es", ""),
    ("s", ""),
];

/// Kotlin's `Regex.split` over `text`: every piece between matches, empties kept.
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

fn identifier_words(identifier: &str) -> Vec<String> {
    split_on(&IDENTIFIER_BOUNDARY, identifier)
        .iter()
        .map(|p| lowercase(p))
        .filter(|p| {
            len16(p) > 1
                && p.encode_utf16()
                    .any(|u| char::from_u32(u as u32).is_some_and(char::is_alphabetic))
        })
        .collect()
}

fn is_letter(unit: u16) -> bool {
    char::from_u32(unit as u32).is_some_and(char::is_alphabetic)
}

/// The analyzer over a tagger and WordNet.
#[allow(missing_debug_implementations)]
pub struct Analyzer<'a> {
    pub word_net: &'a dyn WordNetLexicon,
    pub tagger: &'a dyn PosTagger,
}

struct Collector {
    by_key: IndexMap<String, Concept>,
}

impl Collector {
    fn add(&mut self, concept: Concept) {
        let next = match self.by_key.get(&concept.key) {
            None => concept,
            Some(existing) => {
                // An explicit mention outranks an implied one; aliases accumulate.
                let keep = if existing.implied_by.is_some() && concept.implied_by.is_none() {
                    concept.clone()
                } else {
                    existing.clone()
                };
                let mut aliases: Vec<String> = Vec::new();
                for a in existing.aliases.iter().chain(&concept.aliases) {
                    if !aliases.contains(a) {
                        aliases.push(a.clone());
                    }
                }
                let lower = lowercase(&keep.text);
                aliases.retain(|a| *a != lower);
                Concept {
                    aliases,
                    confidence: existing.confidence.max(concept.confidence),
                    ..keep
                }
            }
        };
        self.by_key.insert(next.key.clone(), next);
    }

    fn concepts(&self) -> Vec<Concept> {
        self.by_key.values().cloned().collect()
    }
}

impl Analyzer<'_> {
    /// `analyze`.
    pub fn analyze(&self, text: &str) -> Analysis {
        if is_blank(text) {
            return Analysis::default();
        }
        let mut out = Collector {
            by_key: IndexMap::new(),
        };
        let (prose, code) = separate_code(text);

        // Code blocks and stack traces: entities and identifier actions only.
        if is_not_blank(&code) {
            let hints = extract_code_semantic_hints(&code);
            for noun in hints.noun_candidates.iter().map(|n| trim(n)) {
                if (2..=80).contains(&len16(&noun)) {
                    self.code_entity(&noun, &mut out);
                }
            }
            for action in &hints.verb_candidates {
                let mut c = Concept::new(&format!("v:{action}"), action, ConceptKind::Action);
                c.implied_by = Some(ImpliedBy::Identifier);
                c.confidence = 0.6;
                out.add(c);
            }
            for m in EXCEPTION_NAME.find_iter(&code).flatten() {
                self.code_entity(m.as_str(), &mut out);
            }
        }

        let sentences = sentences(&prose);
        let technical = is_not_blank(&code)
            || looks_strongly_technical(&prose)
            || sentences.iter().any(|s| {
                s.tokens
                    .iter()
                    .any(|t| !matches!(t.kind, TokKind::Word | TokKind::Number | TokKind::Punct))
            });
        let acronyms = defined_acronyms(&prose);
        let mut history: VecDeque<Vec<Chunk>> = VecDeque::new();
        let mut mentions: HashMap<String, i32> = HashMap::new();
        let mut pairs: IndexMap<String, VerbObject> = IndexMap::new();

        for sentence in &sentences {
            let tags = self.tag(&sentence.tokens);
            let chunks = self.noun_phrases(sentence, &tags, technical, &acronyms, &mut out);
            for c in &chunks {
                *mentions.entry(c.concept.key.clone()).or_insert(0) += 1;
            }
            let first_verb = tags.iter().position(|t| t.starts_with("VB"));
            let subjects: Vec<Chunk> = chunks
                .iter()
                .filter(|c| first_verb.is_none_or(|v| c.end <= v))
                .cloned()
                .collect();

            for verb in self.verbs(sentence, &tags, &chunks, technical, &mut out) {
                let obj = object_of(&verb, sentence, &tags, &chunks)
                    .or_else(|| {
                        pronoun_object(
                            &verb, sentence, &tags, &chunks, &subjects, &history, &mentions,
                        )
                    })
                    .or_else(|| passive_subject(&verb, sentence, &chunks));
                if let Some(obj) = obj {
                    let text = format!("{} {}", verb.concept.text, obj.concept.text);
                    let start = verb.start.min(obj.start);
                    let end = verb.end.max(obj.end);
                    let span = sentence.source
                        [sentence.tokens[start].start..sentence.tokens[end - 1].end]
                        .to_string();
                    let key = format!("{}|{}", verb.concept.key, obj.concept.key);
                    pairs.entry(key).or_insert_with(|| VerbObject {
                        action_key: verb.concept.key.clone(),
                        entity_key: obj.concept.key.clone(),
                        text,
                        span,
                        negated: verb.concept.negated,
                        sentence: sentence.source[sentence.tokens[0].start
                            ..sentence.tokens[sentence.tokens.len() - 1].end]
                            .to_string(),
                    });
                }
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
            concepts: out.concepts(),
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

    // ---------------------------------------------------------------------------------------
    // Entities
    // ---------------------------------------------------------------------------------------

    fn noun_phrases(
        &self,
        sentence: &Sentence,
        tags: &[String],
        technical: bool,
        acronyms: &HashMap<String, String>,
        out: &mut Collector,
    ) -> Vec<Chunk> {
        let tokens = &sentence.tokens;
        let mut chunks = Vec::new();
        let mut i = 0;
        while i < tokens.len() {
            if !is_nominal(&tags[i], &tokens[i]) && !is_modifier(&tags[i], &tokens[i]) {
                i += 1;
                continue;
            }
            let mut j = i;
            while j < tokens.len()
                && (is_nominal(&tags[j], &tokens[j]) || is_modifier(&tags[j], &tokens[j]))
            {
                j += 1;
            }
            // The phrase ends at its last nominal token.
            let mut head = j as isize - 1;
            while head >= i as isize && !is_nominal(&tags[head as usize], &tokens[head as usize]) {
                head -= 1;
            }
            if head < i as isize {
                i = j;
                continue;
            }
            if let Some(chunk) =
                self.chunk_at(i, head as usize, tokens, tags, technical, acronyms, out)
            {
                chunks.push(chunk);
            }
            i = j;
        }
        chunks
    }

    #[allow(clippy::too_many_arguments)]
    fn chunk_at(
        &self,
        from: usize,
        head: usize,
        tokens: &[Tok],
        tags: &[String],
        technical: bool,
        acronyms: &HashMap<String, String>,
        out: &mut Collector,
    ) -> Option<Chunk> {
        let head_tok = &tokens[head];
        if head_tok.masked() {
            // A code token heads the phrase: the token is the entity ("the `Foo` class" keeps `Foo`).
            let concept = self.code_token(head_tok, tokens, head, out)?;
            return Some(Chunk {
                start: head,
                end: head + 1,
                concept,
                plural: false,
                code: true,
                subject: false,
            });
        }
        // Compound: the head plus up to three nominal tokens before it.
        let mut compound_start = head;
        while compound_start > from
            && head - compound_start < 3
            && is_nominal(&tags[compound_start - 1], &tokens[compound_start - 1])
        {
            compound_start -= 1;
        }
        let plural = tags[head] == "NNS" || tags[head] == "NNPS";
        let head_lemma = self.noun_lemma(&head_tok.text, plural);
        let mut words: Vec<String> = (compound_start..head)
            .map(|k| display(&tokens[k], &tags[k]))
            .collect();
        words.push(head_lemma.clone());
        // An adjective is kept only when the whole phrase is a known term ("public key").
        if compound_start > from && tags[compound_start - 1].starts_with("JJ") {
            let mut with_adjective = vec![lowercase(&tokens[compound_start - 1].text)];
            with_adjective.extend(words.iter().cloned());
            if self.is_known_noun(&lowercase(&with_adjective.join(" "))) {
                words = with_adjective;
                compound_start -= 1;
            }
        }
        if words.iter().any(|w| STOP_NOUNS.contains(&w.as_str())) && words.len() == 1 {
            return None;
        }
        let phrase = words.join(" ");
        let start = compound_start;
        let concept = if words.len() == 1 && acronym_stem(&head_tok.text).is_some() {
            let stem = acronym_stem(&head_tok.text).expect("checked");
            self.acronym(&stem, acronyms, technical, out)
        } else {
            self.noun_concept(&phrase, technical, out)
        };
        // A compound implies its head ("gradle cache" -> cache) when the head means something alone.
        if words.len() > 1 && concept.sense.is_none() {
            let lower_head = lowercase(&head_lemma);
            if let Some(head_concept) = self.resolve_noun(&lower_head, technical) {
                if !STOP_NOUNS.contains(&lower_head.as_str()) {
                    let confidence = head_concept.confidence.min(0.6);
                    out.add(Concept {
                        implied_by: Some(ImpliedBy::CompoundHead),
                        confidence,
                        ..head_concept
                    });
                }
            }
        }
        Some(Chunk {
            start,
            end: head + 1,
            concept,
            plural,
            code: false,
            subject: false,
        })
    }

    fn noun_lemma(&self, word: &str, plural: bool) -> String {
        if !plural {
            let u: Vec<u16> = word.encode_utf16().collect();
            let any_upper = u.iter().any(|&c| is_upper(c));
            let rest_upper = u.iter().skip(1).any(|&c| is_upper(c));
            return if any_upper && rest_upper {
                word.to_string()
            } else {
                lowercase(word)
            };
        }
        if let Some(base) = self.word_net.base_forms(word, Pos::Noun).into_iter().next() {
            return base;
        }
        let lower = lowercase(word);
        if lower.ends_with('s') && !lower.ends_with("ss") {
            lower[..lower.len() - 1].to_string()
        } else {
            lower
        }
    }

    fn is_known_noun(&self, phrase: &str) -> bool {
        lexicon::lookup(phrase, Pos::Noun).is_some() || self.word_net.contains(phrase, Pos::Noun)
    }

    fn noun_concept(&self, phrase: &str, technical: bool, out: &mut Collector) -> Concept {
        let lower = lowercase(phrase);
        let resolved = self.resolve_noun(&lower, technical);
        let concept = match &resolved {
            Some(r) => Concept {
                text: if r.sense.as_deref().is_some_and(|s| s.starts_with("tech:")) {
                    r.text.clone()
                } else {
                    phrase.to_string()
                },
                ..r.clone()
            },
            None => {
                let mut c = Concept::new(&format!("n:{lower}"), phrase, ConceptKind::Entity);
                c.confidence = 0.8;
                c
            }
        };
        out.add(concept.clone());
        if let Some(r) = &resolved {
            for b in self.broader_of(r, &lower, technical, ConceptKind::Entity) {
                out.add(b);
            }
        }
        concept
    }

    fn acronym(
        &self,
        surface: &str,
        defined: &HashMap<String, String>,
        technical: bool,
        out: &mut Collector,
    ) -> Concept {
        let lower = lowercase(surface);
        let expansion = defined
            .get(&lower)
            .cloned()
            .or_else(|| lexicon::acronym(&lower).map(String::from));
        let Some(expansion) = expansion.filter(|e| *e != lower) else {
            let concept = match self.resolve_noun(&lower, technical) {
                Some(r) => Concept {
                    text: surface.to_string(),
                    ..r
                },
                None => {
                    let mut c = Concept::new(&format!("n:{lower}"), surface, ConceptKind::Entity);
                    c.confidence = 0.8;
                    c
                }
            };
            out.add(concept.clone());
            return concept;
        };
        let resolved = self.resolve_noun(&expansion, technical);
        let mut aliases: Vec<String> = vec![expansion.clone()];
        if let Some(r) = &resolved {
            for a in &r.aliases {
                if !aliases.contains(a) {
                    aliases.push(a.clone());
                }
            }
        }
        aliases.retain(|a| *a != lower);
        let concept = Concept {
            key: resolved
                .as_ref()
                .map_or_else(|| format!("n:{expansion}"), |r| r.key.clone()),
            text: surface.to_string(),
            kind: ConceptKind::Entity,
            aliases,
            implied_by: None,
            negated: false,
            confidence: 0.9,
            sense: resolved.and_then(|r| r.sense),
        };
        out.add(concept.clone());
        concept
    }

    /// Overlay first, then WordNet; `None` when neither knows the noun.
    fn resolve_noun(&self, lemma: &str, technical: bool) -> Option<Concept> {
        self.resolve(lemma, Pos::Noun, technical, ConceptKind::Entity)
    }

    fn resolve(
        &self,
        lemma: &str,
        pos: Pos,
        technical: bool,
        kind: ConceptKind,
    ) -> Option<Concept> {
        let prefix = if kind == ConceptKind::Entity {
            "n"
        } else {
            "v"
        };
        if let Some(term) = lexicon::lookup(lemma, pos) {
            let mut aliases: Vec<String> = vec![lemma.to_string()];
            for s in &term.synonyms {
                if !aliases.contains(s) {
                    aliases.push(s.clone());
                }
            }
            aliases.retain(|a| *a != term.canonical);
            return Some(Concept {
                key: format!("{prefix}:{}", term.canonical),
                text: term.canonical.clone(),
                kind,
                aliases,
                implied_by: None,
                negated: false,
                confidence: 0.95,
                sense: Some(format!("tech:{}", term.canonical)),
            });
        }
        let (synset, confidence) = self.choose_sense(lemma, pos, technical)?;
        Some(Concept {
            key: format!("{prefix}#{synset}"),
            text: lemma.to_string(),
            kind,
            aliases: self
                .word_net
                .lemmas(synset)
                .into_iter()
                .filter(|l| l != lemma && len16(l) <= 30)
                .take(5)
                .collect(),
            implied_by: None,
            negated: false,
            confidence,
            sense: Some(format!("wn:{synset}")),
        })
    }

    /// The synset meant and how sure the choice is; `None` when no sense fits.
    fn choose_sense(&self, lemma: &str, pos: Pos, technical: bool) -> Option<(i32, f32)> {
        let senses = self.word_net.senses(lemma, pos);
        if senses.is_empty() {
            return None;
        }
        if technical {
            if let Some(&s) = senses
                .iter()
                .take(6)
                .find(|&&s| self.word_net.is_computing(s))
            {
                return Some((s, 0.85));
            }
            let plausible = senses
                .iter()
                .find(|&&s| !NON_TECHNICAL_LEXNAMES.contains(&self.word_net.lexname(s).as_str()))?;
            return Some((*plausible, if senses.len() == 1 { 0.8 } else { 0.6 }));
        }
        Some((senses[0], if senses.len() == 1 { 0.85 } else { 0.6 }))
    }

    /// Broader terms from a confident sense: the overlay's, or one WordNet hypernym level.
    fn broader_of(
        &self,
        concept: &Concept,
        lemma: &str,
        technical: bool,
        kind: ConceptKind,
    ) -> Vec<Concept> {
        let prefix = if kind == ConceptKind::Entity {
            "n"
        } else {
            "v"
        };
        let Some(sense) = &concept.sense else {
            return Vec::new();
        };
        if sense.starts_with("tech:") {
            let pos = if kind == ConceptKind::Entity {
                Pos::Noun
            } else {
                Pos::Verb
            };
            let Some(term) = lexicon::lookup(lemma, pos) else {
                return Vec::new();
            };
            return term
                .broader
                .iter()
                .map(|broader| {
                    let key = match lexicon::lookup(broader, pos) {
                        Some(t) => format!("{prefix}:{}", t.canonical),
                        None => format!("{prefix}:{broader}"),
                    };
                    let mut c = Concept::new(&key, broader, kind);
                    c.implied_by = Some(ImpliedBy::Broader);
                    c.confidence = 0.6;
                    c
                })
                .collect();
        }
        if concept.confidence < 0.75 {
            return Vec::new();
        }
        let Some(synset) = sense
            .strip_prefix("wn:")
            .and_then(|s| s.parse::<i32>().ok())
        else {
            return Vec::new();
        };
        let found: Vec<Concept> = self
            .word_net
            .hypernyms(synset)
            .into_iter()
            .take(2)
            .filter_map(|hypernym| {
                let name = self.word_net.lemmas(hypernym).into_iter().next()?;
                if ABSTRACT_TOPS.contains(&name.as_str()) {
                    return None;
                }
                let mut c = Concept::new(&format!("{prefix}#{hypernym}"), &name, kind);
                c.implied_by = Some(ImpliedBy::Broader);
                c.confidence = 0.55;
                c.sense = Some(format!("wn:{hypernym}"));
                Some(c)
            })
            .collect();
        if !technical && found.is_empty() {
            return Vec::new();
        }
        found
    }

    // ---------------------------------------------------------------------------------------
    // Code tokens and what they imply
    // ---------------------------------------------------------------------------------------

    fn code_token(
        &self,
        tok: &Tok,
        tokens: &[Tok],
        index: usize,
        out: &mut Collector,
    ) -> Option<Concept> {
        let previous: Vec<String> = (index.saturating_sub(2)..index)
            .rev()
            .map(|k| lowercase(&tokens[k].text))
            .collect();
        let first = previous.first().map(String::as_str);
        match tok.kind {
            TokKind::Url => Some(url(&tok.text, out)),
            TokKind::Ref => {
                let label = if matches!(first, Some("pr" | "mr"))
                    || (previous.len() >= 2 && previous[0] == "request" && previous[1] == "pull")
                {
                    Some("pull request")
                } else if matches!(first, Some("issue" | "ticket" | "bug")) {
                    Some("issue")
                } else {
                    None
                };
                let text = match label {
                    Some(l) => format!("{l} {}", tok.text),
                    None => tok.text.clone(),
                };
                let concept = Concept::new(
                    &format!("r:{}", lowercase(&text)),
                    &text,
                    ConceptKind::Entity,
                );
                out.add(concept.clone());
                if let Some(l) = label {
                    out.add(implied(l, ImpliedBy::Reference));
                }
                Some(concept)
            }
            TokKind::Hash => {
                let lower = lowercase(&tok.text);
                let concept = Concept::new(
                    &format!("h:{}", take(&lower, 7)),
                    &take(&tok.text, 7),
                    ConceptKind::Entity,
                );
                out.add(concept.clone());
                out.add(implied("commit", ImpliedBy::Commit));
                Some(concept)
            }
            TokKind::Flag => {
                let concept =
                    Concept::new(&format!("c:{}", tok.text), &tok.text, ConceptKind::Entity);
                out.add(concept.clone());
                out.add(implied("command-line option", ImpliedBy::Option));
                Some(concept)
            }
            TokKind::Task => {
                let concept =
                    Concept::new(&format!("c:{}", tok.text), &tok.text, ConceptKind::Entity);
                out.add(concept.clone());
                out.add(implied("gradle task", ImpliedBy::Task));
                Some(concept)
            }
            TokKind::Path => Some(path(&tok.text, out)),
            TokKind::Code => self.code_entity(&tok.text, out),
            _ => None,
        }
    }

    fn code_entity(&self, raw: &str, out: &mut Collector) -> Option<Concept> {
        let text = trim(raw);
        if !(2..=80).contains(&len16(&text)) {
            return None;
        }
        if full(&PATH_LIKE, &text) {
            return Some(path(&text, out));
        }
        let concept = Concept::new(
            &format!("c:{}", lowercase(&text)),
            &text,
            ConceptKind::Entity,
        );
        out.add(concept.clone());
        let before_paren = text.split('(').next().unwrap_or(&text);
        let after_dot = before_paren.rsplit('.').next().unwrap_or(before_paren);
        let terms = identifier_words(after_dot);
        let head = terms.last();
        if text.ends_with("Exception") || text.ends_with("Error") {
            out.add(implied(
                if text.ends_with("Exception") {
                    "exception"
                } else {
                    "error"
                },
                ImpliedBy::Exception,
            ));
        } else if let Some(head) = head {
            if terms.len() > 1
                && len16(head) >= 3
                && !STOP_NOUNS.contains(&head.as_str())
                && self.is_known_noun(head)
            {
                out.add(implied(head, ImpliedBy::Identifier));
            }
        }
        Some(concept)
    }

    // ---------------------------------------------------------------------------------------
    // Actions
    // ---------------------------------------------------------------------------------------

    fn verbs(
        &self,
        sentence: &Sentence,
        tags: &[String],
        chunks: &[Chunk],
        technical: bool,
        out: &mut Collector,
    ) -> Vec<VerbHit> {
        let tokens = &sentence.tokens;
        let mut in_chunk = vec![false; tokens.len()];
        for c in chunks {
            for flag in &mut in_chunk[c.start..c.end] {
                *flag = true;
            }
        }
        let mut hits: Vec<VerbHit> = Vec::new();
        for (i, tok) in tokens.iter().enumerate() {
            if !tags[i].starts_with("VB") || tok.kind != TokKind::Word || in_chunk[i] {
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
            let Some(lemma) = self.verb_lemma(&tok.text) else {
                continue;
            };
            if AUXILIARY_VERBS.contains(&lemma.as_str()) {
                continue;
            }
            if LIGHT_VERBS.contains(&lemma.as_str()) && next_is_verb(i, tags) {
                continue;
            }
            let mut end = i + 1;
            let mut phrasal = lemma.clone();
            // Particle right after, or after one pronoun ("roll it back").
            let particle = [i + 1, i + 2].into_iter().find(|&p| {
                p < tokens.len()
                    && PARTICLES.contains(&lowercase(&tokens[p].text).as_str())
                    && (p == i + 1 || tags[i + 1] == "PRP")
                    && {
                        let candidate = format!("{lemma} {}", lowercase(&tokens[p].text));
                        self.word_net.contains(&candidate, Pos::Verb)
                            || lexicon::is_phrasal_verb(&candidate)
                            || lexicon::lookup(&candidate, Pos::Verb).is_some()
                    }
            });
            if let Some(p) = particle {
                phrasal = format!("{lemma} {}", lowercase(&tokens[p].text));
                if p == i + 1 {
                    end = p + 1;
                }
            }
            let negated = self.negated(i, tokens, tags);
            let resolved = self.resolve(&phrasal, Pos::Verb, technical, ConceptKind::Action);
            let base = match &resolved {
                Some(r) => Concept {
                    text: if r.sense.as_deref().is_some_and(|s| s.starts_with("tech:")) {
                        r.text.clone()
                    } else {
                        phrasal.clone()
                    },
                    ..r.clone()
                },
                None => {
                    let mut c =
                        Concept::new(&format!("v:{phrasal}"), &phrasal, ConceptKind::Action);
                    c.confidence = 0.7;
                    c
                }
            };
            let concept = if negated {
                Concept {
                    key: format!("not:{}", base.key),
                    text: format!("not {}", base.text),
                    negated: true,
                    ..base
                }
            } else {
                base
            };
            out.add(concept.clone());
            if !negated {
                if let Some(r) = &resolved {
                    for b in self.broader_of(r, &phrasal, technical, ConceptKind::Action) {
                        out.add(b);
                    }
                }
            }
            hits.push(VerbHit {
                start: i,
                end,
                concept,
                tag: tags[i].clone(),
            });
        }
        // Nominalizations imply their verb ("the deletion of the cache" -> delete).
        for chunk in chunks.iter().filter(|c| {
            !c.code
                && c.concept
                    .sense
                    .as_deref()
                    .is_some_and(|s| s.starts_with("wn:"))
                && found(&NOMINAL_SUFFIX, &c.concept.text)
        }) {
            let synset: i32 = chunk
                .concept
                .sense
                .as_deref()
                .and_then(|s| s.strip_prefix("wn:"))
                .and_then(|s| s.parse().ok())
                .expect("a wn: sense carries a number");
            let tail = chunk
                .concept
                .text
                .rsplit(' ')
                .next()
                .unwrap_or(&chunk.concept.text);
            let stem = take(tail, 4);
            let derived = self
                .word_net
                .derivations(synset)
                .into_iter()
                .find_map(|target| {
                    self.word_net
                        .lemmas(target)
                        .into_iter()
                        .find(|l| l.starts_with(&stem))
                        .map(|l| (target, l))
                });
            if let Some((target, verb)) = derived {
                let mut c = Concept::new(&format!("v#{target}"), &verb, ConceptKind::Action);
                c.implied_by = Some(ImpliedBy::Derivation);
                c.confidence = 0.55;
                c.sense = Some(format!("wn:{target}"));
                out.add(c);
            }
        }
        hits
    }

    fn verb_lemma(&self, word: &str) -> Option<String> {
        let lower = lowercase(word);
        if len16(&lower) < 2
            || !lower
                .encode_utf16()
                .all(|u| is_letter(u) || u == b'-' as u16)
        {
            return None;
        }
        if let Some(base) = self
            .word_net
            .base_forms(&lower, Pos::Verb)
            .into_iter()
            .next()
        {
            return Some(base);
        }
        // Jargon WordNet lacks: rebased, deduped, refactoring.
        for (suffix, ending) in JARGON_SUFFIXES {
            if lower.ends_with(suffix) && len16(&lower) > suffix.len() + 2 {
                let base = format!("{}{ending}", &lower[..lower.len() - suffix.len()]);
                if lexicon::knows_verb(&base) {
                    return Some(base);
                }
                let b: Vec<char> = base.chars().collect();
                if b.len() > 2 && b[b.len() - 1] == b[b.len() - 2] {
                    let undoubled: String = b[..b.len() - 1].iter().collect();
                    if lexicon::knows_verb(&undoubled) {
                        return Some(undoubled);
                    }
                }
            }
        }
        lexicon::knows_verb(&lower).then_some(lower)
    }

    /// NegEx-style: a trigger within five tokens before the verb, with no clause boundary between.
    fn negated(&self, verb: usize, tokens: &[Tok], tags: &[String]) -> bool {
        for k in (verb.saturating_sub(5)..verb).rev() {
            let word = lowercase(&tokens[k].text);
            if (tokens[k].kind == TokKind::Punct && CLAUSE_PUNCT.contains(&word.as_str()))
                || CLAUSE_WORDS.contains(&word.as_str())
            {
                return false;
            }
            if NEGATION_TRIGGERS.contains(&word.as_str()) {
                // "not only" is not a negation.
                if word == "not" && k + 1 < tokens.len() && lowercase(&tokens[k + 1].text) == "only"
                {
                    return false;
                }
                return true;
            }
            if matches!(word.as_str(), "failed" | "fails" | "fail" | "unable")
                && k + 1 < verb
                && lowercase(&tokens[k + 1].text) == "to"
            {
                return true;
            }
            if tags[k].starts_with("VB")
                && k + 1 < verb
                && self
                    .verb_lemma(&word)
                    .is_some_and(|l| !AUXILIARY_VERBS.contains(&l.as_str()))
            {
                return false;
            }
        }
        false
    }
}

fn is_nominal(tag: &str, tok: &Tok) -> bool {
    tok.masked() || matches!(tag, "NN" | "NNS" | "NNP" | "NNPS" | "FW")
}

fn is_modifier(tag: &str, tok: &Tok) -> bool {
    tok.kind == TokKind::Word && matches!(tag, "JJ" | "JJR" | "JJS" | "VBG" | "VBN")
}

fn display(tok: &Tok, tag: &str) -> String {
    if tag == "NNP" || tag == "NNPS" || tok.masked() {
        tok.text.clone()
    } else {
        lowercase(&tok.text)
    }
}

/// "API", "APIs", "CI" -> the acronym; `None` for ordinary words.
fn acronym_stem(word: &str) -> Option<String> {
    let stem = if full(&PLURAL_ACRONYM, word) {
        &word[..word.len() - 1]
    } else {
        word
    };
    let len = len16(stem);
    let units: Vec<u16> = stem.encode_utf16().collect();
    let uppers = units.iter().filter(|&&u| is_upper(u)).count();
    let ok =
        ((2..=6).contains(&len) && uppers >= 2 && units.iter().all(|&u| is_letter_or_digit(u)))
            || (len <= 6 && lexicon::acronym(&lowercase(stem)).is_some());
    ok.then(|| stem.to_string())
}

fn next_is_verb(i: usize, tags: &[String]) -> bool {
    (i + 1..tags.len().min(i + 4)).any(|k| tags[k].starts_with("VB"))
}

fn implied(text: &str, by: ImpliedBy) -> Concept {
    let term = lexicon::lookup(text, Pos::Noun);
    Concept {
        key: format!("n:{}", term.map_or(text, |t| t.canonical.as_str())),
        text: term.map_or(text, |t| t.canonical.as_str()).to_string(),
        kind: ConceptKind::Entity,
        aliases: Vec::new(),
        implied_by: Some(by),
        negated: false,
        confidence: 0.6,
        sense: term.map(|t| format!("tech:{}", t.canonical)),
    }
}

fn path(text: &str, out: &mut Collector) -> Concept {
    let concept = Concept::new(&format!("p:{}", lowercase(text)), text, ConceptKind::Entity);
    out.add(concept.clone());
    let name = text.rsplit('/').next().unwrap_or(text);
    let extension = match name.rfind('.') {
        Some(i) => lowercase(&name[i + 1..]),
        None => String::new(),
    };
    if let Some(language) = lexicon::extension(&extension) {
        out.add(implied(language, ImpliedBy::Language));
    }
    if name.eq_ignore_ascii_case("Dockerfile") {
        out.add(implied("dockerfile", ImpliedBy::Language));
    }
    concept
}

fn url(text: &str, out: &mut Collector) -> Concept {
    let concept = Concept::new(&format!("u:{text}"), text, ConceptKind::Entity);
    out.add(concept.clone());
    let after_scheme = text.split_once("://").map_or(text, |(_, rest)| rest);
    let host_part = after_scheme.split('/').next().unwrap_or("");
    let host_part = host_part.split(':').next().unwrap_or("");
    let host = lowercase(host_part.strip_prefix("www.").unwrap_or(host_part));
    if !host.is_empty() {
        let mut c = Concept::new(&format!("u:{host}"), &host, ConceptKind::Entity);
        c.implied_by = Some(ImpliedBy::Host);
        c.confidence = 0.8;
        out.add(c);
    }
    if let Ok(Some(m)) = GITHUB.captures(text) {
        let repository = format!("{}/{}", &m[1], &m[2]);
        let mut c = Concept::new(
            &format!("r:{}", lowercase(&repository)),
            &repository,
            ConceptKind::Entity,
        );
        c.implied_by = Some(ImpliedBy::Reference);
        c.confidence = 0.9;
        out.add(c);
        let number = m.get(4).map_or("", |g| g.as_str());
        if !number.is_empty() {
            let label = if m.get(3).map(|g| g.as_str()) == Some("pull") {
                "pull request"
            } else {
                "issue"
            };
            let reference = format!("{repository}#{number}");
            let mut c = Concept::new(
                &format!("r:{}", lowercase(&reference)),
                &format!("{label} {reference}"),
                ConceptKind::Entity,
            );
            c.implied_by = Some(ImpliedBy::Reference);
            c.confidence = 0.9;
            out.add(c);
        }
    }
    concept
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
        let kind = (1..=12)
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
                let split = if lower.ends_with("n't") && lower.len() > 3 {
                    if lower == "can't" || lower == "won't" {
                        2
                    } else {
                        value.len() - 3
                    }
                } else if full(&CLITIC, &lower) {
                    value.rfind('\'').expect("a clitic has an apostrophe")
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

// -------------------------------------------------------------------------------------------
// Acronyms defined in the text (Schwartz & Hearst 2003)
// -------------------------------------------------------------------------------------------

fn defined_acronyms(text: &str) -> HashMap<String, String> {
    let mut out = HashMap::new();
    for m in ACRONYM_DEFINITION.captures_iter(text).flatten() {
        let short = &m[2];
        let n = len16(short);
        if !(2..=10).contains(&n) || !short.encode_utf16().any(is_upper) {
            continue;
        }
        let trimmed = trim(&m[1]);
        let words: Vec<String> = split_on(&WHITESPACE, &trimmed);
        let take_last = (n + 5).min(n * 2);
        let window = &words[words.len().saturating_sub(take_last)..];
        if let Some(long) = long_form(short, &window.join(" ")) {
            out.insert(lowercase(short), lowercase(&long));
        }
    }
    out
}

/// Matches the short form's characters right to left in `candidate`; the first must start a word.
fn long_form(short: &str, candidate: &str) -> Option<String> {
    let short: Vec<char> = short.chars().collect();
    let cand: Vec<char> = candidate.chars().collect();
    let lc = |c: char| c.to_lowercase().next().unwrap_or(c);
    let alnum = |c: char| is_letter_or_digit(c as u32 as u16);
    let mut s = short.len() as isize - 1;
    let mut l = cand.len() as isize - 1;
    while s >= 0 {
        let c = lc(short[s as usize]);
        if !alnum(c) {
            s -= 1;
            continue;
        }
        while l >= 0
            && (lc(cand[l as usize]) != c || (s == 0 && l > 0 && alnum(cand[l as usize - 1])))
        {
            l -= 1;
        }
        if l < 0 {
            return None;
        }
        l -= 1;
        s -= 1;
    }
    let start = if l < 0 {
        0
    } else {
        cand[..=l as usize]
            .iter()
            .rposition(|&c| c == ' ')
            .map_or(0, |p| p + 1)
    };
    let tail: String = cand[start..].iter().collect();
    let t = trim(&tail);
    (!t.is_empty() && len16(&t) > short.len()).then_some(t)
}

#[cfg(test)]
mod tests {
    use super::*;

    struct NoWordNet;
    impl super::super::language::WordNet for NoWordNet {
        fn parts_of_speech(&self, _: &str) -> String {
            String::new()
        }
    }
    impl WordNetLexicon for NoWordNet {
        fn senses(&self, _: &str, _: Pos) -> Vec<i32> {
            Vec::new()
        }
        fn contains(&self, _: &str, _: Pos) -> bool {
            false
        }
        fn base_forms(&self, _: &str, _: Pos) -> Vec<String> {
            Vec::new()
        }
        fn lemmas(&self, _: i32) -> Vec<String> {
            Vec::new()
        }
        fn hypernyms(&self, _: i32) -> Vec<i32> {
            Vec::new()
        }
        fn derivations(&self, _: i32) -> Vec<i32> {
            Vec::new()
        }
        fn lexname(&self, _: i32) -> String {
            String::new()
        }
        fn is_computing(&self, _: i32) -> bool {
            false
        }
    }
    struct NounTagger;
    impl PosTagger for NounTagger {
        fn tag(&self, words: &[String]) -> Vec<String> {
            words
                .iter()
                .map(|w| match w.as_str() {
                    "in" | "and" => "IN".to_string(),
                    w if w.chars().all(|c| !c.is_alphanumeric()) => w.to_string(),
                    _ => "NN".to_string(),
                })
                .collect()
        }
    }

    #[test]
    fn code_tokens_become_entities_with_what_they_imply() {
        let analyzer = Analyzer {
            word_net: &NoWordNet,
            tagger: &NounTagger,
        };
        let analysis = analyzer.analyze("See `FooRepository` in src/main/Foo.kt and PR #12.");
        let keys: Vec<&str> = analysis.concepts.iter().map(|c| c.key.as_str()).collect();
        assert!(
            keys.contains(&"c:foorepository") && keys.contains(&"p:src/main/foo.kt"),
            "{keys:?}"
        );
        assert!(keys.iter().any(|k| k.contains("kotlin")), "{keys:?}");
    }
}
