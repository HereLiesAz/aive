//! What the live view holds and does. Pure: it is fed inputs, a clock and the
//! app's answers, and returns the requests to make.

use super::console::{self, Console, View as Pane};
use super::form::Form;
use super::link::{segment, Answer, Ask, Tag};
use super::recall::Recall;
use super::screen;
use super::world::Body;
use crate::input::{Input, Key, MouseKind};
use crate::render::{project, View};
use serde_json::{json, Value};

/// How often what is on screen is read again.
pub const REFRESH_MS: u64 = 2000;
/// The longest objective the app takes.
pub(super) const OBJECTIVE_MAX: usize = 20_000;
/// Events kept for the open swarm.
const EVENTS_KEPT: usize = 200;
const ORBIT_STEP: f32 = 0.12;

/// The six screens, on keys `1` to `6`.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Screen {
    /// The open swarm as a picture.
    #[default]
    World,
    /// Saved hives.
    Hives,
    /// Swarms, newest first.
    Swarms,
    /// Creatures and their Sources.
    Creatures,
    /// What waits for the keeper.
    Waiting,
    /// Sessions, proposals, schedules, packages, repositories and settings.
    More,
}

impl Screen {
    /// In key order.
    pub const ALL: [(Screen, &'static str); 6] = [
        (Screen::World, "World"),
        (Screen::Hives, "Hives"),
        (Screen::Swarms, "Swarms"),
        (Screen::Creatures, "Creatures"),
        (Screen::Waiting, "Waiting"),
        (Screen::More, "More"),
    ];
}

/// What the keys are doing.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub enum Mode {
    /// Moving about.
    #[default]
    Browse,
    /// Typing the objective to start a hive with.
    Objective {
        /// The hive.
        hive: String,
        /// What is typed so far.
        text: String,
    },
    /// Reading what another program asks. It can be allowed only from the end.
    Request {
        /// Its row id.
        id: String,
        /// Lines above the screen.
        scroll: usize,
        /// Lines drawn so far, from the top with none skipped.
        read: usize,
    },
    /// Asking before a swarm is stopped.
    ConfirmStop {
        /// The question has been on screen: a yes typed ahead of it is not one.
        shown: bool,
        /// The swarm.
        swarm: String,
    },
    /// Picking a creature's Source; `at` indexes [`Live::source_choices`].
    PickSource {
        /// The creature's role.
        role: String,
        /// The highlighted choice.
        at: usize,
    },
    /// Filling in a hive or a creature.
    Form(Box<Form>),
    /// Typing a key to keep for a Source; it is never drawn.
    Secret {
        /// The Source.
        source: String,
        /// Its name.
        name: String,
        /// What is typed so far.
        text: String,
    },
    /// Asking before leaving stops the engine with swarms still going.
    ConfirmQuit {
        /// The question has been on screen.
        shown: bool,
    },
    /// The engine's menus over swarms ([`super::console`]).
    Console(Box<Console>),
    /// Asking before something is taken away.
    Confirm {
        /// What is asked.
        question: String,
        /// Sent on a yes.
        ask: Box<Ask>,
        /// The question has been on screen.
        shown: bool,
    },
}

/// One line of a list, and what it stands for.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Row {
    /// Selection follows this, so a list that changes cannot move a choice.
    pub id: String,
    /// The line.
    pub text: String,
}

/// The longest key taken for a Source.
const SECRET_MAX: usize = 4_096;

/// What one waiting approval is about, as the engine told it down the keeper's
/// line.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Approval {
    /// Its row on Waiting.
    pub row: String,
    run: String,
    creature: String,
    /// All of it, uncut.
    pub lines: Vec<String>,
    /// Goes back with the yes, so what is approved is what was shown.
    stamp: String,
    /// Its line on Waiting, for a tool's question.
    title: String,
    /// What the answer keys mean for this question, where they are not a tool's.
    pub keys: String,
}

/// The Waiting row of a tool's question: one is held at a time.
pub const CONSENT: &str = "consent";

/// The live view's state.
#[derive(Debug, Default)]
pub struct Live {
    /// The headless engine: there is a keeper desk to hold open.
    pub desk: bool,
    /// The engine was started here and stops when this leaves.
    pub owned: bool,
    /// There is a line to that engine and the passphrase was typed: approvals
    /// can be answered here.
    pub approver: bool,
    /// The approval being read.
    pub approval: Option<Approval>,
    /// What a tool's call asks of the keeper, while it does.
    toolq: Option<Approval>,
    /// The number of the console's latest request.
    pub(super) console_asked: u32,
    /// The engine is to be started again, to take up what was changed.
    pub restart: bool,
    /// The screen shown.
    pub screen: Screen,
    /// What the keys are doing.
    pub mode: Mode,
    /// Camera for the world.
    pub view: View,
    /// `GET /status`.
    pub status: Value,
    /// Saved hives.
    pub hives: Vec<Value>,
    /// Swarms.
    pub swarms: Vec<Value>,
    /// Creatures' roles.
    pub roles: Vec<Value>,
    /// Sources.
    pub sources: Vec<Value>,
    /// `GET /approvals`.
    pub approvals: Value,
    /// The desk's view.
    pub desk_view: Value,
    /// The open hive's id.
    pub open_hive: Option<String>,
    /// The open swarm's id.
    pub open_swarm: Option<String>,
    /// Hive details read, by id.
    pub hive_details: std::collections::BTreeMap<String, Value>,
    /// Swarm details read, by id.
    pub swarm_details: std::collections::BTreeMap<String, Value>,
    /// The open swarm's events, oldest first.
    pub events: Vec<Value>,
    events_of: Option<String>,
    /// The chosen row's id on each screen.
    pub(super) cursor: [Option<String>; 6],
    /// The open hive's creatures are what is listed.
    pub inside: bool,
    /// The creature chosen there.
    creature: Option<String>,
    /// More's views as read, or why one could not be.
    pub(super) listings: std::collections::BTreeMap<&'static str, Result<Value, String>>,
    /// Those read since the screen was opened.
    pub(super) listed: Vec<&'static str>,
    /// Roles read in full, by id. Null for one the app would not give.
    pub role_details: std::collections::BTreeMap<String, Value>,
    /// Repositories read one at a time, by id.
    pub(super) repo_details: std::collections::BTreeMap<String, Value>,
    /// What the Store was last searched for.
    pub(super) store_query: String,
    /// The app's latest words on moving between Sources.
    pub failovers: Vec<Value>,
    /// A draft has been asked for and not answered.
    pub(super) drafting: bool,
    /// A draft as it arrived, until `d` shows it.
    pub(super) draft_value: Option<Value>,
    /// A draft left for later, or the words a failed one was asked with.
    pub(super) drafted: Option<Box<Form>>,
    /// The words the draft being made was asked with.
    pub(super) asked: Option<Box<Form>>,
    /// Forms sent, until the app agrees to each.
    pub(super) sent: std::collections::VecDeque<(Tag, Box<Form>)>,
    /// The second credential is configured: the keeper's own keys are offered.
    pub keeper: bool,
    /// Swarms as the keeper reads them, by id.
    pub(super) keeper_view: std::collections::BTreeMap<String, Value>,
    /// Why that read fails, while it does: said when a key needs it.
    pub(super) keeper_trouble: String,
    /// Refused forms and why, until the keys are free.
    pub(super) returned: std::collections::VecDeque<(String, Box<Form>)>,
    /// The creature focused in the world.
    pub focus: Option<usize>,
    /// What the last action came to.
    pub note: String,
    /// Why the app could not be read, while it cannot.
    pub trouble: String,
    /// Why the desk could not be held, while it cannot.
    pub desk_trouble: String,
    /// Leave.
    pub quit: bool,
    /// Something visible changed.
    pub dirty: bool,
    size: (u16, u16),
    cell_aspect: f32,
    reading: Vec<Tag>,
    next_refresh: u64,
    /// Sources are read when asked for, not on the clock: the app checks each
    /// connection to answer.
    sources_read: bool,
    /// Lines the pane under a list is scrolled by.
    pub scroll: usize,
    /// The open swarm's memories, while they are listed.
    pub(super) recall: Option<Recall>,
}

