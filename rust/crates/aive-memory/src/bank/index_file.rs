//! `memory-index.json`: the settings file that holds the lineage log and the bank registry next to
//! the bank files (`HeadlessMemoryEngine`'s `FileSettings`, with `ChunkedStringSettings.unbounded` on top).
//!
//! The file is `{"format":"aive-memory-index-v1","entries":[{"k":key,"t":type,"v":value},…]}` with the
//! entries sorted by key. A string longer than 3,500 characters is stored as chunks:
//! `<key>.__chunks` = `<generation>:<count>` and `<key>.__chunk.<generation>.<i>`; a small one is plain.

use super::codec::cmp_utf16;
use super::model::{MemoryError, Result};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

/// The file name inside a bank directory.
pub const INDEX_FILE: &str = "memory-index.json";
/// `ChunkedStringSettings.DEFAULT_CHUNK_SIZE`.
pub const CHUNK_SIZE: usize = 3_500;
/// The settings key of the lineage log (`SettingsMemoryStore.DEFAULT_STORAGE_KEY` + `.lineage`).
pub const LINEAGE_KEY: &str = "aive.memory.persistence.v1.lineage";
/// The settings key of the bank registry (`….banks`).
pub const BANKS_KEY: &str = "aive.memory.persistence.v1.banks";

/// The key/value file, held in memory and rewritten atomically on every change (unless read-only).
#[derive(Debug)]
pub struct IndexFile {
    path: PathBuf,
    read_only: bool,
    /// key -> (type tag, value), in the file's type tags (`s` string, `i` int, …).
    values: BTreeMap<String, (String, String)>,
}

impl IndexFile {
    /// Opens the file at `path` (absent is empty).
    pub fn open(path: &Path, read_only: bool) -> Result<Self> {
        let mut values = BTreeMap::new();
        if path.is_file() {
            let root: Value = serde_json::from_str(&std::fs::read_to_string(path)?)
                .map_err(|e| MemoryError::Corrupt(format!("memory-index.json: {e}")))?;
            for entry in root
                .get("entries")
                .and_then(Value::as_array)
                .into_iter()
                .flatten()
            {
                let field =
                    |name: &str| entry.get(name).and_then(Value::as_str).map(str::to_string);
                match (field("k"), field("t"), field("v")) {
                    (Some(k), Some(t), Some(v)) => {
                        values.insert(k, (t, v));
                    }
                    _ => {
                        return Err(MemoryError::Corrupt(
                            "memory-index.json entry lacks k, t or v".into(),
                        ))
                    }
                }
            }
        }
        Ok(Self {
            path: path.to_path_buf(),
            read_only,
            values,
        })
    }

    fn plain(&self, key: &str) -> Option<&str> {
        self.values
            .get(key)
            .filter(|(t, _)| t == "s")
            .map(|(_, v)| v.as_str())
    }

    /// The string under `key`, reassembled from chunks when it was stored as them.
    pub fn get_string(&self, key: &str) -> Result<Option<String>> {
        let Some(manifest) = self.plain(&format!("{key}.__chunks")) else {
            return Ok(self.plain(key).map(str::to_string));
        };
        let (generation, count) = manifest
            .split_once(':')
            .and_then(|(g, c)| Some((g.parse::<i64>().ok()?, c.parse::<usize>().ok()?)))
            .filter(|(g, c)| *g >= 1 && *c >= 1)
            .ok_or_else(|| {
                MemoryError::Corrupt(format!("Chunked Settings manifest for '{key}' is invalid."))
            })?;
        let mut out = String::new();
        for i in 0..count {
            let chunk = self
                .plain(&format!("{key}.__chunk.{generation}.{i}"))
                .ok_or_else(|| MemoryError::Corrupt(format!("Chunked Settings value '{key}' is incomplete at generation {generation}, chunk {i}.")))?;
            out.push_str(chunk);
        }
        Ok(Some(out))
    }

