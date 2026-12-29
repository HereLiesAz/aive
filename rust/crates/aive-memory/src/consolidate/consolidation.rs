//! Consolidation: similar memories become one text made from all of them.
//!
//! Memories are grouped by the graph and the vectors alone: a `SimilarTo` link at the policy's weight joins two memories of one kind, and
//! a connected group larger than the kind's limit is consolidated. The new memory says what every member says in a little less than
//! they take together ([`text_of`]): two sentences become one text with the words of both, a little shorter than the two. Nothing is chosen
//! between, marked or removed: the members stay as they are, linked from the new memory (`ConsolidatedFrom`), and the new memory takes
//! over their links to the rest of the bank, so it can be consolidated again later.

use std::collections::{BTreeMap, HashMap, HashSet};

use super::kt::{cmp_f32, cmp_utf16, len16, stable_hash};
use super::model::{Bank, Batch, Edge, Node, Policy, Relation};
use super::rewrite::normalize;
use super::sentences::memory_sentences;
use super::time::{occurrences, time_range_metadata, version_valid_from, MEMORY_OCCURRENCES};

/// Between the texts of two members.
const SEPARATOR: &str = "\n";

/// The groups of similar memories to consolidate. Memories already
/// consolidated, of an episode in `protected_episode_ids` (still being worked on) or of another project are not grouped.
pub fn groups<'a>(
    bank: &'a Bank,
    policy: &Policy,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
) -> Vec<Vec<&'a Node>> {
    let consolidated: HashSet<&str> = bank
        .edges
        .iter()
        .filter(|e| e.relation == Relation::ConsolidatedFrom)
        .map(|e| e.to.as_str())
        .collect();
    let projects: HashMap<&str, Option<&str>> = bank
        .episodes
        .iter()
        .map(|e| (e.id.as_str(), e.project_id.as_deref()))
        .collect();
    let open: HashMap<&str, &Node> = bank
        .nodes
        .iter()
        .filter(|n| {
            n.kind.is_clerk_memory()
                && !consolidated.contains(n.id.as_str())
                && !n.source_episode_ids.is_empty()
                && n.source_episode_ids.iter().all(|e| {
                    !protected_episode_ids.contains(e)
                        && projects.get(e.as_str()) == Some(&project_id)
                })
        })
        .map(|n| (n.id.as_str(), n))
        .collect();

    let mut similar: HashMap<&str, Vec<(&str, f32)>> = HashMap::new();
    for edge in &bank.edges {
        if edge.relation != Relation::SimilarTo || edge.weight < policy.minimum_similarity_weight {
            continue;
        }
        let (from, to) = (edge.from.as_str(), edge.to.as_str());
        if matches!((open.get(from), open.get(to)), (Some(a), Some(b)) if a.kind == b.kind) {
            similar.entry(from).or_default().push((to, edge.weight));
            similar.entry(to).or_default().push((from, edge.weight));
        }
    }
    for links in similar.values_mut() {
        links.sort_by(|a, b| cmp_f32(b.1, a.1).then(cmp_utf16(a.0, b.0)));
    }

    let mut starts: Vec<&Node> = similar.keys().map(|id| open[id]).collect();
    starts.sort_by(|a, b| arrival(a, b));
    let mut visited: HashSet<&str> = HashSet::new();
    let mut out: Vec<Vec<&Node>> = Vec::new();
    for start in starts {
        if !visited.insert(&start.id) {
            continue;
        }
        let mut members: Vec<&Node> = vec![start];
        let mut at = 0;
        while at < members.len() {
            for (next, _) in &similar[members[at].id.as_str()] {
                if visited.insert(next) {
                    members.push(open[next]);
                }
            }
            at += 1;
        }
        if members.len() > policy.threshold(start.kind) {
            out.push(members);
        }
    }
    out
}

fn arrival(a: &Node, b: &Node) -> std::cmp::Ordering {
    a.created_at
        .cmp(&b.created_at)
        .then(cmp_utf16(&a.id, &b.id))
}

