//! The programmatic associator (`MemoryProgrammaticAssociations.kt`): `AssociatedWith` edges that bookkeeping alone proves (an exact cue or
//! identifier, shared provenance, a shared run, session or definition, time adjacency, temporal buckets, a shared category, and the support a
//! condensed memory inherits from its sources).
//!
//! Kotlin regroups the whole bank on every revision change. This port keeps a [`ProgrammaticIndex`]: one light record per active memory (its
//! cue key, identifiers, sections, categories and episodes, never its text) grouped by key, one anchor per episode kept as memories come
//! and go, and the episodes' own scope keys and times. [`ProgrammaticIndex::candidates`] reads only the groups the `focus` memories belong
//! to; the rules over episodes (adjacency, events, the temporal rollup) read the episode table, which holds ids, scopes and times and no
//! memory. A [`Bounds`] caps the edges one memory takes. With every memory in focus and no bound the result is exactly Kotlin's
//! `programmaticAssociationCandidates`; with a focus it is exactly Kotlin's edges that touch a focus memory.

use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};

use fancy_regex::Regex;
use std::sync::LazyLock;

use super::kt::{cmp_f32, cmp_utf16, is_blank, java_f32_string, take, trim};
use super::lexical_assoc::Bounds;
use super::model::{Edge, Node, NodeKind, Relation};
use super::sentences::{WB, WS};
use super::strength::{
    accumulate_association_evidence, accumulate_association_strength, is_associative_evidence,
};
use super::synthesis::memory_semantic_key as normalized_key;
use super::temporal::{self, Level};

const EDGE_GROUP: &str = "group";
const CATEGORY_WEIGHT: f32 = 0.52;
const CATEGORY_STOP_MIN: usize = 50;
const CATEGORY_STOP_SHARE: f64 = 0.25;
const ADJACENCY_HALF_LIFE_MILLIS: f64 = 6.0 * 60.0 * 60.0 * 1000.0;
const ADJACENCY_FLOOR: f32 = 0.25;
const EVENT_GAP_MILLIS: i64 = 30 * 60 * 1000;
const EVENT_WEIGHT: f32 = 0.86;

/// The fields of `MemoryEpisode` the rules read.
#[derive(Debug, Clone, PartialEq)]
pub struct EpisodeScope {
    pub id: String,
    pub source_session_id: String,
    pub project_id: Option<String>,
    pub workflow_run_id: Option<String>,
    pub workflow_definition_id: Option<String>,
    pub task_run_id: Option<String>,
    pub task_definition_id: Option<String>,
    pub role_id: Option<String>,
    pub created_at: i64,
    pub occurred_at: Option<i64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum IdentifierScope {
    Global,
    Project,
}

/// One active memory as the index keeps it: derived from its text once, the text dropped.
#[derive(Debug, Clone, PartialEq)]
pub struct Rec {
    pub id: String,
    kind: NodeKind,
    created_at: i64,
    salience: f32,
    episodes: Vec<String>,
    sections: Vec<String>,
    /// `normalizedMemoryKey` of a tag or category memory.
    cue: Option<String>,
    identifiers: Vec<(IdentifierScope, String)>,
    categories: Vec<String>,
}

pub fn rec_of(node: &Node) -> Rec {
    let tagged = matches!(
        node.kind,
        NodeKind::NounTag | NodeKind::VerbTag | NodeKind::Category
    );
    Rec {
        id: node.id.clone(),
        kind: node.kind,
        created_at: node.created_at,
        salience: node.salience,
        episodes: node.source_episode_ids.clone(),
        sections: node.source_section_ids.clone(),
        cue: tagged.then(|| normalized_key(&node.text)),
        identifiers: exact_identifiers(&node.text),
        categories: categories_of(&node.text),
    }
}

// ----------------------------------------------------------------------------------------------------------------------- text rules

static URL: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(&format!(r"(?i)https?://[^{WS})\]}}>,]+")).unwrap());
static COMMIT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(&format!(r"{WB}[0-9a-fA-F]{{7,40}}{WB}")).unwrap());
static REVIEW: LazyLock<Regex> = LazyLock::new(|| Regex::new(&format!(r"#[0-9]+{WB}")).unwrap());
static PATH: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+").unwrap());
static CODE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"`([^`\n]{2,120})`").unwrap());
static ERROR: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(&format!(
        r"{WB}[A-Za-z_][A-Za-z0-9_.]*(?:Exception|Error){WB}"
    ))
    .unwrap()
});
static TASK: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(&format!(r"(?:^|[{WS}])(:[A-Za-z0-9_.:-]+)")).unwrap());

fn matches_of<'a>(re: &Regex, text: &'a str) -> Vec<&'a str> {
    re.find_iter(text)
        .filter_map(|m| m.ok())
        .map(|m| m.as_str())
        .collect()
}