fn s<'a>(v: &'a Value, key: &str) -> &'a str {
    v.get(key).and_then(Value::as_str).unwrap_or_default()
}

fn list(v: &Value, key: &str) -> Vec<Value> {
    v.get(key)
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default()
}

/// A swarm's status in words.
pub fn status_words(status: &str) -> &str {
    match status {
        "Created" => "new",
        "Running" => "running",
        "AwaitingHuman" => "waiting on you",
        "Completed" => "done",
        "Failed" => "failed",
        "Cancelled" => "stopped",
        other => other,
    }
}

fn ended(status: &str) -> bool {
    matches!(status, "Completed" | "Failed" | "Cancelled")
}

impl Live {
    /// A new view of the app; `desk` for the headless engine.
    pub fn new(desk: bool, size: (u16, u16), cell_aspect: f32) -> Self {
        Self {
            desk,
            size,
            cell_aspect,
            dirty: true,
            ..Self::default()
        }
    }

    /// The terminal's size in cells.
    pub fn size(&self) -> (u16, u16) {
        self.size
    }

    /// The id chosen on the screen shown.
    pub fn chosen(&self) -> Option<&str> {
        if let Some(recall) = self.recalled() {
            return recall.chosen.as_deref();
        }
        if self.screen == Screen::Hives && self.inside_hive().is_some() {
            return self.creature.as_deref();
        }
        self.cursor[self.screen as usize].as_deref()
    }

    /// The memories, where they are what is listed.
    pub(super) fn recalled(&self) -> Option<&Recall> {
        self.recall
            .as_ref()
            .filter(|_| self.screen == Screen::Swarms)
    }

    /// The swarm the world shows: the open one, else the first still going,
    /// else the newest.
    pub fn world_swarm(&self) -> Option<&str> {
        self.open_swarm.as_deref().or_else(|| {
            self.swarms
                .iter()
                .find(|r| !ended(s(r, "status")))
                .or_else(|| self.swarms.first())
                .map(|r| s(r, "id"))
        })
    }

    fn hive_of(&self, swarm: &str) -> Option<&str> {
        self.swarms
            .iter()
            .chain(self.swarm_details.get(swarm))
            .find(|r| s(r, "id") == swarm)
            .map(|r| s(r, "hiveId"))
    }

    /// The world's creatures: the hive's, coloured by the swarm's steps.
    pub fn bodies(&self) -> Vec<Body> {
        let (steps, hive) = match self.world_swarm() {
            Some(swarm) => (
                self.swarm_details
                    .get(swarm)
                    .map(|d| list(d, "steps"))
                    .unwrap_or_default(),
                self.hive_of(swarm),
            ),
            None => (Vec::new(), self.open_hive.as_deref()),
        };
        let creatures = hive
            .and_then(|h| self.hive_details.get(h))
            .map(|d| list(d, "creatureList"))
            .unwrap_or_default();
        let mut bodies: Vec<Body> = creatures
            .iter()
            .map(|c| Body {
                id: s(c, "id").into(),
                name: s(c, "name").into(),
                depends_on: list(c, "dependsOn")
                    .iter()
                    .filter_map(|d| d.as_str().map(str::to_owned))
                    .collect(),
                status: steps
                    .iter()
                    .find(|t| s(t, "creatureId") == s(c, "id"))
                    .map(|t| s(t, "status").to_owned())
                    .unwrap_or_default(),
            })
            .collect();
        // A swarm can hold creatures its hive no longer lists.
        for step in &steps {
            if bodies.iter().all(|b| b.id != s(step, "creatureId")) {
                bodies.push(Body {
                    id: s(step, "creatureId").into(),
                    name: s(step, "name").into(),
                    depends_on: Vec::new(),
                    status: s(step, "status").into(),
                });
            }
        }
        bodies
    }

    /// What can be chosen as a Source: the app's own choice, then each one.
    pub fn source_choices(&self) -> Vec<Row> {
        let mut rows = vec![Row {
            id: String::new(),
            text: "Leave it to the app".into(),
        }];
        rows.extend(self.sources.iter().map(|p| {
            let off = match p.get("connected").and_then(Value::as_bool) {
                Some(false) => "  (not connected)",
                _ => "",
            };
            Row {
                id: s(p, "id").into(),
                text: format!("{}{off}", s(p, "name")),
            }
        }));
        rows
    }

    /// The desk request with this row id.
    pub fn request(&self, id: &str) -> Option<&Value> {
        let want = id.strip_prefix("desk:")?;
        self.desk_view
            .get("requests")?
            .as_array()?
            .iter()
            .find(|r| s(r, "id") == want)
    }

    /// Swarms at work or waiting, as `GET /status` counts them.
    pub fn going(&self) -> u64 {
        self.status
            .get("liveRuns")
            .and_then(Value::as_u64)
            .unwrap_or(0)
    }

    /// The run and creature a Waiting row asks approval for.
    fn waiting_creature(&self, row: &str) -> Option<(String, String)> {
        let named = |entry: &Value| {
            let (run, creature) = (s(entry, "runId"), s(entry, "creatureId"));
            (!run.is_empty() && !creature.is_empty()).then(|| (run.to_owned(), creature.to_owned()))
        };
        if let Some(gate) = row.strip_prefix("gate:") {
            let gates = list(&self.approvals, "gates");
            return gates
                .iter()
                .find(|g| s(g, "gateId") == gate)
                .and_then(named);
        }
        list(&self.approvals, "creaturesWaiting")
            .iter()
            .find(|w| format!("plan:{}/{}", s(w, "runId"), s(w, "creatureId")) == row)
            .and_then(named)
    }

    /// The swarm the console starts on: the chosen or open one.
    pub(super) fn chosen_swarm(&self) -> Option<String> {
        match self.screen {
            Screen::Swarms => self.chosen_in_list().or_else(|| self.open_swarm.clone()),
            Screen::World => self.world_swarm().map(str::to_owned),
            _ => None,
        }
    }

    /// What the engine says a tool's call is asking now.
    fn took_consent(&mut self, value: &Value) {
        if let Some(notice) = value["notice"].as_str() {
            self.note = notice.into();
            self.dirty = true;
        }
        let waiting = &value["waiting"];
        let next = waiting.is_object().then(|| Approval {
            row: CONSENT.into(),
            title: s(waiting, "title").into(),
            lines: list(waiting, "lines")
                .iter()
                .filter_map(|l| l.as_str().map(str::to_owned))
                .collect(),
            stamp: s(waiting, "stamp").into(),
            keys: s(waiting, "keys").into(),
            ..Approval::default()
        });
        if next == self.toolq {
            return;
        }
        self.toolq = next;
        self.dirty = true;
        if let Mode::Request { id, scroll, read } = &mut self.mode {
            if id == CONSENT {
                // Another question is read from its top.
                (*scroll, *read) = (0, 0);
                self.approval = self.toolq.clone();
                if self.approval.is_none() {
                    self.mode = Mode::Browse;
                    self.note = "It is no longer asked.".into();
                }
            }
        }
    }

    fn answer_consent(&mut self, answer: &str) -> Vec<Ask> {
        let Some(approval) = self.approval.take() else {
            return Vec::new();
        };
        self.toolq = None;
        self.note.clear();
        let message = json!({ "consent": { "answer": answer }, "stamp": approval.stamp });
        vec![Ask::line(Tag::Done("Answered.".into()), message)]
    }

