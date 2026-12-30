//! The Memory Web (`MemoryWeb.kt`): the whole memory layer as one graph of linked notes, the model the memory network in the 3D world, the notes
//! view and the Obsidian export all read. Pure and read-only.
//!
//! [`graph`] with no limit is Kotlin's `MemoryWeb.graph` exactly. With a limit it is Kotlin's `spatialMemoryGraph(MemoryWeb.graph(source))`
//! without ever building the rest: the sizes of every item are read first (ids and sizes, no text), the `limit` largest are kept (ties by id),
//! and only those are built, with only the edges between them. The one difference is a title: it is unique among the kept nodes, not among
//! the whole bank, so a kept node whose first choice collided with a dropped one takes its plain title here.
//!
//! The hive reads the whole graph, not the top-K: [`spatial`] is `spatialMemoryGraph` over a built graph (valid nodes only, the largest
//! `limit`, the edges among them, finite weights, with the whole graph's titles), [`notes`] is `MemoryWeb.notes(graph)` (each node's links and
//! backlinks, strongest first) and [`markdown`] is `MemoryWeb.markdown(note)` (the Obsidian file of one). Their oracle is Kotlin's
//! `MemoryWeb.notes`, `MemoryWeb.markdown` and `spatialMemoryGraph`, driven from the jar (`tests/jvm_web_parity.rs`).

use std::collections::{HashMap, HashSet};
use std::sync::LazyLock;

use regex::Regex;

use crate::bank::model::{MemoryEpisode, MemoryNodeKind, MemoryRelationKind, MemorySnapshot};
use crate::consolidate::sentences::memory_sentences;
use crate::text::{is_blank, lines, take_chars, trim};

const TITLE_MAX: usize = 60;
const KEEPER_SESSION_PREFIX: &str = "keeper:";
const PAIR_OF: &str = "pairOf";
/// Between the two sides of a pair summary of an older bank.
const SIDE_SEPARATOR: &str = "\n";

/// The two sides of one, when it has two.
fn sides(text: &str) -> Option<(&str, &str)> {
    text.split_once(SIDE_SEPARATOR)
        .filter(|(a, b)| !is_blank(a) && !is_blank(b))
}

/// `WebGroup`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum WebGroup {
    Source,
    Context,
    Tag,
    Phrase,
    Summary,
    Category,
    Generalization,
    Contrast,
    Keeper,
    Habit,
    Procedure,
}

impl WebGroup {
    pub fn name(self) -> &'static str {
        match self {
            WebGroup::Source => "Source",
            WebGroup::Context => "Context",
            WebGroup::Tag => "Tag",
            WebGroup::Phrase => "Phrase",
            WebGroup::Summary => "Summary",
            WebGroup::Category => "Category",
            WebGroup::Generalization => "Generalization",
            WebGroup::Contrast => "Contrast",
            WebGroup::Keeper => "Keeper",
            WebGroup::Habit => "Habit",
            WebGroup::Procedure => "Procedure",
        }
    }
}

/// `WebNode`.
#[derive(Debug, Clone, PartialEq)]
pub struct WebNode {
    pub id: String,
    pub group: WebGroup,
    pub kind: String,
    pub title: String,
    pub text: String,
    pub size: f32,
    pub created_at: i64,
    pub sources: Vec<String>,
}

/// `WebEdge`.
#[derive(Debug, Clone, PartialEq)]
pub struct WebEdge {
    pub from: String,
    pub to: String,
    pub relation: String,
    pub weight: f32,
    pub summary: Option<String>,
}

/// `WebGraph`.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct WebGraph {
    pub nodes: Vec<WebNode>,
    pub edges: Vec<WebEdge>,
}

/// The fields of `FormedHabit` the web reads.
#[derive(Debug, Clone, PartialEq)]
pub struct WebHabit {
    pub executor_kind: String,
    pub operation: String,
    pub uses: i32,
    pub completed_uses: i32,
    pub failed_uses: i32,
    pub verified_uses: i32,
    pub verified_uses_before_decline: i32,
    pub rejected_uses: i32,
    pub first_used_at: i64,
    /// `HabitStrength.name`.
    pub strength: String,
}

/// The fields of `FormedSequence` the web reads.
#[derive(Debug, Clone, PartialEq)]
pub struct WebSequence {
    pub operations: Vec<String>,
    pub runs: i32,
    pub clean_runs: i32,
    pub last_seen_at: i64,
}

/// The fields of `ProcedureDefinition` the web reads.
#[derive(Debug, Clone, PartialEq)]
pub struct WebProcedure {
    pub workflow_id: String,
    pub name: String,
    pub version: i32,
    pub summary: String,
    pub created_at: i64,
    /// In the set's own order.
    pub source_episode_ids: Vec<String>,
}

/// `MemoryWebSource`.
#[derive(Debug, Clone, Copy)]
pub struct WebSource<'a> {
    pub snapshot: &'a MemorySnapshot,
    pub habits: &'a [WebHabit],
    pub sequences: &'a [WebSequence],
    pub procedures: &'a [WebProcedure],
}

