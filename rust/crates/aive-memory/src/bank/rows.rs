//! What the tables hold: each record with its text and its ids as numbers of [`super::text`], in `postcard`. A body says nothing that a column
//! of its row already says.

use super::model::*;
use super::text::{Name, Text, Texts};
use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};

pub(super) fn corrupt(what: &str, e: impl std::fmt::Display) -> MemoryError {
    MemoryError::Corrupt(format!("{what}: {e}"))
}

pub(super) fn decode<T: DeserializeOwned>(body: &[u8]) -> Result<T> {
    postcard::from_bytes(body).map_err(|e| {
        corrupt(
            "Memory database holds an unreadable record and must be repaired",
            e,
        )
    })
}

pub(super) fn encode<T: Serialize>(value: &T) -> Result<Vec<u8>> {
    postcard::to_stdvec(value).map_err(|e| MemoryError::Invalid(e.to_string()))
}

/// The enum variant at `code`, as `code()` counts them.
pub(super) fn variant<T: DeserializeOwned>(code: i64) -> Result<T> {
    let code = u8::try_from(code).map_err(|e| corrupt("code", e))?;
    decode(&[code])
}

/// A record and its row.
pub(super) trait Row: Sized {
    const TABLE: &'static str;
    /// The columns [`Self::unpack`] reads, in their order.
    const COLUMNS: &'static str;
    /// The row's body; what it says that the bank did not hold is written first.
    fn pack(&self, texts: &Texts<'_>) -> Result<Vec<u8>>;
    fn unpack(row: &rusqlite::Row<'_>, texts: &Texts<'_>) -> Result<Self>;
}

/// `names` by their distances: what a record names was mostly written one after the other.
fn distances(names: impl IntoIterator<Item = Result<Name>>) -> Result<Vec<i64>> {
    let mut before = 0;
    let of = |name: Result<Name>| {
        let name = name?;
        Ok(name.wrapping_sub(std::mem::replace(&mut before, name)))
    };
    names.into_iter().map(of).collect()
}

/// What [`distances`] was given.
fn names(distances: Vec<i64>) -> Vec<Name> {
    let mut at: Name = 0;
    let of = |by: i64| {
        at = at.wrapping_add(by);
        at
    };
    distances.into_iter().map(of).collect()
}

/// A metadata value: short ones and numbers stand in the row.
#[derive(Debug, Serialize, Deserialize)]
enum Value {
    Here(String),
    Named(Name),
}

const MAX_VALUE_HERE: usize = 4;

type PackedMetadata = Vec<(Name, Value)>;

fn pack_metadata(metadata: &Metadata, texts: &Texts<'_>) -> Result<PackedMetadata> {
    metadata
        .iter()
        .map(|(key, value)| {
            let here = value.len() <= MAX_VALUE_HERE || value.parse::<f64>().is_ok();
            Ok((
                texts.put(key)?,
                if here {
                    Value::Here(value.clone())
                } else {
                    Value::Named(texts.put(value)?)
                },
            ))
        })
        .collect()
}

fn unpack_metadata(packed: PackedMetadata, texts: &Texts<'_>) -> Result<Metadata> {
    let mut out = Metadata::new();
    for (key, value) in packed {
        out.insert(
            texts.string(key)?,
            match value {
                Value::Here(text) => text,
                Value::Named(name) => texts.string(name)?,
            },
        );
    }
    Ok(out)
}

fn put_optional(text: &Option<String>, texts: &Texts<'_>) -> Result<Option<Name>> {
    text.as_deref().map(|t| texts.put_id(t)).transpose()
}

fn read_optional(name: Option<Name>, texts: &Texts<'_>) -> Result<Option<String>> {
    name.map(|n| texts.string(n)).transpose()
}

#[derive(Serialize, Deserialize)]
struct ChunkRow {
    id: Name,
    /// The episode the chunk names, when that is not the one that holds it.
    episode: Option<Name>,
    ordinal: i32,
    kind: MemorySourceKind,
    label: Name,
    text: Text,
    recalled: Vec<Name>,
}

#[derive(Serialize, Deserialize)]
struct EpisodeRow {
    project: Option<Name>,
    workflow_run: Option<Name>,
    workflow_definition: Option<Name>,
    task_run: Option<Name>,
    task_definition: Option<Name>,
    role: Option<Name>,
    chunks: Vec<ChunkRow>,
    /// Usually the first chunks, one after the other.
    user_prompt: Text,
    created_at: i64,
    occurred_at: Option<i64>,
}

impl Row for MemoryEpisode {
    const TABLE: &'static str = "memory_episode";
    const COLUMNS: &'static str = "id, source_session_id, body";

