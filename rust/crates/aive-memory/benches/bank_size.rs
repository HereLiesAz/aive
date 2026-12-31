//! How large a bank is and how long it takes to ask it: `cargo bench -p aive-memory --bench bank_size`, about a minute.
//!
//! Made-up chats go through the clerks the app runs (sections, memories, tags, phrases, summaries, categories, an outline), into a bank file,
//! at 1, 10 and 100 sessions. Every memory gets a vector of 384 numbers and every tag is linked by one, from the built-in embedder, so no
//! model is needed: what a vector says does not change its size. Merging alike memories is left out, for it only adds to a bank what the
//! chats happen to repeat.
//!
//! * **stored**: the bank's file, closed, over the bytes of the chats.
//! * **graph**: the graph of vectors that recall keeps in a file beside the bank.
//! * **held**: what a recall says it holds between questions (`GraphRecall::held_bytes`).
//! * **resident**: what the memory of a process that only recalls grew by, from before it opened the bank until it had answered every
//!   question. The bench starts itself again to measure it; Linux alone says it.
//! * **first recall**: opening the bank and answering one question, for the run that makes that graph, and for the next, which finds it.
//!
//!
//! A second table asks the same 100 chats as ten banks of ten, the way recall reads many banks at once.
//!
//! The chats come from a fixed seed, so the bytes are the same at every run. The numbers are kept in docs/architecture/GRAPH_OF_TAGS.md.

use aive_memory::bank::codec::text_hash;
use aive_memory::bank::store::SqlMemoryStore;
use aive_memory::bank::*;
use aive_memory::consolidate::adapter::mutation_of;
use aive_memory::consolidate::analyzer::Analyzer;
use aive_memory::consolidate::blend::shorten_text;
use aive_memory::consolidate::clerks::*;
use aive_memory::consolidate::pos_tagger::PerceptronTagger;
use aive_memory::consolidate::section::typed_blocks;
use aive_memory::consolidate::text_clerks::*;
use aive_memory::consolidate::wordnet::PackedWordNet;
use aive_memory::recall::embedder::BuiltInTextEmbedder;
use aive_memory::recall::vectors::TextEmbedder;
use aive_memory::recall::*;
use rusqlite::Connection;
use std::collections::BTreeMap;
use std::path::Path;
use std::sync::Arc;
use std::time::{Duration, Instant};

const SESSIONS: [usize; 3] = [1, 10, 100];
/// The several banks the last table asks at once, and the chats in each.
const BANKS: usize = 10;
const EACH: usize = 10;
/// Pieces of one chat: a prompt, and what is said after it.
const TURNS: usize = 12;
const PARAGRAPHS: usize = 3;
const QUESTIONS: usize = 40;
/// Spaces of a vector model begin so, and only those link tags and make contexts.
const SPACE: &str = "model:bench@1/384";
const DIMENSION: usize = 384;
const NOW: i64 = 1_700_000_000_000;
/// The app's `MemoryConsolidationPolicy`.
const PACKET_ITEMS: usize = 24;
/// Asks for the process that only recalls: the bank's path follows.
const RECALL_ONLY: &str = "--recall-only";

