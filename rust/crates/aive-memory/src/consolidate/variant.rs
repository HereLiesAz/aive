//! The engine's deterministic contrast step and the variant register it fills (`MemoryVariantRegister.kt`).
//!
//! For each memory of a finished episode, nearby memories of the same kind that share a content word are compared with
//! [`contrast::between`]. Each contrast adds, append-only: a **divergence marker** (`Diverges`) between the two memories (structural and
//! advisory, never a verdict) and the **variant register** for the frame: a `Frame` node, one `Variant` node per filler (`VariantOf` to
//! the frame), and an `Attests` edge from each memory to the variant it states, carrying age and context. Nothing here ranks a filler
//! as correct, removes, edits or hides a memory; writing the register twice is a no-op, since every id derives from content.
//!
//! Repeated actions of one frame fold into slots (the action fold, [`super::action`]); between actions the only contrast is the same
//! call with the same values that ran and failed. [`ActionIndex`] is the contrast step's view of the bank's actions.

use std::collections::{BTreeMap, HashMap, HashSet};

use super::action::ActionIndex;
use super::contrast::{self, ContrastLexicon};
use super::kt::{cmp_utf16, is_not_blank, stable_hash};
use super::model::Batch;
use super::model::{Bank, Edge, Episode, Node, NodeKind, Relation};

pub const FRAME_KEY: &str = "frameKey";
pub const FILLER_KEY: &str = "filler";
pub const SUBJECT: &str = "subject";
pub const RECORDED_AT: &str = "recordedAt";
pub const EPISODE_AT: &str = "episodeAt";
pub const EVENT_AT: &str = "eventAt";

/// `ActionFold.derivedFromAction`: every section the memory comes from is an action's.
pub fn derived_from_action(node: &Node, sections: &HashSet<String>) -> bool {
    !sections.is_empty()
        && !node.source_section_ids.is_empty()
        && node.source_section_ids.iter().all(|s| sections.contains(s))
}

/// The first `\b(19|20)\d\d-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])\b` in `text` as written, for `eventAt`.
fn stated_date(text: &str) -> Option<String> {
    let c: Vec<char> = text.chars().collect();
    let word = |ch: char| ch.is_ascii_alphanumeric() || ch == '_';
    let digit = |i: usize| c.get(i).is_some_and(char::is_ascii_digit);
    let num =
        |i: usize, n: usize| -> u32 { c[i..i + n].iter().collect::<String>().parse().unwrap() };
    (0..c.len()).find_map(|i| {
        if (i > 0 && word(c[i - 1]))
            || i + 10 > c.len()
            || !((c[i] == '1' && c[i + 1] == '9') || (c[i] == '2' && c[i + 1] == '0'))
        {
            return None;
        }
        let shaped = digit(i + 2)
            && digit(i + 3)
            && c[i + 4] == '-'
            && digit(i + 5)
            && digit(i + 6)
            && c[i + 7] == '-'
            && digit(i + 8)
            && digit(i + 9);
        let bounded = !(i + 10 < c.len() && word(c[i + 10]));
        (shaped
            && bounded
            && (1..=12).contains(&num(i + 5, 2))
            && (1..=31).contains(&num(i + 8, 2)))
        .then(|| c[i..i + 10].iter().collect())
    })
}