    fn pack(&self, texts: &Texts<'_>) -> Result<Vec<u8>> {
        let mut chunks = Vec::with_capacity(self.chunks.len());
        for c in &self.chunks {
            chunks.push(ChunkRow {
                id: texts.put_id(&c.id.value)?,
                episode: (c.episode_id != self.id)
                    .then(|| texts.put_id(&c.episode_id.value))
                    .transpose()?,
                ordinal: c.ordinal,
                kind: c.kind,
                label: texts.put(&c.label)?,
                text: texts.put_text(&c.text, &[])?,
                recalled: c
                    .recalled
                    .iter()
                    .map(|r| texts.put(r))
                    .collect::<Result<_>>()?,
            });
        }
        let hosts: Vec<Name> = chunks
            .iter()
            .flat_map(|c| c.text.iter().map(|s| s.of))
            .collect();
        encode(&EpisodeRow {
            project: put_optional(&self.project_id, texts)?,
            workflow_run: put_optional(&self.workflow_run_id, texts)?,
            workflow_definition: put_optional(&self.workflow_definition_id, texts)?,
            task_run: put_optional(&self.task_run_id, texts)?,
            task_definition: put_optional(&self.task_definition_id, texts)?,
            role: put_optional(&self.role_id, texts)?,
            user_prompt: texts.put_text(&self.user_prompt, &hosts)?,
            chunks,
            created_at: self.created_at_epoch_millis,
            occurred_at: self.occurred_at_epoch_millis,
        })
    }

    fn unpack(at: &rusqlite::Row<'_>, texts: &Texts<'_>) -> Result<Self> {
        let row: EpisodeRow = decode(at.get_ref(2)?.as_blob()?)?;
        let id = MemoryEpisodeId::new(texts.string(at.get(0)?)?);
        let mut chunks = Vec::with_capacity(row.chunks.len());
        for c in row.chunks {
            chunks.push(MemorySourceChunk {
                id: MemoryChunkId::new(texts.string(c.id)?),
                episode_id: match c.episode {
                    None => id.clone(),
                    Some(other) => MemoryEpisodeId::new(texts.string(other)?),
                },
                ordinal: c.ordinal,
                kind: c.kind,
                label: texts.string(c.label)?,
                text: texts.read(&c.text)?,
                recalled: c
                    .recalled
                    .into_iter()
                    .map(|r| texts.string(r))
                    .collect::<Result<_>>()?,
            });
        }
        Ok(MemoryEpisode {
            source_session_id: texts.string(at.get(1)?)?,
            project_id: read_optional(row.project, texts)?,
            workflow_run_id: read_optional(row.workflow_run, texts)?,
            workflow_definition_id: read_optional(row.workflow_definition, texts)?,
            task_run_id: read_optional(row.task_run, texts)?,
            task_definition_id: read_optional(row.task_definition, texts)?,
            role_id: read_optional(row.role, texts)?,
            user_prompt: texts.read(&row.user_prompt)?,
            created_at_epoch_millis: row.created_at,
            occurred_at_epoch_millis: row.occurred_at,
            id,
            chunks,
        })
    }
}

/// An episode without what was said in it. Its row begins with these, in this order.
#[derive(Debug, Default)]
pub(crate) struct EpisodeHead {
    pub project: Option<String>,
    pub workflow_run: Option<String>,
    pub workflow_definition: Option<String>,
    pub task_run: Option<String>,
    pub task_definition: Option<String>,
    pub role: Option<String>,
}

impl EpisodeHead {
    pub(super) fn of(body: &[u8], texts: &Texts<'_>) -> Result<Self> {
        type Named = Option<Name>;
        type Head = (Named, Named, Named, Named, Named, Named);
        let (head, _) =
            postcard::take_from_bytes::<Head>(body).map_err(|e| corrupt("episode", e))?;
        Ok(Self {
            project: read_optional(head.0, texts)?,
            workflow_run: read_optional(head.1, texts)?,
            workflow_definition: read_optional(head.2, texts)?,
            task_run: read_optional(head.3, texts)?,
            task_definition: read_optional(head.4, texts)?,
            role: read_optional(head.5, texts)?,
        })
    }
}

/// The texts of the chats in these episodes: all of them, or the chunks named.
fn chat_of(episode: &str, chunks: &[MemoryChunkId], texts: &Texts<'_>) -> Result<Vec<Name>> {
    let Some(name) = texts.find(episode)? else {
        return Ok(Vec::new());
    };
    let Some(body) = texts.body_of("SELECT body FROM memory_episode WHERE id = ?", name)? else {
        return Ok(Vec::new());
    };
    let named = texts.find_all(chunks.iter().map(|c| c.value.as_str()))?;
    Ok(decode::<EpisodeRow>(&body)?
        .chunks
        .iter()
        .filter(|c| named.is_empty() || named.contains(&c.id))
        .flat_map(|c| c.text.iter().map(|s| s.of))
        .collect())
}

#[derive(Serialize, Deserialize)]
struct SectionRow {
    chunks: Vec<Name>,
    ordinal: i32,
    text: Text,
    metadata: PackedMetadata,
}

impl Row for MemorySection {
    const TABLE: &'static str = "memory_section";
    const COLUMNS: &'static str = "id, episode_id, body";

