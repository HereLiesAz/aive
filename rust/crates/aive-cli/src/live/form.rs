//! A few fields filled in at once, and the request they make. Pure: keys go in,
//! a request comes out.

use super::link::{segment, Ask};
use crate::input::Key;
use serde_json::{json, Map, Value};
use std::borrow::Cow;

/// The longest name the app takes.
pub const NAME_MAX: usize = 60;
/// The longest objective of a creature, and the length the app cuts long text to.
pub const OBJECTIVE_MAX: usize = 4_000;
/// The longest single condition the app keeps.
pub const CRITERION_MAX: usize = 500;

/// A length as the app counts it.
pub fn length(text: &str) -> usize {
    text.encode_utf16().count()
}

/// An id as the app makes one from `text`.
pub fn slug(text: &str) -> String {
    let mut out = String::new();
    for c in text.chars().flat_map(char::to_lowercase) {
        if c.is_ascii_lowercase() || c.is_ascii_digit() {
            out.push(c);
        } else if !out.ends_with('-') {
            out.push('-');
        }
    }
    out.trim_matches('-').chars().take(40).collect()
}

/// A list of conditions written on one line.
pub fn criteria(text: &str) -> Vec<&str> {
    text.split(';')
        .map(str::trim)
        .filter(|c| !c.is_empty())
        .collect()
}

/// The conditions, refused rather than cut.
fn conditions(text: &str) -> Result<Vec<&str>, String> {
    let list = criteria(text);
    if list.iter().any(|c| length(c) > CRITERION_MAX) {
        return Err(format!("A condition is over {CRITERION_MAX} characters."));
    }
    Ok(list)
}

/// One thing a choice can be: its id and what is shown.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Choice {
    /// What is sent.
    pub id: String,
    /// What is shown.
    pub name: String,
}

/// What a field holds.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Input {
    /// Typed text, up to `max` characters.
    Text {
        /// What is typed.
        text: String,
        /// The most it may hold.
        max: usize,
    },
    /// One of several.
    One {
        /// The choices.
        of: Vec<Choice>,
        /// Which is chosen.
        at: usize,
    },
    /// Any of several.
    Any {
        /// The choices.
        of: Vec<Choice>,
        /// Which are on.
        on: Vec<bool>,
        /// The one the keys are on.
        at: usize,
    },
    /// Yes or no.
    Flag(bool),
    /// Shown, and not changed here.
    Fixed(String),
}

/// A labelled input.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Field {
    /// Its label.
    pub label: Cow<'static, str>,
    /// What it holds.
    pub input: Input,
    /// Said under it.
    pub about: String,
    /// Typed text is drawn as stars: a token.
    pub hidden: bool,
}

impl Field {
    /// A field with nothing said under it.
    pub fn new(label: impl Into<Cow<'static, str>>, input: Input) -> Self {
        Self {
            label: label.into(),
            input,
            about: String::new(),
            hidden: false,
        }
    }

    /// A text field holding `text`.
    pub fn text(label: &'static str, text: &str, max: usize) -> Self {
        let text = text.into();
        Self::new(label, Input::Text { text, max })
    }

    /// The field's value as the form shows it; `here` marks the choice the
    /// keys are on.
    pub fn shown(&self, here: bool) -> String {
        match &self.input {
            Input::Text { text, .. } if self.hidden => {
                let stars = "*".repeat(text.chars().count());
                if here {
                    format!("{stars}_")
                } else {
                    stars
                }
            }
            Input::Text { text, .. } if here => format!("{text}_"),
            Input::Text { text, .. } | Input::Fixed(text) => text.clone(),
            Input::One { of, at } => {
                let name = of.get(*at).map_or("", |c| c.name.as_str());
                format!("< {name} >")
            }
            Input::Any { of, .. } if of.is_empty() => "nothing to choose".into(),
            Input::Any { of, on, at } => of
                .iter()
                .enumerate()
                .map(|(i, c)| {
                    let mark = if on.get(i) == Some(&true) { 'x' } else { ' ' };
                    let cursor = if here && i == *at { '>' } else { ' ' };
                    format!("{cursor}[{mark}] {}", c.name)
                })
                .collect::<Vec<_>>()
                .join("  "),
            Input::Flag(on) => format!("[{}]", if *on { 'x' } else { ' ' }),
        }
    }