/// `String.exactMemoryIdentifiers`: a linked set, in the order the seven rules find them.
fn exact_identifiers(text: &str) -> Vec<(IdentifierScope, String)> {
    let mut out: Vec<(IdentifierScope, String)> = Vec::new();
    let mut put = |scope: IdentifierScope, value: String| {
        if !out.iter().any(|(s, v)| *s == scope && *v == value) {
            out.push((scope, value));
        }
    };
    for m in matches_of(&URL, text) {
        put(
            IdentifierScope::Global,
            format!("url:{}", m.trim_end_matches(['.', ',', ';'])),
        );
    }
    for m in matches_of(&COMMIT, text) {
        put(
            IdentifierScope::Global,
            format!("commit:{}", m.to_lowercase()),
        );
    }
    for m in matches_of(&REVIEW, text) {
        put(IdentifierScope::Project, format!("review:{m}"));
    }
    for m in matches_of(&PATH, text) {
        if m.contains('/') && m.encode_utf16().count() >= 5 {
            put(IdentifierScope::Project, format!("path:{m}"));
        }
    }
    for caps in CODE.captures_iter(text).filter_map(|c| c.ok()) {
        if let Some(g) = caps.get(1) {
            let value = trim(g.as_str());
            if !value.is_empty() {
                put(IdentifierScope::Project, format!("code:{value}"));
            }
        }
    }
    for m in matches_of(&ERROR, text) {
        put(IdentifierScope::Global, format!("error:{m}"));
    }
    for caps in TASK.captures_iter(text).filter_map(|c| c.ok()) {
        if let Some(g) = caps.get(1) {
            put(IdentifierScope::Project, format!("task:{}", g.as_str()));
        }
    }
    out
}

/// `MEMORY_CATEGORY_TAXONOMY`, in display order.
const TAXONOMY: &[(&str, &str)] = &[
    (
        "build",
        r"(build|builds|built|gradle|compile[A-Za-z0-9_]*|assemble[A-Za-z0-9_]*|cargo|webpack|vite|maven)",
    ),
    (
        "testing",
        r"(tests?|tested|testing|assert[A-Za-z0-9_]*|junit|pytest|spec|verif[A-Za-z0-9_]+)",
    ),
    (
        "source control",
        r"(git|commits?|merge[A-Za-z0-9_]*|rebase[A-Za-z0-9_]*|branch[A-Za-z0-9_]*|pull request|pr|push[A-Za-z0-9_]*)",
    ),
    (
        "ci",
        r"(ci|workflows?|github actions|pipelines?|check runs?)",
    ),
    (
        "dependencies",
        r"(dependenc[A-Za-z0-9_]+|upgrade[A-Za-z0-9_]*|bump[A-Za-z0-9_]*|packages?|versions?)",
    ),
    (
        "ui",
        r"(ui|screens?|compose|layouts?|buttons?|views?|css|html|theme[A-Za-z0-9_]*)",
    ),
    (
        "api",
        r"(api|apis|endpoints?|http|requests?|responses?|rest|graphql)",
    ),
    (
        "data",
        r"(database|sql[A-Za-z0-9_]*|postgres[A-Za-z0-9_]*|schema[A-Za-z0-9_]*|migrat[A-Za-z0-9_]+|persist[A-Za-z0-9_]*|serializ[A-Za-z0-9_]+|json)",
    ),
    (
        "security",
        r"(security|auth[A-Za-z0-9_]*|tokens?|secrets?|keys?|permissions?|credentials?|encrypt[A-Za-z0-9_]*|sign[A-Za-z0-9_]*)",
    ),
    (
        "performance",
        r"(performance|latency|slow[A-Za-z0-9_]*|optimi[sz][A-Za-z0-9_]*|cach[A-Za-z0-9_]+|speed)",
    ),
    (
        "configuration",
        r"(config[A-Za-z0-9_]*|settings?|env|environment|flags?|propert[A-Za-z0-9_]+)",
    ),
    (
        "deployment",
        r"(deploy[A-Za-z0-9_]*|releas[A-Za-z0-9_]+|publish[A-Za-z0-9_]*|ship[A-Za-z0-9_]*)",
    ),
    ("documentation", r"(docs?|documentation|readme|markdown)"),
    (
        "models",
        r"(models?|onnx|lora|quantiz[A-Za-z0-9_]+|inference|embedding[A-Za-z0-9_]*|llm[A-Za-z0-9_]*)",
    ),
    (
        "errors",
        r"(errors?|exceptions?|crash[A-Za-z0-9_]*|fail[A-Za-z0-9_]*|bugs?|fix[A-Za-z0-9_]*)",
    ),
];

