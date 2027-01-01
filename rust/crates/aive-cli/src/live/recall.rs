//! What a swarm remembers, and training from it: the keeper's `m` and `t` on the
//! Swarms screen. The list takes the place of the swarm's steps until Esc.

use super::app::{Live, Mode, Row};
use super::form::{Choice, Field, Form, Input, Purpose, NAME_MAX, OBJECTIVE_MAX};
use super::link::{segment, Ask, Tag};
use crate::input::Key;
use serde_json::Value;

fn s<'a>(v: &'a Value, key: &str) -> &'a str {
    v.get(key).and_then(Value::as_str).unwrap_or_default()
}

/// The memories being looked through.
#[derive(Clone, Debug, Default)]
pub struct Recall {
    /// Whose they are.
    swarm: String,
    /// What is searched for; empty is all of them.
    query: String,
    notes: Vec<Value>,
    /// Where the next lot starts, when there is one.
    next: Option<u64>,
    /// The offset still to be read.
    wanted: Option<u64>,
    /// The chosen note's id.
    pub chosen: Option<String>,
    /// The chosen note in full, once read.
    note: Option<Value>,
    /// A note that would not be read, by path: not asked for again until the
    /// list is.
    unread: Option<String>,
}

impl Recall {
    /// The list read from `offset`.
    fn path(&self, offset: u64) -> String {
        list_path(&self.swarm, &self.query, offset)
    }

    fn restart(&mut self, query: String) {
        self.query = query;
        self.notes.clear();
        self.next = None;
        self.wanted = Some(0);
        self.chosen = None;
        self.note = None;
        self.unread = None;
    }

    fn note_path(&self) -> Option<String> {
        let id = self.chosen.as_deref()?;
        Some(format!(
            "/keeper/runs/{}/memories/{}",
            segment(&self.swarm),
            segment(id)
        ))
    }
}

/// `GET /keeper/runs/{id}/memories`, searched or paged.
pub fn list_path(swarm: &str, query: &str, offset: u64) -> String {
    let run = segment(swarm);
    if query.is_empty() {
        format!("/keeper/runs/{run}/memories?offset={offset}")
    } else {
        format!("/keeper/runs/{run}/memories?q={}", segment(query))
    }
}

fn read(tag: Tag, path: String) -> Ask {
    let mut ask = Ask::get(tag, path);
    ask.desk = true;
    ask
}

impl Live {
    /// `m`: the open swarm's memories.
    pub(super) fn open_recall(&mut self, swarm: String) {
        let mut recall = Recall {
            swarm,
            ..Recall::default()
        };
        recall.restart(String::new());
        self.recall = Some(recall);
        self.scroll = 0;
        self.note.clear();
    }

    /// `t`: a creature's role, and what to train it on.
    pub(super) fn train_form(&mut self, swarm: String) {
        if self.roles.is_empty() {
            self.note = "The roles are not read yet.".into();
            return;
        }
        let of = self
            .roles
            .iter()
            .map(|r| Choice {
                id: s(r, "id").into(),
                name: s(r, "name").into(),
            })
            .collect();
        let fields = vec![
            Field::new("Role to train", Input::One { of, at: 0 }),
            Field::text("What it should get better at", "", NAME_MAX),
        ];
        let mut form = Form::new("Train from this swarm", Purpose::Train { swarm }, fields);
        form.notes = vec![
            "It runs as a swarm of its own, under the hourly cap.".into(),
            "Keeping what it learns is done in the app.".into(),
        ];
        self.note.clear();
        self.mode = Mode::Form(Box::new(form));
    }

    /// The reads the memory list waits for.
    pub(super) fn recall_reads(&self) -> Vec<Ask> {
        let Some(recall) = &self.recall else {
            return Vec::new();
        };
        let mut asks = Vec::new();
        if let Some(offset) = recall.wanted {
            let path = recall.path(offset);
            asks.push(read(Tag::Recall(path.clone()), path));
        } else if let Some(path) = recall.note_path() {
            let had = recall.note.as_ref().map(|n| s(n, "id")) == recall.chosen.as_deref();
            if !had && recall.unread.as_ref() != Some(&path) {
                asks.push(read(Tag::Note(path.clone()), path));
            }
        }
        asks
    }