const QUALIFIERS: &[&str] = &[
    "retry",
    "session",
    "network",
    "background",
    "encrypted",
    "shared",
    "nightly",
    "local",
    "remote",
    "stale",
    "partial",
    "signed",
    "public",
    "hidden",
    "nested",
    "global",
    "second",
    "draft",
    "archived",
    "virtual",
    "manual",
    "pending",
    "broken",
    "custom",
    "native",
    "daily",
    "compact",
    "empty",
    "outer",
    "primary",
];
const THINGS: &[&str] = &[
    "queue",
    "cache",
    "token",
    "socket",
    "parser",
    "schema",
    "index",
    "button",
    "screen",
    "account",
    "release",
    "invoice",
    "report",
    "folder",
    "camera",
    "battery",
    "widget",
    "journal",
    "library",
    "scheduler",
    "keyboard",
    "archive",
    "certificate",
    "gateway",
    "ledger",
    "manifest",
    "palette",
    "receipt",
    "template",
    "workflow",
    "banner",
    "calendar",
    "channel",
    "directory",
    "elevator",
    "festival",
    "garden",
    "harbor",
    "island",
    "kitchen",
    "lantern",
    "market",
    "notebook",
    "orchard",
    "painter",
    "railway",
    "station",
    "theater",
    "university",
    "village",
];
const ACTS: &[&str] = &[
    "opens", "closes", "drops", "writes", "reads", "blocks", "restarts", "copies", "deletes",
    "signs", "refuses", "loads", "prints", "moves", "checks", "repairs", "sends", "hides",
    "paints", "counts",
];
const SYLLABLES: &[&str] = &[
    "vel", "mora", "tan", "ric", "sol", "den", "bar", "lin", "kes", "tor", "pha", "nix", "gal",
    "dor", "wen", "zil", "cam", "rus", "ost", "bri",
];
const FRAMES: &[&str] = &[
    "The {a} {v} the {b} before the {c} is ready.",
    "I think the {a} should wait until the {b} {v} the {c} again.",
    "Yesterday the {a} failed because the {b} never {v} the {c}.",
    "Please check whether the {a} {v} the {b}, and write down what the {c} says.",
    "When the {a} is slow, the {b} {v} an older {c}.",
    "We agreed that the {a} {v} only one {b} for each {c}.",
    "Nobody knows why the {a} {v} the {b} after the {c} was replaced.",
    "In src/{f} the {a} {v} the {b} and logs the {c} number {n}.",
];

/// xorshift64*: the same chats at every run.
struct Dice(u64);

impl Dice {
    fn next(&mut self) -> u64 {
        self.0 ^= self.0 >> 12;
        self.0 ^= self.0 << 25;
        self.0 ^= self.0 >> 27;
        self.0.wrapping_mul(0x2545_f491_4f6c_dd1d)
    }

    fn unit(&mut self) -> f64 {
        (self.next() >> 11) as f64 / (1u64 << 53) as f64
    }

    /// One of `n`, the first ones far more often than the last, as words are said.
    fn often(&mut self, n: usize) -> usize {
        ((n as f64 + 1.0).powf(self.unit()) as usize)
            .saturating_sub(1)
            .min(n - 1)
    }

    fn of<'w>(&mut self, words: &[&'w str]) -> &'w str {
        words[(self.next() % words.len() as u64) as usize]
    }

    /// A name as `chat` says it: its own subjects half the time, and now and then one that is said nowhere else.
    fn name(&mut self, chat: usize) -> String {
        if self.unit() < 0.05 {
            let mut coined: String = (0..3).map(|_| self.of(SYLLABLES)).collect();
            coined[..1].make_ascii_uppercase();
            return coined;
        }
        let all = QUALIFIERS.len() * THINGS.len();
        let rank = if self.unit() < 0.5 {
            (chat * 37 + self.often(40)) % all
        } else {
            self.often(all)
        };
        // Neighbours in rank are strangers in words.
        let at = rank * 619 % all;
        let thing = THINGS[at % THINGS.len()];
        match rank % 3 {
            0 => thing.to_string(),
            _ => format!("{} {thing}", QUALIFIERS[at / THINGS.len()]),
        }
    }

    fn sentence(&mut self, chat: usize) -> String {
        let file = format!(
            "{}_{}.rs",
            self.of(QUALIFIERS),
            self.name(chat).replace(' ', "_")
        );
        self.of(FRAMES)
            .replace("{a}", &self.name(chat))
            .replace("{b}", &self.name(chat))
            .replace("{c}", &self.name(chat))
            .replace("{v}", self.of(ACTS))
            .replace("{f}", &file)
            .replace("{n}", &(self.next() % 1_000).to_string())
    }

    fn paragraph(&mut self, chat: usize) -> String {
        let sentences = 3 + self.next() % 4;
        let said: Vec<String> = (0..sentences).map(|_| self.sentence(chat)).collect();
        said.join(" ")
    }
}

