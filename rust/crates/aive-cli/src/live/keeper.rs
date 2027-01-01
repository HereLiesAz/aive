//! What only the keeper may do, behind the second credential: pause and judge
//! the open swarm, answer what a creature asks, and start a hive with files or
//! a repository.

use super::app::{Live, Screen};
use super::form::{Choice, Field, Form, Input, Purpose, OBJECTIVE_MAX};
use super::link::{segment, Ask, Tag};
use crate::input::Key;
use serde_json::{json, Value};
use std::path::{Path, PathBuf};

/// The most characters of one file the app keeps.
const FILE_MAX: usize = 60_000;
/// The most characters of all files together.
const FILES_MAX: usize = 200_000;
/// What a request may weigh; the app takes 256 KiB.
const BODY_MAX: usize = 250_000;
/// The longest objective the app takes, typed without files.
const GOAL_MAX: usize = 20_000;

fn s<'a>(v: &'a Value, key: &str) -> &'a str {
    v.get(key).and_then(Value::as_str).unwrap_or_default()
}

/// A typed path; `~` is the home folder.
fn expand(typed: &str, home: Option<&Path>) -> PathBuf {
    let rest = typed
        .strip_prefix("~/")
        .or_else(|| (typed == "~").then_some(""));
    match (rest, home) {
        (Some(rest), Some(home)) => home.join(rest),
        _ => PathBuf::from(typed),
    }
}

/// A folder for the app to use, which runs elsewhere: whole, from where this
/// terminal stands.
fn folder(typed: &str) -> Result<String, String> {
    let path = expand(typed, std::env::home_dir().as_deref());
    let whole = std::path::absolute(&path).map_err(|_| format!("{typed} is not a folder."))?;
    Ok(whole.to_string_lossy().into_owned())
}

/// The text files named, `;` between, as `POST /keeper/runs` takes them.
pub fn read_files(named: &str) -> Result<Vec<Value>, String> {
    let home = std::env::home_dir();
    let mut total = 0;
    let mut out = Vec::new();
    for typed in named.split(';').map(str::trim).filter(|p| !p.is_empty()) {
        let path = expand(typed, home.as_deref());
        let meta = std::fs::metadata(&path).map_err(|_| format!("{typed} cannot be read."))?;
        if !meta.is_file() {
            return Err(format!("{typed} is not a file."));
        }
        // No more is read than could ever be sent.
        if meta.len() > BODY_MAX as u64 {
            return Err(format!("{typed} is too big."));
        }
        let bytes = std::fs::read(&path).map_err(|_| format!("{typed} cannot be read."))?;
        let text = String::from_utf8(bytes)
            .ok()
            .filter(|t| !t.contains('\0'))
            .ok_or_else(|| format!("{typed} is not text."))?;
        let size = text.chars().count();
        total += size;
        if size > FILE_MAX || total > FILES_MAX {
            return Err(format!("{typed} is too big."));
        }
        let name = path
            .file_name()
            .map_or_else(|| typed.into(), |n| n.to_string_lossy().into_owned());
        out.push(json!({ "name": name, "text": text }));
    }
    Ok(out)
}

/// The request that starts a hive with what the form holds.
pub fn start_ask(
    hive: &str,
    name: &str,
    [objective, files, repository, kept, branch]: [&str; 5],
) -> Result<Ask, String> {
    if objective.is_empty() {
        return Err("It needs an objective.".into());
    }
    if objective.chars().count() > GOAL_MAX {
        return Err("The objective is too long.".into());
    }
    let mut body = json!({ "hiveId": hive, "objective": objective });
    if !name.is_empty() {
        body["projectName"] = name.into();
    }
    let files = read_files(files)?;
    if !files.is_empty() {
        body["files"] = files.into();
    }
    if !repository.is_empty() {
        let at = if kept == "local" {
            folder(repository)?
        } else {
            repository.into()
        };
        let mut repository = json!({ "source": kept, "at": at });
        if !branch.is_empty() {
            repository["branch"] = branch.into();
        }
        body["repository"] = repository;
    }
    if body.to_string().len() > BODY_MAX {
        return Err("The files are too big together.".into());
    }
    let mut ask = Ask::act("POST", "/keeper/runs".into(), body, "Started with it.");
    ask.desk = true;
    Ok(ask)
}