/// A sentence of the new text.
struct Said {
    /// Its words, before others were set beside it.
    words: Vec<String>,
    text: String,
}

/// The words two sentences share before they are taken to say something of the same thing.
const SHARED_OPENING: usize = 2;
/// Words that carry nothing of their own: the first to go.
const SMALL_WORDS: &[&str] = &[
    "the", "a", "an", "of", "that", "which", "very", "just", "really",
];
/// Words that turn a sentence round: none is ever left out.
const TURNING_WORDS: &[&str] = &[
    "not", "no", "never", "none", "without", "cannot", "nor", "only", "except", "unless", "but",
];

fn key(word: &str) -> String {
    word.trim_matches(|c: char| !c.is_alphanumeric())
        .to_lowercase()
}

/// One text that says what all of `members` say, a little shorter (a tenth) than they are together. What several say is said once, and a
/// sentence that opens as an earlier one does is joined to it: "The port is 8080 on staging." and "The port is 9090 on staging." are "The
/// port is 8080 on staging; 9090.". If that is still too long, words go one at a time from wherever they carry least ([`tighten`]).
pub fn text_of(members: &[&Node]) -> String {
    let mut heard: HashSet<String> = HashSet::new();
    let mut parts: Vec<Vec<Said>> = Vec::new();
    for node in members {
        if !heard.insert(normalize(&node.text)) {
            continue;
        }
        let sentences = memory_sentences(&node.text);
        let new: Vec<&String> = sentences
            .iter()
            .filter(|s| heard.insert(normalize(s)) || sentences.len() == 1)
            .collect();
        let mut part: Vec<Said> = Vec::new();
        if new.len() == sentences.len() && node.text.trim().contains('\n') {
            // Lines are kept as written: a list, or code.
            part.push(Said {
                words: Vec::new(),
                text: node.text.trim().to_string(),
            });
        } else {
            for sentence in new {
                let text = sentence.trim().to_string();
                let words: Vec<String> = text.split_whitespace().map(key).collect();
                if !parts
                    .iter_mut()
                    .flatten()
                    .any(|said| join(said, &words, &text))
                {
                    part.push(Said { words, text });
                }
            }
        }
        if !part.is_empty() {
            parts.push(part);
        }
    }
    let together: usize = members.iter().map(|n| len16(&n.text)).sum();
    let parts: Vec<String> = parts
        .iter()
        .map(|part| {
            let texts: Vec<&str> = part.iter().map(|s| s.text.as_str()).collect();
            texts.join(" ")
        })
        .collect();
    tighten(&parts, together - together.div_ceil(10))
}

/// Joins a sentence to `said` when both open the same way: what only the new one says is added, what both say stays said once.
fn join(said: &mut Said, words: &[String], text: &str) -> bool {
    let opening = said
        .words
        .iter()
        .zip(words)
        .take_while(|(a, b)| a == b)
        .count();
    if opening < SHARED_OPENING || said.words[..opening].iter().all(|w| w.chars().count() < 4) {
        return false;
    }
    let ending = said.words[opening..]
        .iter()
        .rev()
        .zip(words[opening..].iter().rev())
        .take_while(|(a, b)| a == b)
        .count();
    let own: Vec<&str> = text.split_whitespace().collect();
    let added = own[opening..own.len() - ending]
        .join(" ")
        .trim_end_matches(['.', '!', '?', ',', ';', ':'])
        .to_string();
    if added.is_empty() {
        return true;
    }
    let end = said
        .text
        .chars()
        .last()
        .filter(|c| matches!(c, '.' | '!' | '?'));
    let before = end.map_or(said.text.as_str(), |c| said.text.trim_end_matches(c));
    // The new one goes on where the other stopped, or stands beside it.
    let between = if opening == said.words.len() {
        " "
    } else {
        "; "
    };
    said.text = format!(
        "{before}{between}{added}{}",
        end.map(String::from).unwrap_or_default()
    );
    if opening == said.words.len() {
        said.words = words.to_vec();
    }
    true
}