    /// Opens a waiting approval, or says where it is answered.
    fn open_approval(&mut self, row: String) -> Vec<Ask> {
        let Some((run, creature)) = self.waiting_creature(&row) else {
            self.note = "This one is decided in the app, not here.".into();
            return Vec::new();
        };
        if !self.approver {
            self.note = if self.owned {
                "Answering needs your terminal passphrase: start aive-cli again and type it."
            } else {
                "Not answered from here: use `aive desk` or the terminal of the engine that runs it."
            }
            .into();
            return Vec::new();
        }
        let message = json!({ "show": { "run": run, "creature": creature } });
        self.approval = Some(Approval {
            row: row.clone(),
            run,
            creature,
            ..Approval::default()
        });
        self.mode = Mode::Request {
            id: row.clone(),
            scroll: 0,
            read: 0,
        };
        self.note.clear();
        vec![Ask::line(Tag::Waiting(row), message)]
    }

    fn took_approval(&mut self, row: &str, value: &Value) {
        let Some(approval) = self.approval.as_mut().filter(|a| a.row == row) else {
            return;
        };
        approval.lines = list(value, "lines")
            .iter()
            .filter_map(|l| l.as_str().map(str::to_owned))
            .collect();
        approval.stamp = s(value, "stamp").to_owned();
        // What was drawn while it was being asked for is not it.
        if let Mode::Request { id, scroll, read } = &mut self.mode {
            if id == row {
                (*scroll, *read) = (0, 0);
            }
        }
        self.dirty = true;
    }

    /// Providers are read when the engine starts: it is started again at once
    /// when that stops nothing.
    fn source_changed(&mut self) {
        self.forget_read();
        if self.going() == 0 {
            self.restart = true;
            self.note = "Saved. Starting the engine again...".into();
        } else {
            self.note = "Saved. It takes effect when aive-cli starts again.".into();
        }
    }

    fn type_secret(&mut self, k: Key, source: String, name: String, mut text: String) -> Vec<Ask> {
        match k {
            Key::Esc => return Vec::new(),
            Key::Enter if !text.trim().is_empty() => {
                let message = json!({ "source": { "id": source, "secret": text.trim() } });
                return vec![Ask::line(Tag::Source, message)];
            }
            Key::Backspace => {
                text.pop();
            }
            Key::Char(c) if text.len() < SECRET_MAX => text.push(c),
            _ => {}
        }
        self.mode = Mode::Secret { source, name, text };
        Vec::new()
    }

    /// The engine has been started again: what was read from the last one is
    /// read anew.
    pub fn restarted(&mut self) {
        self.restart = false;
        self.sources_read = false;
        self.approval = None;
        self.toolq = None;
        if matches!(self.mode, Mode::Console(_)) {
            self.mode = Mode::Browse;
        }
        self.forget_read();
        self.note = "The engine has started again.".into();
        self.dirty = true;
    }

    /// The rows of the screen shown.
    pub fn rows(&self) -> Vec<Row> {
        let row = |id: &str, text: String| Row {
            id: id.into(),
            text,
        };
        match self.screen {
            Screen::World => Vec::new(),
            Screen::More => self.more_rows(),
            Screen::Swarms if self.recall.is_some() => self.recall_rows(),
            Screen::Hives if self.inside => self
                .open_hive
                .as_ref()
                .and_then(|h| self.hive_details.get(h))
                .map(|d| list(d, "creatureList"))
                .unwrap_or_default()
                .iter()
                .map(|c| {
                    let after = list(c, "dependsOn").len();
                    let after = if after == 0 {
                        String::new()
                    } else {
                        format!("  after {after}")
                    };
                    let role = s(c, "roleId");
                    let what = if role.is_empty() { s(c, "kind") } else { role };
                    row(s(c, "id"), format!("{:<24} {what}{after}", s(c, "name")))
                })
                .collect(),
            Screen::Hives => self
                .hives
                .iter()
                .map(|h| {
                    let n = h.get("creatures").and_then(Value::as_u64).unwrap_or(0);
                    row(s(h, "id"), format!("{}  ({n} creatures)", s(h, "name")))
                })
                .collect(),
            Screen::Swarms => self
                .swarms
                .iter()
                .map(|r| {
                    let done = r.get("creaturesDone").and_then(Value::as_u64).unwrap_or(0);
                    let all = r.get("creatures").and_then(Value::as_u64).unwrap_or(0);
                    let text = format!(
                        "{:<15} {done}/{all}  {}",
                        status_words(s(r, "status")),
                        s(r, "objective")
                    );
                    row(s(r, "id"), text)
                })
                .collect(),
            Screen::Creatures => self
                .roles
                .iter()
                .map(|r| {
                    let source = s(r, "preferredProviderId");
                    let name = self
                        .sources
                        .iter()
                        .find(|p| s(p, "id") == source)
                        .map_or(source, |p| s(p, "name"));
                    let name = if name.is_empty() {
                        "the app's choice"
                    } else {
                        name
                    };
                    row(s(r, "id"), format!("{:<24} Source: {name}", s(r, "name")))
                })
                .collect(),
            Screen::Waiting => self.waiting(),
        }
    }

    /// What waits: the desk's requests, then approvals (which are decided
    /// elsewhere), then held swarms.
    pub fn waiting(&self) -> Vec<Row> {
        let mut rows: Vec<Row> = self
            .toolq
            .iter()
            .map(|q| Row {
                id: CONSENT.into(),
                text: format!("Tool asks: {}", q.title),
            })
            .collect();
        rows.extend(list(&self.desk_view, "requests").iter().map(|r| Row {
            id: format!("desk:{}", s(r, "id")),
            text: format!("Asks: {}  ({})", s(r, "title"), s(r, "origin")),
        }));
        rows.extend(list(&self.approvals, "gates").iter().map(|g| Row {
            id: format!("gate:{}", s(g, "gateId")),
            text: format!("Approval: {}", s(g, "reason")),
        }));
        rows.extend(
            list(&self.approvals, "creaturesWaiting")
                .iter()
                .map(|w| Row {
                    id: format!("plan:{}/{}", s(w, "runId"), s(w, "creatureId")),
                    text: format!("Approval: {}  {}", s(w, "creatureId"), s(w, "plan")),
                }),
        );
        let held = |r: &&Value, key| r.get(key).and_then(Value::as_bool) == Some(true);
        rows.extend(
            self.swarms
                .iter()
                .filter(|r| held(r, "heldByHallMonitor") || held(r, "heldBySpendStop"))
                .map(|r| Row {
                    id: format!("held:{}", s(r, "id")),
                    text: format!("Held: {}", s(r, "objective")),
                }),
        );
        rows
    }

