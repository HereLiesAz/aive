//! Consolidation: overlapping memories become one.
//!
//! Three judge, each of one thing. The vectors and the graphs say which memories belong together: a pair the vector model finds alike, or one
//! that says one act of one thing ([`super::names`]). The pairs are found when they are needed ([`super::alike`]) and not stored. The
//! graphs say what is the same thing. The vectors choose the sentence: of the ways to say both in one ([`join`], [`super::writer`]), the
//! one closest in meaning to both. The new memory says what its members said, in their own words and no others. Nothing is chosen
//! between, marked or removed: the members stay as they are, linked from the new memory (`ConsolidatedFrom`), and the new memory takes
//! over what diverges from them, and is found by its own vector, so it can be merged again later.

use std::cell::RefCell;
use std::collections::{BTreeMap, HashMap, HashSet};

use super::contrast::{turns, FUNCTION_WORDS};
use super::kt::{cmp_f32, cmp_utf16, len16, stable_hash};
use super::model::{Bank, Batch, Edge, Node, Policy, Relation};
use super::names::{Names, Reading};
use super::semantic::normalized;
use super::sentences::memory_sentences;
use super::time::{occurrences, time_range_metadata, version_valid_from, MEMORY_OCCURRENCES};
use super::writer;

/// The vectors a pass chooses sentences by. It cannot make one itself: it asks for those it lacks ([`Vectors::wanted`]), and is run again
/// with them until it lacks none.
#[derive(Debug, Default)]
pub struct Vectors {
    /// None when there is no vector model.
    known: Option<HashMap<String, Vec<f32>>>,
    wanted: RefCell<Vec<String>>,
}

impl Vectors {
    pub fn new(known: HashMap<String, Vec<f32>>) -> Self {
        let known = known.into_iter().map(|(t, v)| (t, normalized(&v)));
        Self {
            known: Some(known.collect()),
            wanted: RefCell::default(),
        }
    }

    /// The texts the pass has no vector for. While there are any, what it made is not final.
    pub fn wanted(&self) -> Vec<String> {
        self.wanted.borrow().clone()
    }

    /// The one of `ways` whose vector is closest to both `a` and `b`; the first when there is no telling.
    fn closest(&self, mut ways: Vec<String>, a: &str, b: &str) -> Option<String> {
        let Some(known) = self.known.as_ref().filter(|_| ways.len() > 1) else {
            return (!ways.is_empty()).then(|| ways.swap_remove(0));
        };
        let mut wanted = self.wanted.borrow_mut();
        let before = wanted.len();
        for text in ways.iter().map(String::as_str).chain([a, b]) {
            if !known.contains_key(text) && !wanted.iter().any(|w| w == text) {
                wanted.push(text.to_string());
            }
        }
        if wanted.len() > before || ways.iter().any(|w| !known.contains_key(w)) {
            return Some(ways.swap_remove(0));
        }
        let near = |x: &str, y: &str| -> f32 {
            let (Some(x), Some(y)) = (known.get(x), known.get(y)) else {
                return 0.0;
            };
            x.iter().zip(y).map(|(p, q)| p * q).sum()
        };
        let mut best = (0, f32::MIN);
        for (at, way) in ways.iter().enumerate() {
            let score = near(way, a).min(near(way, b));
            if score > best.1 {
                best = (at, score);
            }
        }
        Some(ways.swap_remove(best.0))
    }
}

/// What a pass tells things apart and together by.
struct Judges<'a> {
    reading: Option<(Reading<'a>, Names<'a>)>,
    vectors: &'a Vectors,
}

impl Judges<'_> {
    /// `a` and `b` as one sentence, or none.
    fn one_sentence(&self, a: &str, b: &str) -> Option<String> {
        let mut ways: Vec<String> = join(a, b).into_iter().collect();
        if let Some((reading, names)) = &self.reading {
            if !a.ends_with('?') && !b.ends_with('?') {
                ways.extend(writer::candidates(a, b, reading.tagger, names));
            }
        }
        self.vectors.closest(ways, a, b)
    }

    fn say_the_same(&self, a: &Node, b: &Node) -> bool {
        self.reading.as_ref().is_some_and(|(reading, names)| {
            let of = |node: &Node| -> Vec<String> {
                sentences(&node.text).into_iter().map(|(_, s)| s).collect()
            };
            writer::say_the_same(&of(a), &of(b), reading.tagger, names)
        })
    }
}