static TAXONOMY_RE: LazyLock<Vec<(&'static str, Regex)>> = LazyLock::new(|| {
    TAXONOMY
        .iter()
        .map(|(c, p)| (*c, Regex::new(&format!("(?i){WB}{p}{WB}")).unwrap()))
        .collect()
});

/// `memoryCategoriesOf`.
pub fn categories_of(text: &str) -> Vec<String> {
    TAXONOMY_RE
        .iter()
        .filter(|(_, re)| re.is_match(text).unwrap_or(false))
        .map(|(c, _)| c.to_string())
        .collect()
}

// ----------------------------------------------------------------------------------------------------------------------- the index

/// A memory id ordered by UTF-16 code units, as Kotlin orders `String`s.
#[derive(Debug, Clone, PartialEq, Eq)]
struct Utf16Id(String);

impl PartialOrd for Utf16Id {
    fn partial_cmp(&self, other: &Self) -> Option<std::cmp::Ordering> {
        Some(self.cmp(other))
    }
}
impl Ord for Utf16Id {
    fn cmp(&self, other: &Self) -> std::cmp::Ordering {
        cmp_utf16(&self.0, &other.0)
    }
}

/// The active memories and the episodes, grouped for the rules.
#[derive(Debug, Default, Clone)]
pub struct ProgrammaticIndex {
    recs: HashMap<String, Rec>,
    /// `"cue|key"`, `"ident|key"`, `"sec|id"`, `"cat|name"` -> member ids.
    groups: HashMap<String, Vec<String>>,
    by_episode: HashMap<String, Vec<String>>,
    /// The anchor memory of each episode that has an active memory.
    anchors: HashMap<String, String>,
    episodes: BTreeMap<Utf16Id, EpisodeScope>,
}

fn kind_rank(kind: NodeKind) -> u8 {
    match kind {
        NodeKind::Category => 0,
        NodeKind::Summary => 1,
        NodeKind::Phrase => 2,
        NodeKind::NounTag | NodeKind::VerbTag => 3,
        NodeKind::Context => 4,
        NodeKind::Frame
        | NodeKind::Variant
        | NodeKind::Deliberation
        | NodeKind::Outline
        | NodeKind::PairSummary => 5,
    }
}

impl ProgrammaticIndex {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn active_count(&self) -> usize {
        self.recs.len()
    }

    /// Adds an episode (its scope keys and times).
    pub fn add_episode(&mut self, episode: EpisodeScope) {
        self.episodes.insert(Utf16Id(episode.id.clone()), episode);
    }

    fn project_namespace(&self, rec: &Rec) -> Option<String> {
        let mut seen: Vec<&String> = Vec::new();
        for e in &rec.episodes {
            if let Some(p) = self
                .episodes
                .get(&Utf16Id(e.clone()))
                .and_then(|e| e.project_id.as_ref())
            {
                if !seen.contains(&p) {
                    seen.push(p);
                }
            }
        }
        (seen.len() == 1).then(|| seen[0].clone())
    }

    fn group_keys(&self, rec: &Rec) -> Vec<String> {
        let mut keys = Vec::new();
        if let Some(cue) = &rec.cue {
            keys.push(format!("cue|{}:{cue}", node_kind_name(rec.kind)));
        }
        let namespace = self.project_namespace(rec);
        for (scope, value) in &rec.identifiers {
            let key = match scope {
                IdentifierScope::Global => Some(format!("global:{value}")),
                IdentifierScope::Project => {
                    namespace.as_ref().map(|ns| format!("project:{ns}:{value}"))
                }
            };
            if let Some(key) = key {
                keys.push(format!("ident|{key}"));
            }
        }
        for s in &rec.sections {
            keys.push(format!("sec|{s}"));
        }
        for c in &rec.categories {
            keys.push(format!("cat|{c}"));
        }
        let mut seen = BTreeSet::new();
        keys.retain(|k| seen.insert(k.clone()));
        keys
    }

    fn recompute_anchor(&mut self, episode: &str) {
        let best = self.by_episode.get(episode).and_then(|ids| {
            ids.iter()
                .filter_map(|id| self.recs.get(id))
                .min_by(|a, b| {
                    kind_rank(a.kind)
                        .cmp(&kind_rank(b.kind))
                        .then_with(|| cmp_f32(b.salience, a.salience))
                        .then_with(|| b.created_at.cmp(&a.created_at))
                        .then_with(|| cmp_utf16(&a.id, &b.id))
                })
        });
        match best.map(|r| r.id.clone()) {
            Some(id) => {
                self.anchors.insert(episode.to_string(), id);
            }
            None => {
                self.anchors.remove(episode);
            }
        }
    }

