//! The evidence ledger's rules: which entries are still seen, which may be reconsidered, what a conversation is handed
//! of them, and what may be written. Nothing here establishes that an entry is true, and recording or agreement grants
//! no permission.

use std::collections::{HashMap, HashSet};

use aive_memory::recall::embedder::{tokens, BuiltInTextEmbedder};
use serde::{Deserialize, Serialize};

use super::{dot, take, trim, utf16_cmp, Relevance};

/// Peer claims past this many are made inert, the oldest first.
const MAX_PEER_CLAIMS: usize = 200;
/// Artifacts that may wait in the recovery journal.
const MAX_PENDING_ARTIFACTS: usize = 256;
/// Conservative local topic-routing threshold, not a credibility or argument score.
const AUTO_TOPIC_SIMILARITY: f32 = 0.65;

/// The nature of a contribution.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
pub(super) enum Kind {
    Observation,
    CitedClaim,
    Hypothesis,
    Opinion,
    KeeperDecision,
}

impl Kind {
    /// The kind as the app names it.
    fn name(self) -> &'static str {
        match self {
            Kind::Observation => "Observation",
            Kind::CitedClaim => "CitedClaim",
            Kind::Hypothesis => "Hypothesis",
            Kind::Opinion => "Opinion",
            Kind::KeeperDecision => "KeeperDecision",
        }
    }
}

/// A separate assessment the keeper recorded.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Deserialize)]
pub(super) enum Relation {
    Supports,
    Contradicts,
    VerifiedByKeeper,
    RetractedByKeeper,
    Relevant,
}

/// An entry without its text.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Entry {
    id: String,
    issue_id: String,
    question: String,
    kind: Kind,
    conversation_id: Option<String>,
    specialist_id: Option<String>,
    recorded_by_keeper: bool,
    local_test: bool,
    research_citation: bool,
    recorded_at: i64,
    prompt_evidence_ids: Vec<String>,
    prompt_evidence_retractions: HashMap<String, String>,
    forgotten: bool,
}

/// An assessment the keeper recorded, without its rationale.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Review {
    id: String,
    target_id: String,
    related_id: Option<String>,
    relation: Relation,
    recorded_at: i64,
}

/// An entry as far as forgetting reads it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Keepable {
    id: String,
    forgotten: bool,
}

/// The entries an assessment touches.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Ends {
    target_id: String,
    related_id: Option<String>,
}

/// The stored book.
#[derive(Deserialize)]
pub(super) struct Book {
    entries: Vec<Keepable>,
    reviews: Vec<Ends>,
}

/// Positions of the entries and assessments a reader sees.
#[derive(Serialize)]
pub(super) struct Seen {
    entries: Vec<usize>,
    reviews: Vec<usize>,
}

/// The ids of the entries set aside.
fn forgotten<'a>(entries: impl Iterator<Item = (&'a str, bool)>) -> HashSet<&'a str> {
    entries.filter(|e| e.1).map(|e| e.0).collect()
}

/// Whether an assessment names an entry set aside.
fn touches(gone: &HashSet<&str>, target: &str, related: Option<&str>) -> bool {
    gone.contains(target) || related.is_some_and(|r| gone.contains(r))
}

/// The book every reader sees: without the forgotten entries and the assessments that touch them.
pub(super) fn kept(book: Book) -> Seen {
    let gone = forgotten(book.entries.iter().map(|e| (e.id.as_str(), e.forgotten)));
    Seen {
        entries: (0..book.entries.len())
            .filter(|&i| !gone.contains(book.entries[i].id.as_str()))
            .collect(),
        reviews: (0..book.reviews.len())
            .filter(|&i| {
                let r = &book.reviews[i];
                !touches(&gone, &r.target_id, r.related_id.as_deref())
            })
            .collect(),
    }
}

/// Whether an entry has a bounded corrective projection, not whether it is true.
fn can_reconsider(entry: &Entry) -> bool {
    if entry.local_test {
        entry.kind == Kind::Observation && !entry.recorded_by_keeper
    } else if entry.research_citation {
        !entry.recorded_by_keeper && matches!(entry.kind, Kind::CitedClaim | Kind::Hypothesis)
    } else {
        entry.recorded_by_keeper && matches!(entry.kind, Kind::Observation | Kind::CitedClaim)
    }
}

/// A book and the opinion to reconsider.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Reconsider {
    entries: Vec<Entry>,
    reviews: Vec<Review>,
    opinion_id: String,
}