/// The bank being filled, and the episode being worked on.
struct Filling<'a> {
    store: &'a SqlMemoryStore,
    analyzer: &'a Analyzer<'a>,
    session: String,
    episode: MemoryEpisodeId,
    queue: MemoryQueueEntry,
    now: i64,
}

impl Filling<'_> {
    /// Commits `mutation` as the app does: every record names the workflow and the session, and the queue's row goes with it.
    fn commit(&self, mut mutation: MemoryStoreMutation, stage: MemoryConsolidationStage) {
        for node in &mut mutation.nodes_to_add {
            let made_by = [
                ("producedByWorkflow", "run-bench"),
                ("producedBySession", self.session.as_str()),
            ];
            for (key, value) in made_by {
                node.metadata.insert(key.into(), value.into());
            }
        }
        let mut entry = self.queue.clone();
        entry.stage = stage;
        mutation.queue_upserts = vec![entry];
        let revision = self.store.revision().unwrap();
        assert!(self.store.commit(revision, &mutation).unwrap());
    }

    fn run(
        &self,
        stage: Stage,
        items: &[WorkItem],
        clerks: &[&dyn Fn(&WorkPacket) -> MutationBatch],
    ) {
        for (at, part) in items.chunks(PACKET_ITEMS).enumerate() {
            let packet = WorkPacket {
                queue_id: self.queue.id.value.clone(),
                episode_id: self.episode.value.clone(),
                stage,
                packet_key: format!("{}-{}", stage.name().to_lowercase(), at * PACKET_ITEMS),
                items: part.to_vec(),
                neighborhood: Vec::new(),
                instruction: String::new(),
            };
            for clerk in clerks {
                let batch = mutation_of(&clerk(&packet)).unwrap();
                self.commit(batch, MemoryConsolidationStage::Tags);
            }
        }
    }

    fn memories(&self, kinds: &[MemoryNodeKind]) -> Vec<WorkItem> {
        let nodes = self.store.nodes_in_episode(&self.episode, kinds).unwrap();
        nodes.iter().map(memory_item).collect()
    }

    /// The episode's outline (`MemorySummaryTree`): its paragraphs as they are, and a summary for every few of them, up to one for all.
    fn outline(&self) {
        let sections = self.store.sections_in_episode(&self.episode).unwrap();
        let units: Vec<(String, MemorySectionId)> = sections
            .iter()
            .flat_map(|s| {
                let blocks = typed_blocks(&s.text);
                blocks.into_iter().map(|b| (b.text, s.id.clone()))
            })
            .filter(|(text, _)| !text.trim().is_empty())
            .collect();
        let mut mutation = MemoryStoreMutation::default();
        self.outline_of(&units, "0", 0, &mut mutation);
        self.commit(mutation, MemoryConsolidationStage::Consolidation);
    }

    fn outline_of(
        &self,
        units: &[(String, MemorySectionId)],
        path: &str,
        level: usize,
        out: &mut MemoryStoreMutation,
    ) -> MemoryNodeId {
        let whole: Vec<&str> = units.iter().map(|u| u.0.as_str()).collect();
        let whole = whole.join(" ");
        let leaf = units.len() == 1;
        let id = format!("outline:{}:{path}", self.episode.value);
        let text = match leaf {
            true => whole.clone(),
            false => shorten_text(&whole, (whole.len() / 3).clamp(80, 600), &|_| 1.0).0,
        };
        let mut node = MemoryNode::new(&id, MemoryNodeKind::Outline, &text, self.now).unwrap();
        node.source_episode_ids = vec![self.episode.clone()];
        node.source_section_ids = units.iter().map(|u| u.1.clone()).collect();
        node.source_section_ids.dedup();
        node.salience = 0.1 + (whole.len() % 83) as f32 / 97.0;
        let mut long: Vec<String> = whole
            .split(|c: char| !c.is_alphanumeric())
            .filter(|w| w.len() > 5)
            .map(str::to_lowercase)
            .collect();
        long.sort();
        long.dedup();
        long.truncate(5);
        for (key, value) in [
            ("outlineLevel", level.to_string()),
            ("outlinePath", path.to_string()),
            ("cues", long.join(",")),
            ("originalSize", whole.len().to_string()),
            ("rewritePass", if leaf { "0.0" } else { "1.0" }.to_string()),
        ] {
            node.metadata.insert(key.into(), value);
        }
        if leaf {
            node.metadata.insert("outlineLeaf".into(), "true".into());
        }
        out.nodes_to_add.push(node);
        if !leaf {
            for (at, part) in units.chunks(units.len().div_ceil(3)).enumerate() {
                let child = self.outline_of(part, &format!("{path}.{at}"), level + 1, out);
                let link = format!("outlines:{id}|{}", child.value);
                let kind = MemoryRelationKind::Outlines;
                let edge = MemoryEdge::new(&link, &id, &child.value, kind, self.now).unwrap();
                out.edges_to_add.push(edge);
            }
        }
        MemoryNodeId::new(id)
    }
}