    pub(super) fn typed(&self) -> &str {
        match &self.input {
            Input::Text { text, .. } => text.trim(),
            _ => "",
        }
    }

    fn one(&self) -> &str {
        match &self.input {
            Input::One { of, at } => of.get(*at).map_or("", |c| c.id.as_str()),
            _ => "",
        }
    }

    fn any(&self) -> Vec<&str> {
        match &self.input {
            Input::Any { of, on, .. } => of
                .iter()
                .zip(on)
                .filter(|(_, on)| **on)
                .map(|(c, _)| c.id.as_str())
                .collect(),
            _ => Vec::new(),
        }
    }

    fn flag(&self) -> bool {
        matches!(self.input, Input::Flag(true))
    }
}

/// What the form is for. The order of its fields goes with it.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Purpose {
    /// Name, description, first creature, its objective, its role.
    NewHive {
        /// The queen's creature, added unless the first one is her.
        queen: Option<Value>,
    },
    /// What the queen is to draft a swarm for.
    Draft,
    /// Name, a role for each drafted creature, and whether to throw it away.
    SaveDraft {
        /// The drafted creatures.
        creatures: Vec<Value>,
        /// The queen's creature, added unless the draft has her.
        queen: Option<Value>,
    },
    /// Name, description; only what changed from `was` is sent.
    EditHive {
        /// The hive.
        id: String,
        /// The fields as they were.
        was: Vec<Field>,
    },
    /// Name, objective, role, after, approval, conditions.
    AddCreature {
        /// The hive.
        hive: String,
    },
    /// Objective, files, repository, where it is kept, branch.
    StartWith {
        /// The hive.
        hive: String,
        /// Its name, which the swarm is filed under.
        name: String,
    },
    /// The words to a creature's question.
    Reply {
        /// The swarm.
        swarm: String,
        /// The creature that asked.
        creature: String,
        /// Which question, so a newer one is not answered with these words.
        key: String,
    },
    /// What to look for in the Store.
    Find,
    /// What to look for among a swarm's memories.
    Search {
        /// The swarm.
        swarm: String,
    },
    /// A memory of the keeper's own.
    Remember {
        /// The swarm.
        swarm: String,
    },
    /// A role, and what to train it on from this swarm.
    Train {
        /// The swarm.
        swarm: String,
    },
    /// Spend per swarm and per hour; only what changed from `was` is sent.
    Caps {
        /// The fields as they were.
        was: Vec<Field>,
    },
    /// A Source's model and thinking; only what changed from `was` is sent.
    Model {
        /// The Source.
        source: String,
        /// The fields as they were.
        was: Vec<Field>,
    },
    /// An MCP server's name, its address or command, and its token.
    McpServer,
    /// A compute pool's relay, id, this computer's name, token, invite and
    /// whether it takes work.
    Pool,
    /// Another device's node id and pairing code.
    Pair,
    /// The same fields; only what changed from `was` is sent.
    EditCreature {
        /// The hive.
        hive: String,
        /// The creature.
        id: String,
        /// The fields as they were.
        was: Vec<Field>,
    },
}

/// A form on screen.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Form {
    /// Its heading.
    pub title: String,
    /// What it is for.
    pub purpose: Purpose,
    /// Its fields.
    pub fields: Vec<Field>,
    /// The field the keys are on.
    pub at: usize,
    /// Said under the fields.
    pub notes: Vec<String>,
}

/// What a key came to.
#[derive(Debug, PartialEq)]
pub enum Outcome {
    /// Still filling it in.
    Open,
    /// Left.
    Closed,
    /// A draft thrown away.
    Dropped,
    /// Send this.
    Send(Box<Ask>),
    /// Not yet: why.
    Wanting(String),
}

impl Form {
    /// A form at its first field.
    pub fn new(title: impl Into<String>, purpose: Purpose, fields: Vec<Field>) -> Self {
        Self {
            title: title.into(),
            purpose,
            fields,
            at: 0,
            notes: Vec::new(),
        }
    }