/// Local candidates for an advisory issue, by position: exact question matches first, then topic similarity, newest
/// first. Nothing is linked and no relevance is asserted.
pub(super) fn reconsider(ask: Reconsider) -> Vec<usize> {
    let found: Vec<&Entry> = ask
        .entries
        .iter()
        .filter(|e| {
            e.id == ask.opinion_id && e.conversation_id.is_some() && e.kind == Kind::Opinion
        })
        .collect();
    let [opinion] = found[..] else {
        return Vec::new();
    };
    let issue: HashSet<&str> = ask
        .entries
        .iter()
        .filter(|e| {
            e.issue_id == opinion.issue_id
                && e.conversation_id == opinion.conversation_id
                && e.kind == Kind::Opinion
        })
        .map(|e| e.id.as_str())
        .collect();
    let linked: HashSet<&str> = ask
        .reviews
        .iter()
        .filter_map(|r| {
            if issue.contains(r.target_id.as_str()) {
                r.related_id.as_deref()
            } else if r.related_id.as_deref().is_some_and(|id| issue.contains(id)) {
                Some(r.target_id.as_str())
            } else {
                None
            }
        })
        .collect();
    let mut relevance = Relevance::to(&opinion.question);
    let mut candidates: Vec<(usize, f32)> = ask
        .entries
        .iter()
        .enumerate()
        .filter(|(_, e)| {
            !linked.contains(e.id.as_str())
                && can_reconsider(e)
                && !(e.recorded_by_keeper && e.issue_id == opinion.issue_id)
        })
        .map(|(i, e)| (i, relevance.score(&e.question)))
        .collect();
    candidates.sort_by(|a, b| {
        let (x, y) = (&ask.entries[a.0], &ask.entries[b.0]);
        (y.question == opinion.question)
            .cmp(&(x.question == opinion.question))
            .then_with(|| b.1.total_cmp(&a.1))
            .then_with(|| y.recorded_at.cmp(&x.recorded_at))
            .then_with(|| utf16_cmp(&x.id, &y.id))
    });
    candidates.into_iter().take(6).map(|c| c.0).collect()
}

/// Local topic routing between two questions: common words first, then the built-in embedder.
struct Topics {
    embedder: BuiltInTextEmbedder,
    vectors: HashMap<String, Vec<f32>>,
    words: HashMap<String, HashSet<String>>,
}

impl Topics {
    /// Topic matching with nothing seen yet.
    fn new() -> Self {
        Self {
            embedder: BuiltInTextEmbedder::new(384),
            vectors: HashMap::new(),
            words: HashMap::new(),
        }
    }

    /// Ignores empty or redacted objectives and questions with fewer than two words in common.
    fn matches(&mut self, a: &str, b: &str) -> bool {
        if a.to_lowercase().contains("redacted") || b.to_lowercase().contains("redacted") {
            return false;
        }
        for q in [a, b] {
            if !self.words.contains_key(q) {
                self.words
                    .insert(q.to_owned(), tokens(q).into_iter().collect());
            }
        }
        if self.words[a].intersection(&self.words[b]).count() < 2 {
            return false;
        }
        if same_ignoring_case(trim(a), trim(b)) {
            return true;
        }
        for q in [a, b] {
            if !self.vectors.contains_key(q) {
                self.vectors
                    .insert(q.to_owned(), self.embedder.embed_one(q));
            }
        }
        dot(&self.vectors[a], &self.vectors[b]) >= AUTO_TOPIC_SIMILARITY
    }
}

/// Equality ignoring case, one character against one character, as the app compares.
fn same_ignoring_case(a: &str, b: &str) -> bool {
    /// The one character a case mapping gives, or `or` when it gives several.
    fn single(mut mapped: impl Iterator<Item = char>, or: char) -> char {
        match (mapped.next(), mapped.next()) {
            (Some(c), None) => c,
            _ => or,
        }
    }
    a.chars().count() == b.chars().count()
        && a.chars().zip(b.chars()).all(|(x, y)| {
            let (x, y) = (single(x.to_uppercase(), x), single(y.to_uppercase(), y));
            x == y || single(x.to_lowercase(), x) == single(y.to_lowercase(), y)
        })
}

/// A book and the conversation evidence is wanted for.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Link {
    entries: Vec<Entry>,
    reviews: Vec<Review>,
    conversation: String,
    automatic: bool,
    automatic_only: bool,
}

/// One entry a conversation is handed, with the earlier question it goes with.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Selected {
    id: String,
    question: String,
    automatic: bool,
    retraction: Option<String>,
}

/// What is handed to the conversation.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Linked {
    selected: Vec<Selected>,
    participant_ids: Vec<String>,
    reconsideration_question: Option<String>,
}

/// Ids in the order they were first added.
#[derive(Default)]
struct Ordered {
    order: Vec<String>,
    seen: HashSet<String>,
}

impl Ordered {
    /// Keeps `id` the first time it is seen.
    fn add(&mut self, id: &str) {
        if self.seen.insert(id.to_owned()) {
            self.order.push(id.to_owned());
        }
    }
}

/// What an entry is linked to: who took part and the question it was first associated with.
struct Association<'a> {
    participants: Ordered,
    question: &'a str,
}