    /// The reads the screen shown needs, and the desk's heartbeat.
    fn reads(&self) -> Vec<Ask> {
        let mut asks = vec![Ask::get(Tag::Status, "/status")];
        // Asked on every screen: a tool's call waits on the answer.
        if self.approver {
            asks.push(Ask::line(Tag::Consent, json!({ "consent": {} })));
        }
        if self.desk {
            asks.push(Ask {
                tag: Tag::Desk,
                method: "POST",
                path: "/desk/attach".into(),
                body: None,
                desk: true,
            });
        }
        let hive = |id: &str| Ask::get(Tag::Hive(id.into()), format!("/hives/{}", segment(id)));
        let swarm = |id: &str| Ask::get(Tag::Swarm(id.into()), format!("/runs/{}", segment(id)));
        let swarms = || Ask::get(Tag::Swarms, "/runs?limit=100");
        match self.screen {
            Screen::World => {
                asks.push(swarms());
                match self.world_swarm() {
                    Some(id) => {
                        asks.push(swarm(id));
                        if let Some(h) = self.hive_of(id) {
                            asks.push(hive(h));
                        }
                    }
                    None => asks.extend(self.open_hive.as_deref().map(hive)),
                }
            }
            Screen::Hives => {
                asks.push(Ask::get(Tag::Hives, "/hives"));
                asks.extend(self.open_hive.as_deref().map(hive));
                if self.inside || self.roles.is_empty() {
                    asks.push(Ask::get(Tag::Roles, "/roles"));
                }
            }
            Screen::More => asks.extend(self.listing_reads()),
            Screen::Swarms => {
                asks.push(swarms());
                if let Some(id) = self.open_swarm.as_deref() {
                    asks.push(swarm(id));
                    // Again from just before the last one held: several can
                    // share a millisecond.
                    let after = self
                        .events
                        .last()
                        .and_then(|e| e.get("occurredAtEpochMillis"))
                        .and_then(Value::as_i64)
                        .filter(|_| self.events_of.as_deref() == Some(id))
                        .map_or_else(String::new, |t| format!("&after={}", t - 1));
                    asks.push(Ask::get(
                        Tag::Events(id.into()),
                        format!("/runs/{}/events?limit=500{after}", segment(id)),
                    ));
                    asks.extend(self.keeper_read(id));
                }
                // Training offers the roles.
                if self.keeper && self.roles.is_empty() {
                    asks.push(Ask::get(Tag::Roles, "/roles"));
                }
                asks.extend(self.recall_reads());
            }
            Screen::Creatures => {
                asks.push(Ask::get(Tag::Roles, "/roles"));
                if let Some(id) = self.chosen() {
                    if !self.role_details.contains_key(id) {
                        let path = format!("/roles/{}", segment(id));
                        asks.push(Ask::get(Tag::Role(id.into()), path));
                    }
                }
                if !self.sources_read {
                    asks.push(Ask::get(Tag::Sources, "/providers"));
                }
            }
            Screen::Waiting => {
                asks.push(Ask::get(Tag::Approvals, "/approvals"));
                asks.push(swarms());
            }
        }
        asks
    }

    /// Marks `asks` as on their way, leaving out reads already out.
    fn sending(&mut self, asks: Vec<Ask>) -> Vec<Ask> {
        asks.into_iter()
            .filter(|a| {
                let read = !matches!(a.tag, Tag::Done(_));
                if read && self.reading.contains(&a.tag) {
                    return false;
                }
                if read {
                    self.reading.push(a.tag.clone());
                }
                true
            })
            .collect()
    }

    /// Reads everything the screen needs now.
    pub fn refresh(&mut self, now_ms: u64) -> Vec<Ask> {
        self.next_refresh = now_ms + REFRESH_MS;
        let asks = self.reads();
        self.sending(asks)
    }

    /// Time-driven reads.
    pub fn tick(&mut self, now_ms: u64) -> Vec<Ask> {
        if now_ms < self.next_refresh {
            return Vec::new();
        }
        self.refresh(now_ms)
    }

    /// What leaving must tell the app.
    pub fn farewell(&self) -> Option<Ask> {
        self.desk.then(|| Ask {
            tag: Tag::Farewell,
            method: "POST",
            path: "/desk/detach".into(),
            body: None,
            desk: true,
        })
    }

    /// Takes one answer; may ask for more.
    pub fn answered(&mut self, answer: Answer, now_ms: u64) -> Vec<Ask> {
        self.reading.retain(|t| *t != answer.tag);
        // Requests are answered in the order sent: the oldest is this one.
        let form = self
            .sent
            .iter()
            .position(|(tag, _)| *tag == answer.tag)
            .and_then(|at| self.sent.remove(at));
        if let Tag::Console(number) = answer.tag {
            self.took_console(number, answer.result);
            // What was done is read again.
            return match self.mode {
                Mode::Browse => self.refresh(now_ms),
                _ => Vec::new(),
            };
        }
        let value = match (answer.result, &answer.tag) {
            (Ok(v), _) => v,
            (Err(why), Tag::Done(_)) => {
                if let Some((_, form)) = form {
                    self.returned.push_back((why.clone(), form));
                }
                self.note = why;
                self.dirty = true;
                self.bring_back();
                return Vec::new();
            }
            (Err(why), Tag::Draft) => {
                self.drafting = false;
                self.drafted = self.asked.take();
                self.note = format!("{why}  d shows what you asked.");
                self.dirty = true;
                return Vec::new();
            }
            (Err(why), Tag::Keeper(id)) => {
                // Nothing stale is acted on, and an app without the route is
                // not an app that is away.
                self.dirty |= self.keeper_view.remove(id).is_some();
                self.keeper_trouble = why;
                return Vec::new();
            }
            (Err(why), tag @ (Tag::Recall(_) | Tag::Note(_))) => {
                self.recall_failed(tag.clone(), why);
                return Vec::new();
            }
            (Err(why), Tag::Waiting(row)) => {
                if matches!(&self.mode, Mode::Request { id, .. } if id == row) {
                    self.mode = Mode::Browse;
                }
                self.note = why;
                self.dirty = true;
                return Vec::new();
            }
            // An engine with nothing to ask is not an engine that is away.
            (Err(_), Tag::Consent) => return Vec::new(),
            (Err(why), Tag::Source) => {
                if let Some((_, form)) = form {
                    self.returned.push_back((why.clone(), form));
                    self.bring_back();
                }
                self.note = why;
                self.dirty = true;
                return Vec::new();
            }
            (Err(why), Tag::Role(id)) => {
                self.role_details.insert(id.clone(), Value::Null);
                self.note = why;
                self.dirty = true;
                return Vec::new();
            }
            (Err(why), Tag::Repository(_)) => {
                self.note = why;
                self.dirty = true;
                return Vec::new();
            }
            (Err(why), Tag::Store(query)) => {
                self.took_store(query, Err(why));
                return Vec::new();
            }
            (Err(why), Tag::Listing(path)) => {
                self.listed.push(path);
                self.listings.insert(path, Err(why));
                self.dirty = true;
                return Vec::new();
            }
            // A desk that cannot be held open is not the app being away.
            (Err(why), Tag::Desk) => {
                self.dirty |= self.desk_trouble != why;
                self.desk_trouble = why;
                return Vec::new();
            }
            // A past swarm's hive may be gone: say so only where hives are.
            (Err(why), Tag::Hive(_)) => {
                if self.screen == Screen::Hives {
                    self.dirty |= self.note != why;
                    self.note = why;
                }
                return Vec::new();
            }
            (Err(why), _) => {
                self.dirty |= self.trouble != why;
                self.trouble = why;
                return Vec::new();
            }
        };
        self.dirty |= !self.trouble.is_empty();
        self.trouble.clear();
        let items = |v: &Value| v.as_array().cloned().unwrap_or_default();
        match answer.tag {
            Tag::Status => set(&mut self.status, value, &mut self.dirty),
            Tag::Hives => set(&mut self.hives, items(&value), &mut self.dirty),
            Tag::Roles => set(&mut self.roles, items(&value), &mut self.dirty),
            Tag::Sources => {
                self.sources_read = true;
                set(
                    &mut self.failovers,
                    list(&value, "failoverNotes"),
                    &mut self.dirty,
                );
                set(
                    &mut self.sources,
                    list(&value, "providers"),
                    &mut self.dirty,
                );
            }
            Tag::Approvals => set(&mut self.approvals, value, &mut self.dirty),
            Tag::Waiting(row) => self.took_approval(&row, &value),
            Tag::Source => self.source_changed(),
            Tag::Consent => self.took_consent(&value),
            Tag::Desk => {
                self.dirty |= !self.desk_trouble.is_empty();
                self.desk_trouble.clear();
                set(&mut self.desk_view, value, &mut self.dirty);
            }
            // Taken above, with its failure.
            Tag::Console(_) => {}
            Tag::Farewell => {}
            Tag::Draft => self.take_draft(&value),
            Tag::Role(id) => {
                self.role_details.insert(id, value);
                self.dirty = true;
            }
            Tag::Repository(id) => {
                self.repo_details.insert(id, value["repository"].clone());
                self.dirty = true;
            }
            Tag::Store(query) => self.took_store(&query, Ok(value)),
            Tag::Keeper(id) => {
                self.keeper_trouble.clear();
                self.dirty |= self.keeper_view.get(&id) != Some(&value);
                self.keeper_view.insert(id, value);
            }
            Tag::Recall(path) => self.took_recall(&path, &value),
            Tag::Note(path) => self.took_note(&path, value),
            Tag::Listing(path) => {
                self.listed.push(path);
                self.dirty |= !matches!(self.listings.get(path), Some(Ok(v)) if *v == value);
                self.listings.insert(path, Ok(value));
            }
            Tag::Hive(id) => {
                self.dirty |= self.hive_details.get(&id) != Some(&value);
                self.hive_details.insert(id, value);
            }
            Tag::Swarms => {
                let before = self.world_swarm().map(str::to_owned);
                set(&mut self.swarms, items(&value), &mut self.dirty);
                // The first list says which swarm the world shows: read it now.
                if self.screen == Screen::World && before.as_deref() != self.world_swarm() {
                    return self.refresh(now_ms);
                }
            }
            Tag::Swarm(id) => {
                let first = !self.swarm_details.contains_key(&id);
                self.dirty |= self.swarm_details.get(&id) != Some(&value);
                let hive = s(&value, "hiveId").to_owned();
                self.swarm_details.insert(id, value);
                if first && !self.hive_details.contains_key(&hive) {
                    return self.refresh(now_ms);
                }
            }
            Tag::Events(id) => {
                if self.events_of.as_ref() != Some(&id) {
                    self.events.clear();
                    self.events_of = Some(id);
                }
                for event in items(&value) {
                    if !self.events.contains(&event) {
                        self.events.push(event);
                        self.dirty = true;
                    }
                }
                let extra = self.events.len().saturating_sub(EVENTS_KEPT);
                self.events.drain(..extra);
            }
            Tag::Done(done) => {
                self.note = value
                    .get("said")
                    .and_then(Value::as_str)
                    .map_or_else(|| done.clone(), str::to_owned);
                self.dirty = true;
                self.changed(&done, &value);
                // What was changed is read again.
                self.listed
                    .retain(|p| !matches!(*p, "/schedules" | "/keeper/device" | "/devices"));
                if done == "Kept." {
                    self.reread_recall();
                }
                // A started swarm is opened.
                let started = s(&value, "id");
                if self.screen == Screen::Hives
                    && !started.is_empty()
                    && value.get("hiveId").is_some()
                {
                    self.screen = Screen::Swarms;
                    self.open_swarm = Some(started.to_owned());
                    // The memories listed were another swarm's.
                    self.recall = None;
                    self.cursor[Screen::Swarms as usize] = Some(started.to_owned());
                }
                return self.refresh(now_ms);
            }
        }
        Vec::new()
    }

