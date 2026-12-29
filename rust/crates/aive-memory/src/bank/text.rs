//! The bank's text, stored once. Every string of a bank (chat text, ids, words, metadata) is one row of `memory_text`, and every other table
//! names it by its number. A section, a memory or a prompt whose words stand in a chat is a stretch of that chat, not a copy of it.
//!
//! * Long text is deflated when that makes it shorter.
//! * An id that starts as many others do (`<episode>:section:4`) is the number of what they share, and its own ending.
//! * A link's id names the two memories it joins; it is stored as the pattern around them, which most links share.

use super::model::{MemoryError, Result};
use flate2::read::DeflateDecoder;
use flate2::write::DeflateEncoder;
use rusqlite::{params, types::ValueRef, Connection, OptionalExtension};
use serde::{Deserialize, Serialize};
use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::io::{Read, Write};
use std::sync::Arc;

/// The number of a text in `memory_text`.
pub(super) type Name = i64;

/// Text shorter than this is a row of its own, shared by everything that says it, rather than a stretch of a chat.
const MIN_STRETCH: usize = 16;
/// Text shorter than this is not worth deflating.
const MIN_DEFLATE: usize = 128;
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

/// 64-bit FNV-1a: finds a text by what it says without a second copy of it in an index.
pub(super) fn text_key(text: &str) -> i64 {
    let mut hash: u64 = 0xcbf2_9ce4_8422_2325;
    for byte in text.as_bytes() {
        hash ^= u64::from(*byte);
        hash = hash.wrapping_mul(0x0100_0000_01b3);
    }
    hash as i64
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
        let own = match text {
            ValueRef::Text(bytes) => std::str::from_utf8(bytes)
                .map_err(|e| unreadable(&e))?
                .to_string(),
            ValueRef::Blob(bytes) => {
                let mut out = String::new();
                DeflateDecoder::new(bytes)
                    .read_to_string(&mut out)
                    .map_err(|e| unreadable(&e))?;
                out
            }
            _ => return Err(unreadable(&"not a text")),
        };
        Ok(match start {
            None => own.into(),
            Some(start) => format!("{}{own}", self.get(start)?).into(),
        })
    }

    /// The text numbered `name`.
    pub(super) fn get(&self, name: Name) -> Result<Arc<str>> {
        if let Some(text) = self.held.borrow().get(&name) {
            return Ok(text.clone());
        }
        let mut stmt = self
            .conn
            .prepare_cached("SELECT start, text FROM memory_text WHERE n = ?")?;
        let mut rows = stmt.query([name])?;
        let Some(row) = rows.next()? else {
            return Err(MemoryError::Corrupt(format!(
                "Memory database names text {name}, which it does not hold"
            )));
        };
        let text = self.said(row.get(0)?, row.get_ref(1)?)?;
        self.held.borrow_mut().insert(name, text.clone());
        Ok(text)
    }

    pub(super) fn string(&self, name: Name) -> Result<String> {
        Ok(self.get(name)?.to_string())
    }

    /// The number of `text`, when the bank holds it.
    pub(super) fn find(&self, text: &str) -> Result<Option<Name>> {
        if let Some(name) = self.names.borrow().get(text) {
            return Ok(Some(*name));
        }
        let alike: Vec<Name> = self
            .conn
            .prepare_cached("SELECT n FROM memory_text WHERE hash = ? ORDER BY n")?
            .query_map([text_key(text)], |r| r.get(0))?
            .collect::<std::result::Result<_, _>>()?;
        for name in alike {
            if &*self.get(name)? == text {
                self.names.borrow_mut().insert(text.to_string(), name);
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
        self.put_after(None, "", text)
    }

    /// [`Self::put`] for an id: what it starts with is stored once for all the ids that start so.
    pub(super) fn put_id(&self, id: &str) -> Result<Name> {
        match id.rfind(':') {
            Some(at) if at + 1 >= MIN_SHARED_START && !id.contains('|') => {
                let start = &id[..=at];
                match self.find(id)? {
                    Some(name) => Ok(name),
                    None => self.put_after(Some(self.put(start)?), start, id),
                }
            }
            _ => self.put(id),
        }
    }

    fn put_after(&self, start: Option<Name>, said: &str, text: &str) -> Result<Name> {
        if let Some(name) = self.find(text)? {
            return Ok(name);
        }
        let own = &text[said.len()..];
        let deflated = (own.len() >= MIN_DEFLATE)
            .then(|| {
                let mut out = DeflateEncoder::new(Vec::new(), flate2::Compression::best());
                out.write_all(own.as_bytes())?;
                out.finish()
            })
            .transpose()?
            .filter(|bytes| bytes.len() < own.len());
        let mut insert = self
            .conn
            .prepare_cached("INSERT INTO memory_text(hash, start, text) VALUES (?, ?, ?)")?;
        let name = match deflated {
            Some(bytes) => insert.insert(params![text_key(text), start, bytes])?,
            None => insert.insert(params![text_key(text), start, own])?,
        };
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
            of: self.put(text)?,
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