/// The evidence a conversation is handed: what the keeper associated with it (links and reports recorded on the same
/// issue) and, when automatic delivery is on, newly relevant evidence found locally, each only until every recipient has
/// had it and again after a retraction. No link, judgment or call is made here.
pub(super) fn linked(ask: Link) -> Linked {
    let gone = forgotten(ask.entries.iter().map(|e| (e.id.as_str(), e.forgotten)));
    let entries: Vec<&Entry> = ask
        .entries
        .iter()
        .filter(|e| !gone.contains(e.id.as_str()))
        .collect();
    let reviews: Vec<&Review> = ask
        .reviews
        .iter()
        .filter(|r| !touches(&gone, &r.target_id, r.related_id.as_deref()))
        .collect();
    let opinions: Vec<&Entry> = entries
        .iter()
        .copied()
        .filter(|e| {
            e.conversation_id.as_deref() == Some(ask.conversation.as_str())
                && e.kind == Kind::Opinion
        })
        .collect();
    let opinion_by_id: HashMap<&str, &Entry> =
        opinions.iter().map(|e| (e.id.as_str(), *e)).collect();
    let by_id: HashMap<&str, &Entry> = entries.iter().map(|e| (e.id.as_str(), *e)).collect();
    // The opinions of each issue, issues in the order they first appear.
    let mut issues: Vec<Vec<&Entry>> = Vec::new();
    let mut issue_at: HashMap<&str, usize> = HashMap::new();
    for opinion in &opinions {
        let at = *issue_at
            .entry(opinion.issue_id.as_str())
            .or_insert_with(|| {
                issues.push(Vec::new());
                issues.len() - 1
            });
        issues[at].push(opinion);
    }

    let mut linked: HashMap<&str, Association> = HashMap::new();
    let mut associate = |entry: &Entry, issue: &str| {
        let Some(&at) = issue_at.get(issue) else {
            return;
        };
        if !can_reconsider(entry) {
            return;
        }
        let contributors = &issues[at];
        let association = linked
            .entry(by_id[entry.id.as_str()].id.as_str())
            .or_insert_with(|| Association {
                participants: Ordered::default(),
                question: &contributors[0].question,
            });
        for id in contributors
            .iter()
            .filter_map(|c| c.specialist_id.as_deref())
        {
            association.participants.add(id);
        }
    };
    // Recording a report against an existing issue is an explicit local association by the keeper.
    for entry in &entries {
        if entry.recorded_by_keeper && issue_at.contains_key(entry.issue_id.as_str()) {
            associate(entry, &entry.issue_id);
        }
    }
    for review in &reviews {
        let Some(related) = review.related_id.as_deref() else {
            continue;
        };
        let Some(opinion) = opinion_by_id
            .get(review.target_id.as_str())
            .or_else(|| opinion_by_id.get(related))
        else {
            continue;
        };
        let other = if opinion.id == review.target_id {
            related
        } else {
            &review.target_id
        };
        let Some(evidence) = by_id.get(other) else {
            continue;
        };
        associate(evidence, &opinion.issue_id);
    }
    let retractions: HashMap<&str, &Review> = reviews
        .iter()
        .filter(|r| r.relation == Relation::RetractedByKeeper)
        .map(|r| (r.target_id.as_str(), *r))
        .collect();
    let explicit: HashSet<&str> = linked.keys().copied().collect();
    let mut automatic: HashMap<&str, &str> = HashMap::new();
    if ask.automatic && !opinions.is_empty() {
        let mut topics = Topics::new();
        let mut received: HashMap<&str, Vec<&Entry>> = HashMap::new();
        let mut recipients: Vec<&str> = Vec::new();
        for opinion in &opinions {
            if let Some(id) = opinion.specialist_id.as_deref() {
                let replies = received.entry(id).or_default();
                if replies.is_empty() {
                    recipients.push(id);
                }
                replies.push(opinion);
            }
        }
        let order: HashMap<&str, usize> = entries
            .iter()
            .enumerate()
            .map(|(i, e)| (e.id.as_str(), i))
            .collect();
        let mut newest: Vec<&Vec<&Entry>> = issues.iter().collect();
        newest.sort_by_key(|c| {
            std::cmp::Reverse(c.iter().map(|e| order[e.id.as_str()]).max().unwrap_or(0))
        });
        for entry in entries.iter().rev() {
            let id = entry.id.as_str();
            if explicit.contains(id) || !can_reconsider(entry) {
                continue;
            }
            let retraction = retractions.get(id);
            // The original affected issue is kept on retries and retractions, even if a partial reconsideration just
            // made a newer issue with the same question. Ledger order, not a clock that may be equal or rolled back,
            // says which issue was there before the evidence.
            let mut issue = None;
            for contributors in &newest {
                let first = contributors
                    .iter()
                    .map(|e| order[e.id.as_str()])
                    .min()
                    .unwrap_or(0);
                if first < order[id] && topics.matches(&contributors[0].question, &entry.question) {
                    issue = Some(*contributors);
                    break;
                }
            }
            if let (None, Some(retraction)) = (issue, retraction) {
                for contributors in &newest {
                    let first = contributors.iter().map(|e| e.recorded_at).min();
                    if first.is_some_and(|at| at <= retraction.recorded_at)
                        && topics.matches(&contributors[0].question, &entry.question)
                    {
                        issue = Some(*contributors);
                        break;
                    }
                }
            }
            let Some(issue) = issue else { continue };
            let revision = retraction.map(|r| r.id.as_str());
            let had = |reply: &&Entry| reply.prompt_evidence_ids.iter().any(|e| e == id);
            let mut due = Ordered::default();
            for specialist in issue.iter().filter_map(|c| c.specialist_id.as_deref()) {
                due.add(specialist);
            }
            if retraction.is_some() {
                for specialist in &recipients {
                    if received[specialist].iter().any(had) {
                        due.add(specialist);
                    }
                }
            }
            let mut pending = Ordered::default();
            for specialist in &due.order {
                let delivered = received.get(specialist.as_str()).is_some_and(|replies| {
                    replies.iter().any(|reply| {
                        had(reply)
                            && reply
                                .prompt_evidence_retractions
                                .get(id)
                                .map(String::as_str)
                                == revision
                    })
                });
                if !delivered {
                    pending.add(specialist);
                }
            }
            if pending.order.is_empty() {
                continue;
            }
            linked.insert(
                id,
                Association {
                    participants: pending,
                    question: &issue[0].question,
                },
            );
            automatic.insert(id, &issue[0].issue_id);
        }
    }
    let newest_first = |of: &dyn Fn(&str) -> bool| -> Vec<&str> {
        entries
            .iter()
            .rev()
            .map(|e| e.id.as_str())
            .filter(|id| of(id))
            .collect()
    };
    let associated = newest_first(&|id| explicit.contains(id));
    let discovered = newest_first(&|id| automatic.contains_key(id));
    // Space is kept for new discoveries when manual links fill the bounded prompt.
    let selected: Vec<&str> = if ask.automatic_only {
        let issue = discovered.first().map(|id| automatic[id]);
        discovered
            .iter()
            .copied()
            .filter(|id| automatic.get(id).copied() == issue)
            .take(4)
            .collect()
    } else if discovered.is_empty() {
        associated.into_iter().take(4).collect()
    } else {
        associated
            .into_iter()
            .take(if discovered.len() >= 2 { 2 } else { 3 })
            .chain(discovered)
            .take(4)
            .collect()
    };
    let mut participants = Ordered::default();
    for id in &selected {
        for specialist in &linked[id].participants.order {
            participants.add(specialist);
        }
    }
    let reconsideration_question = selected
        .iter()
        .find(|id| automatic.contains_key(*id))
        .map(|id| linked[id].question.to_owned());
    Linked {
        selected: selected
            .iter()
            .map(|id| Selected {
                id: (*id).to_owned(),
                question: linked[id].question.to_owned(),
                automatic: automatic.contains_key(id),
                retraction: retractions.get(id).map(|r| r.id.clone()),
            })
            .collect(),
        participant_ids: participants.order,
        reconsideration_question,
    }
}