struct Raw {
    id: String,
    group: WebGroup,
    kind: String,
    base: String,
    text: String,
    size: f32,
    created_at: i64,
    sources: Vec<String>,
}

fn ln_f32(x: f32) -> f32 {
    f64::from(x).ln() as f32
}

fn node_size(salience: f32, recalls: usize) -> f32 {
    1.5f32.min(salience + 0.12 * ln_f32(1.0 + recalls as f32))
}

fn group_of(kind: MemoryNodeKind) -> WebGroup {
    match kind {
        MemoryNodeKind::Context => WebGroup::Context,
        MemoryNodeKind::NounTag | MemoryNodeKind::VerbTag => WebGroup::Tag,
        MemoryNodeKind::Phrase => WebGroup::Phrase,
        MemoryNodeKind::Summary | MemoryNodeKind::Outline | MemoryNodeKind::PairSummary => {
            WebGroup::Summary
        }
        MemoryNodeKind::Category => WebGroup::Category,
        MemoryNodeKind::Frame | MemoryNodeKind::Variant | MemoryNodeKind::Deliberation => {
            WebGroup::Contrast
        }
    }
}

fn habit_size(uses: i32) -> f32 {
    uses as f32 / (uses as f32 + 5.0)
}

/// The id and size of every item the web would hold, without its text.
fn headers(
    source: &WebSource<'_>,
    recalls: &HashMap<&str, usize>,
    keeper_episodes: &HashSet<&str>,
) -> Vec<(String, f32, i64)> {
    let snap = source.snapshot;
    let mut out = Vec::with_capacity(snap.episodes.len() + snap.sections.len() + snap.nodes.len());
    for e in &snap.episodes {
        let keeper = keeper_episodes.contains(e.id.value.as_str());
        out.push((
            format!("episode:{}", e.id.value),
            if keeper { 0.6 } else { 0.4 },
            e.created_at_epoch_millis,
        ));
    }
    let episode_time: HashMap<&str, i64> = snap
        .episodes
        .iter()
        .map(|e| (e.id.value.as_str(), e.created_at_epoch_millis))
        .collect();
    for s in &snap.sections {
        out.push((
            format!("section:{}", s.id.value),
            0.25,
            episode_time
                .get(s.episode_id.value.as_str())
                .copied()
                .unwrap_or(0),
        ));
    }
    for n in &snap.nodes {
        let size = node_size(
            n.salience,
            recalls.get(n.id.value.as_str()).copied().unwrap_or(0),
        );
        out.push((
            format!("node:{}", n.id.value),
            size,
            n.created_at_epoch_millis,
        ));
    }
    for h in source.habits {
        out.push((
            format!("habit:{}/{}", h.executor_kind, h.operation),
            habit_size(h.uses),
            h.first_used_at,
        ));
    }
    for s in source.sequences {
        out.push((
            format!("sequence:{}", s.operations.join(">")),
            habit_size(s.runs),
            s.last_seen_at,
        ));
    }
    for p in source.procedures {
        out.push((
            format!("procedure:{}/{}/{}", p.workflow_id, p.name, p.version),
            0.5,
            p.created_at,
        ));
    }
    out
}

