//! `MemoryCodeSemantics.kt`: cheap deterministic candidates for the noun and verb clerks: backtick spans, declarations, calls, paths, URLs,
//! HTTP verbs, shell actions, code-like identifiers and a bounded action vocabulary. They are hints, not classifications; the same token may
//! be both an entity and an action signal.
//!
//! The patterns are the Kotlin ones with `java.util.regex` classes written out (ASCII `\s \w \b`, `IGNORE_CASE` is Unicode-aware).

use std::collections::HashSet;
use std::sync::LazyLock;

use indexmap::IndexSet;
use regex::Regex;

use super::lexical::is_content_word;
use super::sentences::{WB, WS};
use crate::text::{char_count, is_blank, trim};

/// `MemoryCodeSemanticHints`.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Hints {
    pub noun_candidates: Vec<String>,
    pub verb_candidates: Vec<String>,
}

fn re(pattern: String) -> Regex {
    Regex::new(&pattern).expect("the code-semantics pattern compiles")
}

const ACTION_WORDS: &str = "create|creates|created|creating|read|reads|reading|write|writes|wrote|writing|update|updates|updated|updating|delete|deletes|deleted|deleting|remove|removes|removed|fetch|fetches|fetched|fetching|get|gets|getting|parse|parses|parsed|parsing|validate|validates|validated|validating|serialize|serializes|serialized|serializing|deserialize|deserializes|deserialized|deserializing|encode|encodes|encoded|decode|decodes|decoded|merge|merges|merged|merging|compile|compiles|compiled|compiling|build|builds|building|assemble|assembles|test|tests|tested|testing|verify|verifies|verified|verifying|deploy|deploys|deployed|deploying|release|releases|released|commit|commits|committed|committing|map|maps|mapped|mapping|filter|filters|filtered|filtering|sort|sorts|sorted|sorting|load|loads|loaded|loading|save|saves|saved|saving|persist|persists|persisted|send|sends|sent|receive|receives|received";

static BACKTICK: LazyLock<Regex> = LazyLock::new(|| re(r"`([^`\n]{1,160})`".into()));
static DECLARATION: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){WB}(class|interface|object|enum|data[{WS}]+class|fun|val|var|def|function|struct|type|const|let)[{WS}]+([A-Za-z_$][A-Za-z0-9_$]*)"
    ))
});
static CALL: LazyLock<Regex> =
    LazyLock::new(|| re(format!(r"{WB}([A-Za-z_$][A-Za-z0-9_$.]*)[{WS}]*\(")));
static PATH: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?:^|[{WS}])([A-Za-z0-9_.-]+/)+(?:[A-Za-z0-9_.-]+)"
    ))
});
static URL: LazyLock<Regex> = LazyLock::new(|| re(format!(r#"https?://[^{WS})'"]+"#)));
static HTTP: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"{WB}(GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)[{WS}]+(/[^{WS}]*|https?://[^{WS}]+)"
    ))
});
static SHELL_ACTION: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"(?i){WB}(git[{WS}]+(?:add|commit|merge|rebase|checkout|switch|push|pull|fetch)|gradle|gradlew|mvn|npm|pnpm|yarn|cargo|pytest|test|build|deploy|release|compile|assemble){WB}"
    ))
});
static IDENTIFIER: LazyLock<Regex> = LazyLock::new(|| {
    re(format!(
        r"{WB}[A-Za-z_$][A-Za-z0-9_$]*(?:\.[A-Za-z_$][A-Za-z0-9_$]*)*{WB}"
    ))
});
static ACTION_WORD: LazyLock<Regex> =
    LazyLock::new(|| re(format!(r"(?i){WB}({ACTION_WORDS}){WB}")));
static CAMEL_BOUNDARY: LazyLock<Regex> = LazyLock::new(|| re("([a-z0-9])([A-Z])".into()));
static CODE_WHITESPACE: LazyLock<Regex> = LazyLock::new(|| re(format!("[{WS}]+")));
static ACTION_TERMS: LazyLock<HashSet<String>> =
    LazyLock::new(|| ACTION_WORDS.split('|').map(str::to_lowercase).collect());

const CONTROL_WORDS: &[&str] = &[
    "if", "for", "while", "when", "switch", "catch", "return", "super", "this",
];

/// The plain form of an action word: the same verb, never another one that means much the same.
pub fn normalize_action(value: &str) -> String {
    let lower = value.to_lowercase();
    match lower.as_str() {
        "creates" | "created" | "creating" => "create",
        "reads" | "reading" => "read",
        "writes" | "wrote" | "writing" => "write",
        "updates" | "updated" | "updating" => "update",
        "deletes" | "deleted" | "deleting" => "delete",
        "removes" | "removed" => "remove",
        "fetches" | "fetched" | "fetching" => "fetch",
        "gets" | "getting" => "get",
        "parses" | "parsed" | "parsing" => "parse",
        "validates" | "validated" | "validating" => "validate",
        "serializes" | "serialized" | "serializing" => "serialize",
        "encodes" | "encoded" => "encode",
        "deserializes" | "deserialized" | "deserializing" => "deserialize",
        "decodes" | "decoded" => "decode",
        "merges" | "merged" | "merging" => "merge",
        "compiles" | "compiled" | "compiling" => "compile",
        "builds" | "building" => "build",
        "assembles" => "assemble",
        "tests" | "tested" | "testing" => "test",
        "verifies" | "verified" | "verifying" => "verify",
        "deploys" | "deployed" | "deploying" => "deploy",
        "releases" | "released" => "release",
        "commits" | "committed" | "committing" => "commit",
        "maps" | "mapped" | "mapping" => "map",
        "filters" | "filtered" | "filtering" => "filter",
        "sorts" | "sorted" | "sorting" => "sort",
        "loads" | "loaded" | "loading" => "load",
        "saves" | "saved" | "saving" => "save",
        "persists" | "persisted" => "persist",
        "sends" | "sent" => "send",
        "receives" | "received" => "receive",
        _ => return lower,
    }
    .to_string()
}