/// A host-observed test process.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Test {
    exit_code: i32,
    timed_out: bool,
    started: bool,
    checkout_commit: Option<String>,
}

/// A research citation, already redacted.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Citation {
    source_type: String,
    source_name: String,
    source_excerpt: String,
    matches_source_text: bool,
}

/// One selected entry with its text already redacted and trimmed by the app.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Shown {
    id: String,
    question: String,
    automatic: bool,
    retracted: bool,
    kind: Kind,
    text: String,
    source: String,
    local_test: Option<Test>,
    research_citation: Option<Citation>,
}

/// The selected evidence as a prompt hands it on, one line an entry.
pub(super) fn linked_text(entries: Vec<Shown>) -> String {
    let line = |entry: &Shown| {
        let how = if entry.automatic {
            "automatically matched by topic (possible relevance only)"
        } else {
            "associated by the user"
        };
        let header = format!(
            "Evidence {}, {how} with earlier question: {}. ",
            entry.id,
            take(&entry.question, 200)
        );
        let detail = match (&entry.local_test, &entry.research_citation) {
            (Some(test), _) => format!(
                "Host-observed local test process started={}; timedOut={}; exitCode={}; initial checkout={}.",
                test.started,
                test.timed_out,
                test.exit_code,
                test.checkout_commit.as_deref().unwrap_or("unknown")
            ),
            (None, Some(citation)) => format!(
                "Research excerpt (source claim, not independently verified): {} / {}: {}. Model statement: {}. \
                 Statement exactly matches bounded source excerpt={}.",
                take(&citation.source_type, 60),
                take(&citation.source_name, 60),
                take(&citation.source_excerpt, 160),
                take(&entry.text, 200),
                citation.matches_source_text
            ),
            (None, None) => format!(
                "User-reported {} (not a host observation): {}. Stated source: {}.",
                entry.kind.name(),
                take(&entry.text, 400),
                take(&entry.source, 160)
            ),
        };
        let retracted = if entry.retracted {
            " The user recorded a retraction."
        } else {
            ""
        };
        format!("{header}{detail}{retracted}")
    };
    entries.iter().map(line).collect::<Vec<_>>().join("\n")
}