/// `MemoryWeb.graph`; with `limit`, `spatialMemoryGraph(MemoryWeb.graph(source))` built without the rest.
pub fn graph(source: &WebSource<'_>, limit: Option<usize>) -> WebGraph {
    let snap = source.snapshot;
    let keeper_episodes: HashSet<&str> = snap
        .episodes
        .iter()
        .filter(|e| e.source_session_id.starts_with(KEEPER_SESSION_PREFIX))
        .map(|e| e.id.value.as_str())
        .collect();
    // What a session recalled is in its recollections; an older bank also has an edge for each.
    let mut recalls: HashMap<&str, usize> = HashMap::new();
    for e in snap
        .edges
        .iter()
        .filter(|e| e.relation == MemoryRelationKind::Recalled)
    {
        *recalls.entry(e.to.value.as_str()).or_default() += 1;
    }
    for id in snap
        .episodes
        .iter()
        .flat_map(|e| &e.chunks)
        .flat_map(|c| &c.recalled)
    {
        *recalls.entry(id.as_str()).or_default() += 1;
    }
    // Which items to build: all, or the `limit` largest (ties by id).
    let keep: Option<HashSet<String>> = limit.and_then(|k| {
        let mut all = headers(source, &recalls, &keeper_episodes);
        // `distinctBy { it.id }` keeps the first of equal ids in (createdAt, id) order.
        all.sort_by(|a, b| a.2.cmp(&b.2).then_with(|| a.0.cmp(&b.0)));
        let mut seen = HashSet::new();
        all.retain(|(id, _, _)| seen.insert(id.clone()));
        if all.len() <= k {
            return None;
        }
        all.sort_by(|a, b| b.1.total_cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
        Some(all.into_iter().take(k).map(|(id, _, _)| id).collect())
    });
    let wanted = |id: &str| keep.as_ref().is_none_or(|k| k.contains(id));

    let generalized: HashSet<&str> = snap
        .edges
        .iter()
        .filter(|e| e.relation == MemoryRelationKind::ConsolidatedFrom)
        .map(|e| e.from.value.as_str())
        .collect();
    let mut pair_summary_by_edge: HashMap<&str, &str> = HashMap::new();
    for n in snap
        .nodes
        .iter()
        .filter(|n| n.kind == MemoryNodeKind::PairSummary)
    {
        if let Some(of) = n.metadata.get(PAIR_OF) {
            pair_summary_by_edge.insert(of.as_str(), n.text.as_str());
        }
    }
    let episode_by_id: HashMap<&str, &MemoryEpisode> = snap
        .episodes
        .iter()
        .map(|e| (e.id.value.as_str(), &**e))
        .collect();

    let mut nodes: Vec<Raw> = Vec::new();
    let mut edges: Vec<WebEdge> = Vec::new();
    let edge = |from: &str, to: &str, relation: &str, weight: f32| WebEdge {
        from: from.to_string(),
        to: to.to_string(),
        relation: relation.to_string(),
        weight,
        summary: None,
    };

    for episode in &snap.episodes {
        let id = format!("episode:{}", episode.id.value);
        if !wanted(&id) {
            continue;
        }
        let keeper = keeper_episodes.contains(episode.id.value.as_str());
        let base = if is_blank(&episode.user_prompt) {
            episode.source_session_id.clone()
        } else {
            episode.user_prompt.clone()
        };
        nodes.push(Raw {
            id,
            group: if keeper {
                WebGroup::Keeper
            } else {
                WebGroup::Source
            },
            kind: "Episode".into(),
            text: base.clone(),
            base,
            size: if keeper { 0.6 } else { 0.4 },
            created_at: episode.created_at_epoch_millis,
            sources: vec![episode.source_session_id.clone()],
        });
    }
    for section in &snap.sections {
        let id = format!("section:{}", section.id.value);
        if !wanted(&id) {
            continue;
        }
        nodes.push(Raw {
            id: id.clone(),
            group: WebGroup::Source,
            kind: "Section".into(),
            base: section.text.clone(),
            text: section.text.clone(),
            size: 0.25,
            created_at: episode_by_id
                .get(section.episode_id.value.as_str())
                .map_or(0, |e| e.created_at_epoch_millis),
            sources: vec![section.episode_id.value.clone()],
        });
        edges.push(edge(
            &id,
            &format!("episode:{}", section.episode_id.value),
            "PartOf",
            0.3,
        ));
    }

    let node_ids: HashSet<&str> = snap.nodes.iter().map(|n| n.id.value.as_str()).collect();
    for node in &snap.nodes {
        let id = format!("node:{}", node.id.value);
        if !wanted(&id) {
            continue;
        }
        let keeper = node
            .source_episode_ids
            .iter()
            .any(|e| keeper_episodes.contains(e.value.as_str()));
        let group = if keeper {
            WebGroup::Keeper
        } else if generalized.contains(node.id.value.as_str()) {
            WebGroup::Generalization
        } else {
            group_of(node.kind)
        };
        let mut episode_ids: Vec<&String> =
            node.source_episode_ids.iter().map(|e| &e.value).collect();
        episode_ids.sort();
        nodes.push(Raw {
            id: id.clone(),
            group,
            kind: node.kind.name().into(),
            // A pair summary is shown without repeating itself; the stored memory is untouched.
            base: shown_text(node.kind, &node.text),
            text: shown_text(node.kind, &node.text),
            size: node_size(
                node.salience,
                recalls.get(node.id.value.as_str()).copied().unwrap_or(0),
            ),
            created_at: node.created_at_epoch_millis,
            sources: episode_ids
                .iter()
                .map(|e| match episode_by_id.get(e.as_str()) {
                    Some(ep) => format!("{e} ({})", ep.source_session_id),
                    None => (*e).clone(),
                })
                .collect(),
        });
        for e in &node.source_episode_ids {
            if episode_by_id.contains_key(e.value.as_str()) {
                edges.push(edge(&format!("episode:{}", e.value), &id, "SourceOf", 0.3));
            }
        }
    }
    // Recalls make a memory bigger, not another line.
    for e in snap
        .edges
        .iter()
        .filter(|e| e.relation != MemoryRelationKind::Recalled)
    {
        if !node_ids.contains(e.from.value.as_str()) || !node_ids.contains(e.to.value.as_str()) {
            continue;
        }
        let (from, to) = (
            format!("node:{}", e.from.value),
            format!("node:{}", e.to.value),
        );
        if !wanted(&from) || !wanted(&to) {
            continue;
        }
        edges.push(WebEdge {
            from,
            to,
            relation: e.relation.name().into(),
            weight: e.weight,
            summary: pair_summary_by_edge
                .get(e.id.value.as_str())
                .map(|s| pair_display(s)),
        });
    }
    // A tag to each memory that holds it.
    for t in &snap.tagged {
        let end = |at: u32| format!("node:{}", snap.nodes[at as usize].id.value);
        let (tag, memory) = (end(t.tag), end(t.memory));
        if wanted(&tag) && wanted(&memory) {
            edges.push(edge(&tag, &memory, MemoryRelationKind::Indexes.name(), 1.0));
        }
    }
    let edge_by_id: HashMap<&str, &crate::bank::model::MemoryEdge> = snap
        .edges
        .iter()
        .map(|e| (e.id.value.as_str(), &**e))
        .collect();
    for pair in snap
        .nodes
        .iter()
        .filter(|n| n.kind == MemoryNodeKind::PairSummary)
    {
        let Some(link) = pair
            .metadata
            .get(PAIR_OF)
            .and_then(|of| edge_by_id.get(of.as_str()))
        else {
            continue;
        };
        let pair_id = format!("node:{}", pair.id.value);
        if !wanted(&pair_id) {
            continue;
        }
        for end in [&link.from, &link.to] {
            if node_ids.contains(end.value.as_str()) && wanted(&format!("node:{}", end.value)) {
                edges.push(edge(
                    &pair_id,
                    &format!("node:{}", end.value),
                    "PairOf",
                    0.5,
                ));
            }
        }
    }

    let mut habit_ids: HashMap<&str, Vec<String>> = HashMap::new();
    for h in source.habits {
        let id = format!("habit:{}/{}", h.executor_kind, h.operation);
        habit_ids
            .entry(h.operation.as_str())
            .or_default()
            .push(id.clone());
        if !wanted(&id) {
            continue;
        }
        nodes.push(Raw {
            id,
            group: WebGroup::Habit,
            kind: "Habit".into(),
            base: format!("{} ({})", h.operation, h.executor_kind),
            text: format!(
                "{} via {}: {} uses, {} completed, {} failed, {} verified since the last decline ({} before it), {} turned back. Strength: {}.",
                h.operation, h.executor_kind, h.uses, h.completed_uses, h.failed_uses, h.verified_uses, h.verified_uses_before_decline, h.rejected_uses, h.strength
            ),
            size: habit_size(h.uses),
            created_at: h.first_used_at,
            sources: Vec::new(),
        });
    }
    for s in source.sequences {
        let id = format!("sequence:{}", s.operations.join(">"));
        if wanted(&id) {
            let then = s.operations.join(" then ");
            nodes.push(Raw {
                id: id.clone(),
                group: WebGroup::Habit,
                kind: "Sequence".into(),
                base: then.clone(),
                text: format!("{then}: {} runs, {} clean.", s.runs, s.clean_runs),
                size: habit_size(s.runs),
                created_at: s.last_seen_at,
                sources: Vec::new(),
            });
        }
        let mut distinct: Vec<&String> = Vec::new();
        for op in &s.operations {
            if !distinct.contains(&op) {
                distinct.push(op);
            }
        }
        for op in distinct {
            for habit_id in habit_ids.get(op.as_str()).into_iter().flatten() {
                if wanted(&id) && wanted(habit_id) {
                    edges.push(edge(&id, habit_id, "Step", 0.5));
                }
            }
        }
    }
    for p in source.procedures {
        let id = format!("procedure:{}/{}/{}", p.workflow_id, p.name, p.version);
        if !wanted(&id) {
            continue;
        }
        let mut sources = p.source_episode_ids.clone();
        sources.sort();
        nodes.push(Raw {
            id: id.clone(),
            group: WebGroup::Procedure,
            kind: "Procedure".into(),
            base: p.name.clone(),
            text: p.summary.clone(),
            size: 0.5,
            created_at: p.created_at,
            sources,
        });
        for e in p
            .source_episode_ids
            .iter()
            .filter(|e| episode_by_id.contains_key(e.as_str()))
        {
            let to = format!("episode:{e}");
            if wanted(&to) {
                edges.push(edge(&id, &to, "Evidence", 0.4));
            }
        }
    }

    // The spatial graph keeps the first of equal ids; then both sort by (createdAt, id).
    nodes.sort_by(|a, b| {
        a.created_at
            .cmp(&b.created_at)
            .then_with(|| a.id.cmp(&b.id))
    });
    if limit.is_some() {
        let mut seen: HashSet<String> = HashSet::new();
        nodes.retain(|n| seen.insert(n.id.clone()));
    }
    // Kotlin keeps titles in a map by id, so of two nodes with one id both read the later one's title.
    let by_id: HashMap<String, String> = nodes
        .iter()
        .map(|n| n.id.clone())
        .zip(titles_for(&nodes))
        .collect();
    let known: HashSet<&str> = nodes.iter().map(|n| n.id.as_str()).collect();
    let spatial = limit.is_some();
    let edges: Vec<WebEdge> = edges
        .into_iter()
        .filter(|e| known.contains(e.from.as_str()) && known.contains(e.to.as_str()))
        .filter(|e| !spatial || e.from != e.to)
        .map(|mut e| {
            if spatial {
                e.weight = if e.weight.is_finite() {
                    e.weight.clamp(0.0, 1.0)
                } else {
                    0.0
                };
            }
            e
        })
        .collect();
    let nodes = nodes
        .into_iter()
        .map(|n| WebNode {
            title: by_id[&n.id].clone(),
            size: if spatial && !(n.size.is_finite() && n.size >= 0.0) {
                0.0
            } else {
                n.size
            },
            id: n.id,
            group: n.group,
            kind: n.kind,
            text: n.text,
            created_at: n.created_at,
            sources: n.sources,
        })
        .collect();
    WebGraph { nodes, edges }
}

/// The nodes that hold `query`, in their title first and then in their text, the largest first; none for a blank query.
pub fn matches<'a>(graph: &'a WebGraph, query: &str) -> Vec<&'a WebNode> {
    let query = query.trim().to_lowercase();
    if query.is_empty() {
        return Vec::new();
    }
    let (mut titled, others): (Vec<&WebNode>, Vec<&WebNode>) = graph
        .nodes
        .iter()
        .partition(|n| n.title.to_lowercase().contains(&query));
    let mut told: Vec<&WebNode> = others
        .into_iter()
        .filter(|n| n.text.to_lowercase().contains(&query))
        .collect();
    titled.sort_by(|a, b| b.size.total_cmp(&a.size));
    told.sort_by(|a, b| b.size.total_cmp(&a.size));
    titled.extend(told);
    titled
}

