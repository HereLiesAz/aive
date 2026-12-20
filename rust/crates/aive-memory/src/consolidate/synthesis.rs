//! Extractive summaries, lexicon categories, similarity and condensation for the programmatic clerks
//! (`MemorySynthesis.kt`). Everything here copies, selects or deletes source text; nothing writes a new claim, and nothing
//! decides which of two texts is right.
//!
//! WordNet is pinned to "not loaded", the state the Kotlin clerks run in until the language resources have loaded
//! (`MemoryCategoryLexicon(null)`): lemmas come from the suffix rules and no synonyms join the lexicon.
//!
//! Three Kotlin behaviours are reproduced on purpose. Sets are insertion-ordered (`toSet()` is a `LinkedHashSet`), so a sum over
//! one adds in first-seen order. `HashMap` iteration follows Java's bucket order ([`java_hash_order`]), which decides the order of a
//! category's evidence and which of two equal-scoring categories survive the cut. Lengths are UTF-16 units.

use std::collections::HashMap;
use std::sync::LazyLock;

use fancy_regex::Regex;

use super::claim::claim_signature;
use super::kt::{self, len16, lowercase, trim, units};
use super::rewrite::kt_double_to_string;
use super::salience;
use super::sentences::{memory_sentences, WB, WS};

/// `String.memorySemanticKey`: trimmed, lowercased, runs of whitespace as one space.
pub fn memory_semantic_key(text: &str) -> String {
    collapse_spaces(&trim(text).to_lowercase())
}

/// `replace(Regex("\\s+"), " ")` with Java's ASCII `\s`.
fn collapse_spaces(text: &str) -> String {
    let mut out = String::with_capacity(text.len());
    let mut in_run = false;
    for c in text.chars() {
        if matches!(c, ' ' | '\t' | '\n' | '\u{0B}' | '\u{0C}' | '\r') {
            if !in_run {
                out.push(' ');
            }
            in_run = true;
        } else {
            in_run = false;
            out.push(c);
        }
    }
    out
}

fn re(pattern: String) -> Regex {
    Regex::new(&pattern).expect("the synthesis pattern compiles")
}

// ---------------------------------------------------------------------------------------------
// Summaries.
// ---------------------------------------------------------------------------------------------

/// `MemoryExtract`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Extract {
    pub text: String,
    pub sentences: Vec<String>,
}

/// `MemoryExtractiveSummary.MAX_CHARS`.
pub const SUMMARY_MAX_CHARS: usize = 280;

const SUMMARY_STOPWORDS: &[&str] = &[
    "the", "and", "for", "with", "that", "this", "from", "was", "were", "are", "but", "you",
    "have", "has", "had", "will", "would", "can", "could", "should", "its", "into", "than", "then",
    "there", "their", "they", "them", "which", "what", "when", "where", "who", "how", "all", "any",
    "also", "just", "only", "very", "about", "after", "before", "been", "being",
];

static OUTCOME: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){WB}(?:fail[A-Za-z0-9_]*|error|exception|crash[A-Za-z0-9_]*|pass(?:ed|es)?|succeed[A-Za-z0-9_]*|fixed|resolved|BUILD (?:FAILED|SUCCESSFUL)|decided|chose){WB}"
    ))
});
static PARENTHETICAL: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"[{WS}]*\([^()]{{1,120}}\)|[{WS}]*\[[^\[\]]{{1,120}}]"
    ))
});
static DISCOURSE_MARKER: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i)^(?:so|okay|ok|well|basically|actually|also|now|then|i think|it seems|note that)[{WS}]*,?[{WS}]+"
    ))
});
static RELATIVE_CLAUSE: LazyLock<Regex> =
    LazyLock::new(|| re(format!(r",[{WS}]+(?:which|where|who){WB}[^,.;]*[,]?")));
static SPACES: LazyLock<Regex> = LazyLock::new(|| re(format!(r"[{WS}]{{2,}}")));

fn replace_all(pattern: &Regex, text: &str, with: &str) -> String {
    pattern
        .replace_all(text, fancy_regex::NoExpand(with))
        .into_owned()
}

fn is_outcome(text: &str) -> bool {
    OUTCOME.is_match(text).unwrap_or(false)
}