/// `parts` in at most `limit` characters. Words are left out one at a time: small words, then words another part says too, then the
/// shortest. A number, a word that turns the sentence round and one that ends a phrase stay, and so do the last two words of a part.
fn tighten(parts: &[String], limit: usize) -> String {
    struct Word<'a> {
        part: usize,
        /// The word with the space after it.
        text: &'a str,
        key: String,
    }
    let mut words: Vec<Word<'_>> = Vec::new();
    for (part, text) in parts.iter().enumerate() {
        for word in text.split_inclusive(char::is_whitespace) {
            words.push(Word {
                part,
                text: word,
                key: key(word),
            });
        }
    }
    let mut length: usize = parts.iter().map(|p| len16(p)).sum::<usize>()
        + parts.len().saturating_sub(1) * len16(SEPARATOR);
    let mut left: Vec<usize> = vec![0; parts.len()];
    let mut said_by: HashMap<&str, HashSet<usize>> = HashMap::new();
    for word in &words {
        left[word.part] += 1;
        said_by.entry(&word.key).or_default().insert(word.part);
    }
    let mut order: Vec<usize> = (0..words.len())
        .filter(|i| {
            let word = &words[*i];
            let bare = word.text.trim_end();
            !word.key.is_empty()
                && bare.chars().all(char::is_alphabetic)
                && !word.text.ends_with('\n')
                && !TURNING_WORDS.contains(&word.key.as_str())
        })
        .collect();
    order.sort_by_key(|i| {
        let word = &words[*i];
        let carries = if SMALL_WORDS.contains(&word.key.as_str()) {
            0
        } else if said_by[word.key.as_str()].len() > 1 {
            1
        } else {
            2
        };
        (carries, word.key.chars().count(), *i)
    });
    let mut out: HashSet<usize> = HashSet::new();
    for i in order {
        if length <= limit {
            break;
        }
        let part = words[i].part;
        if left[part] > 2 {
            left[part] -= 1;
            length -= len16(words[i].text);
            out.insert(i);
        }
    }
    let mut said: Vec<String> = vec![String::new(); parts.len()];
    for (i, word) in words.iter().enumerate() {
        if !out.contains(&i) {
            said[word.part].push_str(word.text);
        }
    }
    said.iter()
        .map(|s| s.trim())
        .collect::<Vec<_>>()
        .join(SEPARATOR)
}

/// Consolidates every group of the bank: a new memory for each, linked to its members and in their place in the graph.
pub fn consolidate(
    bank: &Bank,
    policy: &Policy,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
    now: i64,
) -> Batch {
    let groups = groups(bank, policy, protected_episode_ids, project_id);
    let mut batch = Batch::default();
    let mut into: HashMap<&str, String> = HashMap::new();
    for mut members in groups {
        members.sort_by(|a, b| arrival(a, b));
        let ids: Vec<String> = members.iter().map(|n| n.id.clone()).collect();
        let node = memory_of(bank, &members, &ids, now);
        for member in &members {
            into.insert(&member.id, node.id.clone());
            batch.edges.push(Edge::new(
                &format!("{}:from:{}", node.id, member.id),
                &node.id,
                &member.id,
                Relation::ConsolidatedFrom,
                1.0,
                now,
            ));
        }
        batch.nodes.push(node);
    }
    if !into.is_empty() {
        batch.edges.extend(carried_links(bank, &into, now));
    }
    batch
}