/// The nodes made from one of `episodes`: the episode's own, and those that name it as a source.
pub fn made_from<'a>(graph: &'a WebGraph, episodes: &HashSet<&str>) -> Vec<&'a WebNode> {
    let of = |n: &WebNode| {
        n.id.strip_prefix("episode:")
            .is_some_and(|id| episodes.contains(id))
            || n.sources.iter().any(|source| {
                // A source is "<episode id> (<session id>)" when the episode is known, else the bare id.
                episodes.contains(source.as_str())
                    || source
                        .match_indices(" (")
                        .any(|(at, _)| episodes.contains(&source[..at]))
            })
    };
    graph.nodes.iter().filter(|n| of(n)).collect()
}

/// A unique, file-safe title per node (in the order given): its first line, then its kind, then its id when two would be the same.
fn titles_for(nodes: &[Raw]) -> Vec<String> {
    let mut taken: HashSet<String> = HashSet::new();
    let mut titles = Vec::with_capacity(nodes.len());
    for node in nodes {
        let base = title_of(node);
        let tail_at = node.id.char_indices().rev().nth(5).map_or(0, |(at, _)| at);
        let id_tail = &node.id[tail_at..];
        let candidates = [
            base.clone(),
            format!("{base} ({})", node.kind),
            format!("{base} ({id_tail})"),
        ];
        let mut title = candidates
            .iter()
            .find(|c| taken.insert(c.to_lowercase()))
            .cloned();
        let mut n = 2;
        while title.is_none() {
            let numbered = format!("{base} ({n})");
            if taken.insert(numbered.to_lowercase()) {
                title = Some(numbered);
            } else {
                n += 1;
            }
        }
        titles.push(title.unwrap());
    }
    titles
}