/// A memory as the app shows it to a clerk (`MemoryNode.asWorkItem`).
fn memory_item(node: &MemoryNode) -> WorkItem {
    let joined = |ids: Vec<&str>| ids.join(",");
    let mut item = WorkItem::new(&node.id.value, "node", &node.text);
    item.metadata = node
        .metadata
        .iter()
        .map(|(k, v)| (k.clone(), v.clone()))
        .collect();
    let episodes = node.source_episode_ids.iter().map(|e| e.value.as_str());
    let sections = node.source_section_ids.iter().map(|s| s.value.as_str());
    item.metadata.extend(BTreeMap::from([
        ("salience".to_string(), node.salience.to_string()),
        ("sourceEpisodeIds".to_string(), joined(episodes.collect())),
        ("sourceSectionIds".to_string(), joined(sections.collect())),
    ]));
    item
}

/// Puts the chat numbered `chat` through the clerks; returns its length.
fn remember(store: &SqlMemoryStore, analyzer: &Analyzer<'_>, chat: usize) -> usize {
    let mut dice =
        Dice(0x9e37_79b9_7f4a_7c15 ^ (chat as u64 + 1).wrapping_mul(0xd134_2543_de82_ef95));
    let now = NOW + chat as i64 * 3_600_000;
    let session = format!("{:016x}", dice.next());
    let episode = MemoryEpisodeId::new(format!("episode-{now}-{:x}", dice.next() as u32));
    let mut chunks = Vec::new();
    for turn in 0..TURNS {
        let said: Vec<String> = match turn {
            0 => vec![dice.sentence(chat), dice.sentence(chat)],
            _ => (0..PARAGRAPHS).map(|_| dice.paragraph(chat)).collect(),
        };
        let (kind, label) = match turn {
            0 => (MemorySourceKind::UserPrompt, "User prompt"),
            t if t % 2 == 0 => (MemorySourceKind::Message, "User"),
            _ => (MemorySourceKind::Message, "Assistant"),
        };
        chunks.push(MemorySourceChunk {
            id: MemoryChunkId::new(format!("{}:chunk:{turn}:0", episode.value)),
            episode_id: episode.clone(),
            ordinal: turn as i32,
            kind,
            label: label.into(),
            text: said.join("\n\n"),
            recalled: Vec::new(),
        });
    }
    let bytes = chunks.iter().map(|c| c.text.len()).sum();
    let filling = Filling {
        store,
        analyzer,
        queue: MemoryQueueEntry {
            id: MemoryQueueId::new(format!("queue-{}", episode.value)),
            sequence: chat as i64 + 1,
            episode_id: episode.clone(),
            stage: MemoryConsolidationStage::Sectioning,
            cursor: 0,
            part: 0,
            status: MemoryQueueStatus::Processing,
            priority: MemoryQueuePriority::Normal,
            attempt: 0,
            last_error: None,
            created_at_epoch_millis: now,
        },
        session: session.clone(),
        episode: episode.clone(),
        now,
    };
    let source: Vec<WorkItem> = chunks
        .iter()
        .map(|c| {
            let mut item = WorkItem::new(&c.id.value, &format!("source:{:?}", c.kind), &c.text);
            item.metadata.insert("label".into(), c.label.clone());
            item.metadata
                .insert("ordinal".into(), c.ordinal.to_string());
            item
        })
        .collect();
    let first = MemoryStoreMutation {
        episodes_to_add: vec![MemoryEpisode {
            id: episode.clone(),
            source_session_id: session,
            project_id: Some("project-bench".into()),
            workflow_run_id: Some("run-bench".into()),
            workflow_definition_id: Some("workflow-bench".into()),
            task_run_id: None,
            task_definition_id: None,
            role_id: None,
            user_prompt: chunks[0].text.clone(),
            chunks,
            created_at_epoch_millis: now,
            occurred_at_epoch_millis: None,
        }],
        ..MemoryStoreMutation::default()
    };
    filling.commit(first, MemoryConsolidationStage::Sectioning);

    filling.run(Stage::Sectioning, &source, &[&sectioner]);
    let sections: Vec<WorkItem> = store
        .sections_in_episode(&episode)
        .unwrap()
        .iter()
        .map(|s| {
            let mut item = WorkItem::new(&s.id.value, "section", &s.text);
            item.metadata = s
                .metadata
                .iter()
                .map(|(k, v)| (k.clone(), v.clone()))
                .collect();
            item.metadata
                .insert("ordinal".into(), s.ordinal.to_string());
            item
        })
        .collect();
    filling.run(Stage::Salience, &sections, &[&|p| salience_filter(p, now)]);
    let contexts = filling.memories(&[MemoryNodeKind::Context]);
    let read = filling.analyzer;
    filling.run(
        Stage::Tags,
        &contexts,
        &[
            &|p| tag_packet(p, Role::NounTagger, now, read).unwrap(),
            &|p| tag_packet(p, Role::VerbTagger, now, read).unwrap(),
        ],
    );
    filling.run(
        Stage::Phrases,
        &contexts,
        &[&|p| synthesize_phrases(p, now, read).unwrap()],
    );
    filling.run(
        Stage::Summaries,
        &contexts,
        &[&|p| summarize_packet(p, now).unwrap()],
    );
    let summaries = filling.memories(&[MemoryNodeKind::Summary]);
    filling.run(
        Stage::Categories,
        &summaries,
        &[&|p| classify_packet(p, now, read).unwrap()],
    );
    filling.outline();
    bytes
}