    /// Adds (or replaces) an active memory. Episodes it cites should be added first (a project namespace is read from them).
    pub fn insert(&mut self, rec: Rec) {
        self.retire(&rec.id);
        for key in self.group_keys(&rec) {
            self.groups.entry(key).or_default().push(rec.id.clone());
        }
        for e in &rec.episodes {
            self.by_episode
                .entry(e.clone())
                .or_default()
                .push(rec.id.clone());
        }
        let episodes = rec.episodes.clone();
        self.recs.insert(rec.id.clone(), rec);
        for e in episodes {
            self.recompute_anchor(&e);
        }
    }

    /// Drops a memory (it was superseded).
    pub fn retire(&mut self, id: &str) {
        let Some(old) = self.recs.remove(id) else {
            return;
        };
        for key in self.group_keys(&old) {
            if let Some(members) = self.groups.get_mut(&key) {
                members.retain(|m| m != id);
                if members.is_empty() {
                    self.groups.remove(&key);
                }
            }
        }
        for e in &old.episodes {
            if let Some(ids) = self.by_episode.get_mut(e) {
                ids.retain(|m| m != id);
                if ids.is_empty() {
                    self.by_episode.remove(e);
                }
            }
            self.recompute_anchor(e);
        }
    }

    fn sorted_members(&self, key: &str) -> Vec<&Rec> {
        let mut members: Vec<&Rec> = self
            .groups
            .get(key)
            .map(|ids| ids.iter().filter_map(|id| self.recs.get(id)).collect())
            .unwrap_or_default();
        members.sort_by(|a, b| {
            a.created_at
                .cmp(&b.created_at)
                .then_with(|| cmp_utf16(&a.id, &b.id))
        });
        members
    }
}

fn node_kind_name(kind: NodeKind) -> &'static str {
    kind.name()
}

// ----------------------------------------------------------------------------------------------------------------------- the pass

struct Collector<'a> {
    existing: &'a HashSet<String>,
    focus: &'a HashSet<String>,
    now: i64,
    bounds: Bounds,
    out: Vec<Edge>,
    ids: HashSet<String>,
    taken: HashMap<String, usize>,
}

impl Collector<'_> {
    #[allow(clippy::too_many_arguments)]
    fn add(
        &mut self,
        left: Option<&str>,
        right: Option<&str>,
        basis: &str,
        weight: f32,
        detail: Option<&str>,
        evidence_key: Option<&str>,
        extra: &[(&str, String)],
    ) {
        let (Some(left), Some(right)) = (left, right) else {
            return;
        };
        if left == right || self.out.len() >= self.bounds.limit {
            return;
        }
        if !self.focus.contains(left) && !self.focus.contains(right) {
            return;
        }
        let (first, second) = if cmp_utf16(left, right).is_le() {
            (left, right)
        } else {
            (right, left)
        };
        let evidence = evidence_key
            .map(|k| format!(":evidence:{k}"))
            .unwrap_or_default();
        let latest = extra
            .iter()
            .any(|(k, v)| *k == "evidencePolicy" && v == "latest");
        let version = if latest {
            format!(":version:{}", weight.to_bits() as i32)
        } else {
            String::new()
        };
        let id = format!("programmatic:{basis}{evidence}{version}:{first}|{second}");
        if self.existing.contains(&id) || self.ids.contains(&id) {
            return;
        }
        let k = self.bounds.per_memory;
        if self.taken.get(first).copied().unwrap_or(0) >= k
            || self.taken.get(second).copied().unwrap_or(0) >= k
        {
            return;
        }
        let mut edge = Edge::new(
            &id,
            first,
            second,
            Relation::AssociatedWith,
            weight.clamp(0.0, 1.0),
            self.now,
        );
        edge.metadata.insert("deterministic".into(), "true".into());
        edge.metadata.insert("basis".into(), basis.into());
        if let Some(d) = detail.filter(|d| !is_blank(d)) {
            edge.metadata.insert("detail".into(), take(d, 512));
        }
        for (k, v) in extra {
            edge.metadata.insert((*k).to_string(), v.clone());
        }
        *self.taken.entry(first.to_string()).or_default() += 1;
        *self.taken.entry(second.to_string()).or_default() += 1;
        self.ids.insert(id);
        self.out.push(edge);
    }
}

fn level_weight(level: Level, valid: bool) -> f32 {
    match (level, valid) {
        (Level::FifteenMinutes, false) => 0.88,
        (Level::OneHour, false) => 0.80,
        (Level::SixHours, false) => 0.70,
        (Level::TwelveHours, false) => 0.64,
        (Level::Day, false) => 0.58,
        (Level::Week, false) => 0.50,
        (Level::FifteenMinutes, true) => 0.84,
        (Level::OneHour, true) => 0.76,
        (Level::SixHours, true) => 0.66,
        (Level::TwelveHours, true) => 0.60,
        (Level::Day, true) => 0.54,
        (Level::Week, true) => 0.46,
    }
}

