//! The More screen: desk sessions, proposals, schedules, packages,
//! repositories and settings, as the app tells them. All are only looked at,
//! but for a session, which the keeper may remove.

use super::app::{Live, Row};
use super::link::{Ask, Tag};
use serde_json::Value;

/// What is read for the screen: path, the key its list is under, and the word
/// for one of them.
const SECTIONS: [(&str, &str, &str); 5] = [
    ("/proposals", "requests", "Proposal"),
    ("/schedules", "schedules", "Schedule"),
    ("/packages", "packages", "Package"),
    ("/repositories", "repositories", "Repository"),
    ("/settings", "", "Setting"),
];

fn text(value: &Value) -> String {
    match value {
        Value::String(s) => s.clone(),
        other => other.to_string(),
    }
}

fn first<'a>(item: &'a Value, keys: &[&str]) -> &'a str {
    keys.iter()
        .find_map(|k| item.get(*k).and_then(Value::as_str))
        .unwrap_or_default()
}

impl Live {
    /// The sections not yet read since the screen was opened.
    pub(super) fn listing_reads(&self) -> Vec<Ask> {
        SECTIONS
            .iter()
            .filter(|(path, ..)| !self.listed.contains(path))
            .map(|(path, ..)| Ask::get(Tag::Listing(path), *path))
            .collect()
    }

    /// Every item on the screen with the row that stands for it.
    fn items(&self) -> Vec<(Row, Value)> {
        let row = |id: String, word: &str, name: &str| Row {
            id,
            text: format!("{word:<11} {name}"),
        };
        let mut out = Vec::new();
        for session in self.desk_view["sessions"].as_array().into_iter().flatten() {
            let id = format!("session:{}", first(session, &["id"]));
            let name = format!(
                "{}  {}",
                first(session, &["label", "id"]),
                first(session, &["state"])
            );
            out.push((row(id, "Session", &name), session.clone()));
        }
        for (path, key, word) in SECTIONS {
            let value = match self.listings.get(path) {
                None => continue,
                Some(Err(why)) => {
                    let id = format!("error:{path}");
                    out.push((row(id, word, why), Value::String(why.clone())));
                    continue;
                }
                Some(Ok(v)) => v,
            };
            if key.is_empty() {
                for (name, set) in value.as_object().into_iter().flatten() {
                    let line = format!("{name}: {}", text(set));
                    out.push((row(format!("{path}:{name}"), word, &line), set.clone()));
                }
                continue;
            }
            for (i, item) in value[key].as_array().into_iter().flatten().enumerate() {
                let id = first(item, &["id"]);
                let id = if id.is_empty() {
                    format!("{path}:{i}")
                } else {
                    format!("{path}:{id}")
                };
                let mut name = first(item, &["name", "title", "label", "id"]).to_owned();
                let status = first(item, &["status"]);
                if !status.is_empty() {
                    name = format!("{name}  {status}");
                }
                out.push((row(id, word, &name), item.clone()));
            }
        }
        out
    }

    /// The More screen's rows.
    pub(super) fn more_rows(&self) -> Vec<Row> {
        self.items().into_iter().map(|(row, _)| row).collect()
    }

    /// The chosen item in full, a field to a line.
    pub fn more_detail(&self) -> Vec<String> {
        let chosen = self.chosen();
        let Some((_, item)) = self
            .items()
            .into_iter()
            .find(|(row, _)| Some(row.id.as_str()) == chosen)
        else {
            return Vec::new();
        };
        match item.as_object() {
            Some(fields) => fields
                .iter()
                .map(|(k, v)| format!("{k}: {}", text(v)))
                .collect(),
            None => vec![text(&item)],
        }
    }
}