/// The groups of similar memories. Memories already
/// consolidated, of an episode in `protected_episode_ids` (still being worked on) or of another project are not grouped.
fn groups<'a>(
    bank: &'a Bank,
    policy: &Policy,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
    judges: &Judges<'_>,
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
        let (from, to) = (edge.from.as_str(), edge.to.as_str());
        let (Some(a), Some(b)) = (open.get(from), open.get(to)) else {
            continue;
        };
        if a.kind != b.kind {
            continue;
        }
        let alike = match edge.relation {
            Relation::SimilarTo => edge.weight >= policy.minimum_similarity_weight,
            Relation::AssociatedWith => by_vectors(edge) || judges.say_the_same(a, b),
            _ => false,
        };
        if alike {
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
        out.push(members);
    }
    out
}

/// Whether the vector model made this link: it did so because the two mean much the same, whatever words they use.
fn by_vectors(edge: &Edge) -> bool {
    edge.relation == Relation::AssociatedWith
        && edge.metadata.get("evidenceClass").map(String::as_str) == Some("semantic-model")
}

fn arrival(a: &Node, b: &Node) -> std::cmp::Ordering {
    a.created_at
        .cmp(&b.created_at)
        .then(cmp_utf16(&a.id, &b.id))
}

/// Most cells of the table that lines two sentences up: past it (a log with no sentence ends) they are left as they are.
const MOST_CELLS: usize = 4_000_000;

/// A word as it is compared: without the marks around it, in lower case.
fn key(word: &str) -> String {
    word.trim_matches(|c: char| ".,;:!?\"'()“”‘’".contains(c))
        .to_lowercase()
        .replace('’', "'")
}

/// Whether two sentences that share this word overlap in what they say, and not only in how sentences are built.
fn tells(key: &str) -> bool {
    key.contains(char::is_alphanumeric) && !FUNCTION_WORDS.contains(&key) && !turns(key)
}

/// The words `a` and `b` have in common, in order, as runs of `(start in a, start in b, length)`. A run that tells nothing
/// is no overlap, but both sentences may open with one.
fn overlap(a: &[String], b: &[String]) -> Vec<(usize, usize, usize)> {
    let width = b.len() + 1;
    let mut longest = vec![0u32; (a.len() + 1) * width];
    for i in (0..a.len()).rev() {
        for j in (0..b.len()).rev() {
            longest[i * width + j] = if a[i] == b[j] {
                longest[(i + 1) * width + j + 1] + 1
            } else {
                longest[(i + 1) * width + j].max(longest[i * width + j + 1])
            };
        }
    }
    let mut runs: Vec<(usize, usize, usize)> = Vec::new();
    let (mut i, mut j) = (0, 0);
    while i < a.len() && j < b.len() {
        if a[i] == b[j] {
            match runs.last_mut() {
                Some((x, y, n)) if *x + *n == i && *y + *n == j => *n += 1,
                _ => runs.push((i, j, 1)),
            }
            i += 1;
            j += 1;
        } else if longest[(i + 1) * width + j] >= longest[i * width + j + 1] {
            i += 1;
        } else {
            j += 1;
        }
    }
    let told = |(x, _, n): &(usize, usize, usize)| a[*x..x + n].iter().any(|k| tells(k));
    if !runs.iter().any(told) {
        return Vec::new();
    }
    runs.retain(|run| told(run) || (run.0, run.1) == (0, 0));
    runs
}

/// `a` and `b` as one sentence, or none when they do not overlap. What both say is said once, and where they part each says its own: "The
/// port is 8080 on staging." and "The port is 9090 on staging." are "The port is 8080, 9090 on staging.". Every word is theirs and no word
/// of either is lost; only the overlap is not said twice, so the one is shorter than the two.
fn join(a: &str, b: &str) -> Option<String> {
    let marks = ['.', '!', '?'];
    let (a_body, b_body) = (a.trim_end_matches(marks), b.trim_end_matches(marks));
    let (a_end, b_end) = (&a[a_body.len()..], &b[b_body.len()..]);
    if a_end.contains('?') != b_end.contains('?') {
        return None;
    }
    let mut of_a: Vec<String> = a_body.split_whitespace().map(String::from).collect();
    let mut of_b: Vec<String> = b_body.split_whitespace().map(String::from).collect();
    let a_keys: Vec<String> = of_a.iter().map(|w| key(w)).collect();
    let b_keys: Vec<String> = of_b.iter().map(|w| key(w)).collect();
    if a_keys == b_keys {
        return Some(a.to_string());
    }
    if of_a.len() * of_b.len() > MOST_CELLS {
        return None;
    }
    let mut runs = overlap(&a_keys, &b_keys);
    if runs.is_empty() {
        return None;
    }
    let mut out: Vec<String> = Vec::new();
    let mut both = |of_a: &mut [String], of_b: &mut [String]| {
        if let (Some(last), false) = (of_a.last_mut(), of_b.is_empty()) {
            if !last.ends_with([',', ';', ':']) {
                last.push(',');
            }
        }
        out.extend_from_slice(of_a);
        out.extend_from_slice(of_b);
    };
    runs.push((of_a.len(), of_b.len(), 0));
    let (mut i, mut j) = (0, 0);
    for (x, y, shared) in runs {
        let (own_a, own_b) = (&a_keys[i..x], &b_keys[j..y]);
        // A "not" that only one of them says turns round all that follows it, so from here each is said whole.
        let one_turns = own_a.is_empty() && own_b.iter().any(|k| turns(k))
            || own_b.is_empty() && own_a.iter().any(|k| turns(k));
        if one_turns {
            both(&mut of_a[i..], &mut of_b[j..]);
            break;
        }
        both(&mut of_a[i..x], &mut of_b[j..y]);
        both(&mut of_a[x..x + shared], &mut []);
        (i, j) = (x + shared, y + shared);
    }
    let end = if a_end.is_empty() { b_end } else { a_end };
    let one = format!("{}{end}", out.join(" ").trim_end_matches([',', ';', ':']));
    (len16(&one) < len16(a) + len16(b)).then_some(one)
}

