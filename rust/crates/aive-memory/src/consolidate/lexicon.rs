//! `MemoryTechnicalLexicon.kt`: curated software vocabulary that WordNet either lacks or gets wrong. An entry decides the sense before WordNet
//! is consulted: `canonical` groups synonyms under one tag, `synonyms` become the tag's aliases, `broader` becomes an implied tag.
//!
//! The tables below are the Kotlin ones in source order; `tests/jvm_section_parity.rs` pins them to the Kotlin file itself.

use std::collections::HashMap;
use std::sync::LazyLock;

use super::language::Pos;

/// `TechTerm`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct TechTerm {
    pub canonical: String,
    pub pos: Pos,
    pub synonyms: Vec<String>,
    pub broader: Vec<String>,
}

fn split(value: &str) -> Vec<String> {
    value
        .split(',')
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect()
}

struct Tables {
    nouns: HashMap<String, TechTerm>,
    verbs: HashMap<String, TechTerm>,
}

static TABLES: LazyLock<Tables> = LazyLock::new(|| {
    let mut tables = Tables {
        nouns: HashMap::new(),
        verbs: HashMap::new(),
    };
    for &(is_verb, canonical, synonyms, broader) in TERMS {
        let term = TechTerm {
            canonical: canonical.to_string(),
            pos: if is_verb { Pos::Verb } else { Pos::Noun },
            synonyms: split(synonyms),
            broader: split(broader),
        };
        let map = if is_verb {
            &mut tables.verbs
        } else {
            &mut tables.nouns
        };
        // `register`: `getOrPut` for the canonical form, then for each synonym; the first registration of a lemma stays.
        map.entry(term.canonical.clone())
            .or_insert_with(|| term.clone());
        for synonym in &term.synonyms {
            map.entry(synonym.clone()).or_insert_with(|| term.clone());
        }
    }
    tables
});

/// The overlay entry for a lemma (or multi-word lemma) as `pos`, if any.
pub fn lookup(lemma: &str, pos: Pos) -> Option<&'static TechTerm> {
    match pos {
        Pos::Noun => TABLES.nouns.get(lemma),
        Pos::Verb => TABLES.verbs.get(lemma),
        _ => None,
    }
}

/// `knowsVerb`.
pub fn knows_verb(lemma: &str) -> bool {
    TABLES.verbs.contains_key(lemma)
}

static ACRONYM_MAP: LazyLock<HashMap<&'static str, &'static str>> =
    LazyLock::new(|| ACRONYMS.iter().copied().collect());
static EXTENSION_MAP: LazyLock<HashMap<&'static str, &'static str>> =
    LazyLock::new(|| EXTENSIONS.iter().copied().collect());

/// `acronyms[key]`: unambiguous expansions only.
pub fn acronym(key: &str) -> Option<&'static str> {
    ACRONYM_MAP.get(key).copied()
}

/// `extensions[key]`: a file extension's language or format.
pub fn extension(key: &str) -> Option<&'static str> {
    EXTENSION_MAP.get(key).copied()
}

/// `phrasalVerbs`.
pub fn is_phrasal_verb(phrase: &str) -> bool {
    PHRASAL_VERBS.contains(&phrase)
}

/// Every registered noun lemma, sorted, for the parity test.
pub fn noun_lemmas() -> Vec<&'static str> {
    let mut v: Vec<&str> = TABLES.nouns.keys().map(String::as_str).collect();
    v.sort_unstable();
    v
}

/// Every registered verb lemma, sorted, for the parity test.
pub fn verb_lemmas() -> Vec<&'static str> {
    let mut v: Vec<&str> = TABLES.verbs.keys().map(String::as_str).collect();
    v.sort_unstable();
    v
}