static WHITESPACE: LazyLock<Regex> = LazyLock::new(|| Regex::new(r"[ \t\n\x0B\f\r]+").unwrap());

fn title_of(node: &Raw) -> String {
    let first_line = head_of(&node.base);
    // `[\\/:*?"<>|#^\[\]\u0000-\u001F]+` -> " ", then whitespace runs -> " ".
    let mut spaced = String::new();
    let mut in_run = false;
    for c in first_line.chars() {
        let illegal = matches!(
            c,
            '\\' | '/' | ':' | '*' | '?' | '"' | '<' | '>' | '|' | '#' | '^' | '[' | ']'
        ) || (c as u32) < 0x20;
        if illegal {
            if !in_run {
                spaced.push(' ');
            }
            in_run = true;
        } else {
            in_run = false;
            spaced.push(c);
        }
    }
    let collapsed = WHITESPACE.replace_all(&spaced, " ");
    let cut = trim(take_chars(
        trim(&collapsed).trim_matches(['.', ' ']),
        TITLE_MAX,
    ));
    if cut.is_empty() { &node.kind } else { cut }.to_string()
}

const LIST_MARKS: &[char] = &['-', '*', '\u{2022}', '>', '#'];
/// A sentence this short is not a sentence end ("e.g.", "No."): the title runs on to the next one.
const SENTENCE_MIN: usize = 12;

/// The head of a body, for its title: its first non-blank line without a list or heading mark, cut at its first sentence end. Blank when
/// the body has nothing to say.
fn head_of(body: &str) -> String {
    let line = lines(body)
        .map(trim)
        .find(|l| !l.is_empty())
        .unwrap_or_default();
    let head = line.trim_start_matches(|c: char| c == ' ' || LIST_MARKS.contains(&c));
    let chars: Vec<char> = head.chars().collect();
    for (i, c) in chars.iter().enumerate() {
        let ends =
            matches!(c, '.' | '!' | '?') && chars.get(i + 1).is_none_or(|n| n.is_whitespace());
        if ends && i >= SENTENCE_MIN {
            return chars[..i].iter().collect();
        }
    }
    head.to_string()
}