impl Live {
    /// `S` on the Hives screen.
    pub(super) fn start_with(&mut self) {
        if !self.keeper {
            return;
        }
        let hive = match self.inside_hive() {
            Some(hive) => Some(hive.to_owned()),
            None => self.chosen_in_list().or_else(|| self.open_hive.clone()),
        };
        let Some(hive) = hive else { return };
        let name = self
            .hives
            .iter()
            .find(|h| s(h, "id") == hive)
            .map_or("", |h| s(h, "name"))
            .to_owned();
        let places = [
            ("github", "GitHub"),
            ("gitlab", "GitLab"),
            ("local", "this computer"),
        ];
        let fields = vec![
            Field::text("Objective", "", GOAL_MAX),
            Field::text("Files (; between)", "", OBJECTIVE_MAX),
            Field::text("Repository", "", OBJECTIVE_MAX),
            Field::new(
                "Kept at",
                Input::One {
                    of: places
                        .iter()
                        .map(|(id, name)| Choice {
                            id: (*id).into(),
                            name: (*name).into(),
                        })
                        .collect(),
                    at: 0,
                },
            ),
            Field::text("Branch", "", OBJECTIVE_MAX),
        ];
        let mut form = Form::new(
            format!("Start {name} with files or a repository"),
            Purpose::StartWith { hive, name },
            fields,
        );
        form.notes = vec![
            "Repository: owner/name, or a folder. Both it and files may be left empty.".into(),
            "Started from here, steps that change things wait for your approval.".into(),
        ];
        self.note.clear();
        self.mode = super::app::Mode::Form(Box::new(form));
    }

    /// `p`, `g`, `b`, `a`, `m` and `t` on the Swarms screen: the open swarm only.
    pub(super) fn swarm_key(&mut self, k: Key) -> Vec<Ask> {
        if !self.keeper || self.screen != Screen::Swarms {
            return Vec::new();
        }
        let open = self.open_swarm.clone();
        let Some(open) = open.filter(|o| self.chosen_in_list().is_none_or(|c| c == *o)) else {
            self.note = "Enter opens it first.".into();
            return Vec::new();
        };
        match k {
            Key::Char('m') => {
                self.open_recall(open);
                return self.recall_reads();
            }
            Key::Char('t') => {
                self.train_form(open);
                return Vec::new();
            }
            _ => {}
        }
        let Some(view) = self.keeper_view.get(&open).cloned() else {
            self.note = if self.keeper_trouble.is_empty() {
                "Not read yet.".into()
            } else {
                self.keeper_trouble.clone()
            };
            return Vec::new();
        };
        let ended = view["ended"] == true;
        let run = format!("/keeper/runs/{}", segment(&open));
        let send = |path: String, body: Value, done: &str| {
            let mut ask = Ask::act("POST", path, body, done);
            ask.desk = true;
            vec![ask]
        };
        match k {
            Key::Char('p') if !ended => {
                let paused = view["paused"] != true;
                return send(format!("{run}/pause"), json!({ "paused": paused }), "Done.");
            }
            Key::Char('p') => self.note = "That swarm has already ended.".into(),
            Key::Char('g' | 'b') if !ended => {
                self.note = "Judge it once it has ended.".into();
            }
            Key::Char('g' | 'b') if view["judgeable"] != true => {
                self.note = "No scores are kept here.".into();
            }
            Key::Char('g' | 'b') => {
                let good = k == Key::Char('g');
                return send(format!("{run}/verdict"), json!({ "good": good }), "Judged.");
            }
            Key::Char('a') => self.reply(&open, &view),
            _ => {}
        }
        Vec::new()
    }

    fn reply(&mut self, swarm: &str, view: &Value) {
        let questions = view["questions"].as_array().map_or(&[][..], Vec::as_slice);
        let Some(q) = questions.iter().find(|q| q["form"] != true) else {
            self.note = if questions.is_empty() {
                "Nothing is asked.".into()
            } else {
                "That one is a form: answer it in the app.".into()
            };
            return;
        };
        let purpose = Purpose::Reply {
            swarm: swarm.into(),
            creature: s(q, "creatureId").into(),
            key: s(q, "key").into(),
        };
        // The question is a field of its own, so all of a long one can be read.
        let fields = vec![
            Field::new("Asked", Input::Fixed(s(q, "question").into())),
            Field::text("Answer", "", OBJECTIVE_MAX),
        ];
        let mut form = Form::new(format!("{} asks", s(q, "name")), purpose, fields);
        form.at = 1;
        self.note.clear();
        self.mode = super::app::Mode::Form(Box::new(form));
    }

    /// What the keeper's read of the open swarm adds under it.
    pub fn keeper_lines(&self) -> Vec<String> {
        let Some(view) = self
            .open_swarm
            .as_ref()
            .and_then(|r| self.keeper_view.get(r))
        else {
            return Vec::new();
        };
        let mut out = Vec::new();
        if view["paused"] == true {
            out.push("Paused.".to_owned());
        }
        if view["judgeable"] == true {
            let verdict = match view["verdict"].as_bool() {
                Some(true) => "good",
                Some(false) => "poor",
                None => "not given",
            };
            let confidence = view["confidence"]
                .as_i64()
                .map_or_else(String::new, |c| format!("   confidence {c}"));
            out.push(format!("Your verdict: {verdict}{confidence}"));
        }
        for q in view["questions"].as_array().into_iter().flatten() {
            let how = if q["form"] == true {
                "  (a form: answer it in the app)"
            } else {
                ""
            };
            out.push(format!("{} asks: {}{how}", s(q, "name"), s(q, "question")));
        }
        out
    }