// Generated from MemoryTechnicalLexicon.kt by the transcription; the parity test pins it to the Kotlin source.
pub(crate) const ACRONYMS: &[(&str, &str)] = &[
    ("api", "application programming interface"),
    ("ci", "continuous integration"),
    ("cd", "continuous delivery"),
    ("pr", "pull request"),
    ("mr", "merge request"),
    ("ui", "user interface"),
    ("ux", "user experience"),
    ("url", "url"),
    ("http", "http"),
    ("json", "json"),
    ("sql", "sql"),
    ("db", "database"),
    ("orm", "object-relational mapping"),
    ("sdk", "software development kit"),
    ("jvm", "java virtual machine"),
    ("jdk", "java development kit"),
    ("ide", "integrated development environment"),
    ("cli", "command-line interface"),
    ("oom", "out of memory"),
    ("npe", "null pointer exception"),
    ("llm", "large language model"),
    ("gpu", "graphics processing unit"),
    ("cpu", "central processing unit"),
    ("ram", "random-access memory"),
    ("os", "operating system"),
    ("ssh", "secure shell"),
    ("tls", "transport layer security"),
    ("dns", "domain name system"),
    ("cdn", "content delivery network"),
    ("vm", "virtual machine"),
    ("e2e", "end-to-end test"),
    ("qa", "quality assurance"),
    ("tdd", "test-driven development"),
    ("wip", "work in progress"),
    ("adr", "architecture decision record"),
    ("rfc", "request for comments"),
    ("cve", "common vulnerabilities and exposures"),
    ("jwt", "json web token"),
    ("cors", "cross-origin resource sharing"),
    ("csrf", "cross-site request forgery"),
    ("xss", "cross-site scripting"),
    ("rpc", "remote procedure call"),
    ("kmp", "kotlin multiplatform"),
    ("agp", "android gradle plugin"),
    ("apk", "android package"),
    ("aab", "android app bundle"),
    ("ndk", "native development kit"),
    ("wasm", "webassembly"),
    ("dom", "document object model"),
    ("spa", "single-page application"),
    ("ssr", "server-side rendering"),
    ("pwa", "progressive web app"),
    ("lsp", "language server protocol"),
    ("ast", "abstract syntax tree"),
    ("regex", "regular expression"),
    ("repo", "repository"),
    ("env", "environment"),
    ("config", "configuration"),
    ("deps", "dependencies"),
    ("dep", "dependency"),
    ("auth", "authentication"),
    ("perf", "performance"),
    ("impl", "implementation"),
    ("lib", "library"),
    ("pkg", "package"),
    ("msg", "message"),
    ("dir", "directory"),
    ("src", "source"),
    ("ws", "websocket"),
];
pub(crate) const EXTENSIONS: &[(&str, &str)] = &[
    ("kt", "kotlin"),
    ("kts", "kotlin script"),
    ("java", "java"),
    ("scala", "scala"),
    ("groovy", "groovy"),
    ("py", "python"),
    ("ipynb", "jupyter notebook"),
    ("rb", "ruby"),
    ("go", "go"),
    ("rs", "rust"),
    ("c", "c"),
    ("h", "c header"),
    ("cc", "c++"),
    ("cpp", "c++"),
    ("hpp", "c++ header"),
    ("m", "objective-c"),
    ("swift", "swift"),
    ("cs", "c#"),
    ("fs", "f#"),
    ("js", "javascript"),
    ("mjs", "javascript"),
    ("cjs", "javascript"),
    ("jsx", "javascript"),
    ("ts", "typescript"),
    ("tsx", "typescript"),
    ("vue", "vue"),
    ("svelte", "svelte"),
    ("php", "php"),
    ("dart", "dart"),
    ("lua", "lua"),
    ("r", "r"),
    ("jl", "julia"),
    ("sh", "shell script"),
    ("bash", "shell script"),
    ("zsh", "shell script"),
    ("ps1", "powershell"),
    ("sql", "sql"),
    ("sq", "sqldelight"),
    ("html", "html"),
    ("htm", "html"),
    ("css", "css"),
    ("scss", "scss"),
    ("md", "markdown"),
    ("mdx", "markdown"),
    ("rst", "restructuredtext"),
    ("txt", "text"),
    ("json", "json"),
    ("jsonc", "json"),
    ("jsonl", "json lines"),
    ("yaml", "yaml"),
    ("yml", "yaml"),
    ("toml", "toml"),
    ("xml", "xml"),
    ("gradle", "gradle"),
    ("properties", "properties file"),
    ("proto", "protocol buffers"),
    ("graphql", "graphql"),
    ("dockerfile", "dockerfile"),
    ("tf", "terraform"),
    ("gz", "gzip archive"),
    ("zip", "zip archive"),
    ("jar", "jar"),
    ("aar", "android archive"),
    ("apk", "android package"),
    ("onnx", "onnx model"),
    ("png", "image"),
    ("jpg", "image"),
    ("svg", "svg"),
    ("wasm", "webassembly"),
];
pub(crate) const PHRASAL_VERBS: &[&str] = &[
    "spin up",
    "spin down",
    "tear down",
    "roll out",
    "wire up",
    "hook up",
    "opt in",
    "opt out",
    "fall back",
    "factor out",
    "scale up",
    "scale out",
    "scale down",
    "sync up",
    "boot up",
    "start up",
    "log in",
    "log out",
    "sign in",
    "sign out",
    "sign up",
    "back up",
    "clean up",
    "bump up",
    "plug in",
    "check in",
    "pull in",
    "merge in",
    "stub out",
    "mock out",
    "comment out",
    "gate on",
    "fan out",
];
/// `(is_verb, canonical, synonyms, broader)`, in the Kotlin `init` order: the first registration of a lemma wins.
pub(crate) const TERMS: &[(bool, &str, &str, &str)] = &[
    (false, "commit", "changeset", "change set"),
    (false, "branch", "", "source control"),
    (
        false,
        "pull request",
        "merge request, pr, mr",
        "code review",
    ),
    (false, "repository", "repo", "source control"),
    (false, "merge conflict", "", "source control"),
    (false, "rebase", "", "source control"),
    (false, "diff", "patch", "change"),
    (false, "tag", "", "source control"),
    (true, "commit", "", "record"),
    (true, "push", "", "upload"),
    (true, "pull", "fetch", "download"),
    (true, "merge", "", "combine"),
    (true, "rebase", "", "rewrite history"),
    (true, "cherry-pick", "", "copy"),
    (true, "checkout", "check out, switch", "select"),
    (true, "revert", "roll back", "undo"),
    (true, "squash", "", "combine"),
    (true, "stash", "", "store"),
    (true, "clone", "", "copy"),
    (true, "fork", "", "copy"),
    (false, "bug", "defect, fault, glitch", "software defect"),
    (false, "crash", "", "failure"),
    (false, "regression", "", "software defect"),
    (false, "exception", "", "error"),
    (false, "error", "", "failure"),
    (
        false,
        "stack trace",
        "stacktrace, traceback, backtrace",
        "diagnostic",
    ),
    (false, "flake", "flaky test", "test failure"),
    (false, "timeout", "", "failure"),
    (false, "memory leak", "leak", "software defect"),
    (false, "race condition", "race", "software defect"),
    (false, "deadlock", "", "software defect"),
    (true, "crash", "", "fail"),
    (true, "fail", "", "break"),
    (true, "break", "", "fail"),
    (true, "fix", "repair, patch, resolve", "change"),
    (true, "debug", "troubleshoot", "investigate"),
    (true, "reproduce", "repro", "investigate"),
    (true, "hang", "freeze, stall", "fail"),
    (true, "leak", "", "fail"),
    (true, "throw", "raise", "signal"),
    (false, "build", "", "software process"),
    (false, "compiler", "", "build tool"),
    (false, "gradle", "", "build tool"),
    (false, "maven", "", "build tool"),
    (false, "webpack", "", "build tool"),
    (false, "vite", "", "build tool"),
    (false, "cargo", "", "build tool"),
    (false, "test", "unit test, test case", "verification"),
    (false, "test suite", "suite", "verification"),
    (false, "assertion", "assert", "test"),
    (false, "junit", "", "test framework"),
    (false, "pytest", "", "test framework"),
    (false, "jest", "", "test framework"),
    (false, "vitest", "", "test framework"),
    (false, "espresso", "", "test framework"),
    (false, "coverage", "code coverage, test coverage", "metric"),
    (false, "lint", "linter", "static analysis"),
    (false, "benchmark", "", "measurement"),
    (true, "build", "compile, assemble", "create"),
    (true, "compile", "build", "translate"),
    (true, "test", "verify, check", "examine"),
    (true, "lint", "", "check"),
    (true, "benchmark", "measure, profile", "measure"),
    (true, "profile", "", "measure"),
    (true, "mock", "stub, fake", "simulate"),
    (false, "pipeline", "workflow", "automation"),
    (false, "workflow", "", "automation"),
    (false, "continuous integration", "ci", "automation"),
    (
        false,
        "continuous delivery",
        "cd, continuous deployment",
        "automation",
    ),
    (false, "github actions", "actions", "continuous integration"),
    (
        false,
        "check run",
        "check, status check",
        "continuous integration",
    ),
    (false, "artifact", "build artifact", "output"),
    (false, "release", "", "software version"),
    (false, "deployment", "deploy", "release"),
    (false, "rollout", "", "deployment"),
    (false, "environment", "env", "configuration"),
    (false, "staging", "", "environment"),
    (false, "production", "prod", "environment"),
    (true, "deploy", "ship, roll out", "release"),
    (true, "release", "publish, ship", "distribute"),
    (true, "publish", "", "distribute"),
    (true, "rerun", "retry, re-run", "run"),
    (true, "trigger", "", "start"),
    (false, "function", "method, routine", "code element"),
    (false, "class", "", "type"),
    (false, "interface", "", "type"),
    (false, "module", "", "code unit"),
    (false, "package", "", "code unit"),
    (false, "library", "lib", "dependency"),
    (false, "dependency", "dep", "component"),
    (false, "framework", "", "library"),
    (false, "plugin", "plug-in, extension, add-on", "component"),
    (false, "endpoint", "route", "api"),
    (
        false,
        "api",
        "application programming interface",
        "interface",
    ),
    (false, "schema", "", "structure"),
    (false, "migration", "schema migration", "change"),
    (false, "query", "", "request"),
    (false, "database", "db, datastore, data store", "storage"),
    (false, "cache", "", "storage"),
    (false, "index", "", "data structure"),
    (false, "table", "", "data structure"),
    (false, "field", "property, attribute", "data element"),
    (false, "variable", "var", "code element"),
    (false, "parameter", "param, argument, arg", "input"),
    (false, "config", "configuration, settings", "setup"),
    (false, "flag", "feature flag, toggle", "configuration"),
    (false, "token", "access token", "credential"),
    (false, "secret", "api key, credential", "credential"),
    (false, "key", "signing key", "credential"),
    (false, "certificate", "cert", "credential"),
    (false, "permission", "scope, grant", "access control"),
    (false, "thread", "", "concurrency"),
    (false, "coroutine", "", "concurrency"),
    (false, "process", "", "program"),
    (false, "request", "", "message"),
    (false, "response", "reply", "message"),
    (false, "payload", "body", "data"),
    (false, "log", "logs, logging", "record"),
    (false, "screen", "view, page", "user interface"),
    (false, "component", "widget", "user interface"),
    (false, "layout", "", "user interface"),
    (false, "model", "", "machine learning"),
    (false, "adapter", "lora adapter", "model"),
    (false, "prompt", "", "input"),
    (false, "agent", "", "program"),
    (false, "issue", "ticket", "work item"),
    (false, "todo", "", "work item"),
    (true, "refactor", "restructure", "change"),
    (true, "rename", "", "change"),
    (true, "implement", "", "create"),
    (true, "add", "introduce", "change"),
    (true, "remove", "delete, drop", "change"),
    (true, "delete", "remove, erase", "change"),
    (true, "update", "change, modify", "change"),
    (true, "upgrade", "bump", "update"),
    (true, "downgrade", "", "update"),
    (true, "migrate", "port", "move"),
    (true, "configure", "set up, setup", "set"),
    (true, "install", "", "set up"),
    (true, "uninstall", "", "remove"),
    (true, "enable", "turn on, switch on", "change"),
    (true, "disable", "turn off, switch off", "change"),
    (true, "parse", "", "analyze"),
    (true, "serialize", "encode, marshal", "convert"),
    (true, "deserialize", "decode, unmarshal", "convert"),
    (true, "cache", "", "store"),
    (true, "persist", "save, store", "store"),
    (true, "fetch", "retrieve, download", "get"),
    (true, "load", "", "read"),
    (true, "query", "", "request"),
    (true, "validate", "check, verify", "check"),
    (true, "authenticate", "log in, sign in", "verify"),
    (true, "authorize", "", "permit"),
    (true, "sign", "", "authenticate"),
    (true, "encrypt", "", "encode"),
    (true, "decrypt", "", "decode"),
    (true, "log", "", "record"),
    (true, "render", "draw", "display"),
    (true, "inline", "", "refactor"),
    (true, "extract", "", "refactor"),
    (true, "train", "", "teach"),
    (true, "quantize", "", "compress"),
    (true, "export", "", "convert"),
    (true, "import", "", "load"),
    (true, "run", "execute", "operate"),
    (true, "execute", "run", "operate"),
    (true, "spawn", "launch, start", "start"),
    (true, "kill", "terminate, stop", "stop"),
    (true, "restart", "reboot", "start"),
    (true, "review", "", "examine"),
    (true, "approve", "", "accept"),
    (true, "reject", "decline", "refuse"),
    (true, "document", "", "write"),
    (true, "investigate", "", "examine"),
    (true, "dedupe", "deduplicate", "remove"),
];