/// The id the ledger gives what it records: `evidence:` and 32 lowercase hex digits.
fn identity(id: &str) -> bool {
    id.strip_prefix("evidence:").is_some_and(|hex| {
        hex.len() == 32 && hex.bytes().all(|b| matches!(b, b'a'..=b'f' | b'0'..=b'9'))
    })
}

/// What a reply says its prompt held.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Reply {
    prompt_evidence_ids: Vec<String>,
    prompt_evidence_retractions: HashMap<String, String>,
}

/// What of it may be recorded.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Delivered {
    ids: Vec<String>,
    retracted_ids: Vec<String>,
}

/// What of a reply's claimed prompt evidence is recorded: at most four well-formed ids, and the retractions of those.
pub(super) fn delivered(reply: Reply) -> Delivered {
    let mut ids = Ordered::default();
    for id in &reply.prompt_evidence_ids {
        ids.add(id);
    }
    let ids: Vec<String> = ids
        .order
        .into_iter()
        .filter(|id| identity(id))
        .take(4)
        .collect();
    let retracted_ids = reply
        .prompt_evidence_retractions
        .into_iter()
        .filter(|(id, revision)| ids.contains(id) && identity(revision))
        .map(|(id, _)| id)
        .collect();
    Delivered { ids, retracted_ids }
}

/// An entry still seen.
#[derive(Deserialize)]
pub(super) struct Held {
    id: String,
    kind: Kind,
}

/// An assessment the keeper wants to record.
#[derive(Deserialize)]
pub(super) struct Assessment {
    target: String,
    related: Option<String>,
    relation: Relation,
    entries: Vec<Held>,
}

/// Whether it may be written.
#[derive(Debug, PartialEq, Eq, Serialize)]
pub(super) enum Verdict {
    Ok,
    Invalid,
    NotFound,
}

/// Whether the keeper's assessment may be written over the entries still seen. Verification rests on a separate
/// observation or cited claim; a retraction names no other entry.
pub(super) fn review(ask: Assessment) -> Verdict {
    if !ask.entries.iter().any(|e| e.id == ask.target) {
        return Verdict::Invalid;
    }
    let evidence = match &ask.related {
        None => None,
        Some(related) => {
            let found: Vec<&Held> = ask.entries.iter().filter(|e| &e.id == related).collect();
            match found[..] {
                [one] => Some(one),
                _ => return Verdict::NotFound,
            }
        }
    };
    if ask.related.as_ref() == Some(&ask.target) {
        return Verdict::Invalid;
    }
    let stands = match ask.relation {
        Relation::Supports | Relation::Contradicts | Relation::Relevant => evidence.is_some(),
        Relation::VerifiedByKeeper => {
            evidence.is_some_and(|e| matches!(e.kind, Kind::Observation | Kind::CitedClaim))
        }
        Relation::RetractedByKeeper => ask.related.is_none(),
    };
    if stands {
        Verdict::Ok
    } else {
        Verdict::Invalid
    }
}

/// What a sender says a claim rests on.
#[derive(Clone, Copy, Deserialize)]
pub(super) enum Basis {
    Observation,
    Inference,
    Opinion,
}

/// The kind a peer's claim is stored as: never more than its label. An observation a peer declares is a cited claim,
/// not one the host made.
pub(super) fn peer_kind(basis: Basis) -> Kind {
    match basis {
        Basis::Observation => Kind::CitedClaim,
        Basis::Inference => Kind::Hypothesis,
        Basis::Opinion => Kind::Opinion,
    }
}

/// The kind each research claim is stored as, from whether it matches its source text: a mismatch is a hypothesis.
pub(super) fn research_kinds(matches_source_text: Vec<bool>) -> Vec<Kind> {
    matches_source_text
        .into_iter()
        .map(|m| {
            if m {
                Kind::CitedClaim
            } else {
                Kind::Hypothesis
            }
        })
        .collect()
}

/// An entry as far as the peer limit reads it.
#[derive(Deserialize)]
pub(super) struct Claim {
    id: String,
    peer: bool,
    forgotten: bool,
}