/// `contentWords`: the sentence's lowercase `[a-z][a-z0-9_]+` words, a trailing `s` removed, over two letters and not a stop word;
/// a set in first-seen order.
pub fn content_words(sentence: &str) -> Vec<String> {
    let lower = lowercase(sentence);
    let chars: Vec<char> = lower.chars().collect();
    let mut out: Vec<String> = Vec::new();
    let mut i = 0;
    while i < chars.len() {
        if chars[i].is_ascii_lowercase() {
            let mut j = i + 1;
            while j < chars.len()
                && (chars[j].is_ascii_lowercase() || chars[j].is_ascii_digit() || chars[j] == '_')
            {
                j += 1;
            }
            if j > i + 1 {
                let word: String = chars[i..j].iter().collect();
                let word = word.strip_suffix('s').unwrap_or(&word).to_string();
                if word.len() > 2
                    && !SUMMARY_STOPWORDS.contains(&word.as_str())
                    && !out.contains(&word)
                {
                    out.push(word);
                }
                i = j;
                continue;
            }
        }
        i += 1;
    }
    out
}

fn word_jaccard(left: &[String], right: &[String]) -> f64 {
    if left.is_empty() || right.is_empty() {
        return 0.0;
    }
    let shared = left.iter().filter(|w| right.contains(w)).count();
    shared as f64 / (left.len() + right.len() - shared) as f64
}

/// `MemoryExtractiveSummary.summarize`: whole source sentences, in source order, up to `max_chars`: SumBasic scoring (mean content-word
/// probability, squared after each pick), favouring the first and last sentence, sentences behind several phrases (`support`) and
/// outcome sentences; candidates that overlap a chosen one by Jaccard over 0.5 are rejected. A first sentence over the limit is
/// shortened by deletion only ([`trim_summary`]).
pub fn summarize(
    sentences: &[String],
    support: &HashMap<String, usize>,
    max_chars: usize,
) -> Option<Extract> {
    let mut candidates: Vec<String> = Vec::new();
    for sentence in sentences {
        let t = trim(sentence);
        if !t.is_empty() && !candidates.contains(&t) {
            candidates.push(t);
        }
    }
    if candidates.is_empty() {
        return None;
    }
    let words: Vec<Vec<String>> = candidates.iter().map(|c| content_words(c)).collect();
    let mut probability: HashMap<String, f64> = HashMap::new();
    let total = words.iter().map(Vec::len).sum::<usize>().max(1);
    for w in words.iter().flatten() {
        *probability.entry(w.clone()).or_insert(0.0) += 1.0 / total as f64;
    }

    let mut chosen: Vec<usize> = Vec::new();
    let mut length = 0usize;
    loop {
        let mut next: Option<(usize, f64)> = None;
        for i in 0..candidates.len() {
            if chosen.contains(&i)
                || chosen
                    .iter()
                    .any(|&c| word_jaccard(&words[i], &words[c]) > 0.5)
            {
                continue;
            }
            let s = sentence_score(i, &candidates, &words, &probability, support);
            if next.is_none_or(|(_, best)| s > best) {
                next = Some((i, s));
            }
        }
        let Some((next, _)) = next else { break };
        let addition = len16(&candidates[next]) + usize::from(!chosen.is_empty());
        if !chosen.is_empty() && length + addition > max_chars {
            break;
        }
        chosen.push(next);
        length += addition;
        for w in &words[next] {
            let p = probability.get(w).copied().unwrap_or(0.0);
            probability.insert(w.clone(), p * p);
        }
        if length >= max_chars {
            break;
        }
    }
    if chosen.is_empty() {
        return None;
    }
    chosen.sort_unstable();
    let picked: Vec<String> = chosen.iter().map(|&i| candidates[i].clone()).collect();
    let joined = picked.join(" ");
    let text = if len16(&joined) > max_chars {
        trim_summary(&joined, max_chars)
    } else {
        joined
    };
    Some(Extract {
        text,
        sentences: picked,
    })
}

fn sentence_score(
    i: usize,
    sentences: &[String],
    words: &[Vec<String>],
    p: &HashMap<String, f64>,
    support: &HashMap<String, usize>,
) -> f64 {
    if words[i].is_empty() {
        return 0.0;
    }
    let mut sum = 0.0;
    for w in &words[i] {
        sum += p.get(w).copied().unwrap_or(0.0);
    }
    let mut s = sum / words[i].len() as f64;
    if i == 0 {
        s *= 1.5;
    }
    if i == sentences.len() - 1 && i > 0 {
        s *= 1.3;
    }
    let phrases = support.get(&sentences[i]).copied().unwrap_or(0);
    if phrases > 1 {
        s *= 1.0 + 0.25 * (phrases - 1) as f64;
    }
    if is_outcome(&sentences[i]) {
        s *= 1.3;
    }
    s
}