fn adjacency_decay(left: &EpisodeScope, right: &EpisodeScope) -> f32 {
    let gap = (right.created_at - left.created_at).abs() as f64;
    ADJACENCY_FLOOR.max((-(2.0f64.ln()) * gap / ADJACENCY_HALF_LIFE_MILLIS).exp() as f32)
}

/// A target of overlapping support: its id and, per source, the evidence edges.
type Target<'a> = (String, Vec<(String, Vec<&'a Edge>)>);

/// The edges the rules read beyond the index: the `CondensedFrom` edges out of the memories in play and the associative-evidence edges that
/// touch their sources, both in the bank's own edge order, and every edge id the bank has.
#[derive(Debug, Default)]
pub struct EdgeView<'a> {
    pub condensed: &'a [Edge],
    pub evidence: &'a [Edge],
    pub existing: HashSet<String>,
}

impl ProgrammaticIndex {
    /// `programmaticAssociationCandidates` over the groups `focus` belongs to.
    pub fn candidates(
        &self,
        focus: &HashSet<String>,
        edges: &EdgeView<'_>,
        now: i64,
        bounds: Bounds,
        overlap_only: bool,
    ) -> Vec<Edge> {
        if bounds.limit == 0 || self.recs.len() < 2 {
            return Vec::new();
        }
        let mut c = Collector {
            existing: &edges.existing,
            focus,
            now,
            bounds,
            out: Vec::new(),
            ids: HashSet::new(),
            taken: HashMap::new(),
        };
        self.overlap(&mut c, edges);
        if overlap_only {
            return c.out;
        }
        self.cues(&mut c);
        self.identifiers(&mut c);
        self.provenance(&mut c);
        self.episode_rules(&mut c);
        self.categories(&mut c);
        c.out
    }

    /// Group keys with the given prefix that a focus memory belongs to, in UTF-16 order of the key after the prefix.
    fn focus_keys(&self, prefix: &str, focus: &HashSet<String>) -> Vec<String> {
        let mut keys: BTreeSet<Utf16Id> = BTreeSet::new();
        for id in focus {
            let Some(rec) = self.recs.get(id) else {
                continue;
            };
            for key in self.group_keys(rec) {
                if let Some(rest) = key.strip_prefix(prefix) {
                    keys.insert(Utf16Id(rest.to_string()));
                }
            }
        }
        keys.into_iter().map(|k| k.0).collect()
    }