/// What the web shows of a node's text: a pair summary without its two sides repeating each other, anything else as stored.
fn shown_text(kind: MemoryNodeKind, text: &str) -> String {
    if kind == MemoryNodeKind::PairSummary {
        pair_display(text)
    } else {
        text.to_string()
    }
}

fn sentence_key(sentence: &str) -> String {
    WHITESPACE
        .replace_all(sentence, " ")
        .to_lowercase()
        .trim()
        .to_string()
}

/// A pair summary's text for display: when side B says nothing side A has not (two identical memories, or one inside the other), the
/// sentences are shown once; when only some repeat, B keeps just its own. Distinct sides, and every other shape, are returned as written.
/// Only the shown text changes: the stored summary, and the two memories it summarizes, are not touched.
fn pair_display(text: &str) -> String {
    let Some((a, b)) = sides(text) else {
        return text.to_string();
    };
    let a_sentences = memory_sentences(a);
    let b_sentences = memory_sentences(b);
    let a_keys: HashSet<String> = a_sentences.iter().map(|s| sentence_key(s)).collect();
    let b_keys: HashSet<String> = b_sentences.iter().map(|s| sentence_key(s)).collect();
    let novel_b: Vec<&str> = b_sentences
        .iter()
        .copied()
        .filter(|s| !a_keys.contains(&sentence_key(s)))
        .collect();
    let a_in_b = a_sentences
        .iter()
        .all(|s| b_keys.contains(&sentence_key(s)));
    if novel_b.is_empty() {
        trim(a).to_string()
    } else if a_in_b {
        trim(b).to_string()
    } else if novel_b.len() < b_sentences.len() {
        format!("{}{SIDE_SEPARATOR}{}", trim(a), novel_b.join(" "))
    } else {
        text.to_string()
    }
}

/// `WebLink`: one link as a note shows it.
#[derive(Debug, Clone, PartialEq)]
pub struct WebLink {
    pub target: String,
    pub title: String,
    pub relation: String,
    pub weight: f32,
    pub summary: Option<String>,
}

/// `WebNote` without its node: what the node at the same index of the graph links to and what links to it, strongest first.
#[derive(Debug, Clone, PartialEq, Default)]
pub struct WebNote {
    pub outgoing: Vec<WebLink>,
    pub backlinks: Vec<WebLink>,
}

/// `MemoryWeb.notes(graph)`: one note per node, in the graph's order, with its links and backlinks (`sortedByDescending { weight }`, stable).
pub fn notes(graph: &WebGraph) -> Vec<WebNote> {
    // Kotlin keeps the titles in a map by id, so of two nodes with one id the later one's title is read.
    let titles: HashMap<&str, &str> = graph
        .nodes
        .iter()
        .map(|n| (n.id.as_str(), n.title.as_str()))
        .collect();
    let mut outgoing: HashMap<&str, Vec<&WebEdge>> = HashMap::new();
    let mut incoming: HashMap<&str, Vec<&WebEdge>> = HashMap::new();
    for e in &graph.edges {
        outgoing.entry(e.from.as_str()).or_default().push(e);
        incoming.entry(e.to.as_str()).or_default().push(e);
    }
    let links = |edges: Option<&Vec<&WebEdge>>, outgoing: bool| -> Vec<WebLink> {
        let mut edges: Vec<&WebEdge> = edges.cloned().unwrap_or_default();
        edges.sort_by(|a, b| b.weight.total_cmp(&a.weight));
        edges
            .into_iter()
            .map(|e| {
                let other = if outgoing { &e.to } else { &e.from };
                WebLink {
                    target: other.clone(),
                    title: titles
                        .get(other.as_str())
                        .copied()
                        .unwrap_or("")
                        .to_string(),
                    relation: e.relation.clone(),
                    weight: e.weight,
                    summary: e.summary.clone(),
                }
            })
            .collect()
    };
    graph
        .nodes
        .iter()
        .map(|n| WebNote {
            outgoing: links(outgoing.get(n.id.as_str()), true),
            backlinks: links(incoming.get(n.id.as_str()), false),
        })
        .collect()
}

/// `Double.toString` of `v` for the values `markdown` writes: plain with a fraction for 1e-3 <= |v| < 1e7, else the `1.0E7` form.
fn java_double(v: f64) -> String {
    if v == 0.0 {
        return "0.0".to_string();
    }
    if (1e-3..1e7).contains(&v.abs()) {
        return format!("{v:?}");
    }
    let sci = format!("{v:e}");
    let (mantissa, exponent) = sci.split_once('e').unwrap_or((&sci, "0"));
    let mantissa = if mantissa.contains('.') {
        mantissa.to_string()
    } else {
        format!("{mantissa}.0")
    };
    format!("{mantissa}E{exponent}")
}