    /// A lot of the list has arrived. One asked for before the last search is
    /// not this list's.
    pub(super) fn took_recall(&mut self, path: &str, value: &Value) {
        let Some(recall) = self.recall.as_mut() else {
            return;
        };
        let Some(offset) = recall.wanted.filter(|o| recall.path(*o) == path) else {
            return;
        };
        if offset == 0 {
            recall.notes.clear();
        }
        recall
            .notes
            .extend(value["notes"].as_array().into_iter().flatten().cloned());
        recall.next = value["next"].as_u64();
        recall.wanted = None;
        let known = |id: &str| recall.notes.iter().any(|n| s(n, "id") == id);
        if !recall.chosen.as_deref().is_some_and(known) {
            recall.chosen = recall.notes.first().map(|n| s(n, "id").to_owned());
        }
        self.dirty = true;
    }

    /// The chosen note has arrived.
    pub(super) fn took_note(&mut self, path: &str, value: Value) {
        if let Some(recall) = self.recall.as_mut() {
            if recall.note_path().as_deref() == Some(path) {
                self.dirty |= recall.note.as_ref() != Some(&value);
                recall.note = Some(value);
            }
        }
    }

    /// What could not be read is not asked for over and over. An answer to
    /// something asked earlier says nothing of what is wanted now.
    pub(super) fn recall_failed(&mut self, tag: Tag, why: String) {
        let Some(recall) = self.recall.as_mut() else {
            return;
        };
        match tag {
            Tag::Recall(path) if recall.wanted.is_some_and(|o| recall.path(o) == path) => {
                recall.wanted = None;
            }
            Tag::Note(path) if recall.note_path().as_ref() == Some(&path) => {
                recall.unread = Some(path);
            }
            _ => return,
        }
        self.dirty |= self.note != why;
        self.note = why;
    }

    /// Reads the list again from the top.
    pub(super) fn reread_recall(&mut self) {
        if let Some(recall) = self.recall.as_mut() {
            recall.restart(recall.query.clone());
        }
    }

    /// The list now holds what matches `query`.
    pub(super) fn search_recall(&mut self, query: &str) {
        if let Some(recall) = self.recall.as_mut() {
            recall.restart(query.to_owned());
            self.scroll = 0;
        }
    }

    /// `/`, `n` and `m` while the memories are listed.
    pub(super) fn recall_key(&mut self, k: Key) {
        let Some(recall) = self.recall.as_mut() else {
            return;
        };
        let swarm = recall.swarm.clone();
        let form = match k {
            Key::Char('/') => Form::new(
                "Search the memories",
                Purpose::Search { swarm },
                vec![Field::text("Search for", &recall.query, NAME_MAX)],
            ),
            Key::Char('n') => Form::new(
                "Add a memory",
                Purpose::Remember { swarm },
                vec![Field::text("Memory", "", OBJECTIVE_MAX)],
            ),
            Key::Char('m') => {
                recall.wanted = recall.wanted.or(recall.next);
                return;
            }
            _ => return,
        };
        self.note.clear();
        self.mode = Mode::Form(Box::new(form));
    }

    /// The memory list's rows.
    pub(super) fn recall_rows(&self) -> Vec<Row> {
        let Some(recall) = &self.recall else {
            return Vec::new();
        };
        recall
            .notes
            .iter()
            .map(|n| {
                let line = Some(s(n, "title")).filter(|t| !t.is_empty());
                let line = line.unwrap_or_else(|| s(n, "text"));
                Row {
                    id: s(n, "id").into(),
                    text: line.lines().next().unwrap_or_default().into(),
                }
            })
            .collect()
    }