/// `MemoryExtractiveSummary.trim`: shorten by deleting, in order, parentheticals, a leading discourse marker and ", which/where"
/// clauses, then trailing words. Each deletion is kept only if the text still asserts the same values (numbers, quoted strings,
/// negation); otherwise the longer text stands.
pub fn trim_summary(text: &str, max_chars: usize) -> String {
    let signature = claim_signature(text);
    let mut current = text.to_string();
    let attempt = |current: &mut String, candidate: &str| {
        let cleaned = trim(
            &replace_all(&SPACES, candidate, " ")
                .replace(" ,", ",")
                .replace(" .", "."),
        );
        if !cleaned.is_empty() && claim_signature(&cleaned) == signature {
            *current = cleaned;
        }
    };
    for pattern in [&*PARENTHETICAL, &*DISCOURSE_MARKER, &*RELATIVE_CLAUSE] {
        if len16(&current) > max_chars {
            let candidate = replace_all(pattern, &current, "");
            attempt(&mut current, &candidate);
        }
    }
    if len16(&current) > max_chars {
        let head = kt::take(&current, max_chars - 1);
        let cut = match head.rfind(' ') {
            Some(at) => &head[..at],
            None => head.as_str(),
        };
        if len16(cut) > max_chars / 2 {
            let candidate = format!("{cut}…");
            attempt(&mut current, &candidate);
        }
    }
    current
}

// ---------------------------------------------------------------------------------------------
// Categories.
// ---------------------------------------------------------------------------------------------

/// `MemoryCategoryHit`.
#[derive(Debug, Clone, PartialEq)]
pub struct CategoryHit {
    pub category: &'static str,
    pub score: f64,
    pub evidence: Vec<String>,
}

/// `MemoryCategoryLexicon.MIN_SCORE`.
pub const CATEGORY_MIN_SCORE: f64 = 3.0;
const MAX_LABELS: usize = 3;

/// `MemoryCategoryLexicon.REDIRECTS`: phrases whose words would hit one category but belong to another.
const REDIRECTS: &[(&str, &str)] = &[
    ("test data", "data"),
    ("build number", "deployment"),
    ("release build", "build"),
    ("model class", "data"),
];

/// `MemoryCategoryLexicon.LEXICON`: category, then its strong, medium and weak terms.
const LEXICON: &[(&str, [&str; 3])] = &[
    ("build", ["gradle, gradlew, compile, compiler, maven, webpack, vite, cargo, bazel, kapt, ksp, proguard, r8, build script, build.gradle.kts, toolchain", "build, assemble, artifact, bundle", "make"]),
    ("testing", ["junit, pytest, jest, vitest, espresso, assertion, assert, unit test, test suite, coverage, mock, flaky, testcase", "test, spec, verify, fixture", "check"]),
    ("source control", ["git, commit, rebase, cherry-pick, merge conflict, pull request, branch, stash, checkout, squash", "merge, push, pull, diff, repository, repo", "tag"]),
    ("ci", ["ci, github actions, pipeline, check run, runner, jenkins, circleci, ci/cd", "workflow, job, action", "status"]),
    ("dependencies", ["dependency, version catalog, libs.versions.toml, npm, pnpm, yarn, pip, dependabot, lockfile, bump", "upgrade, downgrade, package, library", "version"]),
    ("ui", ["compose, composable, layout, screen, button, css, html, theme, dark mode, recomposition, ui, ux, widget, viewmodel", "view, page, dialog, menu, icon, animation", "color"]),
    ("api", ["api, endpoint, http, rest, graphql, grpc, status code, ktor, retrofit, websocket", "request, response, client, server", "header"]),
    ("data", ["database, sql, sqlite, sqldelight, postgres, schema, migration, serialize, deserialize, json, protobuf, persistence, persist", "query, snapshot, record, storage, store", "table, index, row"]),
    ("security", ["security, authentication, authorization, oauth, secret, credential, encrypt, decrypt, keystore, vulnerability, cve, xss, csrf, tls, certificate, signing key", "auth, token, permission, sign, signature", "key"]),
    ("performance", ["performance, latency, throughput, benchmark, optimize, slow, memory leak, oom, heap, allocation, jank, fps", "profile, cache, speed, cpu, faster", "fast"]),
    ("configuration", ["config, configuration, setting, environment variable, gradle.properties, properties file", "flag, env, environment, option", "yaml, toml"]),
    ("deployment", ["deploy, deployment, release, publish, rollout, play store, app store, staging, production, kubernetes", "ship, docker, cloudflare, store listing", "launch"]),
    ("documentation", ["docs, documentation, readme, changelog, markdown, kdoc, javadoc, tutorial", "guide, doc, wiki", "comment"]),
    ("models", ["onnx, lora, quantize, inference, embedding, llm, fine-tune, epoch, tokenizer, gguf, qwen, kaggle, colab", "model, adapter, training, train, prompt, notebook", "weight"]),
    ("errors", ["error, exception, crash, stack trace, bug, failure, regression, nullpointerexception, broken", "fail, fix, timeout, issue", "problem"]),
];