    /// The read the keeper's keys need for the open swarm.
    pub(super) fn keeper_read(&self, swarm: &str) -> Option<Ask> {
        self.keeper.then(|| {
            let path = format!("/keeper/runs/{}", segment(swarm));
            let mut ask = Ask::get(Tag::Keeper(swarm.into()), path);
            ask.desk = true;
            ask
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::Input as Event;
    use crate::live::app::Mode;
    use crate::live::link::Answer;

    fn give(app: &mut Live, tag: Tag, value: Value) {
        app.answered(
            Answer {
                tag,
                result: Ok(value),
            },
            0,
        );
    }

    fn press(app: &mut Live, keys: &[Key]) -> Vec<Ask> {
        keys.iter()
            .flat_map(|k| app.handle(Event::Key(*k), 0))
            .collect()
    }

    fn open(view: Value) -> Live {
        let mut app = Live::new(false, (100, 30), 2.0);
        app.keeper = true;
        give(
            &mut app,
            Tag::Swarms,
            json!([{"id": "r1", "status": "Running"}, {"id": "r2", "status": "Running"}]),
        );
        press(&mut app, &[Key::Char('3'), Key::Down, Key::Enter]);
        give(&mut app, Tag::Keeper("r1".into()), view);
        app
    }

    fn body(ask: &Ask) -> Value {
        serde_json::from_str(ask.body.as_deref().unwrap()).unwrap()
    }

    #[test]
    fn pause_acts_on_the_open_swarm_alone() {
        let mut app = open(json!({"ended": false, "paused": false}));
        let asks = press(&mut app, &[Key::Char('p')]);
        assert_eq!(asks[0].path, "/keeper/runs/r1/pause");
        assert!(asks[0].desk);
        assert_eq!(body(&asks[0]), json!({"paused": true}));
        assert!(press(&mut app, &[Key::Down, Key::Char('p')]).is_empty());
        assert_eq!(app.note, "Enter opens it first.");
    }

    #[test]
    fn a_verdict_waits_for_the_end() {
        let mut app = open(json!({"ended": false}));
        assert!(press(&mut app, &[Key::Char('g')]).is_empty());
        let view = json!({"ended": true, "judgeable": true, "verdict": true});
        give(&mut app, Tag::Keeper("r1".into()), view);
        assert_eq!(app.keeper_lines(), ["Your verdict: good"]);
        let asks = press(&mut app, &[Key::Char('b')]);
        assert_eq!(body(&asks[0]), json!({"good": false}));
    }

    #[test]
    fn an_answer_names_the_question_it_was_written_for() {
        let mut app = open(json!({"ended": false, "questions": [
            {"creatureId": "f", "name": "F", "question": "{}", "key": "1", "form": true},
            {"creatureId": "c", "name": "Coder", "question": "Which?", "key": "2", "form": false},
        ]}));
        press(&mut app, &[Key::Char('a')]);
        assert!(matches!(app.mode, Mode::Form(_)));
        let asks = press(&mut app, &[Key::Char('x'), Key::Enter]);
        assert_eq!(asks[0].path, "/keeper/runs/r1/creatures/c/reply");
        assert_eq!(body(&asks[0]), json!({"questionKey": "2", "text": "x"}));
    }

    #[test]
    fn a_folder_is_sent_whole() {
        let here = std::env::current_dir().unwrap();
        let asked = start_ask("h", "", ["go", "", "site", "local", ""]).unwrap();
        let at = body(&asked)["repository"]["at"].clone();
        assert_eq!(at, json!(here.join("site").to_string_lossy()));
        assert_eq!(expand("~", Some(Path::new("/h"))), Path::new("/h"));
    }

    #[test]
    fn only_text_files_of_a_sendable_size_are_read() {
        let dir = std::env::temp_dir().join(format!("aive-files-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let at = |name: &str, bytes: &[u8]| {
            let path = dir.join(name);
            std::fs::write(&path, bytes).unwrap();
            path.to_string_lossy().into_owned()
        };
        let good = at("a.txt", b"hello");
        assert_eq!(
            read_files(&format!(" {good} ; ")).unwrap(),
            [json!({"name": "a.txt", "text": "hello"})]
        );
        assert!(read_files(&at("b.bin", b"a\0b")).is_err());
        assert!(read_files(&at("c.txt", &vec![b'x'; FILE_MAX + 1])).is_err());
        assert!(read_files("/no/such/file").is_err());
        let asked = start_ask("h", "", ["go", "", "me/site", "github", ""]).unwrap();
        assert_eq!(
            body(&asked),
            json!({"hiveId": "h", "objective": "go",
                "repository": {"source": "github", "at": "me/site"}})
        );
        assert!(asked.desk);
        std::fs::remove_dir_all(dir).unwrap();
    }
}