/// Gives every memory its vector and links every tag by one.
fn embed(store: &SqlMemoryStore, embedder: &BuiltInTextEmbedder) {
    loop {
        let nodes = store.clerk_nodes_without_vectors(SPACE, 1_000).unwrap();
        if nodes.is_empty() {
            break;
        }
        let vectors: Vec<StoredVector> = nodes
            .into_iter()
            .map(|n| StoredVector {
                text_hash: text_hash(&n.text),
                vector: embedder.embed_one(&n.text),
                node_id: n.id.value,
            })
            .collect();
        store.save_vectors(SPACE, &vectors).unwrap();
    }
    loop {
        let tags = store.tags_without_vectors(SPACE, 1_000).unwrap();
        if tags.is_empty() {
            break;
        }
        let tags: Vec<(String, Vec<f32>)> = tags
            .into_iter()
            .map(|t| {
                let vector = embedder.embed_one(&t);
                (t, vector)
            })
            .collect();
        store.link_tags(SPACE, &tags).unwrap();
    }
}

/// The built-in embedder under the name of a model, so recall does all it does with one.
struct AsModel(BuiltInTextEmbedder);

impl TextEmbedder for AsModel {
    fn space(&self) -> String {
        SPACE.into()
    }

    fn dimension(&self) -> usize {
        DIMENSION
    }

    fn embed(&self, texts: &[String]) -> Vec<Vec<f32>> {
        texts.iter().map(|t| self.0.embed_one(t)).collect()
    }
}

/// The resident memory of this process, where the system says it.
fn resident() -> Option<usize> {
    let status = std::fs::read_to_string("/proc/self/status").ok()?;
    let line = status.lines().find(|l| l.starts_with("VmRSS:"))?;
    let kib: usize = line.split_whitespace().nth(1)?.parse().ok()?;
    Some(kib * 1_024)
}