    /// Takes one input.
    pub fn handle(&mut self, input: Input, now_ms: u64) -> Vec<Ask> {
        match input {
            Input::Resize(w, h) => {
                self.size = (w, h);
                // Lines wrap anew at another width: read again from the top.
                match &mut self.mode {
                    Mode::Request { scroll, read, .. } => (*scroll, *read) = (0, 0),
                    Mode::Confirm { shown, .. }
                    | Mode::ConfirmStop { shown, .. }
                    | Mode::ConfirmQuit { shown } => *shown = false,
                    Mode::Console(console) => match console.views.last_mut() {
                        Some(Pane::Read { scroll, read, .. }) => (*scroll, *read) = (0, 0),
                        Some(Pane::Sure { shown, .. }) => *shown = false,
                        _ => {}
                    },
                    _ => {}
                }
                self.dirty = true;
                Vec::new()
            }
            Input::Mouse(m) => {
                self.mouse(m);
                Vec::new()
            }
            Input::Key(Key::CtrlC) => {
                self.quit = true;
                Vec::new()
            }
            Input::Key(k) => {
                self.dirty = true;
                let asks = match std::mem::take(&mut self.mode) {
                    Mode::Browse => self.browse(k, now_ms),
                    Mode::Objective { hive, text } => self.typing(k, hive, text),
                    Mode::Request { id, scroll, read } => self.read_request(k, id, scroll, read),
                    Mode::Secret { source, name, text } => self.type_secret(k, source, name, text),
                    // A yes to a question not yet drawn is not a yes.
                    mode @ (Mode::Confirm { shown: false, .. }
                    | Mode::ConfirmStop { shown: false, .. }
                    | Mode::ConfirmQuit { shown: false })
                        if k == Key::Char('y') =>
                    {
                        self.mode = mode;
                        Vec::new()
                    }
                    Mode::ConfirmStop { swarm, .. } => self.confirm(k, &swarm),
                    Mode::PickSource { role, at } => self.pick(k, role, at),
                    Mode::Form(form) => self.fill(k, form),
                    Mode::Console(console) => self.console_key(k, console),
                    Mode::Confirm { ask, .. } if k == Key::Char('y') => vec![*ask],
                    Mode::Confirm { .. } => Vec::new(),
                    Mode::ConfirmQuit { .. } => {
                        self.quit = k == Key::Char('y');
                        Vec::new()
                    }
                };
                self.bring_back();
                asks
            }
        }
    }

    fn mouse(&mut self, m: MouseKind) {
        match m {
            MouseKind::ScrollUp => self.view.zoom = (self.view.zoom * 1.1).min(20.0),
            MouseKind::ScrollDown => self.view.zoom = (self.view.zoom / 1.1).max(0.1),
            MouseKind::Down(c, r) if self.screen == Screen::World => {
                let snap = super::world::snapshot(&self.bodies());
                let (w, h) = self.size;
                self.focus = project(&snap, &self.view, w, h, self.cell_aspect)
                    .iter()
                    .position(|p| {
                        p.is_some_and(|p| {
                            (p.col - f32::from(c)).abs() <= 3.0
                                && (p.row - f32::from(r)).abs() <= 1.5
                        })
                    });
            }
            _ => return,
        }
        self.dirty = true;
    }

    fn step(&mut self, down: bool) {
        let rows = self.rows();
        let at = rows
            .iter()
            .position(|r| Some(r.id.as_str()) == self.chosen());
        let next = match (at, down) {
            (None, _) => 0,
            (Some(i), true) => (i + 1).min(rows.len().saturating_sub(1)),
            (Some(i), false) => i.saturating_sub(1),
        };
        let to = rows.get(next).map(|r| r.id.clone());
        if self.screen == Screen::Hives && self.inside_hive().is_some() {
            self.creature = to;
        } else if let Some(recall) = self
            .recall
            .as_mut()
            .filter(|_| self.screen == Screen::Swarms)
        {
            recall.chosen = to;
        } else {
            self.cursor[self.screen as usize] = to;
        }
        self.scroll = 0;
    }