/// `MemoryWeb.markdown(note)`: the note of `node` as a markdown file Obsidian opens as it is.
pub fn markdown(node: &WebNode, note: &WebNote) -> String {
    let mut out = String::new();
    out.push_str("---\n");
    out.push_str(&format!("id: {}\n", node.id));
    out.push_str(&format!("group: {}\n", node.group.name()));
    out.push_str(&format!("kind: {}\n", node.kind));
    out.push_str(&format!(
        "size: {}\n",
        java_double(f64::from((node.size * 100.0) as i32) / 100.0)
    ));
    out.push_str(&format!("created: {}\n", node.created_at));
    if !node.sources.is_empty() {
        out.push_str("sources:\n");
        for s in &node.sources {
            out.push_str(&format!("  - \"{}\"\n", s.replace('"', "'")));
        }
    }
    out.push_str("---\n\n");
    out.push_str(&format!("# {}\n\n", node.title));
    // A `[[` in the memory's own words must not become a link in Obsidian: only the links below are links.
    out.push_str(
        &trim(&node.text)
            .replace("[[", "\\[\\[")
            .replace("]]", "\\]\\]"),
    );
    out.push('\n');
    for (heading, links) in [("Links", &note.outgoing), ("Backlinks", &note.backlinks)] {
        if links.is_empty() {
            continue;
        }
        out.push_str(&format!("\n## {heading}\n"));
        for link in links {
            out.push_str(&format!("- [[{}]] ({})", link.title, link.relation));
            if let Some(summary) = link.summary.as_deref().filter(|s| !is_blank(s)) {
                out.push_str(" \u{2014} ");
                out.push_str(&trim(summary).replace('\n', " "));
            }
            out.push('\n');
        }
    }
    out
}