fn memory_of(bank: &Bank, members: &[&Node], ids: &[String], now: i64) -> Node {
    let mut sorted: Vec<&str> = ids.iter().map(String::as_str).collect();
    sorted.sort_by(|a, b| cmp_utf16(a, b));
    let distinct = |of: &dyn Fn(&Node) -> Vec<String>| {
        let mut seen = HashSet::new();
        members
            .iter()
            .flat_map(|n| of(n))
            .filter(|id| seen.insert(id.clone()))
            .collect::<Vec<_>>()
    };
    let mut metadata: BTreeMap<String, String> =
        time_range_metadata(bank, ids).into_iter().collect();
    metadata.insert("semanticSource".into(), "consolidation".into());
    metadata.insert(
        MEMORY_OCCURRENCES.into(),
        occurrences(bank, ids).to_string(),
    );
    Node {
        id: format!("consolidated:{}", stable_hash(&sorted.join("|"))),
        kind: members[0].kind,
        text: text_of(members),
        source_episode_ids: distinct(&|n| n.source_episode_ids.clone()),
        source_section_ids: distinct(&|n| n.source_section_ids.clone()),
        salience: members.iter().map(|n| n.salience).fold(0.0, f32::max),
        confidence: members.iter().map(|n| n.confidence).fold(1.0, f32::min),
        created_at: now,
        metadata,
        valid_from: version_valid_from(bank, ids).unwrap_or(now),
    }
}