/// The live peer claims past the bound, oldest first: they become inert, as if forgotten.
pub(super) fn peer_overflow(entries: Vec<Claim>) -> Vec<String> {
    let gone = forgotten(entries.iter().map(|e| (e.id.as_str(), e.forgotten)));
    let live: Vec<&Claim> = entries
        .iter()
        .filter(|e| e.peer && !gone.contains(e.id.as_str()))
        .collect();
    live[..live.len().saturating_sub(MAX_PEER_CLAIMS)]
        .iter()
        .map(|e| e.id.clone())
        .collect()
}

/// A book and the entry whose links are wanted.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Touching {
    entries: Vec<Keepable>,
    reviews: Vec<Review>,
    id: String,
}

/// Positions of the support and contradiction links touching an entry that is still seen, both directions.
pub(super) fn links(ask: Touching) -> Vec<usize> {
    let gone = forgotten(ask.entries.iter().map(|e| (e.id.as_str(), e.forgotten)));
    (0..ask.reviews.len())
        .filter(|&i| {
            let r = &ask.reviews[i];
            !touches(&gone, &r.target_id, r.related_id.as_deref())
                && (r.target_id == ask.id || r.related_id.as_deref() == Some(ask.id.as_str()))
                && matches!(r.relation, Relation::Supports | Relation::Contradicts)
        })
        .collect()
}

/// A version of an artifact about to be journalled.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Stage {
    fingerprint: String,
    prior_fingerprint: Option<String>,
    prior_observed: bool,
    has_receipt: bool,
    pending: usize,
    checkout_commit: Option<String>,
}

/// What to do with the journal.
#[derive(Debug, PartialEq, Eq, Serialize)]
pub(super) enum Journal {
    Skip,
    Full,
    Write,
}

/// The decision, and the commit to record.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Staged {
    action: Journal,
    checkout_commit: Option<String>,
}

/// Whether an artifact version goes into the recovery journal, and which checkout commit its receipt may name: a full
/// SHA-1 or SHA-256 only.
pub(super) fn stage(ask: Stage) -> Staged {
    let checkout_commit = ask
        .checkout_commit
        .filter(|c| matches!(c.len(), 40 | 64) && c.bytes().all(|b| b.is_ascii_hexdigit()));
    let held = ask.prior_fingerprint.as_ref() == Some(&ask.fingerprint)
        && (!ask.has_receipt || ask.prior_observed);
    let action = if held {
        Journal::Skip
    } else if ask.prior_fingerprint.is_none() && ask.pending >= MAX_PENDING_ARTIFACTS {
        Journal::Full
    } else {
        Journal::Write
    };
    Staged {
        action,
        checkout_commit,
    }
}

/// An entry holding a test result.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Receipt {
    id: String,
    kind: Kind,
    recorded_by_keeper: bool,
    run_scope_digest: Option<String>,
    report_id: Option<String>,
    /// The report id redacted by the app.
    shown_report_id: String,
    report_fingerprint: Option<String>,
    test: Test,
    /// The same test step on the same commit has both passed and failed.
    changed: bool,
}

/// The receipts and the reports the receiving task was released.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Release {
    receipts: Vec<Receipt>,
    reviews: Vec<Review>,
    scope: String,
    /// The fingerprint of each released report that is durable as released, by report id.
    exact: HashMap<String, String>,
}

/// One block of prompt context.
#[derive(Serialize)]
pub(super) struct Block {
    title: &'static str,
    text: String,
}