    fn browse(&mut self, k: Key, now_ms: u64) -> Vec<Ask> {
        if let Key::Char(c @ '1'..='6') = k {
            self.screen = Screen::ALL[c as usize - '1' as usize].0;
            self.note.clear();
            self.scroll = 0;
            self.sources_read = false;
            self.forget_read();
            return self.refresh(now_ms);
        }
        match k {
            // Leaving stops an engine started here, and with it what is going.
            Key::Char('q') if self.owned && self.going() > 0 => {
                self.mode = Mode::ConfirmQuit { shown: false };
            }
            Key::Char('q') => self.quit = true,
            Key::Char('r') => {
                self.sources_read = false;
                self.forget_read();
                self.reread_recall();
                return self.refresh(now_ms);
            }
            Key::Char(':') => return self.open_console(),
            _ if self.screen == Screen::World => self.orbit(k),
            Key::Up | Key::Char('k') | Key::Down | Key::Char('j') => {
                self.step(matches!(k, Key::Down | Key::Char('j')));
                // The chosen creature's instructions are read at once.
                if self.screen == Screen::Creatures {
                    return self.refresh(now_ms);
                }
            }
            // Among the memories, Enter reads the chosen one.
            Key::Enter if self.recalled().is_some() => return self.refresh(now_ms),
            Key::Enter => return self.open(now_ms),
            Key::Esc => match self.screen {
                Screen::Hives if self.inside => self.inside = false,
                Screen::Hives => self.open_hive = None,
                Screen::Swarms if self.recall.is_some() => self.recall = None,
                Screen::Swarms => self.open_swarm = None,
                _ => {}
            },
            Key::Char('[') => self.scroll = self.scroll.saturating_sub(5),
            Key::Char(']') => self.scroll = (self.scroll + 5).min(screen::below(self)),
            // The swarm's own keys are not offered among its memories.
            Key::Char(_) if self.recalled().is_some() => {
                self.recall_key(k);
                // Only `m` wants more of the list; other keys send nothing.
                if k == Key::Char('m') {
                    return self.refresh(now_ms);
                }
            }
            Key::Char('s') if self.screen == Screen::Hives => {
                let chosen = match self.inside_hive() {
                    Some(hive) => Some(hive.to_owned()),
                    None => self.chosen_in_list().or_else(|| self.open_hive.clone()),
                };
                if let Some(hive) = chosen {
                    self.mode = Mode::Objective {
                        hive,
                        text: String::new(),
                    };
                }
            }
            Key::Char('x') if self.screen == Screen::Swarms => {
                let swarm = self.chosen_in_list().or_else(|| self.open_swarm.clone());
                let going = |id: &str| {
                    self.swarms
                        .iter()
                        .any(|r| s(r, "id") == id && !ended(s(r, "status")))
                };
                match swarm {
                    Some(swarm) if going(&swarm) => {
                        self.mode = Mode::ConfirmStop {
                            swarm,
                            shown: false,
                        }
                    }
                    Some(_) => self.note = "That swarm has already ended.".into(),
                    None => {}
                }
            }
            Key::Char('p' | 'g' | 'b' | 'a' | 'm' | 't') if self.screen == Screen::Swarms => {
                return self.swarm_key(k)
            }
            Key::Char(_) if self.screen == Screen::Hives => self.hive_key(k),
            Key::Char(_) if self.screen == Screen::More => return self.more_key(k),
            _ => {}
        }
        Vec::new()
    }

    /// What is read once and kept is read again.
    pub(super) fn forget_read(&mut self) {
        self.listed.clear();
        self.role_details.clear();
        self.repo_details.clear();
    }

    /// The chosen row, only while it is still listed.
    pub(super) fn chosen_in_list(&self) -> Option<String> {
        let chosen = self.chosen()?;
        self.rows()
            .iter()
            .any(|r| r.id == chosen)
            .then(|| chosen.to_owned())
    }

    fn orbit(&mut self, k: Key) {
        match k {
            Key::Char('h') | Key::Left => self.view.yaw -= ORBIT_STEP,
            Key::Char('l') | Key::Right => self.view.yaw += ORBIT_STEP,
            Key::Char('k') | Key::Up => self.view.pitch = (self.view.pitch + ORBIT_STEP).min(1.4),
            Key::Char('j') | Key::Down => {
                self.view.pitch = (self.view.pitch - ORBIT_STEP).max(-1.4);
            }
            Key::Char('+' | '=') => self.view.zoom = (self.view.zoom * 1.1).min(20.0),
            Key::Char('-' | '_') => self.view.zoom = (self.view.zoom / 1.1).max(0.1),
            Key::Tab => {
                let n = self.bodies().len();
                self.focus = (n > 0).then(|| self.focus.map_or(0, |f| (f + 1) % n));
            }
            _ => {}
        }
    }

    fn open(&mut self, now_ms: u64) -> Vec<Ask> {
        let Some(id) = self.chosen_in_list() else {
            return Vec::new();
        };
        self.scroll = 0;
        match self.screen {
            Screen::Hives if self.inside => return Vec::new(),
            Screen::Hives => {
                self.open_hive = Some(id);
                self.inside = true;
                self.creature = None;
            }
            Screen::Swarms => self.open_swarm = Some(id),
            Screen::Creatures => {
                let now = self
                    .roles
                    .iter()
                    .find(|r| s(r, "id") == id)
                    .map_or("", |r| s(r, "preferredProviderId"));
                let at = self
                    .source_choices()
                    .iter()
                    .position(|c| c.id == now)
                    .unwrap_or(0);
                self.mode = Mode::PickSource { role: id, at };
            }
            Screen::Waiting => {
                if id == CONSENT {
                    self.approval.clone_from(&self.toolq);
                    self.note.clear();
                    self.mode = Mode::Request {
                        id,
                        scroll: 0,
                        read: 0,
                    };
                } else if self.request(&id).is_some() {
                    self.mode = Mode::Request {
                        id,
                        scroll: 0,
                        read: 0,
                    };
                } else if !id.starts_with("held:") {
                    let asks = self.open_approval(id);
                    if !asks.is_empty() {
                        return asks;
                    }
                }
            }
            Screen::More => return self.more_open(&id),
            Screen::World => return Vec::new(),
        }
        self.refresh(now_ms)
    }

    /// Called once a frame is on the terminal: what it showed has been read.
    pub fn drawn(&mut self) {
        let window = screen::window(self);
        let width = usize::from(self.size.0);
        match &mut self.mode {
            Mode::Request { scroll, read, .. } if *scroll <= *read => {
                *read = (*read).max(*scroll + window);
            }
            Mode::Confirm { shown, .. }
            | Mode::ConfirmStop { shown, .. }
            | Mode::ConfirmQuit { shown } => *shown = window > 0,
            Mode::Console(console) => match console.views.last_mut() {
                Some(Pane::Read {
                    lines,
                    scroll,
                    read,
                    ..
                }) if *scroll <= *read => {
                    let all = console::wrapped(lines, width).len();
                    *read = (*read).max((*scroll + window).min(all));
                }
                Some(Pane::Sure { shown, .. }) => *shown = window > 0,
                _ => {}
            },
            _ => {}
        }
    }

    fn read_request(&mut self, k: Key, id: String, mut scroll: usize, read: usize) -> Vec<Ask> {
        let lines = screen::request_lines(self, &id).len();
        let page = screen::window(self);
        let end = lines.saturating_sub(page);
        let approval = self
            .approval
            .as_ref()
            .is_some_and(|a| a.row == id && !a.lines.is_empty());
        match k {
            Key::Esc | Key::Char('q') => return Vec::new(),
            Key::Up | Key::Char('k') => scroll = scroll.saturating_sub(1),
            Key::Down | Key::Char('j') => scroll = (scroll + 1).min(end),
            Key::Char(' ') => scroll = (scroll + page).min(end),
            Key::Char('n') if self.request(&id).is_some() => return self.answer(&id, false),
            Key::Char('n') if approval && id == CONSENT => return self.answer_consent("deny"),
            Key::Char(yes @ ('y' | 'a')) if approval && id == CONSENT => {
                // Keys typed ahead of the screen have shown nothing.
                if read < lines {
                    self.note = "Read it to the end first.".into();
                } else {
                    return self.answer_consent(if yes == 'a' { "always" } else { "run" });
                }
            }
            Key::Char('y') if approval => {
                // Keys typed ahead of the screen have shown nothing.
                if read < lines {
                    self.note = "Read it to the end first.".into();
                } else {
                    return self.approve();
                }
            }
            Key::Char('y') if self.request(&id).is_some() => {
                // Keys typed ahead of the screen have shown nothing.
                if read < lines {
                    self.note = "Read it to the end first.".into();
                } else if screen::unshowable(self, &id) {
                    self.note =
                        "It has characters this screen cannot show. Allow it in `aive desk`."
                            .into();
                } else {
                    return self.answer(&id, true);
                }
            }
            _ => {}
        }
        self.mode = Mode::Request { id, scroll, read };
        Vec::new()
    }