/// The members' links to the rest of the bank, from the memory each went into (`into`); the strongest where several members had one.
fn carried_links(bank: &Bank, into: &HashMap<&str, String>, now: i64) -> Vec<Edge> {
    let mut order: Vec<String> = Vec::new();
    let mut carried: HashMap<String, Edge> = HashMap::new();
    for edge in &bank.edges {
        let undirected = matches!(
            edge.relation,
            Relation::SimilarTo | Relation::AssociatedWith | Relation::Diverges
        );
        // An attestation runs from the memory to the variant it states.
        if !undirected && edge.relation != Relation::Attests {
            continue;
        }
        let (from, to) = (into.get(edge.from.as_str()), into.get(edge.to.as_str()));
        if from.is_none() && to.is_none() {
            continue;
        }
        let (mut from, mut to) = (from.unwrap_or(&edge.from), to.unwrap_or(&edge.to));
        if from == to {
            continue;
        }
        if undirected && cmp_utf16(from, to).is_gt() {
            std::mem::swap(&mut from, &mut to);
        }
        let id = format!("carried:{:?}:{from}|{to}", edge.relation);
        match carried.get_mut(&id) {
            Some(kept) => kept.weight = kept.weight.max(edge.weight),
            None => {
                order.push(id.clone());
                carried.insert(
                    id.clone(),
                    Edge {
                        id,
                        from: from.clone(),
                        to: to.clone(),
                        relation: edge.relation,
                        weight: edge.weight,
                        created_at: now,
                        metadata: edge.metadata.clone(),
                    },
                );
            }
        }
    }
    order
        .into_iter()
        .filter_map(|id| carried.remove(&id))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::super::model::{Episode, NodeKind};
    use super::*;

    fn bank(texts: &[&str]) -> Bank {
        let mut bank = Bank {
            episodes: vec![Episode {
                id: "e".into(),
                ..Episode::default()
            }],
            ..Bank::default()
        };
        for (i, text) in texts.iter().enumerate() {
            let mut node = Node::new(&format!("n{i}"), NodeKind::Context, text, i as i64);
            node.source_episode_ids = vec!["e".into()];
            bank.nodes.push(node);
            if i > 0 {
                bank.edges.push(Edge::new(
                    &format!("s{i}"),
                    &format!("n{}", i - 1),
                    &format!("n{i}"),
                    Relation::SimilarTo,
                    0.9,
                    0,
                ));
            }
        }
        bank
    }

    fn policy() -> Policy {
        Policy {
            max_similar_per_kind: vec![(NodeKind::Context, 1)],
            ..Policy::default()
        }
    }

    fn text(texts: &[&str]) -> String {
        let bank = bank(texts);
        text_of(&bank.nodes.iter().collect::<Vec<_>>())
    }

    #[test]
    fn two_sentences_become_one_text_with_the_words_of_both_a_little_shorter_than_the_two() {
        let texts = [
            "The server listens on port 8080 behind the proxy on the staging machine.",
            "The database moved to Postgres because MySQL kept locking the orders table.",
        ];
        let bank = bank(&texts);
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        let [made] = batch.nodes.as_slice() else {
            panic!("{batch:?}")
        };
        for word in [
            "server", "8080", "proxy", "staging", "Postgres", "MySQL", "orders",
        ] {
            assert!(made.text.contains(word), "{word} not in {}", made.text);
        }
        let together = len16(texts[0]) + len16(texts[1]);
        assert!(len16(&made.text) < together, "{}", made.text);
        assert!(len16(&made.text) > together * 7 / 10, "{}", made.text);
        let members: Vec<&str> = batch
            .edges
            .iter()
            .filter(|e| e.relation == Relation::ConsolidatedFrom)
            .map(|e| e.to.as_str())
            .collect();
        assert_eq!(members, ["n0", "n1"]);
    }

    #[test]
    fn memories_that_differ_in_a_value_or_diverge_are_consolidated_like_any_others() {
        let mut bank = bank(&["The port is 8080.", "The port is not 9090."]);
        bank.edges
            .push(Edge::new("d", "n0", "n1", Relation::Diverges, 1.0, 0));
        assert_eq!(
            consolidate(&bank, &policy(), &HashSet::new(), None, 9)
                .nodes
                .len(),
            1
        );
    }

    #[test]
    fn a_sentence_said_by_several_members_is_said_once() {
        let bank = bank(&["Tests pass on main.", "Tests pass on main."]);
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        assert_eq!(batch.nodes[0].text, "Tests pass on main.");
    }

    #[test]
    fn a_consolidated_memory_takes_its_members_links_and_members_are_not_consolidated_twice() {
        let mut bank = bank(&["Alpha runs first here.", "Alpha runs first there."]);
        let mut other = Node::new("z", NodeKind::Phrase, "alpha", 0);
        other.source_episode_ids = vec!["e".into()];
        bank.nodes.push(other);
        bank.edges
            .push(Edge::new("a", "z", "n1", Relation::AssociatedWith, 0.6, 0));
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        assert!(batch
            .edges
            .iter()
            .any(|e| e.relation == Relation::AssociatedWith
                && e.from == batch.nodes[0].id
                && e.to == "z"));
        bank.nodes.extend(batch.nodes);
        bank.edges.extend(batch.edges);
        assert_eq!(
            consolidate(&bank, &policy(), &HashSet::new(), None, 10),
            Batch::default()
        );
    }

    #[test]
    fn sentences_that_open_alike_are_joined_and_say_the_shared_words_once() {
        assert_eq!(
            text(&[
                "The port is 8080 on staging.",
                "The port is 9090 on staging."
            ]),
            "The port is 8080 on staging; 9090."
        );
        assert_eq!(
            text(&["The port is 8080.", "The port is not 9090."]),
            "The port is 8080; not 9090."
        );
        assert_eq!(
            text(&[
                "The build fails.",
                "The build fails on Android.",
                "The build fails on Linux."
            ]),
            "The build fails on Android; Linux."
        );
    }

    #[test]
    fn what_is_left_out_is_never_a_number_or_a_word_that_turns_the_sentence_round() {
        let made = text(&[
            "We do not ship on the 14th of the month that comes after.",
            "Nobody can really just open the vault without a code of 6 digits.",
        ]);
        for word in ["not", "14th", "without", "6"] {
            assert!(
                made.split_whitespace().any(|w| w == word),
                "{word} not in {made}"
            );
        }
    }

    #[test]
    fn a_group_of_any_size_is_one_text_that_says_what_every_member_says() {
        let texts: Vec<String> = (0..40)
            .map(|i| format!("Worker number {i} finished its part of the nightly import run."))
            .collect();
        let bank = bank(&texts.iter().map(String::as_str).collect::<Vec<_>>());
        let batch = consolidate(&bank, &policy(), &HashSet::new(), None, 9);
        assert_eq!(batch.nodes.len(), 1);
        for i in 1..40 {
            assert!(batch.nodes[0].text.contains(&format!("; {i}")), "{i}");
        }
    }
}