    fn chain<'s>(&'s self, key: &str) -> Vec<&'s Rec> {
        self.sorted_members(key)
    }

    fn overlap(&self, c: &mut Collector<'_>, edges: &EdgeView<'_>) {
        // generalized -> distinct sources, in first-seen order.
        let mut sources: Vec<(String, Vec<String>)> = Vec::new();
        for e in edges
            .condensed
            .iter()
            .filter(|e| e.relation == Relation::CondensedFrom && self.recs.contains_key(&e.from))
        {
            match sources.iter_mut().find(|(g, _)| *g == e.from) {
                Some((_, list)) => {
                    if !list.contains(&e.to) {
                        list.push(e.to.clone());
                    }
                }
                None => sources.push((e.from.clone(), vec![e.to.clone()])),
            }
        }
        if sources.is_empty() {
            return;
        }
        let mut by_endpoint: HashMap<&str, Vec<usize>> = HashMap::new();
        for (position, e) in edges.evidence.iter().enumerate() {
            if !is_associative_evidence(e.relation) {
                continue;
            }
            by_endpoint
                .entry(e.from.as_str())
                .or_default()
                .push(position);
            if e.to != e.from {
                by_endpoint.entry(e.to.as_str()).or_default().push(position);
            }
        }
        struct Overlap<'x> {
            generalized: &'x str,
            target: String,
            source: String,
            strength: f32,
            combined: f32,
            support: usize,
        }
        let mut contributions: Vec<Overlap<'_>> = Vec::new();
        for (generalized, source_ids) in &sources {
            if source_ids.len() < 2 {
                continue;
            }
            let source_set: HashSet<&str> = source_ids.iter().map(String::as_str).collect();
            let mut positions: BTreeSet<usize> = BTreeSet::new();
            for s in source_ids {
                if let Some(p) = by_endpoint.get(s.as_str()) {
                    positions.extend(p.iter().copied());
                }
            }
            // target -> source -> evidence, both in first-seen order.
            let mut targets: Vec<Target<'_>> = Vec::new();
            for position in positions {
                let edge = &edges.evidence[position];
                let source = if source_set.contains(edge.from.as_str()) {
                    &edge.from
                } else if source_set.contains(edge.to.as_str()) {
                    &edge.to
                } else {
                    continue;
                };
                let target = if edge.from == *source {
                    &edge.to
                } else {
                    &edge.from
                };
                if target == generalized
                    || source_set.contains(target.as_str())
                    || !self.recs.contains_key(target)
                {
                    continue;
                }
                let t = match targets.iter().position(|(t, _)| t == target) {
                    Some(i) => i,
                    None => {
                        targets.push((target.clone(), Vec::new()));
                        targets.len() - 1
                    }
                };
                let by_source = &mut targets[t].1;
                match by_source.iter_mut().find(|(s, _)| s == source) {
                    Some((_, list)) => list.push(edge),
                    None => by_source.push((source.clone(), vec![edge])),
                }
            }
            for (target, by_source) in targets {
                if by_source.len() < 2 {
                    continue;
                }
                let strengths: Vec<(String, f32)> = by_source
                    .iter()
                    .map(|(s, ev)| (s.clone(), accumulate_association_evidence(ev)))
                    .collect();
                let combined = accumulate_association_strength(
                    &strengths.iter().map(|(_, w)| *w).collect::<Vec<_>>(),
                );
                for (source, strength) in &strengths {
                    contributions.push(Overlap {
                        generalized,
                        target: target.clone(),
                        source: source.clone(),
                        strength: *strength,
                        combined,
                        support: strengths.len(),
                    });
                }
            }
        }
        contributions.sort_by(|a, b| {
            cmp_f32(b.combined, a.combined)
                .then_with(|| cmp_utf16(a.generalized, b.generalized))
                .then_with(|| cmp_utf16(&a.target, &b.target))
                .then_with(|| cmp_utf16(&a.source, &b.source))
        });
        for o in contributions {
            c.add(
                Some(o.generalized),
                Some(&o.target),
                "condensation:overlap",
                o.strength,
                Some(&format!("shared by {} condensed sources", o.support)),
                Some(&o.source),
                &[
                    ("supportSourceId", o.source.clone()),
                    ("supportCount", o.support.to_string()),
                    ("combinedStrength", java_f32_string(o.combined)),
                    (
                        "evidenceFamily",
                        format!("condensation-overlap:{}", o.source),
                    ),
                    ("evidencePolicy", "latest".into()),
                ],
            );
        }
    }

    fn cues(&self, c: &mut Collector<'_>) {
        for key in self.focus_keys("cue|", c.focus) {
            let members = self.chain(&format!("cue|{key}"));
            if members.len() < 2 {
                continue;
            }
            for pair in members.windows(2) {
                let detail = pair[0].cue.clone();
                c.add(
                    Some(&pair[0].id),
                    Some(&pair[1].id),
                    "exact-cue",
                    1.0,
                    detail.as_deref(),
                    None,
                    &[(EDGE_GROUP, key.clone())],
                );
            }
        }
    }

    fn identifiers(&self, c: &mut Collector<'_>) {
        for key in self.focus_keys("ident|", c.focus) {
            let members = self.chain(&format!("ident|{key}"));
            if members.len() < 2 {
                continue;
            }
            for pair in members.windows(2) {
                c.add(
                    Some(&pair[0].id),
                    Some(&pair[1].id),
                    "exact-identifier",
                    0.98,
                    Some(&key),
                    None,
                    &[(EDGE_GROUP, key.clone())],
                );
            }
        }
    }

    fn provenance(&self, c: &mut Collector<'_>) {
        for key in self.focus_keys("sec|", c.focus) {
            let members = self.chain(&format!("sec|{key}"));
            if members.len() < 2 {
                continue;
            }
            for pair in members.windows(2) {
                c.add(
                    Some(&pair[0].id),
                    Some(&pair[1].id),
                    "shared-provenance",
                    1.0,
                    None,
                    None,
                    &[(EDGE_GROUP, key.clone())],
                );
            }
        }
    }

    fn anchor(&self, episode: &str) -> Option<&str> {
        self.anchors.get(episode).map(String::as_str)
    }

    fn episode_groups(
        &self,
        c: &mut Collector<'_>,
        basis: &str,
        weight: f32,
        groups: BTreeMap<Utf16Id, Vec<&EpisodeScope>>,
    ) {
        for (key, mut group) in groups {
            group.sort_by(|a, b| {
                a.created_at
                    .cmp(&b.created_at)
                    .then_with(|| cmp_utf16(&a.id, &b.id))
            });
            let anchors = distinct(group.iter().filter_map(|e| self.anchor(&e.id)));
            for pair in anchors.windows(2) {
                c.add(
                    Some(pair[0]),
                    Some(pair[1]),
                    basis,
                    weight,
                    None,
                    None,
                    &[(EDGE_GROUP, key.0.clone())],
                );
            }
        }
    }

    /// Only a group holding an episode whose anchor is in focus can make an edge touching focus.
    fn touched<'e>(
        &self,
        c: &Collector<'_>,
        groups: BTreeMap<Utf16Id, Vec<&'e EpisodeScope>>,
    ) -> BTreeMap<Utf16Id, Vec<&'e EpisodeScope>> {
        groups
            .into_iter()
            .filter(|(_, g)| {
                g.iter()
                    .any(|e| self.anchor(&e.id).is_some_and(|a| c.focus.contains(a)))
            })
            .collect()
    }

    fn episode_rules(&self, c: &mut Collector<'_>) {
        let all: Vec<&EpisodeScope> = self.episodes.values().collect();
        let group_by = |f: &dyn Fn(&EpisodeScope) -> Option<String>| {
            let mut groups: BTreeMap<Utf16Id, Vec<&EpisodeScope>> = BTreeMap::new();
            for e in &all {
                if let Some(k) = f(e) {
                    groups.entry(Utf16Id(k)).or_default().push(e);
                }
            }
            groups
        };
        let g = group_by(&|e| Some(e.source_session_id.clone()));
        self.episode_groups(c, "scope:session", 0.98, self.touched(c, g));
        let g = group_by(&|e| e.task_run_id.clone());
        self.episode_groups(c, "scope:task-run", 0.96, self.touched(c, g));
        let g = group_by(&|e| e.workflow_run_id.clone());
        self.episode_groups(c, "scope:workflow-run", 0.92, self.touched(c, g));
        let g = group_by(&|e| {
            Some(format!(
                "{}|{}|{}",
                e.project_id.as_ref()?,
                e.workflow_definition_id.as_ref()?,
                e.task_definition_id.as_ref()?
            ))
        });
        self.episode_groups(c, "scope:task-definition", 0.84, self.touched(c, g));
        let g = group_by(&|e| {
            Some(format!(
                "{}|{}",
                e.project_id.as_ref()?,
                e.workflow_definition_id.as_ref()?
            ))
        });
        self.episode_groups(c, "scope:workflow-definition", 0.80, self.touched(c, g));
        let g = group_by(&|e| {
            Some(format!(
                "{}|{}",
                e.project_id.as_ref()?,
                e.role_id.as_ref()?
            ))
        });
        self.episode_groups(c, "scope:project-role", 0.76, self.touched(c, g));

        let mut chronological = all.clone();
        chronological.sort_by(|a, b| {
            a.created_at
                .cmp(&b.created_at)
                .then_with(|| cmp_utf16(&a.id, &b.id))
        });
        for pair in chronological.windows(2) {
            c.add(
                self.anchor(&pair[0].id),
                self.anchor(&pair[1].id),
                "sequence:adjacent-store",
                0.68 * adjacency_decay(pair[0], pair[1]),
                None,
                None,
                &[],
            );
        }
        let by_project = group_by(&|e| e.project_id.clone());
        for (_, mut group) in by_project {
            group.sort_by(|a, b| {
                a.created_at
                    .cmp(&b.created_at)
                    .then_with(|| cmp_utf16(&a.id, &b.id))
            });
            for pair in group.windows(2) {
                c.add(
                    self.anchor(&pair[0].id),
                    self.anchor(&pair[1].id),
                    "sequence:adjacent-project",
                    0.72 * adjacency_decay(pair[0], pair[1]),
                    None,
                    None,
                    &[],
                );
            }
        }

        // Events: a run with no gap over the event gap.
        let mut event: Vec<&EpisodeScope> = Vec::new();
        let mut events: Vec<Vec<&EpisodeScope>> = Vec::new();
        for episode in &chronological {
            if let Some(last) = event.last() {
                if episode.created_at - last.created_at > EVENT_GAP_MILLIS {
                    events.push(std::mem::take(&mut event));
                }
            }
            event.push(episode);
        }
        events.push(event);
        for event in events.into_iter().filter(|e| e.len() > 1) {
            let key = format!("event:{}", event[0].id);
            let anchors = distinct(event.iter().filter_map(|e| self.anchor(&e.id)));
            for pair in anchors.windows(2) {
                c.add(
                    Some(pair[0]),
                    Some(pair[1]),
                    "temporal:Event",
                    EVENT_WEIGHT,
                    Some(&key),
                    None,
                    &[
                        ("evidenceFamily", "temporal-co-bucket".into()),
                        ("evidencePolicy", "latest".into()),
                        ("temporalLevel", "Event".into()),
                        (EDGE_GROUP, key.clone()),
                    ],
                );
            }
        }

        // Ingest-time buckets.
        let timed: Vec<temporal::Timed> =
            all.iter().map(|e| (e.id.clone(), e.created_at)).collect();
        self.bucket_rules(c, &temporal::build(&timed), false);
        // Valid time: only episodes whose source carried its own time.
        let dated: Vec<temporal::Timed> = all
            .iter()
            .filter_map(|e| e.occurred_at.map(|t| (e.id.clone(), t)))
            .collect();
        if dated.len() >= 2 {
            let _ = &dated;
            let valid: Vec<temporal::Timed> = dated;
            self.bucket_rules(c, &temporal::build(&valid), true);
        }
    }

    fn bucket_rules(&self, c: &mut Collector<'_>, buckets: &[temporal::Bucket], valid: bool) {
        for bucket in buckets {
            let weight = level_weight(bucket.level, valid);
            let mut members: Vec<&EpisodeScope> = bucket
                .episode_ids
                .iter()
                .filter_map(|id| self.episodes.get(&Utf16Id(id.clone())))
                .collect();
            let time = |e: &EpisodeScope| {
                if valid {
                    e.occurred_at.unwrap_or(e.created_at)
                } else {
                    e.created_at
                }
            };
            members.sort_by(|a, b| time(a).cmp(&time(b)).then_with(|| cmp_utf16(&a.id, &b.id)));
            let anchors = distinct(members.iter().filter_map(|e| self.anchor(&e.id)));
            let id = bucket.id();
            let family = if valid {
                "valid-time-co-bucket"
            } else {
                "temporal-co-bucket"
            };
            let basis = if valid {
                format!("valid-time:{}", bucket.level.name())
            } else {
                format!("temporal:{}", bucket.level.name())
            };
            for pair in anchors.windows(2) {
                c.add(
                    Some(pair[0]),
                    Some(pair[1]),
                    &basis,
                    weight,
                    Some(&id),
                    None,
                    &[
                        ("evidenceFamily", family.into()),
                        ("evidencePolicy", "latest".into()),
                        ("temporalLevel", bucket.level.name().into()),
                        (EDGE_GROUP, id.clone()),
                    ],
                );
            }
        }
    }

    fn categories(&self, c: &mut Collector<'_>) {
        let active = self.recs.len();
        let stop = CATEGORY_STOP_MIN.max((active as f64 * CATEGORY_STOP_SHARE) as usize);
        let log_active = (active as f64).max(2.0).ln();
        for category in self.focus_keys("cat|", c.focus) {
            let members = self.chain(&format!("cat|{category}"));
            if members.len() < 2 || members.len() > stop {
                continue;
            }
            let rarity =
                ((1.0 - 0.5 * (members.len() as f64).ln() / log_active) as f32).clamp(0.5, 1.0);
            for pair in members.windows(2) {
                c.add(
                    Some(&pair[0].id),
                    Some(&pair[1].id),
                    &format!("category:{category}"),
                    CATEGORY_WEIGHT * rarity,
                    Some(&category),
                    None,
                    &[
                        ("evidenceFamily", "shared-category".into()),
                        ("category", category.clone()),
                    ],
                );
            }
        }
    }
}