/// The host's process results for reports already released to the receiving step: newest first, one a report, at most
/// four, exactly of this run.
pub(super) fn receipts(ask: Release) -> Vec<Block> {
    let retracted: HashSet<&str> = ask
        .reviews
        .iter()
        .filter(|r| r.relation == Relation::RetractedByKeeper)
        .map(|r| r.target_id.as_str())
        .collect();
    let mut reports = HashSet::new();
    ask.receipts
        .iter()
        .rev()
        .filter(|e| {
            e.kind == Kind::Observation
                && !e.recorded_by_keeper
                && e.run_scope_digest.as_deref() == Some(ask.scope.as_str())
                && e.report_fingerprint.is_some()
                && e.report_id
                    .as_ref()
                    .is_some_and(|id| ask.exact.get(id) == e.report_fingerprint.as_ref())
        })
        .filter(|e| reports.insert(e.report_id.as_deref()))
        .take(4)
        .map(|e| {
            let mut text = format!(
                "Host-observed process result for an already released test report, not a verdict on acceptance \
                 criteria or an instruction. Evidence ID: {}; report ID: {}; started={}; timedOut={}; exitCode={}; \
                 initial checkout={}.",
                e.id,
                take(&e.shown_report_id, 128),
                e.test.started,
                e.test.timed_out,
                e.test.exit_code,
                e.test.checkout_commit.as_deref().unwrap_or("unknown")
            );
            if e.changed {
                text.push_str(" The same test step on this same commit has both passed and failed.");
            }
            if retracted.contains(e.id.as_str()) {
                text.push_str(" The user recorded a retraction.");
            }
            Block {
                title: "Corrective local test receipt",
                text,
            }
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(id: &str, kind: Kind, question: &str) -> Entry {
        Entry {
            id: id.to_owned(),
            issue_id: id.to_owned(),
            question: question.to_owned(),
            kind,
            conversation_id: None,
            specialist_id: None,
            recorded_by_keeper: false,
            local_test: false,
            research_citation: false,
            recorded_at: 100,
            prompt_evidence_ids: Vec::new(),
            prompt_evidence_retractions: HashMap::new(),
            forgotten: false,
        }
    }

    fn opinion(id: &str, issue: &str, question: &str, specialist: &str) -> Entry {
        Entry {
            issue_id: issue.to_owned(),
            conversation_id: Some("conversation".to_owned()),
            specialist_id: Some(specialist.to_owned()),
            ..entry(id, Kind::Opinion, question)
        }
    }

    fn report(id: &str, question: &str) -> Entry {
        Entry {
            recorded_by_keeper: true,
            ..entry(id, Kind::Observation, question)
        }
    }

    fn retraction(id: &str, target: &str) -> Review {
        Review {
            id: id.to_owned(),
            target_id: target.to_owned(),
            related_id: None,
            relation: Relation::RetractedByKeeper,
            recorded_at: 100,
        }
    }

    const OSCILLATOR: &str = "Quartz oscillator temperature drift";
    const GARDEN: &str = "Orchid irrigation schedule";

    fn ask(entries: Vec<Entry>, reviews: Vec<Review>, automatic: bool, only: bool) -> Linked {
        linked(Link {
            entries,
            reviews,
            conversation: "conversation".to_owned(),
            automatic,
            automatic_only: only,
        })
    }

    fn ids(linked: &Linked) -> Vec<&str> {
        linked.selected.iter().map(|s| s.id.as_str()).collect()
    }

    fn recipients() -> Vec<Entry> {
        vec![
            opinion("o1", "i1", OSCILLATOR, "a"),
            opinion("o2", "i1", OSCILLATOR, "b"),
            report("seen", OSCILLATOR),
            report("private", "Quartz oscillator temperature drift [REDACTED]"),
            report("soil", GARDEN),
        ]
    }

    #[test]
    fn automatic_delivery_retries_missing_recipients_and_redelivers_retractions() {
        assert!(ids(&ask(recipients(), Vec::new(), false, false)).is_empty());
        let first = ask(recipients(), Vec::new(), true, false);
        assert_eq!(ids(&first), ["seen"]);
        assert_eq!(first.participant_ids, ["a", "b"]);
        assert!(first.selected[0].automatic);

        let mut entries = recipients();
        let mut reply = opinion("o3", "i2", "Reconsider", "a");
        reply.prompt_evidence_ids = vec!["seen".to_owned()];
        entries.push(reply);
        assert_eq!(ask(entries, Vec::new(), true, false).participant_ids, ["b"]);

        let mut entries = recipients();
        for specialist in ["a", "b"] {
            let mut reply = opinion(specialist, "i2", "Reconsider", specialist);
            reply.prompt_evidence_ids = vec!["seen".to_owned()];
            entries.push(reply);
        }
        let again = ask(entries, vec![retraction("r", "seen")], true, false);
        assert_eq!(ids(&again), ["seen"]);
        assert_eq!(again.participant_ids, ["a", "b"]);
        assert_eq!(again.selected[0].retraction.as_deref(), Some("r"));
    }

    #[test]
    fn unattended_projection_takes_one_issue() {
        let entries = vec![
            opinion("o1", "i1", OSCILLATOR, "a"),
            opinion("o2", "i2", GARDEN, "c"),
            report("observed", OSCILLATOR),
            report("soil", GARDEN),
            Entry {
                issue_id: "i1".to_owned(),
                ..report("manual", OSCILLATOR)
            },
        ];
        let first = ask(entries, Vec::new(), true, true);
        assert_eq!(ids(&first), ["soil"]);
        assert_eq!(first.participant_ids, ["c"]);
        assert_eq!(first.reconsideration_question.as_deref(), Some(GARDEN));
    }

    #[test]
    fn candidates_exclude_links_and_opinions_and_put_the_same_question_first() {
        let question = "Does the quartz oscillator drift?";
        let book = || {
            vec![
                opinion("opinion", "i1", question, "a"),
                report("other", "Unrelated garden"),
                report("exact", question),
                Entry {
                    kind: Kind::Opinion,
                    ..report("unsupported", question)
                },
            ]
        };
        let run = |reviews| {
            reconsider(Reconsider {
                entries: book(),
                reviews,
                opinion_id: "opinion".to_owned(),
            })
        };
        assert_eq!(run(Vec::new()), [2, 1]);
        let link = Review {
            id: "r".to_owned(),
            target_id: "opinion".to_owned(),
            related_id: Some("exact".to_owned()),
            relation: Relation::Relevant,
            recorded_at: 100,
        };
        assert_eq!(run(vec![link]), [1]);
    }

    #[test]
    fn forgotten_entries_and_their_assessments_are_not_seen() {
        let book = Book {
            entries: vec![
                Keepable {
                    id: "a".to_owned(),
                    forgotten: true,
                },
                Keepable {
                    id: "b".to_owned(),
                    forgotten: false,
                },
            ],
            reviews: vec![Ends {
                target_id: "b".to_owned(),
                related_id: Some("a".to_owned()),
            }],
        };
        let seen = kept(book);
        assert_eq!(seen.entries, [1]);
        assert!(seen.reviews.is_empty());
    }

    #[test]
    fn peer_claims_keep_their_declared_basis_and_are_bounded() {
        assert_eq!(peer_kind(Basis::Observation), Kind::CitedClaim);
        assert_eq!(peer_kind(Basis::Inference), Kind::Hypothesis);
        assert_eq!(peer_kind(Basis::Opinion), Kind::Opinion);
        assert_eq!(
            research_kinds(vec![false, true]),
            [Kind::Hypothesis, Kind::CitedClaim]
        );
        let claims = (0..MAX_PEER_CLAIMS + 2)
            .map(|i| Claim {
                id: i.to_string(),
                peer: true,
                forgotten: false,
            })
            .collect();
        assert_eq!(peer_overflow(claims), ["0", "1"]);
    }

    #[test]
    fn agreement_never_verifies() {
        let held = || {
            vec![
                Held {
                    id: "a".to_owned(),
                    kind: Kind::Opinion,
                },
                Held {
                    id: "b".to_owned(),
                    kind: Kind::Opinion,
                },
            ]
        };
        let run = |related: Option<&str>, relation| {
            review(Assessment {
                target: "a".to_owned(),
                related: related.map(str::to_owned),
                relation,
                entries: held(),
            })
        };
        assert_eq!(run(Some("b"), Relation::Contradicts), Verdict::Ok);
        assert_eq!(run(Some("b"), Relation::VerifiedByKeeper), Verdict::Invalid);
        assert_eq!(run(Some("c"), Relation::Supports), Verdict::NotFound);
        assert_eq!(run(Some("a"), Relation::Supports), Verdict::Invalid);
        assert_eq!(run(None, Relation::RetractedByKeeper), Verdict::Ok);
    }

    #[test]
    fn only_well_formed_delivered_ids_are_recorded() {
        let good = format!("evidence:{}", "a".repeat(32));
        let out = delivered(Reply {
            prompt_evidence_ids: vec![good.clone(), good.clone(), "evidence:short".to_owned()],
            prompt_evidence_retractions: HashMap::from([(good.clone(), good.clone())]),
        });
        assert_eq!(out.ids, std::slice::from_ref(&good));
        assert_eq!(out.retracted_ids, [good]);
    }

    #[test]
    fn the_journal_is_bounded_and_takes_a_version_once() {
        let run = |prior: Option<&str>, observed, receipt, pending| {
            stage(Stage {
                fingerprint: "f".to_owned(),
                prior_fingerprint: prior.map(str::to_owned),
                prior_observed: observed,
                has_receipt: receipt,
                pending,
                checkout_commit: Some("not a commit".to_owned()),
            })
        };
        assert_eq!(run(Some("f"), false, false, 0).action, Journal::Skip);
        assert_eq!(run(Some("f"), false, true, 0).action, Journal::Write);
        assert_eq!(run(None, false, false, 256).action, Journal::Full);
        assert_eq!(run(Some("g"), false, false, 256).action, Journal::Write);
        assert_eq!(run(None, false, false, 0).checkout_commit, None);
    }

    #[test]
    fn a_receipt_reaches_only_its_run_and_exact_report() {
        let receipt = |id: &str, scope: &str| Receipt {
            id: id.to_owned(),
            kind: Kind::Observation,
            recorded_by_keeper: false,
            run_scope_digest: Some(scope.to_owned()),
            report_id: Some("report".to_owned()),
            shown_report_id: "report".to_owned(),
            report_fingerprint: Some("print".to_owned()),
            test: Test {
                exit_code: 1,
                timed_out: false,
                started: true,
                checkout_commit: None,
            },
            changed: true,
        };
        let blocks = receipts(Release {
            receipts: vec![receipt("old", "s"), receipt("new", "s"), receipt("x", "t")],
            reviews: vec![retraction("r", "new")],
            scope: "s".to_owned(),
            exact: HashMap::from([("report".to_owned(), "print".to_owned())]),
        });
        assert_eq!(blocks.len(), 1);
        assert!(blocks[0].text.contains("Evidence ID: new;"));
        assert!(blocks[0].text.contains("passed and failed"));
        assert!(blocks[0].text.ends_with("retraction."));
    }
}