    fn approve(&mut self) -> Vec<Ask> {
        let Some(approval) = self.approval.take() else {
            return Vec::new();
        };
        self.note.clear();
        let message = json!({
            "approve": { "run": approval.run, "creature": approval.creature },
            "stamp": approval.stamp,
        });
        vec![Ask::line(Tag::Done("Approved.".into()), message)]
    }

    fn answer(&mut self, id: &str, yes: bool) -> Vec<Ask> {
        let Some(request) = self.request(id) else {
            return Vec::new();
        };
        let path = format!("/desk/requests/{}/answer", segment(s(request, "id")));
        let mut ask = Ask::act("POST", path, json!({ "yes": yes }), "Answered.");
        ask.desk = true;
        self.note.clear();
        vec![ask]
    }

    fn typing(&mut self, k: Key, hive: String, mut text: String) -> Vec<Ask> {
        match k {
            Key::Esc => return Vec::new(),
            Key::Enter if !text.trim().is_empty() => {
                self.note = "Starting.".into();
                let mut body = json!({ "hiveId": hive, "objective": text.trim() });
                // Without a name the app files it as started by a program.
                if let Some(name) = self.hives.iter().find(|h| s(h, "id") == hive) {
                    body["projectName"] = s(name, "name").into();
                }
                return vec![Ask::act("POST", "/runs".into(), body, "Started.")];
            }
            Key::Backspace => {
                text.pop();
            }
            Key::Char(c) if text.chars().count() < OBJECTIVE_MAX => text.push(c),
            _ => {}
        }
        self.mode = Mode::Objective { hive, text };
        Vec::new()
    }

    fn confirm(&mut self, k: Key, swarm: &str) -> Vec<Ask> {
        if k != Key::Char('y') {
            return Vec::new();
        }
        vec![Ask::act(
            "POST",
            format!("/runs/{}/stop", segment(swarm)),
            json!({}),
            "Stopped.",
        )]
    }

    fn pick(&mut self, k: Key, role: String, mut at: usize) -> Vec<Ask> {
        let choices = self.source_choices();
        match k {
            Key::Esc | Key::Char('q') => return Vec::new(),
            Key::Up | Key::Char('k') => at = at.saturating_sub(1),
            Key::Down | Key::Char('j') => at = (at + 1).min(choices.len() - 1),
            Key::Enter => {
                let Some(choice) = choices.get(at) else {
                    return Vec::new();
                };
                let id = (!choice.id.is_empty()).then_some(choice.id.as_str());
                return vec![Ask::act(
                    "PUT",
                    format!("/roles/{}/provider", segment(&role)),
                    json!({ "providerId": id }),
                    "Source set.",
                )];
            }
            _ => {}
        }
        self.mode = Mode::PickSource { role, at };
        Vec::new()
    }
}