    fn pack(&self, texts: &Texts<'_>) -> Result<Vec<u8>> {
        let chat = chat_of(&self.episode_id.value, &self.source_chunk_ids, texts)?;
        encode(&SectionRow {
            chunks: self
                .source_chunk_ids
                .iter()
                .map(|c| texts.put_id(&c.value))
                .collect::<Result<_>>()?,
            ordinal: self.ordinal,
            text: texts.put_text(&self.text, &chat)?,
            metadata: pack_metadata(&self.metadata, texts)?,
        })
    }

    fn unpack(at: &rusqlite::Row<'_>, texts: &Texts<'_>) -> Result<Self> {
        let row: SectionRow = decode(at.get_ref(2)?.as_blob()?)?;
        Ok(MemorySection {
            id: MemorySectionId::new(texts.string(at.get(0)?)?),
            episode_id: MemoryEpisodeId::new(texts.string(at.get(1)?)?),
            source_chunk_ids: row
                .chunks
                .into_iter()
                .map(|c| Ok(MemoryChunkId::new(texts.string(c)?)))
                .collect::<Result<_>>()?,
            ordinal: row.ordinal,
            text: texts.read(&row.text)?,
            metadata: unpack_metadata(row.metadata, texts)?,
        })
    }
}

#[derive(Serialize, Deserialize)]
struct NodeRow {
    text: Text,
    /// Both by [`distances`].
    episodes: Vec<i64>,
    sections: Vec<i64>,
    salience: f32,
    /// When that is not 1.
    confidence: Option<f32>,
    metadata: PackedMetadata,
    /// When that is not its creation.
    valid_from: Option<i64>,
}

/// A memory without its words: what recall ranks by.
#[derive(Debug)]
pub(crate) struct Light {
    pub episodes: Vec<Name>,
    pub sections: Vec<Name>,
    pub salience: f32,
    pub confidence: f32,
    pub created_at: i64,
    pub valid_from: i64,
    metadata: PackedMetadata,
}

impl Light {
    /// The columns [`Self::of`] reads, in their order.
    pub(super) const COLUMNS: &'static str = "created_at, body";

    pub(super) fn of(at: &rusqlite::Row<'_>) -> Result<Self> {
        let created_at = at.get(0)?;
        let row: NodeRow = decode(at.get_ref(1)?.as_blob()?)?;
        Ok(Self {
            episodes: names(row.episodes),
            sections: names(row.sections),
            salience: row.salience,
            confidence: row.confidence.unwrap_or(1.0),
            created_at,
            valid_from: row.valid_from.unwrap_or(created_at),
            metadata: row.metadata,
        })
    }

    /// Whether its metadata says `value` of `key`.
    pub(super) fn says(&self, key: &str, value: &str, texts: &Texts<'_>) -> Result<bool> {
        for (k, v) in &self.metadata {
            if &*texts.get(*k)? == key {
                return Ok(match v {
                    Value::Here(text) => text == value,
                    Value::Named(name) => &*texts.get(*name)? == value,
                });
            }
        }
        Ok(false)
    }
}

impl Row for MemoryNode {
    const TABLE: &'static str = "memory_node";
    const COLUMNS: &'static str = "id, kind, created_at, body";

    fn pack(&self, texts: &Texts<'_>) -> Result<Vec<u8>> {
        let mut sources = Vec::new();
        for id in &self.source_section_ids {
            let section = texts.find(&id.value)?;
            let body = section
                .map(|n| texts.body_of("SELECT body FROM memory_section WHERE id = ?", n))
                .transpose()?
                .flatten();
            if let Some(body) = body {
                sources.extend(decode::<SectionRow>(&body)?.text.iter().map(|s| s.of));
            }
        }
        if sources.is_empty() {
            for id in &self.source_episode_ids {
                sources.extend(chat_of(&id.value, &[], texts)?);
            }
        }
        encode(&NodeRow {
            text: texts.put_text(&self.text, &sources)?,
            episodes: distances(
                self.source_episode_ids
                    .iter()
                    .map(|e| texts.put_id(&e.value)),
            )?,
            sections: distances(
                self.source_section_ids
                    .iter()
                    .map(|s| texts.put_id(&s.value)),
            )?,
            salience: self.salience,
            confidence: (self.confidence != 1.0).then_some(self.confidence),
            metadata: pack_metadata(&self.metadata, texts)?,
            valid_from: (self.valid_from_epoch_millis != self.created_at_epoch_millis)
                .then_some(self.valid_from_epoch_millis),
        })
    }