/// `MemoryVariantRegister.attestation`: age (record time, episode times, the date the text states), context (sessions, project, run, task,
/// role), subject and source episodes. Empty values are left out.
pub fn attestation(
    memory: &Node,
    subject: &str,
    episodes_by_id: &HashMap<String, &Episode>,
) -> BTreeMap<String, String> {
    let episodes: Vec<&Episode> = memory
        .source_episode_ids
        .iter()
        .filter_map(|id| episodes_by_id.get(id.as_str()).copied())
        .collect();
    let joined = |values: Vec<Option<String>>| {
        let mut seen = HashSet::new();
        values
            .into_iter()
            .flatten()
            .filter(|v| is_not_blank(v))
            .filter(|v| seen.insert(v.clone()))
            .collect::<Vec<_>>()
            .join(",")
    };
    let mut out = BTreeMap::new();
    out.insert(RECORDED_AT.to_string(), memory.created_at.to_string());
    out.insert(
        EPISODE_AT.to_string(),
        joined(
            episodes
                .iter()
                .map(|e| Some(e.created_at.to_string()))
                .collect(),
        ),
    );
    if let Some(date) = stated_date(&memory.text) {
        out.insert(EVENT_AT.to_string(), date);
    }
    out.insert(SUBJECT.to_string(), subject.to_string());
    out.insert(
        "sourceEpisodeIds".to_string(),
        joined(
            memory
                .source_episode_ids
                .iter()
                .cloned()
                .map(Some)
                .collect(),
        ),
    );
    out.insert(
        "sessions".to_string(),
        joined(
            episodes
                .iter()
                .map(|e| Some(e.source_session_id.clone()))
                .collect(),
        ),
    );
    out.insert(
        "projectId".to_string(),
        joined(episodes.iter().map(|e| e.project_id.clone()).collect()),
    );
    out.insert(
        "workflowRunId".to_string(),
        joined(episodes.iter().map(|e| e.workflow_run_id.clone()).collect()),
    );
    out.insert(
        "taskRunId".to_string(),
        joined(episodes.iter().map(|e| e.task_run_id.clone()).collect()),
    );
    out.insert(
        "roleId".to_string(),
        joined(episodes.iter().map(|e| e.role_id.clone()).collect()),
    );
    out.retain(|_, v| !v.is_empty());
    out
}

fn claims_of(bank: &Bank) -> Vec<&Node> {
    bank.nodes.iter().filter(|n| n.kind.is_claim()).collect()
}

/// `MemoryVariantRegister.mutationFor`: the contrast step for the memories of one finished episode.
pub fn mutation_for(
    bank: &Bank,
    episode_id: &str,
    now: i64,
    actions: &ActionIndex,
    lexicon: Option<&dyn ContrastLexicon>,
) -> Batch {
    let claims = claims_of(bank);
    let own: Vec<&Node> = claims
        .iter()
        .copied()
        .filter(|n| n.source_episode_ids.iter().any(|e| e == episode_id))
        .collect();
    contrast_mutation(bank, &claims, &own, now, actions, lexicon, &|_, _| true)
}

/// The contrast step for a merge. `sides` are the memory ids each married lineage holds (a
/// memory of a common ancestor is on every side). Every claim is compared with claims of the other sides only.
pub fn merge_mutation_for(
    bank: &Bank,
    sides: &[HashSet<String>],
    now: i64,
    actions: &ActionIndex,
    lexicon: Option<&dyn ContrastLexicon>,
) -> Batch {
    if sides.len() < 2 {
        return Batch::default();
    }
    let claims = claims_of(bank);
    let apart = |a: &str, b: &str| {
        sides.iter().any(|s| s.contains(a) && !s.contains(b))
            && sides.iter().any(|s| s.contains(b) && !s.contains(a))
    };
    let members: HashSet<&str> = sides.iter().flatten().map(String::as_str).collect();
    let own: Vec<&Node> = claims
        .iter()
        .copied()
        .filter(|n| members.contains(n.id.as_str()))
        .collect();
    contrast_mutation(bank, &claims, &own, now, actions, lexicon, &|a, b| {
        apart(&a.id, &b.id)
    })
}