/// The sentences of `text`, each with what stands before it.
fn sentences(text: &str) -> Vec<(&'static str, String)> {
    let mut out: Vec<(&str, String)> = Vec::new();
    for line in text.lines() {
        for (n, sentence) in memory_sentences(line).into_iter().enumerate() {
            let before = match (out.is_empty(), n) {
                (true, _) => "",
                (false, 0) => "\n",
                (false, _) => " ",
            };
            out.push((before, sentence));
        }
    }
    out
}

/// Whether `text` is just text: code cannot be merged word by word.
fn just_text(text: &str) -> bool {
    !text.contains("```")
        && !text.contains("~~~")
        && !text.lines().any(|line| {
            line.starts_with("    ")
                || line.starts_with('\t')
                || line.trim_end().ends_with(['{', '}', ';'])
        })
}

/// `a` and `b` as one text, or none when they do not overlap: each sentence of `b` is merged into the one of `a` that makes the shortest
/// sentence with it, and one that overlaps none stands as it is.
fn merge(a: &str, b: &str, judges: &Judges<'_>) -> Option<String> {
    if !just_text(a) || !just_text(b) {
        return None;
    }
    let mut said = sentences(a);
    let of_a = said.len();
    let apart = if a.contains('\n') || b.contains('\n') {
        "\n"
    } else {
        " "
    };
    let mut merged = false;
    for (_, sentence) in sentences(b) {
        let best = said[..of_a]
            .iter()
            .enumerate()
            .filter_map(|(at, (_, own))| {
                judges
                    .one_sentence(own, &sentence)
                    .map(|one| (at, len16(own), one))
            })
            .max_by_key(|(at, own, one)| {
                // The most said once; the earliest of equals.
                (own + len16(&sentence) - len16(one), usize::MAX - at)
            });
        match best {
            Some((at, _, one)) => {
                said[at].1 = one;
                merged = true;
            }
            None => said.push((apart, sentence)),
        }
    }
    let one: String = said
        .iter()
        .flat_map(|(before, s)| [before, s.as_str()])
        .collect();
    (merged && len16(&one) < len16(a) + len16(b)).then_some(one)
}

/// The members of a group whose texts overlap, with the text each lot makes. A memory that overlaps none of the others is in no lot.
fn merged<'a>(members: &[&'a Node], judges: &Judges<'_>) -> Vec<(Vec<&'a Node>, String)> {
    let mut left = members.to_vec();
    let mut out = Vec::new();
    while !left.is_empty() {
        let first = left.remove(0);
        let (mut lot, mut text) = (vec![first], first.text.trim().to_string());
        // What a memory adds may be what another overlaps.
        loop {
            let before = lot.len();
            left.retain(|node| match merge(&text, node.text.trim(), judges) {
                Some(one) => {
                    text = one;
                    lot.push(*node);
                    false
                }
                None => true,
            });
            if lot.len() == before {
                break;
            }
        }
        if lot.len() > 1 {
            out.push((lot, text));
        }
    }
    out
}