/// `MemoryCategoryLexicon.CATEGORY_ORDER`.
pub fn category_order() -> Vec<&'static str> {
    LEXICON.iter().map(|(c, _)| *c).collect()
}

fn category_index(category: &str) -> usize {
    LEXICON
        .iter()
        .position(|(c, _)| *c == category)
        .unwrap_or(usize::MAX)
}

/// The order Java's `HashMap` iterates `keys` (given in insertion order): ascending bucket of the spread hash, insertion order within a
/// bucket (a resize splits buckets without reordering them). The table starts at 16 and doubles when over three quarters full.
/// A bucket of eight or more entries is a tree in Java; no key set here gets near that.
pub fn java_hash_order(keys: &[String]) -> Vec<usize> {
    let mut capacity = 16usize;
    while keys.len() > capacity * 3 / 4 {
        capacity *= 2;
    }
    let bucket = |key: &String| {
        let h = kt::java_hash_code(key) as u32;
        ((h ^ (h >> 16)) as usize) & (capacity - 1)
    };
    let mut order: Vec<usize> = (0..keys.len()).collect();
    order.sort_by_key(|&i| bucket(&keys[i]));
    order
}

/// `MemoryCategoryLexicon` without WordNet.
#[derive(Debug)]
pub struct CategoryLexicon {
    terms: HashMap<String, Vec<(&'static str, f64)>>,
}

impl Default for CategoryLexicon {
    fn default() -> Self {
        Self::new()
    }
}

impl CategoryLexicon {
    pub fn new() -> Self {
        let mut terms: HashMap<String, Vec<(&'static str, f64)>> = HashMap::new();
        let mut add = |term: &str, category: &'static str, weight: f64| {
            let key = term.split(' ').map(lemma).collect::<Vec<_>>().join(" ");
            let list = terms.entry(key).or_default();
            if !list.iter().any(|(c, _)| *c == category) {
                list.push((category, weight));
            }
        };
        for (category, tiers) in LEXICON {
            for (tier, words) in tiers.iter().enumerate() {
                let weight = 3.0 - tier as f64;
                for word in words.split(',') {
                    let word = trim(word);
                    if !word.is_empty() {
                        add(&word, category, weight);
                    }
                }
            }
        }
        for (phrase, category) in REDIRECTS {
            add(phrase, category, 3.0);
        }
        CategoryLexicon { terms }
    }