    /// Takes one key. Arrows and Tab move between fields, left and right move
    /// within choices, Space ticks, Enter sends, Esc leaves.
    pub fn key(&mut self, key: Key) -> Outcome {
        let fields = self.fields.len().max(1);
        match key {
            Key::Esc => return Outcome::Closed,
            Key::Enter => {
                let thrown = matches!(self.purpose, Purpose::SaveDraft { .. })
                    && self.fields.last().is_some_and(Field::flag);
                if thrown {
                    return Outcome::Dropped;
                }
                return match self.ask() {
                    Ok(ask) => Outcome::Send(Box::new(ask)),
                    Err(why) => Outcome::Wanting(why),
                };
            }
            Key::Up => self.at = (self.at + fields - 1) % fields,
            Key::Down | Key::Tab => self.at = (self.at + 1) % fields,
            _ => {
                if let Some(field) = self.fields.get_mut(self.at) {
                    edit(&mut field.input, key);
                }
            }
        }
        Outcome::Open
    }

    fn ask(&self) -> Result<Ask, String> {
        let field = |i: usize| self.fields.get(i).ok_or("The form is incomplete.");
        let named = |i: usize| {
            field(i).and_then(|f| {
                Some(f.typed())
                    .filter(|t| !t.is_empty())
                    .ok_or("It needs a name.")
            })
        };
        Ok(match &self.purpose {
            Purpose::NewHive { queen } => {
                let role = field(4)?.one();
                if role.is_empty() {
                    return Err("It needs a role.".into());
                }
                let first = json!({
                    "name": named(2)?,
                    "objective": field(3)?.typed(),
                    "roleId": role,
                });
                let mut body = json!({
                    "name": named(0)?,
                    "creatures": with_queen(vec![first], queen.as_ref()),
                });
                if !field(1)?.typed().is_empty() {
                    body["description"] = field(1)?.typed().into();
                }
                Ask::act("POST", "/hives".into(), body, "Made.")
            }
            Purpose::StartWith { hive, name } => {
                let typed = |i: usize| field(i).map(Field::typed);
                super::keeper::start_ask(
                    hive,
                    name,
                    [typed(0)?, typed(1)?, typed(2)?, field(3)?.one(), typed(4)?],
                )?
            }
            Purpose::Reply {
                swarm,
                creature,
                key,
            } => {
                let text = Some(field(1)?.typed())
                    .filter(|t| !t.is_empty())
                    .ok_or("Say something.")?;
                let path = format!(
                    "/keeper/runs/{}/creatures/{}/reply",
                    segment(swarm),
                    segment(creature)
                );
                let body = json!({ "questionKey": key, "text": text });
                let mut ask = Ask::act("POST", path, body, "Replied.");
                ask.desk = true;
                ask
            }
            Purpose::Find => {
                let query = field(0)?.typed();
                let path = super::more::store_path(query);
                Ask::get(super::link::Tag::Store(query.to_owned()), path)
            }
            Purpose::Search { swarm } => {
                let path = super::recall::list_path(swarm, field(0)?.typed(), 0);
                let mut ask = Ask::get(super::link::Tag::Recall(path.clone()), path);
                ask.desk = true;
                ask
            }
            Purpose::Remember { swarm } => {
                let text = Some(field(0)?.typed())
                    .filter(|t| !t.is_empty())
                    .ok_or("Say something.")?;
                let path = format!("/keeper/runs/{}/memories", segment(swarm));
                let mut ask = Ask::act("POST", path, json!({ "text": text }), "Kept.");
                ask.desk = true;
                ask
            }
            Purpose::Train { swarm } => {
                let domain = Some(field(1)?.typed())
                    .filter(|t| !t.is_empty())
                    .ok_or("Say what it should get better at.")?;
                let path = format!("/keeper/runs/{}/train", segment(swarm));
                let body = json!({ "roleId": field(0)?.one(), "domain": domain });
                let mut ask = Ask::act("POST", path, body, "Training started.");
                ask.desk = true;
                ask
            }
            Purpose::McpServer => {
                let at = Some(field(1)?.typed())
                    .filter(|t| !t.is_empty())
                    .ok_or("It needs an address or a command.")?;
                let add = json!({ "name": named(0)?, "at": at, "token": field(2)?.typed() });
                let message = json!({ "mcp": { "add": add } });
                Ask::line(super::link::Tag::Done("Added.".into()), message)
            }
            Purpose::Pool => {
                let needed = |i: usize, why: &'static str| {
                    let typed = field(i)?.typed();
                    if typed.is_empty() {
                        return Err(why);
                    }
                    Ok(typed)
                };
                let pool = json!({
                    "relay": needed(0, "It needs the relay's address.")?,
                    "pool": needed(1, "It needs the pool's id.")?,
                    "name": field(2)?.typed(),
                    "token": field(3)?.typed(),
                    "invite": field(4)?.typed(),
                    "share": field(5)?.flag(),
                });
                let message = json!({ "devices": { "pool": pool } });
                Ask::line(super::link::Tag::Source, message)
            }
            Purpose::Pair => {
                let node = Some(field(0)?.typed()).filter(|t| !t.is_empty());
                let code = Some(field(1)?.typed()).filter(|t| !t.is_empty());
                let (Some(node), Some(code)) = (node, code) else {
                    return Err("It needs the node id and the code.".into());
                };
                let message = json!({ "devices": { "pair": { "node": node, "code": code } } });
                Ask::line(super::link::Tag::Source, message)
            }
            Purpose::Caps { was } => {
                let mut body = Map::new();
                for (i, key) in ["runUsd", "hourlyUsd"].into_iter().enumerate() {
                    if self.fields.get(i) == was.get(i) {
                        continue;
                    }
                    let typed = field(i)?.typed().trim_start_matches('$');
                    let value = if typed.is_empty() {
                        Value::Null
                    } else {
                        typed
                            .parse::<f64>()
                            .ok()
                            .filter(|v| v.is_finite() && *v > 0.0)
                            .ok_or("A cap is dollars above zero, or empty for none.")?
                            .into()
                    };
                    body.insert(key.into(), value);
                }
                if body.is_empty() {
                    return Err("Nothing is changed.".into());
                }
                let mut ask = Ask::act("POST", "/keeper/caps".into(), body.into(), "Caps set.");
                ask.desk = true;
                ask
            }
            Purpose::Model { source, was } => {
                let mut body = Map::new();
                for (i, key) in ["model", "thinking"].into_iter().enumerate() {
                    if self.fields.get(i) == was.get(i) {
                        continue;
                    }
                    let typed = field(i)?.typed();
                    let value = Some(typed).filter(|t| !t.is_empty());
                    body.insert(key.into(), value.map_or(Value::Null, Value::from));
                }
                if body.is_empty() {
                    return Err("Nothing is changed.".into());
                }
                let path = format!("/keeper/models/{}", segment(source));
                let mut ask = Ask::act("POST", path, body.into(), "Chosen.");
                ask.desk = true;
                ask
            }
            Purpose::Draft => {
                let prompt = Some(field(0)?.typed())
                    .filter(|t| !t.is_empty())
                    .ok_or("Say what it is for.")?;
                Ask::draft(json!({ "prompt": prompt }))
            }
            Purpose::SaveDraft { creatures, queen } => {
                let mut out = creatures.clone();
                for (i, creature) in out.iter_mut().enumerate() {
                    let chosen = field(i + 1)?;
                    if !matches!(chosen.input, Input::One { .. }) {
                        continue;
                    }
                    if chosen.one().is_empty() {
                        return Err(format!("{} needs a role (left and right).", chosen.label));
                    }
                    creature["roleId"] = chosen.one().into();
                }
                Ask::act(
                    "POST",
                    "/hives".into(),
                    json!({ "name": named(0)?, "creatures": with_queen(out, queen.as_ref()) }),
                    "Made.",
                )
            }
            Purpose::EditHive { id, was } => {
                let changed = |i: usize| self.fields.get(i) != was.get(i);
                let mut body = Map::new();
                if changed(0) {
                    body.insert("name".into(), named(0)?.into());
                }
                if changed(1) {
                    body.insert("description".into(), field(1)?.typed().into());
                }
                if body.is_empty() {
                    return Err("Nothing is changed.".into());
                }
                let path = format!("/hives/{}", segment(id));
                Ask::act("PATCH", path, Value::Object(body), "Changed.")
            }
            Purpose::AddCreature { hive } => {
                let role = field(2)?.one();
                if role.is_empty() {
                    return Err("It needs a role.".into());
                }
                Ask::act(
                    "POST",
                    format!("/hives/{}/creatures", segment(hive)),
                    json!({
                        "name": named(0)?,
                        "objective": field(1)?.typed(),
                        "roleId": role,
                        "dependsOn": field(3)?.any(),
                        "requiresHumanApproval": field(4)?.flag(),
                        "acceptanceCriteria": conditions(field(5)?.typed())?,
                    }),
                    "Added.",
                )
            }
            Purpose::EditCreature { hive, id, was } => {
                let changed = |i: usize| self.fields.get(i) != was.get(i);
                let mut body = Map::new();
                if changed(0) {
                    body.insert("name".into(), named(0)?.into());
                }
                if changed(1) {
                    body.insert("objective".into(), field(1)?.typed().into());
                }
                if changed(2) && !field(2)?.one().is_empty() {
                    body.insert("roleId".into(), field(2)?.one().into());
                }
                let after = field(3)?.any();
                if was.get(3).map(Field::any) != Some(after.clone()) {
                    body.insert("dependsOn".into(), json!(after));
                }
                if changed(4) {
                    body.insert("requiresHumanApproval".into(), field(4)?.flag().into());
                }
                if changed(5) {
                    body.insert(
                        "acceptanceCriteria".into(),
                        json!(conditions(field(5)?.typed())?),
                    );
                }
                if body.is_empty() {
                    return Err("Nothing is changed.".into());
                }
                Ask::act(
                    "PATCH",
                    format!("/hives/{}/creatures/{}", segment(hive), segment(id)),
                    Value::Object(body),
                    "Changed.",
                )
            }
        })
    }
}