    /// Stores `value` under `key`: plain when it fits in one chunk, else chunked under a new generation
    /// (the manifest is switched last, older chunks retired), as `ChunkedStringSettings` does.
    pub fn put_string(&mut self, key: &str, value: &str) -> Result<()> {
        let manifest_key = format!("{key}.__chunks");
        let previous = self
            .plain(&manifest_key)
            .and_then(|m| m.split_once(':'))
            .and_then(|(g, c)| Some((g.parse::<i64>().ok()?, c.parse::<usize>().ok()?)));
        let retire = |values: &mut BTreeMap<String, (String, String)>| {
            if let Some((g, c)) = previous {
                values.remove(&manifest_key);
                for i in 0..c {
                    values.remove(&format!("{key}.__chunk.{g}.{i}"));
                }
            }
        };
        if value.chars().count() <= CHUNK_SIZE {
            self.values
                .insert(key.to_string(), ("s".into(), value.to_string()));
            retire(&mut self.values);
        } else {
            let generation = previous.map(|p| p.0).unwrap_or(0) + 1;
            let chars: Vec<char> = value.chars().collect();
            let chunks: Vec<String> = chars
                .chunks(CHUNK_SIZE)
                .map(|c| c.iter().collect())
                .collect();
            for (i, chunk) in chunks.iter().enumerate() {
                self.values.insert(
                    format!("{key}.__chunk.{generation}.{i}"),
                    ("s".into(), chunk.clone()),
                );
            }
            self.values.insert(
                manifest_key.clone(),
                ("s".into(), format!("{generation}:{}", chunks.len())),
            );
            self.values.remove(key);
            if let Some((g, c)) = previous {
                for i in 0..c {
                    self.values.remove(&format!("{key}.__chunk.{g}.{i}"));
                }
            }
        }
        self.flush()
    }

    /// The file's text: entries sorted by key in UTF-16 order, as `toSortedMap` writes them.
    pub fn to_json(&self) -> String {
        let mut entries: Vec<(&String, &(String, String))> = self.values.iter().collect();
        entries.sort_by(|a, b| cmp_utf16(a.0, b.0));
        let entries: Vec<Value> = entries
            .into_iter()
            .map(|(k, (t, v))| json!({"k": k, "t": t, "v": v}))
            .collect();
        json!({"format": "aive-memory-index-v1", "entries": entries}).to_string()
    }

    fn flush(&self) -> Result<()> {
        if self.read_only {
            return Ok(());
        }
        if let Some(parent) = self.path.parent() {
            if !parent.as_os_str().is_empty() {
                std::fs::create_dir_all(parent)?;
            }
        }
        let mut temp = self.path.clone().into_os_string();
        temp.push(".tmp");
        let temp = PathBuf::from(temp);
        std::fs::write(&temp, self.to_json())?;
        std::fs::rename(&temp, &self.path)?;
        Ok(())
    }
}

/// The bank registry (`SettingsMemoryBankRegistry`): the workflow ids that have a bank, in the order added.
pub fn known_banks(index: &IndexFile) -> Result<Vec<String>> {
    match index.get_string(BANKS_KEY)? {
        None => Ok(Vec::new()),
        Some(text) => {
            let all: Vec<String> = serde_json::from_str(&text)
                .map_err(|e| MemoryError::Corrupt(format!("bank registry: {e}")))?;
            let mut out: Vec<String> = Vec::new();
            for id in all.into_iter().filter(|s| !s.trim().is_empty()) {
                if !out.contains(&id) {
                    out.push(id);
                }
            }
            Ok(out)
        }
    }
}

/// Adds a workflow id to the registry when it is not there (a blank id is ignored).
pub fn add_bank(index: &mut IndexFile, workflow_id: &str) -> Result<()> {
    if workflow_id.trim().is_empty() {
        return Ok(());
    }
    let mut current = known_banks(index)?;
    if current.iter().any(|c| c == workflow_id) {
        return Ok(());
    }
    current.push(workflow_id.to_string());
    index.put_string(
        BANKS_KEY,
        &serde_json::to_string(&current).map_err(|e| MemoryError::Invalid(e.to_string()))?,
    )
}