    /// `classify`: the categories a text belongs to, in taxonomy order, each with the terms that earned it.
    pub fn classify(&self, text: &str) -> Vec<CategoryHit> {
        let tokens = tokens(text);
        // Insertion-ordered; the key index serves lookups and the Java order serves iteration.
        let mut gram_keys: Vec<String> = Vec::new();
        let mut gram_counts: Vec<i64> = Vec::new();
        let mut gram_at: HashMap<String, usize> = HashMap::new();
        for n in 1..=3 {
            if tokens.len() < n {
                continue;
            }
            for i in 0..=tokens.len() - n {
                let gram = tokens[i..i + n].join(" ");
                match gram_at.get(&gram) {
                    Some(&at) => gram_counts[at] += 1,
                    None => {
                        gram_at.insert(gram.clone(), gram_keys.len());
                        gram_keys.push(gram);
                        gram_counts.push(1);
                    }
                }
            }
        }
        // A redirected phrase does not count for the category its words would otherwise hit.
        for (phrase, _) in REDIRECTS {
            if let Some(&at) = gram_at.get(*phrase) {
                let count = gram_counts[at];
                for w in phrase.split(' ') {
                    match gram_at.get(w) {
                        Some(&word_at) => gram_counts[word_at] -= count,
                        None => {
                            gram_at.insert(w.to_string(), gram_keys.len());
                            gram_keys.push(w.to_string());
                            gram_counts.push(-count);
                        }
                    }
                }
            }
        }
        let mut score_keys: Vec<String> = Vec::new();
        let mut scores: Vec<f64> = Vec::new();
        let mut evidence: HashMap<&'static str, Vec<String>> = HashMap::new();
        for at in java_hash_order(&gram_keys) {
            let count = gram_counts[at];
            if count <= 0 {
                continue;
            }
            let gram = &gram_keys[at];
            let Some(hits) = self.terms.get(gram) else {
                continue;
            };
            for (category, weight) in hits {
                let add = weight * (1.0 + (count as f64).ln());
                match score_keys.iter().position(|k| k == category) {
                    Some(i) => scores[i] += add,
                    None => {
                        score_keys.push((*category).to_string());
                        scores.push(0.0 + add);
                    }
                }
                let mut note = format!("{gram}:{}", format_weight(*weight));
                if count > 1 {
                    note.push_str(&format!("x{count}"));
                }
                evidence.entry(category).or_default().push(note);
            }
        }
        let Some(top) = scores.iter().copied().reduce(f64::max) else {
            return Vec::new();
        };
        // `scores.filter { }` keeps the HashMap's order; the stable sort keeps it among equal scores.
        let mut kept: Vec<(usize, f64)> = java_hash_order(&score_keys)
            .into_iter()
            .map(|i| (i, scores[i]))
            .filter(|&(_, s)| s >= CATEGORY_MIN_SCORE && s >= top / 2.0)
            .collect();
        kept.sort_by(|a, b| kt::cmp_f64(b.1, a.1));
        kept.truncate(MAX_LABELS);
        let mut hits: Vec<CategoryHit> = kept
            .into_iter()
            .map(|(i, score)| {
                let category = LEXICON
                    .iter()
                    .map(|(c, _)| *c)
                    .find(|c| *c == score_keys[i])
                    .expect("a score key is a category");
                CategoryHit {
                    category,
                    score,
                    evidence: evidence.remove(category).unwrap_or_default(),
                }
            })
            .collect();
        hits.sort_by_key(|h| category_index(h.category));
        hits
    }
}

fn format_weight(weight: f64) -> String {
    if weight == weight.floor() {
        format!("{}", weight as i64)
    } else {
        kt_double_to_string(weight)
    }
}

/// The lexicon's tokens: identifiers (`[A-Za-z][A-Za-z0-9_.-]*[A-Za-z0-9]` or one letter), each also split at case humps and `_ - .`.
fn tokens(text: &str) -> Vec<String> {
    let chars: Vec<char> = text.chars().collect();
    let in_run = |c: char| c.is_ascii_alphanumeric() || matches!(c, '_' | '.' | '-');
    let mut out = Vec::new();
    let mut i = 0;
    while i < chars.len() {
        if !chars[i].is_ascii_alphabetic() {
            i += 1;
            continue;
        }
        let mut run = i + 1;
        while run < chars.len() && in_run(chars[run]) {
            run += 1;
        }
        let end = (i + 2..=run)
            .rev()
            .find(|&e| chars[e - 1].is_ascii_alphanumeric())
            .unwrap_or(i + 1);
        let raw: String = chars[i..end].iter().collect();
        let parts = identifier_parts(&chars[i..end]);
        if parts.len() > 1 {
            out.push(raw.to_lowercase());
        }
        for part in parts {
            out.push(lemma(&part.to_lowercase()));
        }
        i = end;
    }
    out
}

/// `raw.split(IDENTIFIER_BOUNDARY).filter(String::isNotEmpty)`: a split between a lowercase letter or digit and an uppercase letter,
/// between an uppercase letter and an `Xx` that follows an uppercase letter, and at runs of `_ - .`.
fn identifier_parts(chars: &[char]) -> Vec<String> {
    let mut parts = Vec::new();
    let mut current = String::new();
    for (i, &c) in chars.iter().enumerate() {
        if matches!(c, '_' | '-' | '.') {
            if !current.is_empty() {
                parts.push(std::mem::take(&mut current));
            }
            continue;
        }
        if i > 0 {
            let prev = chars[i - 1];
            let hump = ((prev.is_ascii_lowercase() || prev.is_ascii_digit())
                && c.is_ascii_uppercase())
                || (prev.is_ascii_uppercase()
                    && c.is_ascii_uppercase()
                    && chars.get(i + 1).is_some_and(char::is_ascii_lowercase));
            if hump && !current.is_empty() {
                parts.push(std::mem::take(&mut current));
            }
        }
        current.push(c);
    }
    if !current.is_empty() {
        parts.push(current);
    }
    parts
}

/// `lemma` without WordNet: the plural rules.
fn lemma(word: &str) -> String {
    let len = len16(word);
    if len > 4 && word.ends_with("ies") {
        return format!("{}y", &word[..word.len() - 3]);
    }
    if len > 4
        && word.ends_with("es")
        && (word.ends_with("ches") || word.ends_with("shes") || word.ends_with("xes"))
    {
        return word[..word.len() - 2].to_string();
    }
    if len > 3 && word.ends_with('s') && !word.ends_with("ss") {
        return word[..word.len() - 1].to_string();
    }
    word.to_string()
}

// ---------------------------------------------------------------------------------------------
// Similarity and condensation.
// ---------------------------------------------------------------------------------------------

/// `String.trigramVector`: counts of the three-unit windows of the lowercased, whitespace-collapsed text, padded with a space each
/// side, keyed by `String.hashCode`.
fn trigram_vector(text: &str) -> HashMap<i32, f32> {
    let padded = units(&format!(" {} ", trim(&collapse_spaces(&lowercase(text)))));
    let mut counts: HashMap<i32, f32> = HashMap::new();
    if padded.len() >= 3 {
        for w in padded.windows(3) {
            let key = w
                .iter()
                .fold(0i32, |h, &u| h.wrapping_mul(31).wrapping_add(u as i32));
            *counts.entry(key).or_insert(0.0) += 1.0;
        }
    }
    counts
}

/// `cosine` over [`trigram_vector`]s. The counts are small whole numbers, so every sum is exact whatever its order.
fn cosine(left: &HashMap<i32, f32>, right: &HashMap<i32, f32>) -> f32 {
    if left.is_empty() || right.is_empty() {
        return 0.0;
    }
    let (small, large) = if left.len() <= right.len() {
        (left, right)
    } else {
        (right, left)
    };
    let mut dot = 0.0f64;
    for (key, value) in small {
        if let Some(other) = large.get(key) {
            dot += f64::from(value * other);
        }
    }
    let norm = |m: &HashMap<i32, f32>| m.values().map(|v| f64::from(v * v)).sum::<f64>().sqrt();
    let norm = norm(left) * norm(right);
    if norm == 0.0 {
        0.0
    } else {
        ((dot / norm) as f32).clamp(0.0, 1.0)
    }
}

fn tfidf_cosine(left: &[String], right: &[String], idf: &HashMap<String, f64>) -> f64 {
    if left.is_empty() || right.is_empty() {
        return 0.0;
    }
    // `groupingBy { it }.eachCount().mapValues { }`: a LinkedHashMap, so sums run in first-seen order.
    let vector = |terms: &[String]| -> Vec<(String, f64)> {
        let mut counts: Vec<(String, u32)> = Vec::new();
        for t in terms {
            match counts.iter_mut().find(|(k, _)| k == t) {
                Some(entry) => entry.1 += 1,
                None => counts.push((t.clone(), 1)),
            }
        }
        counts
            .into_iter()
            .map(|(t, c)| {
                let weight = (1.0 + f64::from(c).ln()) * idf.get(&t).copied().unwrap_or(1.0);
                (t, weight)
            })
            .collect()
    };
    let a = vector(left);
    let b = vector(right);
    let mut dot = 0.0;
    for (t, w) in &a {
        dot += w * b.iter().find(|(k, _)| k == t).map_or(0.0, |(_, v)| *v);
    }
    let mut left_sq = 0.0;
    for (_, w) in &a {
        left_sq += w * w;
    }
    let mut right_sq = 0.0;
    for (_, w) in &b {
        right_sq += w * w;
    }
    let norm = left_sq.sqrt() * right_sq.sqrt();
    if norm == 0.0 {
        0.0
    } else {
        dot / norm
    }
}

/// `MemorySimilarity.text`: 0.6 tf-idf cosine over content terms plus 0.4 character-trigram cosine.
pub fn text_similarity(left: &str, right: &str, idf: &HashMap<String, f64>) -> f32 {
    let lexical = tfidf_cosine(&salience::terms(left), &salience::terms(right), idf);
    let characters = f64::from(cosine(&trigram_vector(left), &trigram_vector(right)));
    ((0.6 * lexical + 0.4 * characters) as f32).clamp(0.0, 1.0)
}

/// `MemoryCondensation.Result`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Condensed {
    pub text: String,
    pub representative: usize,
    pub appended_from: Vec<usize>,
}