fn identifier_terms(identifier: &str) -> Vec<String> {
    let expanded = identifier.replace(['.', '/', '-', '_'], " ");
    let expanded = CAMEL_BOUNDARY
        .replace_all(&expanded, "${1} ${2}")
        .to_lowercase();
    let mut out = Vec::new();
    let mut from = 0;
    let mut push = |piece: &str| {
        let t = trim(piece);
        if char_count(t) > 1 {
            out.push(t.to_string());
        }
    };
    for m in CODE_WHITESPACE.find_iter(&expanded) {
        push(&expanded[from..m.start()]);
        from = m.end();
    }
    push(&expanded[from..]);
    out
}

/// A capital makes a name of a word, but not of a function word that starts a sentence ("We").
fn looks_code_like(value: &str) -> bool {
    (value.contains(char::is_uppercase) && is_content_word(value))
        || value.contains('_')
        || value.contains('.')
        || value.ends_with("Id")
        || value.ends_with("DTO")
}

fn add_terms(identifier: &str, verbs: &mut IndexSet<String>) {
    for term in identifier_terms(identifier) {
        if ACTION_TERMS.contains(&term) {
            verbs.insert(normalize_action(&term));
        }
    }
}

/// `extractCodeSemanticHints`.
pub fn extract_code_semantic_hints(text: &str) -> Hints {
    if is_blank(text) {
        return Hints::default();
    }
    let mut nouns: IndexSet<String> = IndexSet::new();
    let mut verbs: IndexSet<String> = IndexSet::new();
    let add = |set: &mut IndexSet<String>, value: &str| {
        let t = trim(value);
        if !t.is_empty() {
            set.insert(t.to_string());
        }
    };
    for m in BACKTICK.captures_iter(text) {
        add(&mut nouns, &m[1]);
    }
    for m in DECLARATION.captures_iter(text) {
        add(&mut nouns, &m[2]);
    }
    for m in CALL.captures_iter(text) {
        let callable = trim(&m[1]);
        if callable.is_empty() || CONTROL_WORDS.contains(&callable) {
            continue;
        }
        nouns.insert(callable.to_string());
        add_terms(callable, &mut verbs);
    }
    for m in PATH.find_iter(text) {
        add(&mut nouns, m.as_str());
    }
    for m in URL.find_iter(text) {
        nouns.insert(m.as_str().to_string());
    }
    for m in HTTP.captures_iter(text) {
        verbs.insert(m[1].to_lowercase());
        add(&mut nouns, &m[2]);
    }
    for m in SHELL_ACTION.captures_iter(text) {
        let action = normalize_action(&m[1]);
        if !action.is_empty() {
            verbs.insert(action);
        }
    }
    for m in IDENTIFIER.find_iter(text) {
        let identifier = m.as_str();
        if !looks_code_like(identifier) {
            continue;
        }
        nouns.insert(identifier.to_string());
        add_terms(identifier, &mut verbs);
    }
    for m in ACTION_WORD.find_iter(&text.to_lowercase()) {
        let action = normalize_action(m.as_str());
        if !action.is_empty() {
            verbs.insert(action);
        }
    }
    let keep = |set: IndexSet<String>| -> Vec<String> {
        set.into_iter().filter(|s| !is_blank(s)).collect()
    };
    Hints {
        noun_candidates: keep(nouns),
        verb_candidates: keep(verbs),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn it_reads_calls_paths_and_shell_actions() {
        let hints = extract_code_semantic_hints(
            "Run `gradlew test` then call fooBar.createUser() in src/main/Foo.kt; GET /api/items.",
        );
        assert!(hints.noun_candidates.contains(&"gradlew test".to_string()));
        assert!(hints
            .noun_candidates
            .contains(&"fooBar.createUser".to_string()));
        assert!(hints.verb_candidates.contains(&"create".to_string()));
        assert!(hints.verb_candidates.contains(&"get".to_string()));
        assert!(hints.noun_candidates.contains(&"/api/items.".to_string()));
        let prose = extract_code_semantic_hints("We get the report and put it away");
        assert!(prose.noun_candidates.is_empty(), "{prose:?}");
    }

    #[test]
    fn an_action_keeps_its_own_verb() {
        for (word, verb) in [
            ("saved", "save"),
            ("persisted", "persist"),
            ("removed", "remove"),
            ("gets", "get"),
            ("verified", "verify"),
            ("encoded", "encode"),
            ("compiled", "compile"),
            ("releases", "release"),
        ] {
            assert_eq!(normalize_action(word), verb);
            assert_eq!(normalize_action(verb), verb);
        }
    }
}