fn milliseconds(time: Duration) -> f64 {
    time.as_secs_f64() * 1e3
}

/// Opens the banks as the app's recall does, asks them, and says what that took: first and middle time, bytes held and resident, hits.
fn recall_only(paths: &[String]) {
    let mut dice = Dice(0xfeed);
    let questions: Vec<MemoryQuery> = (0..QUESTIONS)
        .map(|_| {
            let mut query = MemoryQuery::new(&dice.sentence(0)).unwrap();
            query.resolution = MemoryResolution::Context;
            query
        })
        .collect();
    let before = resident();
    let started = Instant::now();
    let stores = paths
        .iter()
        .map(|path| Arc::new(SqlMemoryStore::open_read_only(Path::new(path), true).unwrap()))
        .collect();
    let recall = GraphRecall::new(stores)
        .with_contexts(SPACE)
        .with_embedder(Arc::new(AsModel(BuiltInTextEmbedder::new(DIMENSION))));
    let mut hits = recall.grip(&questions[0]).unwrap().hits.len();
    let first = started.elapsed();
    let mut times: Vec<Duration> = Vec::new();
    for question in &questions[1..] {
        let started = Instant::now();
        hits += recall.grip(question).unwrap().hits.len();
        times.push(started.elapsed());
    }
    times.sort();
    let grown = before.zip(resident()).map(|(b, a)| a.saturating_sub(b));
    println!(
        "{} {} {} {} {hits}",
        milliseconds(first),
        milliseconds(times[times.len() / 2]),
        recall.held_bytes(),
        grown.map_or("-".into(), |g| g.to_string()),
    );
}

/// Fills [`BANKS`] banks of [`EACH`] chats each, the same chats as the largest single bank, and asks them together.
fn several(dir: &Path, analyzer: &Analyzer<'_>, embedder: &BuiltInTextEmbedder) {
    std::fs::create_dir_all(dir).unwrap();
    let mut chat = 0;
    let paths: Vec<std::path::PathBuf> = (0..BANKS)
        .map(|bank| {
            let path = dir.join(format!("{bank}.db"));
            let store = SqlMemoryStore::open(&path, true).unwrap();
            chat += (0..EACH)
                .map(|s| remember(&store, analyzer, bank * EACH + s))
                .sum::<usize>();
            embed(&store, embedder);
            path
        })
        .collect();
    let ask = || {
        let asked = std::process::Command::new(std::env::current_exe().unwrap())
            .arg(RECALL_ONLY)
            .args(&paths)
            .output()
            .unwrap();
        let said = String::from_utf8(asked.stdout).unwrap();
        let said: Vec<String> = said.split_whitespace().map(String::from).collect();
        <[String; 5]>::try_from(said)
            .unwrap_or_else(|_| panic!("{}", String::from_utf8_lossy(&asked.stderr)))
    };
    let [ever, ..] = ask();
    let [first, middle, held, resident, hits] = ask();
    let per = |bytes: &str| {
        let bytes: f64 = bytes.parse().unwrap_or(f64::NAN);
        format!("{:.0}", bytes * 1e3 / chat as f64)
    };
    println!("\nThe same chats as several banks:\n");
    println!("| Banks | Chat | Held per 1,000 | Resident per 1,000 | First recall ever | First recall of a run | Recall |");
    println!("|---|---|---|---|---|---|---|");
    println!(
        "| {BANKS} | {:.0} KB | {} | {} | {:.0} ms | {:.0} ms | {:.1} ms |",
        chat as f64 / 1e3,
        per(&held),
        per(&resident),
        ever.parse::<f64>().unwrap(),
        first.parse::<f64>().unwrap(),
        middle.parse::<f64>().unwrap(),
    );
    eprintln!("{BANKS} banks: {hits} hits");
}