fn set<T: PartialEq>(slot: &mut T, value: T, dirty: &mut bool) {
    if *slot != value {
        *slot = value;
        *dirty = true;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn live() -> Live {
        Live::new(true, (100, 30), 2.0)
    }

    fn give(app: &mut Live, tag: Tag, value: Value) -> Vec<Ask> {
        app.answered(
            Answer {
                tag,
                result: Ok(value),
            },
            0,
        )
    }

    fn press(app: &mut Live, keys: &[Key]) -> Vec<Ask> {
        keys.iter()
            .flat_map(|k| app.handle(Input::Key(*k), 0))
            .collect()
    }

    fn paths(asks: &[Ask]) -> Vec<&str> {
        asks.iter().map(|a| a.path.as_str()).collect()
    }

    #[test]
    fn a_waiting_creature_is_approved_only_after_all_of_it_is_drawn() {
        let mut app = live();
        (app.owned, app.approver) = (true, true);
        let waiting = json!({"creaturesWaiting": [{"runId": "r", "creatureId": "c"}]});
        give(&mut app, Tag::Approvals, waiting);
        press(&mut app, &[Key::Char('5'), Key::Down]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].method, crate::live::link::LINE);
        // Nothing is approved while it is being asked for, drawn or not.
        app.drawn();
        assert!(press(&mut app, &[Key::Char('y')]).is_empty());
        let lines: Vec<String> = (0..60).map(|n| format!("line {n}")).collect();
        give(
            &mut app,
            asks[0].tag.clone(),
            json!({"lines": lines, "stamp": "s"}),
        );
        app.drawn();
        assert!(press(&mut app, &[Key::Char('y')]).is_empty());
        assert_eq!(app.note, "Read it to the end first.");
        for _ in 0..3 {
            press(&mut app, &[Key::Char(' ')]);
            app.drawn();
        }
        let asks = press(&mut app, &[Key::Char('y')]);
        let body: Value = serde_json::from_str(asks[0].body.as_deref().unwrap()).unwrap();
        assert_eq!(
            body,
            json!({"approve": {"run": "r", "creature": "c"}, "stamp": "s"})
        );
        assert_eq!(app.mode, Mode::Browse);
    }

    #[test]
    fn a_tools_question_is_answered_only_after_it_is_drawn() {
        let mut app = live();
        app.approver = true;
        let asked =
            json!({ "waiting": { "title": "Files: write", "lines": ["a", "b"], "stamp": "s" } });
        give(&mut app, Tag::Consent, asked.clone());
        press(&mut app, &[Key::Char('5'), Key::Down, Key::Enter]);
        assert!(press(&mut app, &[Key::Char('y')]).is_empty());
        app.drawn();
        let asks = press(&mut app, &[Key::Char('y')]);
        let sent: Value = serde_json::from_str(asks[0].body.as_deref().unwrap()).unwrap();
        assert_eq!(
            sent,
            json!({ "consent": { "answer": "run" }, "stamp": "s" })
        );

        // One that goes away while it is read is closed, not answered.
        give(&mut app, Tag::Consent, asked);
        press(&mut app, &[Key::Enter]);
        give(&mut app, Tag::Consent, json!({ "waiting": null }));
        assert_eq!(app.mode, Mode::Browse);
    }

    #[test]
    fn a_commands_question_says_what_its_own_keys_answer() {
        let mut app = live();
        app.approver = true;
        let keys = "y run it once   n refuse";
        give(
            &mut app,
            Tag::Consent,
            json!({ "waiting": { "title": "A command", "lines": ["ls"], "keys": keys, "stamp": "c" } }),
        );
        press(&mut app, &[Key::Char('5'), Key::Down, Key::Enter]);
        assert_eq!(app.approval.as_ref().map(|a| a.keys.as_str()), Some(keys));
    }

    #[test]
    fn leaving_asks_first_only_when_an_engine_started_here_has_work() {
        let mut app = live();
        app.owned = true;
        give(&mut app, Tag::Status, json!({"liveRuns": 1}));
        press(&mut app, &[Key::Char('q')]);
        // A yes typed ahead of the question is not one.
        press(&mut app, &[Key::Char('y')]);
        assert!(!app.quit);
        app.drawn();
        press(&mut app, &[Key::Char('n')]);
        assert!(!app.quit && app.mode == Mode::Browse);
        press(&mut app, &[Key::Char('q')]);
        app.drawn();
        press(&mut app, &[Key::Char('y')]);
        assert!(app.quit);

        let mut attached = live();
        give(&mut attached, Tag::Status, json!({"liveRuns": 1}));
        press(&mut attached, &[Key::Char('q')]);
        assert!(attached.quit);
    }

    #[test]
    fn a_read_already_out_is_not_sent_again() {
        let mut app = live();
        assert_eq!(
            paths(&app.refresh(0)),
            ["/status", "/desk/attach", "/runs?limit=100"]
        );
        assert!(app.tick(REFRESH_MS).is_empty());
        give(&mut app, Tag::Status, json!({}));
        assert_eq!(paths(&app.tick(2 * REFRESH_MS)), ["/status"]);
    }

    #[test]
    fn a_hive_starts_with_what_is_typed() {
        let mut app = live();
        give(&mut app, Tag::Hives, json!([{"id": "h 1", "name": "Site"}]));
        press(&mut app, &[Key::Char('2'), Key::Down, Key::Char('s')]);
        let asks = press(
            &mut app,
            &[Key::Char('g'), Key::Char('q'), Key::Backspace, Key::Enter],
        );
        assert!(!app.quit, "q is a letter while typing");
        assert_eq!(paths(&asks), ["/runs"]);
        let body: Value = serde_json::from_str(asks[0].body.as_deref().unwrap()).unwrap();
        assert_eq!(
            body,
            json!({"hiveId": "h 1", "objective": "g", "projectName": "Site"})
        );
        give(
            &mut app,
            asks[0].tag.clone(),
            json!({"id": "r1", "hiveId": "h 1"}),
        );
        assert_eq!(
            (app.screen, app.open_swarm.as_deref()),
            (Screen::Swarms, Some("r1"))
        );
    }

    #[test]
    fn a_swarm_is_stopped_only_after_a_yes() {
        let mut app = live();
        give(
            &mut app,
            Tag::Swarms,
            json!([{"id": "r1", "status": "Running"}]),
        );
        press(&mut app, &[Key::Char('3'), Key::Down]);
        assert!(press(&mut app, &[Key::Char('x'), Key::Enter]).is_empty());
        // A yes typed ahead of the question stops nothing.
        assert!(press(&mut app, &[Key::Char('x'), Key::Char('y')]).is_empty());
        app.drawn();
        let asks = press(&mut app, &[Key::Char('y')]);
        assert_eq!(paths(&asks), ["/runs/r1/stop"]);
    }

    #[test]
    fn a_yes_goes_only_to_the_request_that_was_read() {
        let mut app = live();
        let asks = |ids: &[&str]| json!({ "requests": ids.iter().map(|i| json!({"id": i})).collect::<Vec<_>>() });
        give(&mut app, Tag::Desk, asks(&["a", "b"]));
        press(&mut app, &[Key::Char('5'), Key::Down, Key::Enter]);
        // The one being read goes; nothing else takes the yes.
        give(&mut app, Tag::Desk, asks(&["b"]));
        assert!(press(&mut app, &[Key::Char('y')]).is_empty());
        press(&mut app, &[Key::Esc, Key::Down, Key::Enter]);
        app.drawn();
        let sent = press(&mut app, &[Key::Char('y')]);
        assert_eq!(paths(&sent), ["/desk/requests/b/answer"]);
        assert!(sent[0].desk);
    }

    #[test]
    fn a_request_is_allowed_only_once_all_of_it_has_been_drawn() {
        let mut app = live();
        let lines: Vec<String> = (0..60).map(|i| i.to_string()).collect();
        let desk = json!({"requests": [{"id": "a", "title": "t", "lines": lines}]});
        give(&mut app, Tag::Desk, desk);
        press(&mut app, &[Key::Char('5'), Key::Down, Key::Enter]);
        let refused = |app: &mut Live| press(app, &[Key::Char('y')]).is_empty();
        // Typed ahead of the screen: nothing drawn, then only the first page.
        assert!(refused(&mut app));
        app.drawn();
        press(&mut app, &[Key::Down; 60]);
        app.drawn();
        assert!(refused(&mut app));
        assert!(app.note.contains("to the end"));
        // A new width starts the reading over.
        app.handle(Input::Resize(90, 30), 0);
        for _ in 0..60 {
            app.drawn();
            press(&mut app, &[Key::Down]);
        }
        app.drawn();
        assert_eq!(press(&mut app, &[Key::Char('y')]).len(), 1);
    }

    #[test]
    fn what_cannot_be_shown_is_not_allowed_here() {
        let mut app = live();
        let desk = json!({"requests": [{"id": "a", "title": "t", "lines": ["x\u{231a}"]}]});
        give(&mut app, Tag::Desk, desk);
        press(&mut app, &[Key::Char('5'), Key::Down, Key::Enter]);
        app.drawn();
        assert!(press(&mut app, &[Key::Char('y')]).is_empty());
        assert!(app.note.contains("cannot show"));
        assert_eq!(press(&mut app, &[Key::Char('n')]).len(), 1);
    }

    #[test]
    fn an_approval_is_not_answered_without_the_keepers_line() {
        let mut app = live();
        give(
            &mut app,
            Tag::Approvals,
            json!({"gates": [{"gateId": "g", "reason": "why"}]}),
        );
        press(&mut app, &[Key::Char('5')]);
        assert!(press(&mut app, &[Key::Down, Key::Enter]).is_empty());
        assert!(app.note.contains("decided in the app"));

        // Attached to an engine, or with no passphrase typed, there is no line.
        let mut app = live();
        let waiting = json!({"creaturesWaiting": [{"runId": "r", "creatureId": "c"}]});
        give(&mut app, Tag::Approvals, waiting);
        press(&mut app, &[Key::Char('5')]);
        assert!(press(&mut app, &[Key::Down, Key::Enter]).is_empty());
        assert!(app.note.contains("aive desk"), "{}", app.note);
        assert_eq!(app.mode, Mode::Browse);
    }

    #[test]
    fn a_source_is_set_or_left_to_the_app() {
        let mut app = live();
        give(
            &mut app,
            Tag::Roles,
            json!([{"id": "coder", "name": "Coder"}]),
        );
        give(
            &mut app,
            Tag::Sources,
            json!({"providers": [{"id": "p1", "name": "One"}]}),
        );
        press(&mut app, &[Key::Char('4'), Key::Down, Key::Enter]);
        let asks = press(&mut app, &[Key::Down, Key::Enter]);
        assert_eq!(asks[0].method, "PUT");
        assert_eq!(asks[0].body.as_deref(), Some(r#"{"providerId":"p1"}"#));
        press(&mut app, &[Key::Enter]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].body.as_deref(), Some(r#"{"providerId":null}"#));
    }

    #[test]
    fn sources_are_not_read_on_the_clock() {
        let mut app = live();
        let asks = press(&mut app, &[Key::Char('4')]);
        assert!(paths(&asks).contains(&"/providers"));
        give(&mut app, Tag::Roles, json!([]));
        give(&mut app, Tag::Sources, json!({"providers": []}));
        assert!(!paths(&app.tick(2 * REFRESH_MS)).contains(&"/providers"));
        let asks = press(&mut app, &[Key::Char('r')]);
        assert!(paths(&asks).contains(&"/providers"));
    }

    #[test]
    fn the_world_follows_the_swarm_still_going() {
        let mut app = live();
        let asks = give(
            &mut app,
            Tag::Swarms,
            json!([
                {"id": "old", "status": "Completed", "hiveId": "h"},
                {"id": "now", "status": "Running", "hiveId": "h"}
            ]),
        );
        assert!(paths(&asks).contains(&"/runs/now"));
        give(
            &mut app,
            Tag::Hive("h".into()),
            json!({"creatureList": [{"id": "a", "name": "A", "dependsOn": []}]}),
        );
        give(
            &mut app,
            Tag::Swarm("now".into()),
            json!({"hiveId": "h", "steps": [{"creatureId": "a", "status": "Running"}]}),
        );
        let bodies = app.bodies();
        assert_eq!((bodies.len(), bodies[0].status.as_str()), (1, "Running"));
    }

    #[test]
    fn events_are_kept_once_each() {
        let mut app = live();
        let e = |t: i64| json!({"type": "X", "occurredAtEpochMillis": t});
        give(&mut app, Tag::Events("r".into()), json!([e(1), e(2)]));
        give(&mut app, Tag::Events("r".into()), json!([e(2), e(3)]));
        assert_eq!(app.events.len(), 3);
        give(&mut app, Tag::Events("s".into()), json!([e(9)]));
        assert_eq!(app.events.len(), 1);
    }
}