/// `MemoryCondensation.MAX_CONDENSED_CHARS`.
const MAX_CONDENSED_CHARS: usize = 1_200;

/// The members of a condensation, as the clerk reads them: a kind (`node:Context`) and a text.
#[derive(Debug, Clone, Copy)]
pub struct CondenseItem<'a> {
    pub kind: &'a str,
    pub text: &'a str,
}

/// `MemoryCondensation.condense`: the most representative member (highest summed similarity to the rest), verbatim. For sections and
/// summaries, each other member's sentences the text does not already cover (similarity 0.85 or more to a kept sentence, or a
/// word-subset of one) are appended in member order, up to a section's limit. The result must assert the same values as the base;
/// if it would not, the representative stands alone.
pub fn condense(items: &[CondenseItem<'_>]) -> Condensed {
    let texts: Vec<String> = items.iter().map(|i| i.text.to_string()).collect();
    let idf = salience::idf(&texts);
    let mut medoid = 0usize;
    let mut best = f64::NEG_INFINITY;
    for i in 0..items.len() {
        let mut sum = 0.0f64;
        for j in 0..items.len() {
            if i != j {
                sum += f64::from(text_similarity(items[i].text, items[j].text, &idf));
            }
        }
        if i == 0 || sum > best {
            best = sum;
            medoid = i;
        }
    }
    let base = items[medoid].text;
    if items[medoid].kind != "node:Context" && items[medoid].kind != "node:Summary" {
        return Condensed {
            text: base.to_string(),
            representative: medoid,
            appended_from: Vec::new(),
        };
    }
    let base_sentences = memory_sentences(base);
    let mut kept = base_sentences.clone();
    let mut appended: Vec<usize> = Vec::new();
    let mut length = len16(base);
    let cap = MAX_CONDENSED_CHARS.max(len16(base));
    for (i, item) in items.iter().enumerate() {
        if i == medoid {
            continue;
        }
        for sentence in memory_sentences(item.text) {
            let words = content_words(&sentence);
            let covered = kept.iter().any(|existing| {
                f64::from(text_similarity(existing, &sentence, &idf)) >= 0.85 || {
                    let existing_words = content_words(existing);
                    words.iter().all(|w| existing_words.contains(w))
                }
            });
            if !covered && length + len16(&sentence) < cap {
                length += len16(&sentence) + 1;
                kept.push(sentence);
                if !appended.contains(&i) {
                    appended.push(i);
                }
            }
        }
    }
    let text = if appended.is_empty() {
        base.to_string()
    } else {
        format!("{base} {}", kept[base_sentences.len()..].join(" "))
    };
    if claim_signature(&text) == claim_signature(base) {
        Condensed {
            text,
            representative: medoid,
            appended_from: appended,
        }
    } else {
        Condensed {
            text: base.to_string(),
            representative: medoid,
            appended_from: Vec::new(),
        }
    }
}

/// `condensationWouldAdjudicate`: true when the members disagree on a value (a number, a quoted string, or negation present in
/// some but not all) or any two contrast (WordNet not loaded). Choosing a representative would then choose a claim.
pub fn condensation_would_adjudicate(
    texts: &[&str],
    lexicon: Option<&dyn super::contrast::ContrastLexicon>,
) -> bool {
    let signatures: Vec<_> = texts.iter().map(|t| claim_signature(t)).collect();
    signatures
        .first()
        .is_some_and(|first| signatures.iter().any(|s| s != first))
        || super::contrast::any_contrast(texts, lexicon)
}