fn contrast_mutation(
    bank: &Bank,
    claims: &[&Node],
    own: &[&Node],
    now: i64,
    actions: &ActionIndex,
    lexicon: Option<&dyn ContrastLexicon>,
    comparable: &dyn Fn(&Node, &Node) -> bool,
) -> Batch {
    if own.is_empty() {
        return Batch::default();
    }
    let episodes_by_id: HashMap<String, &Episode> =
        bank.episodes.iter().map(|e| (e.id.clone(), e)).collect();
    let existing_nodes: HashSet<&str> = bank.nodes.iter().map(|n| n.id.as_str()).collect();
    let existing_edges: HashSet<&str> = bank.edges.iter().map(|e| e.id.as_str()).collect();
    // The content words each claim is compared on, and how often it says each.
    let words: HashMap<&str, HashMap<String, usize>> = claims
        .iter()
        .map(|n| (n.id.as_str(), contrast::content_counts(&n.text)))
        .collect();
    let mut postings: HashMap<&str, Vec<&Node>> = HashMap::new();
    for node in claims {
        for word in words[node.id.as_str()].keys() {
            postings.entry(word).or_default().push(node);
        }
    }

    let mut batch = Batch::default();
    let mut new_nodes: HashSet<String> = HashSet::new();
    let mut new_edges: HashSet<String> = HashSet::new();
    let mut compared: HashSet<String> = HashSet::new();
    let sections = actions.sections();
    let add_node = |batch: &mut Batch, new_nodes: &mut HashSet<String>, node: Node| {
        if !existing_nodes.contains(node.id.as_str()) && new_nodes.insert(node.id.clone()) {
            batch.nodes.push(node);
        }
    };
    let add_edge = |batch: &mut Batch, new_edges: &mut HashSet<String>, edge: Edge| {
        if !existing_edges.contains(edge.id.as_str()) && new_edges.insert(edge.id.clone()) {
            batch.edges.push(edge);
        }
    };

    for &node in own {
        let mine = &words[node.id.as_str()];
        let mut shared: HashMap<&str, (&Node, usize)> = HashMap::new();
        for (word, &said) in mine {
            for &other in &postings[word.as_str()] {
                if other.id != node.id && other.kind == node.kind && comparable(node, other) {
                    let theirs = words[other.id.as_str()][word];
                    shared.entry(&other.id).or_insert((other, 0)).1 += said.min(theirs);
                }
            }
        }
        let mut others: Vec<(&Node, usize)> = shared.into_values().collect();
        others.sort_by(|a, b| b.1.cmp(&a.1).then(cmp_utf16(&a.0.id, &b.0.id)));
        for (other, in_common) in others {
            let (left, right) = if cmp_utf16(&node.id, &other.id).is_le() {
                (node, other)
            } else {
                (other, node)
            };
            if !compared.insert(format!("{}\u{0}{}", left.id, right.id)) {
                continue;
            }
            let found = match actions.contrast(&left.id, &right.id) {
                Some(result) => result,
                None if derived_from_action(left, sections)
                    && derived_from_action(right, sections) =>
                {
                    None
                }
                // Too few words in common for a frame: the comparison itself would say so.
                None if !contrast::may_share_a_frame(
                    in_common,
                    mine,
                    &words[other.id.as_str()],
                ) =>
                {
                    None
                }
                None => contrast::between(&left.text, &right.text, lexicon),
            };
            let Some(c) = found else { continue };
            let frame_id = format!("frame:{}", stable_hash(&c.frame_key));
            let mut frame = Node::new(&frame_id, NodeKind::Frame, &c.frame_text, now);
            frame.metadata = BTreeMap::from([
                (FRAME_KEY.to_string(), c.frame_key.clone()),
                (SUBJECT.to_string(), c.subject.clone()),
            ]);
            add_node(&mut batch, &mut new_nodes, frame);
            let mut diverges = Edge::new(
                &format!("diverges:{}|{}", left.id, right.id),
                &left.id,
                &right.id,
                Relation::Diverges,
                1.0,
                now,
            );
            diverges.metadata = BTreeMap::from([
                ("basis".to_string(), "contrast".to_string()),
                (FRAME_KEY.to_string(), c.frame_key.clone()),
                ("frameId".to_string(), frame_id.clone()),
                ("fromFiller".to_string(), c.left_filler.clone()),
                ("toFiller".to_string(), c.right_filler.clone()),
            ]);
            add_edge(&mut batch, &mut new_edges, diverges);
            for (memory, (key, text)) in [
                (left, (&c.left_filler, &c.left_filler_text)),
                (right, (&c.right_filler, &c.right_filler_text)),
            ] {
                // One side may say nothing where the other says something: there is no filler to register.
                if !is_not_blank(text) {
                    continue;
                }
                let variant_id = format!(
                    "variant:{}",
                    stable_hash(&format!("{}\u{0}{}", c.frame_key, key))
                );
                let mut variant = Node::new(&variant_id, NodeKind::Variant, text, now);
                variant.metadata = BTreeMap::from([
                    (FRAME_KEY.to_string(), c.frame_key.clone()),
                    (FILLER_KEY.to_string(), key.clone()),
                ]);
                add_node(&mut batch, &mut new_nodes, variant);
                add_edge(
                    &mut batch,
                    &mut new_edges,
                    Edge::new(
                        &format!("variantof:{variant_id}"),
                        &variant_id,
                        &frame_id,
                        Relation::VariantOf,
                        1.0,
                        now,
                    ),
                );
                let mut attests = Edge::new(
                    &format!("attests:{}|{variant_id}", memory.id),
                    &memory.id,
                    &variant_id,
                    Relation::Attests,
                    1.0,
                    now,
                );
                attests.metadata = attestation(memory, &c.subject, &episodes_by_id);
                add_edge(&mut batch, &mut new_edges, attests);
            }
        }
    }
    batch
}