/// `distinctBy` on ids, keeping the first.
fn distinct<'a>(ids: impl Iterator<Item = &'a str>) -> Vec<&'a str> {
    let mut seen: HashSet<&str> = HashSet::new();
    ids.filter(|i| seen.insert(i)).collect()
}

/// `MemorySnapshot.programmaticAssociationCandidates` (the whole bank, every memory in focus): the parity entry point and the oracle's shape.
pub fn programmatic_association_candidates(
    nodes: &[Node],
    episodes: &[EpisodeScope],
    edges: &[Edge],
    now: i64,
    limit: usize,
    overlap_only: bool,
) -> Vec<Edge> {
    if limit == 0 || nodes.len() < 2 {
        return Vec::new();
    }
    let superseded: HashSet<&str> = edges
        .iter()
        .filter(|e| e.relation == Relation::Supersedes)
        .map(|e| e.to.as_str())
        .collect();
    let mut index = ProgrammaticIndex::new();
    for e in episodes {
        index.add_episode(e.clone());
    }
    for n in nodes
        .iter()
        .filter(|n| n.kind.is_clerk_memory() && !superseded.contains(n.id.as_str()))
    {
        index.insert(rec_of(n));
    }
    if index.active_count() < 2 {
        return Vec::new();
    }
    let focus: HashSet<String> = index.recs.keys().cloned().collect();
    let view = EdgeView {
        condensed: edges,
        evidence: edges,
        existing: edges.iter().map(|e| e.id.clone()).collect(),
    };
    index.candidates(
        &focus,
        &view,
        now,
        Bounds {
            per_memory: usize::MAX,
            limit,
        },
        overlap_only,
    )
}