    /// The chosen memory in full.
    pub(super) fn recall_detail(&self) -> Vec<String> {
        let Some(recall) = &self.recall else {
            return Vec::new();
        };
        let chosen = recall.chosen.as_deref();
        let full = recall.note.as_ref().filter(|n| Some(s(n, "id")) == chosen);
        let listed = recall.notes.iter().find(|n| Some(s(n, "id")) == chosen);
        let Some(note) = full.or(listed) else {
            return vec![if recall.wanted.is_some() {
                "Reading.".into()
            } else {
                "Nothing is remembered here.".into()
            }];
        };
        let mut out = Vec::new();
        for key in ["title", "text"] {
            if !s(note, key).is_empty() {
                out.push(s(note, key).to_owned());
            }
        }
        for link in note["links"].as_array().into_iter().flatten() {
            out.push(format!("  {}", link.as_str().unwrap_or_default()));
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::super::link::Answer;
    use super::*;
    use crate::input::Input as In;
    use serde_json::json;

    fn press(app: &mut Live, keys: &[Key]) -> Vec<Ask> {
        keys.iter()
            .flat_map(|k| app.handle(In::Key(*k), 0))
            .collect()
    }

    fn answer(app: &mut Live, tag: Tag, value: Value) {
        app.answered(
            Answer {
                tag,
                result: Ok(value),
            },
            0,
        );
    }

    fn opened() -> Live {
        let mut app = Live::new(false, (80, 24), 2.0);
        app.keeper = true;
        answer(
            &mut app,
            Tag::Swarms,
            json!([{ "id": "r", "status": "Running" }]),
        );
        press(&mut app, &[Key::Char('3'), Key::Down, Key::Enter]);
        press(&mut app, &[Key::Char('m')]);
        app
    }

    #[test]
    fn a_search_is_encoded_and_a_stale_list_is_dropped() {
        assert_eq!(
            list_path("r", "black ink&", 0),
            "/keeper/runs/r/memories?q=black%20ink%26"
        );
        let mut app = opened();
        let old = list_path("r", "", 0);
        app.search_recall("ink");
        answer(
            &mut app,
            Tag::Recall(old),
            json!({ "notes": [{ "id": "a", "text": "old" }] }),
        );
        assert!(app.recall_rows().is_empty());
        answer(
            &mut app,
            Tag::Recall(list_path("r", "ink", 0)),
            json!({ "notes": [{ "id": "b", "title": "Ink" }] }),
        );
        assert_eq!(app.chosen(), Some("b"));
    }

    #[test]
    fn the_chosen_note_is_read_with_the_second_credential() {
        let mut app = opened();
        answer(
            &mut app,
            Tag::Recall(list_path("r", "", 0)),
            json!({ "notes": [{ "id": "a/1", "text": "first\nsecond" }] }),
        );
        assert_eq!(app.recall_rows()[0].text, "first");
        let reads = app.recall_reads();
        assert_eq!(reads[0].path, "/keeper/runs/r/memories/a%2F1");
        assert!(reads[0].desk);
    }

    #[test]
    fn a_note_that_will_not_be_read_is_asked_for_once_and_loses_no_search() {
        let mut app = opened();
        answer(
            &mut app,
            Tag::Recall(list_path("r", "", 0)),
            json!({ "notes": [{ "id": "a", "text": "kept" }] }),
        );
        let asked = app.recall_reads().remove(0);
        app.recall_failed(asked.tag.clone(), "No such note".into());
        assert!(app.recall_reads().is_empty());
        app.search_recall("ink");
        app.recall_failed(asked.tag, "No such note".into());
        assert_eq!(app.recall_reads()[0].path, list_path("r", "ink", 0));
    }

    #[test]
    fn keys_of_the_swarm_do_nothing_among_its_memories() {
        let mut app = opened();
        assert!(press(&mut app, &[Key::Char('x'), Key::Char('p')]).is_empty());
        assert_eq!(app.mode, Mode::Browse);
        press(&mut app, &[Key::Esc]);
        assert!(app.recall.is_none());
        assert_eq!(app.open_swarm.as_deref(), Some("r"));
    }

    #[test]
    fn a_memory_typed_is_sent_to_the_open_swarm() {
        let mut app = opened();
        press(&mut app, &[Key::Char('n'), Key::Char('a')]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].path, "/keeper/runs/r/memories");
        assert_eq!(asks[0].body.as_deref(), Some(r#"{"text":"a"}"#));
        assert!(asks[0].desk);
    }
}
