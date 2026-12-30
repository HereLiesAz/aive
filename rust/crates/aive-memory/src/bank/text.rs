//! The bank's text, stored once. Every string of a bank (chat text, ids, words, metadata) is one row of `memory_text`, and every other table
//! names it by its number. A section, a memory or a prompt whose words stand in a chat is a stretch of that chat, not a copy of it.
//!
//! * Long text is deflated when that makes it shorter, and after a text it is made from (a summary after its chat) when that makes it shorter
//!   still: what the two both say is not written again.
//! * An id that starts as many others do (`<episode>:section:4`) is the number of what they share, and its own ending. What they share is
//!   kept the same way.
//! * A link's id names the two memories it joins; it is stored as the pattern around them, which most links share.

use super::codec::{fold, text_hash};
use super::model::{MemoryError, Result};
use flate2::read::DeflateDecoder;
use flate2::{Compress, Compression, FlushCompress, Status};
use rusqlite::{params, types::ValueRef, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::io::Read;
use std::sync::Arc;

/// The number of a text in `memory_text`.
pub(crate) type Name = i64;

/// Text shorter than this is a row of its own, shared by everything that says it, rather than a stretch of a chat.
const MIN_STRETCH: usize = 16;
/// Text shorter than this is not worth deflating.
const MIN_DEFLATE: usize = 128;
/// How many of the texts it is made from a text is tried after.
const MOST_HOSTS: usize = 4;
/// How far back deflated text can point.
const WINDOW: usize = 32_768;
/// An id's shared start is kept apart from its ending when it is at least this long.
const MIN_SHARED_START: usize = 12;

/// A stretch of a stored text: `len` bytes from `at`, or all of it when `len` is 0.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub(super) struct Stretch {
    pub of: Name,
    at: u32,
    len: u32,
}

/// A text: its stretches, one after the other.
pub(super) type Text = Vec<Stretch>;

/// 64-bit FNV-1a: what every bank calls a text.
pub(crate) fn text_key(text: &str) -> i64 {
    hash_after(0xcbf2_9ce4_8422_2325u64 as i64, text.as_bytes())
}

/// FNV-1a over `bytes`, going on from the hash of what came before them.
pub(crate) fn hash_after(before: i64, bytes: &[u8]) -> i64 {
    let mut hash = before as u64;
    for byte in bytes {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x0100_0000_01b3);
    }
    hash as i64
}

/// What `text` deflates to once a reader has gone through `after`.
fn deflate(after: &[u8], text: &[u8]) -> Result<Vec<u8>> {
    let mut deflater = Compress::new(Compression::best(), false);
    let mut run = |input: &[u8], flush: FlushCompress| -> Result<Vec<u8>> {
        let mut out = Vec::with_capacity(input.len() + input.len() / 8 + 128);
        let mut read = 0;
        loop {
            let before = deflater.total_in();
            let status = deflater
                .compress_vec(&input[read..], &mut out, flush)
                .map_err(|e| MemoryError::Invalid(e.to_string()))?;
            read += (deflater.total_in() - before) as usize;
            // Before the end, room left over is what says that nothing waits to be written.
            let whole = read == input.len() && out.len() < out.capacity();
            if status == Status::StreamEnd || (whole && flush != FlushCompress::Finish) {
                return Ok(out);
            }
            out.reserve(out.capacity().max(128));
        }
    };
    if !after.is_empty() {
        // Its own bytes are thrown away: a reader makes them again from the text itself.
        run(window(after), FlushCompress::Sync)?;
    }
    run(text, FlushCompress::Finish)
}

/// What [`deflate`] made `bytes` from.
fn inflate(after: &[u8], bytes: &[u8]) -> std::io::Result<Vec<u8>> {
    let after = window(after);
    let mut out = Vec::new();
    if after.is_empty() {
        DeflateDecoder::new(bytes).read_to_end(&mut out)?;
        return Ok(out);
    }
    // The text before, as a block that is not deflated, so that the decoder has it to point back to.
    let long = after.len() as u16;
    let mut before = vec![0];
    before.extend(long.to_le_bytes());
    before.extend((!long).to_le_bytes());
    before.extend(after);
    DeflateDecoder::new(before.as_slice().chain(bytes)).read_to_end(&mut out)?;
    Ok(out.split_off(after.len()))
}

fn window(text: &[u8]) -> &[u8] {
    &text[text.len().saturating_sub(WINDOW)..]
}