#[cfg(test)]
mod tests {
    use super::*;

    fn bank(texts: &[(&str, &str, &str)]) -> Bank {
        let mut bank = Bank::default();
        for (id, episode, text) in texts {
            let mut node = Node::new(id, NodeKind::Context, text, 1);
            node.source_episode_ids = vec![episode.to_string()];
            bank.nodes.push(node);
        }
        bank
    }

    fn marked(batch: &Batch) -> Vec<(&str, &str)> {
        let pairs = batch
            .edges
            .iter()
            .filter(|e| e.relation == Relation::Diverges);
        pairs.map(|e| (e.from.as_str(), e.to.as_str())).collect()
    }

    #[test]
    fn a_contrast_is_marked_and_each_side_registered_in_its_own_words() {
        let bank = bank(&[
            ("a", "e1", "The server listens on port 8080"),
            ("b", "e2", "The server listens on port 9090"),
        ]);
        let batch = mutation_for(&bank, "e2", 5, &ActionIndex::none(), None);
        assert_eq!(marked(&batch), [("a", "b")]);
        let mut fillers: Vec<&str> = batch
            .nodes
            .iter()
            .filter(|n| n.kind == NodeKind::Variant)
            .map(|n| n.text.as_str())
            .collect();
        fillers.sort_unstable();
        assert_eq!(fillers, ["8080", "9090"]);
    }

    #[test]
    fn a_side_that_says_nothing_is_marked_but_gets_no_made_up_filler() {
        let bank = bank(&[
            ("a", "e1", "The cache is shared"),
            ("b", "e2", "The cache is not shared"),
        ]);
        let batch = mutation_for(&bank, "e2", 5, &ActionIndex::none(), None);
        assert_eq!(marked(&batch), [("a", "b")]);
        let fillers = batch.nodes.iter().filter(|n| n.kind == NodeKind::Variant);
        assert_eq!(
            fillers.map(|n| n.text.as_str()).collect::<Vec<_>>(),
            ["not"]
        );
    }

    #[test]
    fn every_memory_with_the_frame_is_compared_however_many_there_are() {
        let texts: Vec<(String, String)> = (0..120)
            .map(|i| {
                (
                    format!("m{i:03}"),
                    format!("The server listens on port {}", 1000 + i),
                )
            })
            .collect();
        let mut rows: Vec<(&str, &str, &str)> = texts
            .iter()
            .map(|(id, t)| (id.as_str(), "e1", t.as_str()))
            .collect();
        rows.push(("new", "e2", "The server listens on port 9090"));
        let batch = mutation_for(&bank(&rows), "e2", 5, &ActionIndex::none(), None);
        assert_eq!(marked(&batch).len(), 120);
    }

    #[test]
    fn a_merge_compares_only_across_the_lineages_it_joins() {
        let bank = bank(&[
            ("a", "e1", "The server listens on port 8080"),
            ("b", "e1", "The server listens on port 9090"),
            ("c", "e2", "The server listens on port 7070"),
        ]);
        let side = |ids: &[&str]| ids.iter().map(|s| s.to_string()).collect::<HashSet<_>>();
        let sides = [side(&["a", "b"]), side(&["c"])];
        let batch = merge_mutation_for(&bank, &sides, 5, &ActionIndex::none(), None);
        let mut pairs = marked(&batch);
        pairs.sort_unstable();
        assert_eq!(pairs, [("a", "c"), ("b", "c")]);
    }
}