/// `spatialMemoryGraph(graph)` with its node limit as a parameter: valid nodes only (the first of equal ids, a size that is not finite
/// and non-negative read as 0), the `limit` largest (ties by id) in their original order, and the edges among them that are not a node's
/// own with their weight finite and within 0..1. The titles are the whole graph's.
pub fn spatial(graph: &WebGraph, limit: usize) -> WebGraph {
    let mut seen: HashSet<&str> = HashSet::new();
    let mut nodes: Vec<WebNode> = graph
        .nodes
        .iter()
        .filter(|n| seen.insert(n.id.as_str()))
        .map(|n| {
            let mut n = n.clone();
            if !(n.size.is_finite() && n.size >= 0.0) {
                n.size = 0.0;
            }
            n
        })
        .collect();
    if nodes.len() > limit {
        let mut order: Vec<usize> = (0..nodes.len()).collect();
        order.sort_by(|&a, &b| {
            nodes[b]
                .size
                .total_cmp(&nodes[a].size)
                .then_with(|| nodes[a].id.cmp(&nodes[b].id))
        });
        let keep: HashSet<usize> = order.into_iter().take(limit).collect();
        let mut index = 0;
        nodes.retain(|_| {
            index += 1;
            keep.contains(&(index - 1))
        });
    }
    let ids: HashSet<&str> = nodes.iter().map(|n| n.id.as_str()).collect();
    let edges = graph
        .edges
        .iter()
        .filter(|e| ids.contains(e.from.as_str()) && ids.contains(e.to.as_str()) && e.from != e.to)
        .map(|e| {
            let mut e = e.clone();
            e.weight = if e.weight.is_finite() {
                e.weight.clamp(0.0, 1.0)
            } else {
                0.0
            };
            e
        })
        .collect();
    WebGraph { nodes, edges }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn raw(kind: &str, text: &str) -> Raw {
        Raw {
            id: "x".into(),
            group: WebGroup::Summary,
            kind: kind.into(),
            base: text.into(),
            text: text.into(),
            size: 1.0,
            created_at: 0,
            sources: Vec::new(),
        }
    }

    fn node(id: &str, title: &str, text: &str, size: f32, sources: &[&str]) -> WebNode {
        WebNode {
            id: id.into(),
            group: WebGroup::Summary,
            kind: "Summary".into(),
            title: title.into(),
            text: text.into(),
            size,
            created_at: 1,
            sources: sources.iter().map(|s| s.to_string()).collect(),
        }
    }

    fn ids(nodes: Vec<&WebNode>) -> Vec<&str> {
        nodes.into_iter().map(|n| n.id.as_str()).collect()
    }

    #[test]
    fn a_title_that_holds_the_word_comes_before_a_body_that_does() {
        let field = "The field at the bottom.";
        let mut nodes = vec![
            node("a", "Where the goal is entered", field, 1.0, &[]),
            node(
                "b",
                "Retries",
                "A goal that fails is retried twice.",
                3.0,
                &[],
            ),
            node("c", "Goal wording", "Say what, not how.", 2.0, &[]),
            node("d", "Colour", "Teal.", 1.0, &[]),
        ];
        let web = |nodes: &[WebNode]| WebGraph {
            nodes: nodes.to_vec(),
            edges: vec![],
        };
        assert_eq!(ids(matches(&web(&nodes), "goal")), ["c", "a", "b"]);
        assert!(matches(&web(&nodes), "  ").is_empty());
        assert!(matches(&web(&nodes), "zebra").is_empty());
        nodes.extend((0..50).map(|i| node(&format!("n{i}"), &format!("Goal {i}"), "", 1.0, &[])));
        assert_eq!(
            matches(&web(&nodes), "goal").len(),
            53,
            "every match is found"
        );
    }

    #[test]
    fn what_an_episode_made_is_its_own_node_and_those_that_name_it() {
        let nodes = [
            ("episode:ep-1", &[][..]),
            ("node:own", &["ep-1 (sess)"][..]),
            ("node:bare", &["ep-1"][..]),
            ("node:theirs", &["ep-10 (sess)"][..]),
            ("node:stray", &[][..]),
        ];
        let web = WebGraph {
            nodes: nodes
                .map(|(id, from)| node(id, id, "t", 0.5, from))
                .to_vec(),
            edges: vec![],
        };
        let made = made_from(&web, &HashSet::from(["ep-1"]));
        assert_eq!(ids(made), ["episode:ep-1", "node:own", "node:bare"]);
    }

    const RULES: &str = "- Do not treat the Antagonist's findings as automatically right: Glee once fabricated a finding, so verify before acting. The Antagonist must run cold. - Always check whether a CI failure was Kotlin or NDK.";

    #[test]
    fn identical_sides_are_shown_once_and_the_stored_text_is_kept() {
        let stored = format!("{RULES}\n{RULES}");
        let shown = pair_display(&stored);
        assert_eq!(shown, RULES);
        assert_eq!(stored.matches("Antagonist must run cold").count(), 2);
    }

    #[test]
    fn a_side_inside_the_other_collapses_to_the_larger() {
        let a = "Cache moved to the new runner. CI restores it on every push.";
        let b = "Cache moved to the new runner.";
        assert_eq!(pair_display(&format!("{b}\n{a}")), a);
        assert_eq!(pair_display(&format!("{a}\n{b}")), a);
    }

    #[test]
    fn a_partly_repeated_side_keeps_only_its_own_sentences() {
        let shown = pair_display(
            "Cache moved to the new runner. It is faster.\nCache moved to the new runner. CI restores it.",
        );
        assert_eq!(
            shown,
            "Cache moved to the new runner. It is faster.\nCI restores it."
        );
    }

    #[test]
    fn distinct_sides_and_other_shapes_are_unchanged() {
        for text in [
            "cache moved to the new runner\nCI restores it every push",
            "tags\nnames",
            "no sides here",
        ] {
            assert_eq!(pair_display(text), text);
        }
        assert_eq!(pair_display("one thing\none thing"), "one thing");
    }

    #[test]
    fn a_title_is_the_first_sentence_without_marks_and_never_blank() {
        assert_eq!(
            title_of(&raw(
                "Fact",
                "- Do not treat findings as automatically right. Then more."
            )),
            "Do not treat findings as automatically right"
        );
        assert_eq!(
            title_of(&raw("Fact", "# Heading line\nbody")),
            "Heading line"
        );
        assert_eq!(
            title_of(&raw("Fact", "e.g. a short one, still going on")),
            "e.g. a short one, still going on"
        );
        assert_eq!(title_of(&raw("Fact", "   \n ")), "Fact");
        assert_eq!(title_of(&raw("Fact", "***")), "Fact");
    }

    #[test]
    fn a_title_is_told_apart_by_the_last_characters_of_an_id() {
        let named = |id: &str| Raw {
            id: id.into(),
            ..raw("Fact", "Same words")
        };
        let titles = titles_for(&[
            named("a"),
            named("b"),
            named("id-é\u{1F600}bcde"),
            named("z"),
        ]);
        assert_eq!(
            titles,
            [
                "Same words",
                "Same words (Fact)",
                "Same words (é\u{1F600}bcde)",
                "Same words (z)"
            ]
        );
    }

    #[test]
    fn a_title_is_cut_by_characters() {
        let title = title_of(&raw("Fact", &"\u{1F600}".repeat(TITLE_MAX + 5)));
        assert!(title.starts_with(&"\u{1F600}".repeat(TITLE_MAX)));
        assert!(!title.contains(&"\u{1F600}".repeat(TITLE_MAX + 1)));
    }

    #[test]
    fn a_pair_summary_is_titled_from_its_first_side() {
        let pair = raw(
            "PairSummary",
            "Cache moved to the new runner. More.\nCI restores it.",
        );
        assert_eq!(title_of(&pair), "Cache moved to the new runner");
        let contrast = raw("PairSummary", "use tabs everywhere\nuse spaces");
        assert_eq!(title_of(&contrast), "use tabs everywhere");
        let identical = raw(
            "PairSummary",
            &shown_text(MemoryNodeKind::PairSummary, &format!("{RULES}\n{RULES}")),
        );
        assert!(title_of(&identical).starts_with("Do not treat the Antagonist"));
    }
}