/// The bytes of each table and index of the bank, the largest first.
fn parts(path: &Path) -> Vec<(String, i64)> {
    let conn = Connection::open(path).unwrap();
    let mut stmt = conn
        .prepare("SELECT name, SUM(pgsize) FROM dbstat GROUP BY name ORDER BY 2 DESC")
        .unwrap();
    let rows = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?))).unwrap();
    rows.collect::<rusqlite::Result<_>>().unwrap()
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    if let Some(at) = args.iter().position(|a| a == RECALL_ONLY) {
        return recall_only(&args[at + 1..]);
    }
    let files = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../../../shared/src/commonMain/composeResources/files"
    );
    let read = |name: &str| std::fs::read(format!("{files}/{name}")).unwrap();
    let word_net = Arc::new(PackedWordNet::from_gz(&read("aive-wordnet-v1.txt.gz")).unwrap());
    let tagger =
        PerceptronTagger::from_gz(&read("aive-pos-tagger-v1.txt.gz"), word_net.clone()).unwrap();
    let analyzer = Analyzer {
        word_net: word_net.as_ref(),
        tagger: &tagger,
    };
    let embedder = BuiltInTextEmbedder::new(DIMENSION);
    let dir = tempfile::tempdir().unwrap();
    println!("| Sessions | Chat | Memories | Tags | Stored per 1,000 | Graph per 1,000 | Held per 1,000 | Resident per 1,000 | First recall ever | First recall of a run | Recall |");
    println!("|---|---|---|---|---|---|---|---|---|---|---|");
    let mut last = (0, Vec::new());
    for sessions in SESSIONS {
        let path = dir.path().join(format!("{sessions}.db"));
        let started = Instant::now();
        let store = SqlMemoryStore::open(&path, true).unwrap();
        let chat: usize = (0..sessions).map(|s| remember(&store, &analyzer, s)).sum();
        let clerked = started.elapsed();
        embed(&store, &embedder);
        let linked = started.elapsed() - clerked;
        let memories = store.memory_count().unwrap();
        drop(store);
        let stored = std::fs::metadata(&path).unwrap().len() as usize;
        let tags: i64 = Connection::open(&path)
            .unwrap()
            .query_row("SELECT COUNT(*) FROM memory_tag", [], |r| r.get(0))
            .unwrap();
        let ask = || {
            let asked = std::process::Command::new(std::env::current_exe().unwrap())
                .arg(RECALL_ONLY)
                .arg(&path)
                .output()
                .unwrap();
            let said = String::from_utf8(asked.stdout).unwrap();
            let said: Vec<String> = said.split_whitespace().map(String::from).collect();
            <[String; 5]>::try_from(said)
                .unwrap_or_else(|_| panic!("{}", String::from_utf8_lossy(&asked.stderr)))
        };
        let [ever, _, _, _, hits_ever] = ask();
        let [first, middle, held, resident, hits] = ask();
        assert_eq!(hits_ever, hits, "a kept graph answers as the one just made");
        let graph = std::fs::metadata(dir.path().join(format!("{sessions}.db.graph")));
        let per = |bytes: &str| {
            let bytes: f64 = bytes.parse().unwrap_or(f64::NAN);
            format!("{:.0}", bytes * 1e3 / chat as f64)
        };
        println!(
            "| {sessions} | {:.0} KB | {memories} | {tags} | {} | {} | {} | {} | {:.0} ms | {:.0} ms | {:.1} ms |",
            chat as f64 / 1e3,
            per(&stored.to_string()),
            per(&graph.unwrap().len().to_string()),
            per(&held),
            per(&resident),
            ever.parse::<f64>().unwrap(),
            first.parse::<f64>().unwrap(),
            middle.parse::<f64>().unwrap(),
        );
        eprintln!(
            "{sessions}: {hits} hits; clerks {:.1} s, vectors and tag links {:.1} s",
            clerked.as_secs_f64(),
            linked.as_secs_f64()
        );
        last = (chat, parts(&path));
    }
    let (chat, parts) = last;
    several(&dir.path().join("banks"), &analyzer, &embedder);
    println!("\nWhere the last bank's bytes are, per 1,000 of chat:\n");
    println!("| Table or index | Bytes |\n|---|---|");
    for (name, bytes) in parts {
        println!("| `{name}` | {:.0} |", bytes as f64 * 1e3 / chat as f64);
    }
}