/// The texts of one bank, for the length of one read or one commit: what it has looked up is not looked up again.
pub(super) struct Texts<'c> {
    pub conn: &'c Connection,
    held: RefCell<HashMap<Name, Arc<str>>>,
    names: RefCell<HashMap<String, Name>>,
    all_held: Cell<bool>,
}

impl<'c> Texts<'c> {
    pub(super) fn new(conn: &'c Connection) -> Self {
        Self {
            conn,
            held: RefCell::default(),
            names: RefCell::default(),
            all_held: Cell::new(false),
        }
    }

    /// Reads every text at once: for a read of the whole bank.
    pub(super) fn hold_all(&self) -> Result<()> {
        if self.all_held.get() {
            return Ok(());
        }
        // What an id starts with is always written before it, so it has been read.
        let mut stmt = self
            .conn
            .prepare_cached("SELECT n, start, text FROM memory_text ORDER BY n")?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            let text = self.said(row.get(1)?, row.get_ref(2)?)?;
            self.held.borrow_mut().insert(row.get(0)?, text);
        }
        self.all_held.set(true);
        Ok(())
    }

    fn said(&self, start: Option<Name>, text: ValueRef<'_>) -> Result<Arc<str>> {
        let unreadable = |e: &dyn std::fmt::Display| {
            MemoryError::Corrupt(format!("Memory database holds an unreadable text: {e}"))
        };
        Ok(match (start, text) {
            (None, ValueRef::Text(bytes)) => std::str::from_utf8(bytes)
                .map_err(|e| unreadable(&e))?
                .into(),
            (Some(start), ValueRef::Text(bytes)) => {
                let own = std::str::from_utf8(bytes).map_err(|e| unreadable(&e))?;
                format!("{}{own}", self.get(start)?).into()
            }
            (after, ValueRef::Blob(bytes)) => {
                let after = after.map(|a| self.get(a)).transpose()?;
                let after = after.as_deref().unwrap_or_default();
                let text = inflate(after.as_bytes(), bytes).map_err(|e| unreadable(&e))?;
                String::from_utf8(text).map_err(|e| unreadable(&e))?.into()
            }
            _ => return Err(unreadable(&"not a text")),
        })
    }

    /// The text numbered `name`.
    pub(super) fn get(&self, name: Name) -> Result<Arc<str>> {
        if let Some(text) = self.held.borrow().get(&name) {
            return Ok(text.clone());
        }
        let text = self.fresh(name)?;
        self.held.borrow_mut().insert(name, text.clone());
        Ok(text)
    }

    /// What every bank calls the text numbered `name`. The text is not kept.
    pub(super) fn key(&self, name: Name) -> Result<i64> {
        if let Some(text) = self.held.borrow().get(&name) {
            return Ok(text_key(text));
        }
        Ok(text_key(&self.fresh(name)?))
    }

    fn fresh(&self, name: Name) -> Result<Arc<str>> {
        let mut stmt = self
            .conn
            .prepare_cached("SELECT start, text FROM memory_text WHERE n = ?")?;
        let mut rows = stmt.query([name])?;
        let Some(row) = rows.next()? else {
            return Err(MemoryError::Corrupt(format!(
                "Memory database names text {name}, which it does not hold"
            )));
        };
        self.said(row.get(0)?, row.get_ref(1)?)
    }

    pub(super) fn string(&self, name: Name) -> Result<String> {
        Ok(self.get(name)?.to_string())
    }

    /// The number of `text`, when the bank holds it.
    pub(super) fn find(&self, text: &str) -> Result<Option<Name>> {
        if let Some(name) = self.names.borrow().get(text) {
            return Ok(Some(*name));
        }
        for name in self.like(text_hash(text))? {
            if &*self.get(name)? == text {
                self.names.borrow_mut().insert(text.to_string(), name);
                return Ok(Some(name));
            }
        }
        Ok(None)
    }

    /// The texts of this hash: nearly always one at most.
    fn like(&self, hash: i32) -> Result<Vec<Name>> {
        Ok(self
            .conn
            .prepare_cached("SELECT n FROM memory_text_hash WHERE hash = ? ORDER BY n")?
            .query_map([hash], |r| r.get(0))?
            .collect::<std::result::Result<_, _>>()?)
    }

    /// The number of the text every bank calls `key`, when the bank holds it.
    pub(super) fn find_key(&self, key: i64) -> Result<Option<Name>> {
        for name in self.like(fold(key))? {
            if self.key(name)? == key {
                return Ok(Some(name));
            }
        }
        Ok(None)
    }

    /// The numbers of those of `texts` the bank holds, each once.
    pub(super) fn find_all<'t>(
        &self,
        texts: impl IntoIterator<Item = &'t str>,
    ) -> Result<Vec<Name>> {
        let mut found = Vec::new();
        for text in texts {
            found.extend(self.find(text)?);
        }
        found.sort_unstable();
        found.dedup();
        Ok(found)
    }

    /// The number of `text`, which the bank holds from now on.
    pub(super) fn put(&self, text: &str) -> Result<Name> {
        self.put_like(text, &[])
    }

    /// [`Self::put`] for an id: what it starts with is stored once for all the ids that start so.
    pub(super) fn put_id(&self, id: &str) -> Result<Name> {
        if let Some(name) = self.find(id)? {
            return Ok(name);
        }
        let shared = id.strip_suffix(':').unwrap_or(id).rfind(':');
        match shared {
            Some(at) if at + 1 >= MIN_SHARED_START && !id.contains('|') => {
                let start = &id[..=at];
                let name = self.put_id(start)?;
                self.write(id, Some(name), &id[start.len()..])
            }
            _ => self.put(id),
        }
    }

    /// [`Self::put`] for a text made from `hosts`: it is deflated after the one that makes it shortest.
    fn put_like(&self, text: &str, hosts: &[Name]) -> Result<Name> {
        if let Some(name) = self.find(text)? {
            return Ok(name);
        }
        let mut shortest: Option<(Option<Name>, Vec<u8>)> = None;
        if text.len() >= MIN_DEFLATE {
            let mut tried: Vec<Option<Name>> = vec![None];
            for host in hosts {
                if tried.len() <= MOST_HOSTS && !tried.contains(&Some(*host)) {
                    tried.push(Some(*host));
                }
            }
            for host in tried {
                let after = host.map(|h| self.get(h)).transpose()?;
                let after = after.as_deref().unwrap_or_default();
                let bytes = deflate(after.as_bytes(), text.as_bytes())?;
                let so_far = shortest.as_ref().map_or(text.len(), |s| s.1.len());
                if bytes.len() < so_far {
                    shortest = Some((host, bytes));
                }
            }
        }
        match shortest {
            Some((after, bytes)) => self.write(text, after, bytes),
            None => self.write(text, None, text),
        }
    }

    /// Writes `text`, which the bank does not hold, as `said` after `start`.
    fn write(&self, text: &str, start: Option<Name>, said: impl rusqlite::ToSql) -> Result<Name> {
        let name = self
            .conn
            .prepare_cached("INSERT INTO memory_text(start, text) VALUES (?, ?)")?
            .insert(params![start, said])?;
        self.conn
            .prepare_cached("INSERT INTO memory_text_hash(hash, n) VALUES (?, ?)")?
            .execute(params![text_hash(text), name])?;
        self.names.borrow_mut().insert(text.to_string(), name);
        self.held.borrow_mut().insert(name, text.into());
        Ok(name)
    }

    /// `text` as stretches of `hosts` when they hold it (whole, or one after the other), or else as a text of its own.
    pub(super) fn put_text(&self, text: &str, hosts: &[Name]) -> Result<Text> {
        if text.len() >= MIN_STRETCH {
            if let Some(found) = self.stretches(text, hosts)? {
                return Ok(found);
            }
        }
        Ok(vec![Stretch {
            of: self.put_like(text, hosts)?,
            at: 0,
            len: 0,
        }])
    }

    fn stretches(&self, text: &str, hosts: &[Name]) -> Result<Option<Text>> {
        let mut held = Vec::with_capacity(hosts.len());
        for host in hosts {
            let host_text = self.get(*host)?;
            if let Some(at) = host_text.find(text) {
                return Ok(Some(vec![Stretch {
                    of: *host,
                    at: at as u32,
                    len: if text.len() == host_text.len() {
                        0
                    } else {
                        text.len() as u32
                    },
                }]));
            }
            held.push((*host, host_text));
        }
        let mut out = Vec::new();
        let mut rest = text;
        while !rest.is_empty() {
            let next = held
                .iter()
                .find(|(_, h)| h.len() >= MIN_STRETCH && rest.starts_with(&**h));
            if let Some((of, host_text)) = next {
                out.push(Stretch {
                    of: *of,
                    at: 0,
                    len: 0,
                });
                rest = &rest[host_text.len()..];
            } else if let Some((of, _)) = held.iter().find(|(_, h)| h.starts_with(rest)) {
                out.push(Stretch {
                    of: *of,
                    at: 0,
                    len: rest.len() as u32,
                });
                rest = "";
            } else {
                return Ok(None);
            }
        }
        Ok(Some(out))
    }

    /// The text `stretches` make.
    pub(super) fn read(&self, stretches: &[Stretch]) -> Result<String> {
        let mut out = String::new();
        for s in stretches {
            let text = self.get(s.of)?;
            let piece = if s.len == 0 {
                Some(&*text)
            } else {
                text.get(s.at as usize..s.at as usize + s.len as usize)
            };
            out.push_str(piece.ok_or_else(|| {
                MemoryError::Corrupt("Memory database points outside a text it holds".into())
            })?);
        }
        Ok(out)
    }

    /// The first row of `sql`, for `name`.
    pub(super) fn body_of(&self, sql: &str, name: Name) -> Result<Option<Vec<u8>>> {
        Ok(self
            .conn
            .prepare_cached(sql)?
            .query_row([name], |r| r.get(0))
            .optional()?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const CHAT: &str = "The scheduler drops a job when the queue is full, and the queue is full whenever the exporter waits for the \
        archive. We agreed to let the exporter write to the archive in the background, so that the queue never waits.";
    const SUMMARY: &str = "The scheduler drops a job when the queue is full. We agreed to let the exporter write to the archive in the \
        background, so that the queue never waits.";

    #[test]
    fn a_text_deflated_after_another_reads_back_and_is_shorter() {
        let long = "naïve \u{1F600} words, said again and again. ".repeat(2_000);
        for (after, text) in [
            ("", CHAT),
            (CHAT, SUMMARY),
            (CHAT, CHAT),
            (&long, CHAT),
            (CHAT, &long),
        ] {
            let bytes = deflate(after.as_bytes(), text.as_bytes()).unwrap();
            assert_eq!(inflate(after.as_bytes(), &bytes).unwrap(), text.as_bytes());
        }
        let alone = deflate(b"", SUMMARY.as_bytes()).unwrap().len();
        let after = deflate(CHAT.as_bytes(), SUMMARY.as_bytes()).unwrap().len();
        assert!(after * 3 < alone, "{after} and {alone}");
    }

    fn bank() -> Connection {
        let conn = Connection::open_in_memory().unwrap();
        for ddl in crate::bank::store::SCHEMA {
            conn.execute_batch(ddl).unwrap();
        }
        conn
    }

    #[test]
    fn a_text_made_from_another_is_stored_after_it() {
        let conn = bank();
        let (chat, summary) = {
            let texts = Texts::new(&conn);
            let chat = texts.put(CHAT).unwrap();
            let summary = texts.put_text(SUMMARY, &[chat]).unwrap();
            assert_eq!(texts.put_text(SUMMARY, &[]).unwrap(), summary);
            (chat, summary)
        };
        let after: Option<Name> = conn
            .query_row(
                "SELECT start FROM memory_text WHERE n = ?",
                [summary[0].of],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(after, Some(chat));
        assert_eq!(Texts::new(&conn).read(&summary).unwrap(), SUMMARY);
        let all = Texts::new(&conn);
        all.hold_all().unwrap();
        assert_eq!(all.read(&summary).unwrap(), SUMMARY);
    }

    #[test]
    fn what_ids_share_is_stored_once_at_every_colon() {
        let conn = bank();
        let ids: Vec<String> = (0..20)
            .flat_map(|n| {
                ["Tags", "Phrases"].map(|s| format!("queue-episode-1:{s}:part-0:node:{n}:said"))
            })
            .chain([
                "queue-episode-1:Tags:".into(),
                "a:b".into(),
                ":".into(),
                "::".into(),
            ])
            .collect();
        let names: Vec<Name> = {
            let texts = Texts::new(&conn);
            ids.iter().map(|id| texts.put_id(id).unwrap()).collect()
        };
        let texts = Texts::new(&conn);
        for (id, name) in ids.iter().zip(names) {
            assert_eq!(&*texts.get(name).unwrap(), id);
            assert_eq!(texts.find(id).unwrap(), Some(name));
            assert_eq!(texts.key(name).unwrap(), text_key(id));
            assert_eq!(texts.find_key(text_key(id)).unwrap(), Some(name));
        }
        let stored: i64 = conn
            .query_row("SELECT sum(length(text)) FROM memory_text", [], |r| {
                r.get(0)
            })
            .unwrap();
        let said: usize = ids.iter().map(String::len).sum();
        assert!(stored as usize * 4 < said, "{stored} of {said}");
    }
}