    fn unpack(at: &rusqlite::Row<'_>, texts: &Texts<'_>) -> Result<Self> {
        let created_at = at.get(2)?;
        let row: NodeRow = decode(at.get_ref(3)?.as_blob()?)?;
        let node = MemoryNode {
            id: MemoryNodeId::new(texts.string(at.get(0)?)?),
            kind: variant(at.get(1)?)?,
            text: texts.read(&row.text)?,
            source_episode_ids: names(row.episodes)
                .into_iter()
                .map(|e| Ok(MemoryEpisodeId::new(texts.string(e)?)))
                .collect::<Result<_>>()?,
            source_section_ids: names(row.sections)
                .into_iter()
                .map(|s| Ok(MemorySectionId::new(texts.string(s)?)))
                .collect::<Result<_>>()?,
            salience: row.salience,
            confidence: row.confidence.unwrap_or(1.0),
            created_at_epoch_millis: created_at,
            metadata: unpack_metadata(row.metadata, texts)?,
            valid_from_epoch_millis: row.valid_from.unwrap_or(created_at),
        };
        node.check().map_err(|e| corrupt("memory", e))?;
        Ok(node)
    }
}

/// Where a link's id names the memory it starts at, and the one it ends at.
const FROM: char = '\u{1}';
const TO: char = '\u{2}';

#[derive(Serialize, Deserialize)]
enum EdgeName {
    /// The id, as it is.
    Whole(Name),
    /// The id with [`FROM`] and [`TO`] for the two memories.
    Around(Name),
}

fn around(pattern: &str, from: &str, to: &str) -> String {
    let mut out = String::with_capacity(pattern.len() + from.len() + to.len());
    for c in pattern.chars() {
        match c {
            FROM => out.push_str(from),
            TO => out.push_str(to),
            other => out.push(other),
        }
    }
    out
}

#[derive(Serialize, Deserialize)]
struct EdgeRow {
    id: EdgeName,
    created_at: i64,
    metadata: PackedMetadata,
}

impl Row for MemoryEdge {
    const TABLE: &'static str = "memory_edge";
    const COLUMNS: &'static str = "from_id, to_id, relation, weight, body";

    fn pack(&self, texts: &Texts<'_>) -> Result<Vec<u8>> {
        let (id, from, to) = (&self.id.value, &self.from.value, &self.to.value);
        // The longer first: one may be the start of the other.
        let pattern = if from.len() >= to.len() {
            id.replacen(from, "\u{1}", 1).replacen(to, "\u{2}", 1)
        } else {
            id.replacen(to, "\u{2}", 1).replacen(from, "\u{1}", 1)
        };
        let shared = !id.contains([FROM, TO]) && around(&pattern, from, to) == *id;
        encode(&EdgeRow {
            id: if shared {
                EdgeName::Around(texts.put(&pattern)?)
            } else {
                EdgeName::Whole(texts.put(id)?)
            },
            created_at: self.created_at_epoch_millis,
            metadata: pack_metadata(&self.metadata, texts)?,
        })
    }

    fn unpack(at: &rusqlite::Row<'_>, texts: &Texts<'_>) -> Result<Self> {
        let row: EdgeRow = decode(at.get_ref(4)?.as_blob()?)?;
        let (from, to) = (texts.string(at.get(0)?)?, texts.string(at.get(1)?)?);
        let edge = MemoryEdge {
            id: MemoryEdgeId::new(match row.id {
                EdgeName::Whole(name) => texts.string(name)?,
                EdgeName::Around(pattern) => around(&texts.get(pattern)?, &from, &to),
            }),
            from: MemoryNodeId::new(from),
            to: MemoryNodeId::new(to),
            relation: variant(at.get(2)?)?,
            weight: at.get::<_, f64>(3)? as f32,
            created_at_epoch_millis: row.created_at,
            metadata: unpack_metadata(row.metadata, texts)?,
        };
        edge.check().map_err(|e| corrupt("link", e))?;
        Ok(edge)
    }
}

/// One row per chat, replaced in place: it holds its own text.
impl Row for MemoryQueueEntry {
    const TABLE: &'static str = "memory_queue";
    const COLUMNS: &'static str = "body";

    fn pack(&self, _: &Texts<'_>) -> Result<Vec<u8>> {
        encode(self)
    }

    fn unpack(at: &rusqlite::Row<'_>, _: &Texts<'_>) -> Result<Self> {
        let mut entry: Self = decode(at.get_ref(0)?.as_blob()?)?;
        if entry.stage == MemoryConsolidationStage::Associations {
            entry.stage = MemoryConsolidationStage::Consolidation;
            entry.cursor = 0;
            entry.part = 0;
        }
        Ok(entry)
    }
}