/// `creatures`, with the queen added unless she is among them.
fn with_queen(mut creatures: Vec<Value>, queen: Option<&Value>) -> Vec<Value> {
    if let Some(queen) = queen {
        if creatures.iter().all(|c| c["roleId"] != queen["roleId"]) {
            creatures.push(queen.clone());
        }
    }
    creatures
}

fn edit(input: &mut Input, key: Key) {
    match (input, key) {
        (Input::Text { text, max }, Key::Char(c)) if length(text) + c.len_utf16() <= *max => {
            text.push(c);
        }
        (Input::Text { text, .. }, Key::Backspace) => {
            text.pop();
        }
        (Input::One { at, .. } | Input::Any { at, .. }, Key::Left) => *at = at.saturating_sub(1),
        (Input::One { of, at }, Key::Right | Key::Char(' ')) => {
            *at = (*at + 1).min(of.len().saturating_sub(1));
        }
        (Input::Any { of, at, .. }, Key::Right) => *at = (*at + 1).min(of.len().saturating_sub(1)),
        (Input::Any { on, at, .. }, Key::Char(' ')) => {
            if let Some(on) = on.get_mut(*at) {
                *on = !*on;
            }
        }
        (Input::Flag(on), Key::Char(' ')) => *on = !*on,
        _ => {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn body(outcome: Outcome) -> (String, Value) {
        let Outcome::Send(ask) = outcome else {
            panic!("not sent: {outcome:?}")
        };
        (
            format!("{} {}", ask.method, ask.path),
            serde_json::from_str(ask.body.as_deref().unwrap()).unwrap(),
        )
    }

    fn choices(ids: &[&str]) -> Vec<Choice> {
        ids.iter()
            .map(|i| Choice {
                id: (*i).into(),
                name: (*i).into(),
            })
            .collect()
    }

    fn creature() -> Vec<Field> {
        vec![
            Field::text("Name", "Coder", NAME_MAX),
            Field::text("Objective", "build", OBJECTIVE_MAX),
            Field::new(
                "Role",
                Input::One {
                    of: choices(&["coder", "critic"]),
                    at: 0,
                },
            ),
            Field::new(
                "After",
                Input::Any {
                    of: choices(&["a", "b"]),
                    on: vec![true, false],
                    at: 0,
                },
            ),
            Field::new("Ask me first", Input::Flag(false)),
            Field::text("Done when", "it runs", OBJECTIVE_MAX),
        ]
    }

    #[test]
    fn only_what_changed_is_sent() {
        let was = creature();
        let purpose = Purpose::EditCreature {
            hive: "h".into(),
            id: "c".into(),
            was: was.clone(),
        };
        let mut form = Form::new("t", purpose, was);
        assert_eq!(
            form.key(Key::Enter),
            Outcome::Wanting("Nothing is changed.".into())
        );
        // The third field's role, then another creature to wait on.
        for key in [Key::Down, Key::Down, Key::Right, Key::Down, Key::Right] {
            form.key(key);
        }
        form.key(Key::Char(' '));
        let (line, sent) = body(form.key(Key::Enter));
        assert_eq!(line, "PATCH /hives/h/creatures/c");
        assert_eq!(sent, json!({"roleId": "critic", "dependsOn": ["a", "b"]}));
    }

    #[test]
    fn a_new_hive_needs_names_and_a_role() {
        let mut form = Form::new(
            "t",
            Purpose::NewHive {
                queen: Some(json!({"name": "Q", "roleId": "orchestrator"})),
            },
            vec![
                Field::text("Name", "", NAME_MAX),
                Field::text("About", "", OBJECTIVE_MAX),
                Field::text("First creature", "Coder", NAME_MAX),
                Field::text("Objective", "build", OBJECTIVE_MAX),
                Field::new(
                    "Role",
                    Input::One {
                        of: choices(&["coder"]),
                        at: 0,
                    },
                ),
            ],
        );
        assert_eq!(
            form.key(Key::Enter),
            Outcome::Wanting("It needs a name.".into())
        );
        form.key(Key::Char('S'));
        let (line, sent) = body(form.key(Key::Enter));
        assert_eq!(line, "POST /hives");
        assert_eq!(
            sent,
            json!({"name": "S", "creatures": [
                {"name": "Coder", "objective": "build", "roleId": "coder"},
                {"name": "Q", "roleId": "orchestrator"}
            ]})
        );
    }

    #[test]
    fn a_draft_is_saved_only_with_usable_roles_and_can_be_thrown_away() {
        let role = |of: &[&str]| {
            Field::new(
                "Coder",
                Input::One {
                    of: choices(of),
                    at: 0,
                },
            )
        };
        let purpose = Purpose::SaveDraft {
            creatures: vec![json!({"name": "Coder", "roleId": "engineer"})],
            queen: Some(json!({"roleId": "orchestrator"})),
        };
        let fields = vec![
            Field::text("Name", "S", NAME_MAX),
            role(&["", "coder"]),
            Field::new("Throw this draft away", Input::Flag(false)),
        ];
        let mut form = Form::new("t", purpose, fields);
        assert!(matches!(form.key(Key::Enter), Outcome::Wanting(_)));
        form.key(Key::Down);
        form.key(Key::Right);
        let (_, sent) = body(form.key(Key::Enter));
        assert_eq!(
            sent["creatures"],
            json!([{"name": "Coder", "roleId": "coder"}, {"roleId": "orchestrator"}])
        );
        form.key(Key::Down);
        form.key(Key::Char(' '));
        assert_eq!(form.key(Key::Enter), Outcome::Dropped);
    }

    #[test]
    fn a_condition_too_long_is_refused_not_cut() {
        assert!(conditions(&"x".repeat(CRITERION_MAX)).is_ok());
        assert!(conditions(&"x".repeat(CRITERION_MAX + 1)).is_err());
    }

    #[test]
    fn ids_are_made_as_the_app_makes_them() {
        assert_eq!(slug("  Task_1: Write it! "), "task-1-write-it");
        assert_eq!(criteria(" a ; ;b"), ["a", "b"]);
    }

    #[test]
    fn text_stops_at_its_length_and_a_fixed_field_stays() {
        let mut input = Input::Text {
            text: "ab".into(),
            max: 2,
        };
        edit(&mut input, Key::Char('c'));
        assert_eq!(
            input,
            Input::Text {
                text: "ab".into(),
                max: 2
            }
        );
        let mut fixed = Input::Fixed("long".into());
        edit(&mut fixed, Key::Backspace);
        assert_eq!(fixed, Input::Fixed("long".into()));
    }
}