/// Merges the memories of every group that can be said as one, read with `reading` and chosen by `vectors`: a new memory for each lot, linked to its members and in their place in the graph.
pub fn consolidate(
    bank: &Bank,
    policy: &Policy,
    protected_episode_ids: &HashSet<String>,
    project_id: Option<&str>,
    now: i64,
    reading: Option<Reading<'_>>,
    vectors: &Vectors,
) -> Batch {
    let judges = Judges {
        reading: reading.map(|r| (r, Names::of(bank, r.word_net))),
        vectors,
    };
    let groups = groups(bank, policy, protected_episode_ids, project_id, &judges);
    let mut batch = Batch::default();
    let mut into: HashMap<&str, String> = HashMap::new();
    for mut members in groups {
        members.sort_by(|a, b| arrival(a, b));
        for (lot, text) in merged(&members, &judges) {
            let ids: Vec<String> = lot.iter().map(|n| n.id.clone()).collect();
            let node = memory_of(bank, &lot, text, &ids, now);
            for member in &lot {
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
    }
    if !into.is_empty() {
        batch.edges.extend(carried_links(bank, &into, now));
    }
    batch
}

fn memory_of(bank: &Bank, members: &[&Node], text: String, ids: &[String], now: i64) -> Node {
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
        text,
        source_episode_ids: distinct(&|n| n.source_episode_ids.clone()),
        source_section_ids: distinct(&|n| n.source_section_ids.clone()),
        salience: members.iter().map(|n| n.salience).fold(0.0, f32::max),
        confidence: members.iter().map(|n| n.confidence).fold(1.0, f32::min),
        created_at: now,
        metadata,
        valid_from: version_valid_from(bank, ids).unwrap_or(now),
    }
}

/// What the members diverge from and the variants they state, from the memory each went into (`into`); the strongest where several members had one.
fn carried_links(bank: &Bank, into: &HashMap<&str, String>, now: i64) -> Vec<Edge> {
    let mut order: Vec<String> = Vec::new();
    let mut carried: HashMap<String, Edge> = HashMap::new();
    for edge in &bank.edges {
        let undirected = edge.relation == Relation::Diverges;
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

    fn run(texts: &[&str]) -> Batch {
        consolidate(
            &bank(texts),
            &Policy::default(),
            &HashSet::new(),
            None,
            9,
            None,
            &Vectors::default(),
        )
    }

    fn no_judges(vectors: &Vectors) -> Judges<'_> {
        Judges {
            reading: None,
            vectors,
        }
    }

    #[test]
    fn the_vectors_choose_the_way_closest_to_both_and_ask_for_what_they_lack() {
        let ways = || vec!["first".to_string(), "second".to_string()];
        let none = Vectors::default();
        assert_eq!(none.closest(ways(), "a", "b").as_deref(), Some("first"));
        assert!(none.wanted().is_empty());
        let lacking = Vectors::new(HashMap::new());
        lacking.closest(ways(), "a", "b");
        assert_eq!(lacking.wanted(), ["first", "second", "a", "b"]);
        let known = [
            ("a", vec![1.0, 0.0]),
            ("b", vec![0.0, 1.0]),
            ("first", vec![1.0, 0.0]),
            ("second", vec![1.0, 1.0]),
        ];
        let all = Vectors::new(known.map(|(t, v)| (t.to_string(), v)).into());
        assert_eq!(all.closest(ways(), "a", "b").as_deref(), Some("second"));
        assert!(all.wanted().is_empty());
    }

    fn one(a: &str, b: &str) -> String {
        merge(a, b, &no_judges(&Vectors::default())).unwrap_or_else(|| panic!("{a} / {b}"))
    }

    #[test]
    fn two_overlapping_sentences_become_one_that_says_what_both_said_in_their_words() {
        for (a, b, said) in [
            (
                "The port is 8080 on staging.",
                "The port is 9090 on staging.",
                "The port is 8080, 9090 on staging.",
            ),
            (
                "The build fails on Android.",
                "The build fails at night on Android after the update.",
                "The build fails at night on Android after the update.",
            ),
            (
                "The server restarts at night.",
                "The backup server restarts when the disk is full.",
                "The backup server restarts at night, when the disk is full.",
            ),
            (
                "The port is 8080.",
                "The port is not 9090.",
                "The port is 8080, not 9090.",
            ),
            (
                "The server is not up.",
                "The server is up.",
                "The server is not up, up.",
            ),
        ] {
            assert_eq!(one(a, b), said);
        }
    }

    #[test]
    fn no_word_is_lost_none_is_added_and_the_one_is_shorter_than_the_two() {
        let texts = [
            "We moved the orders table to Postgres in March.",
            "The orders table kept locking under MySQL, so we moved it.",
            "In March the orders table had 6 million rows.",
        ];
        for a in texts {
            for b in texts {
                let made = one(a, b);
                let words = |t: &str| t.split_whitespace().map(key).collect::<HashSet<_>>();
                let theirs: HashSet<String> = words(a).union(&words(b)).cloned().collect();
                assert_eq!(words(&made), theirs, "{made}");
                assert!(len16(&made) < len16(a) + len16(b), "{made}");
            }
        }
    }

    #[test]
    fn memories_that_do_not_overlap_and_code_are_left_as_they_are() {
        assert_eq!(
            run(&[
                "The server listens on 8080.",
                "The database moved to Postgres."
            ]),
            Batch::default()
        );
        assert_eq!(
            merge(
                "let port = 8080;",
                "let port = 9090;",
                &no_judges(&Vectors::default())
            ),
            None
        );
        assert_eq!(
            merge(
                "Is the server up?",
                "The server is up.",
                &no_judges(&Vectors::default())
            ),
            None
        );
    }

    #[test]
    fn each_sentence_is_merged_with_the_one_it_overlaps_and_the_rest_stand() {
        assert_eq!(
            one(
                "The port is 8080. Tests pass on main.",
                "Tests pass on release. Coffee is cold."
            ),
            "The port is 8080. Tests pass on main, release. Coffee is cold."
        );
    }

    #[test]
    fn the_new_memory_is_linked_to_its_members() {
        let batch = run(&["Tests pass on main.", "Tests pass on release."]);
        assert_eq!(batch.nodes[0].text, "Tests pass on main, release.");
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
            consolidate(
                &bank,
                &Policy::default(),
                &HashSet::new(),
                None,
                9,
                None,
                &Vectors::default()
            )
            .nodes
            .len(),
            1
        );
    }

    #[test]
    fn a_sentence_said_by_several_members_is_said_once() {
        let bank = bank(&["Tests pass on main.", "Tests pass on main."]);
        let batch = consolidate(
            &bank,
            &Policy::default(),
            &HashSet::new(),
            None,
            9,
            None,
            &Vectors::default(),
        );
        assert_eq!(batch.nodes[0].text, "Tests pass on main.");
    }

    #[test]
    fn a_consolidated_memory_takes_its_members_links_and_members_are_not_consolidated_twice() {
        let mut bank = bank(&["Alpha runs first here.", "Alpha runs first there."]);
        let mut other = Node::new("z", NodeKind::Phrase, "alpha", 0);
        other.source_episode_ids = vec!["e".into()];
        bank.nodes.push(other);
        bank.edges
            .push(Edge::new("a", "z", "n1", Relation::Diverges, 0.6, 0));
        bank.edges
            .push(Edge::new("b", "z", "n0", Relation::AssociatedWith, 0.6, 0));
        let batch = consolidate(
            &bank,
            &Policy::default(),
            &HashSet::new(),
            None,
            9,
            None,
            &Vectors::default(),
        );
        assert!(batch.edges.iter().any(|e| e.relation == Relation::Diverges
            && e.from == batch.nodes[0].id
            && e.to == "z"));
        let found_again = |e: &Edge| e.relation == Relation::AssociatedWith;
        assert!(!batch.edges.iter().any(found_again));
        bank.nodes.extend(batch.nodes);
        bank.edges.extend(batch.edges);
        assert_eq!(
            consolidate(
                &bank,
                &Policy::default(),
                &HashSet::new(),
                None,
                10,
                None,
                &Vectors::default()
            ),
            Batch::default()
        );
    }

    #[test]
    fn a_link_made_by_the_vectors_groups_and_any_other_association_does_not() {
        let mut bank = bank(&["Tests pass on main.", "Tests pass on release."]);
        bank.edges[0].relation = Relation::AssociatedWith;
        bank.edges[0].weight = 0.76;
        let made = |bank: &Bank| {
            consolidate(
                bank,
                &Policy::default(),
                &HashSet::new(),
                None,
                9,
                None,
                &Vectors::default(),
            )
            .nodes
            .len()
        };
        assert_eq!(made(&bank), 0);
        bank.edges[0]
            .metadata
            .insert("evidenceClass".into(), "semantic-model".into());
        assert_eq!(made(&bank), 1);
    }

    #[test]
    fn any_number_of_overlapping_memories_become_one() {
        let texts: Vec<String> = (0..40)
            .map(|i| format!("Worker number {i} finished its part of the nightly import run."))
            .collect();
        let batch = run(&texts.iter().map(String::as_str).collect::<Vec<_>>());
        assert_eq!(batch.nodes.len(), 1);
        let numbers: Vec<String> = (0..40).map(|i| i.to_string()).collect();
        assert_eq!(
            batch.nodes[0].text,
            format!(
                "Worker number {} finished its part of the nightly import run.",
                numbers.join(", ")
            )
        );
    }
}
