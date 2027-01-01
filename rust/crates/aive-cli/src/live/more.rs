//! The More screen: desk sessions, proposals, schedules, packages,
//! repositories, local agents and settings, as the app tells them. The Store is
//! searched with `/`, a repository's state is read with `Enter`, and a session
//! may be removed.
//! With the second credential, schedules are switched and run, and the spend
//! caps, models, MCP servers and compute sharing are the keeper's to change.

use super::app::{Live, Row};
use super::form::{Field, Form, Input, Purpose, NAME_MAX};
use super::link::{segment, Ask, Tag};
use crate::input::Key;
use serde_json::{json, Value};

/// What the keeper alone reads: caps, models, MCP servers and compute.
const DEVICE: &str = "/keeper/device";
/// Every Source there is, on or off.
const SOURCES: &str = "/sources";
/// The paired app and the compute pool, read down the keeper's line: the
/// pairing code is among them.
const PAIRED: &str = "/devices";
/// The longest relay address, pool id or pairing code.
const ADDRESS_MAX: usize = 500;
/// The repository services a token is kept for.
const TOKENS: [(&str, &str); 2] = [("github", "GitHub"), ("gitlab", "GitLab")];
/// The Store's section.
const STORE: &str = "/packages";
/// The longest model name the app takes.
const MODEL_MAX: usize = 200;
/// The longest address or command of an MCP server, and the longest token.
const COMMAND_MAX: usize = 2_000;
const TOKEN_MAX: usize = 4_000;

/// What is read for the screen: path, the key its list is under, and the word
/// for one of them.
const SECTIONS: [(&str, &str, &str); 7] = [
    ("/proposals", "requests", "Proposal"),
    ("/schedules", "schedules", "Schedule"),
    ("/packages", "packages", "Package"),
    ("/repositories", "repositories", "Repository"),
    ("/agents", "agents", "Agent"),
    (SOURCES, "sources", "Source"),
    ("/settings", "", "Setting"),
];

fn text(value: &Value) -> String {
    match value {
        Value::String(s) => s.clone(),
        other => other.to_string(),
    }
}

/// The Store's list, narrowed to `query`.
pub(super) fn store_path(query: &str) -> String {
    if query.is_empty() {
        STORE.into()
    } else {
        format!("{STORE}?query={}", segment(query))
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
        let mut asks: Vec<Ask> = SECTIONS
            .iter()
            .filter(|(path, ..)| !self.listed.contains(path))
            .map(|(path, ..)| match *path {
                STORE => Ask::get(
                    Tag::Store(self.store_query.clone()),
                    store_path(&self.store_query),
                ),
                path => Ask::get(Tag::Listing(path), path),
            })
            .collect();
        if self.keeper && !self.listed.contains(&DEVICE) {
            let mut ask = Ask::get(Tag::Listing(DEVICE), DEVICE);
            ask.desk = true;
            asks.push(ask);
        }
        if self.approver && !self.listed.contains(&PAIRED) {
            asks.push(Ask::line(Tag::Listing(PAIRED), json!({ "devices": {} })));
        }
        asks
    }

    /// The Store's answer for `query`. One for an earlier search is dropped.
    pub(super) fn took_store(&mut self, query: &str, result: Result<Value, String>) {
        if query != self.store_query {
            return;
        }
        if let Ok(found) = &result {
            if !query.is_empty() && found["packages"].as_array().is_some_and(Vec::is_empty) {
                self.note = format!("Nothing in the Store for {query}.");
            }
        }
        self.listed.push(STORE);
        self.listings.insert(STORE, result);
        self.dirty = true;
    }

    /// Searches the Store anew.
    pub(super) fn find_packages(&mut self, query: &str) {
        self.store_query = query.to_owned();
        self.listed.retain(|p| *p != STORE);
        self.listings.remove(STORE);
    }

    /// `Enter` on the More screen: a repository's state is asked for.
    pub(super) fn more_open(&self, id: &str) -> Vec<Ask> {
        id.strip_prefix("/repositories:")
            .map(|repo| {
                let path = format!("/repositories/{}", segment(repo));
                vec![Ask::get(Tag::Repository(repo.into()), path)]
            })
            .unwrap_or_default()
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
                let item = match key {
                    "repositories" => self.repo_details.get(id).unwrap_or(item),
                    _ => item,
                };
                let id = if id.is_empty() {
                    format!("{path}:{i}")
                } else {
                    format!("{path}:{id}")
                };
                let mut name = first(item, &["name", "title", "label", "id"]).to_owned();
                if let Some(on) = item["on"].as_bool() {
                    name = format!("{name}  {}", if on { "on" } else { "off" });
                }
                if path == SOURCES {
                    let on = if item["enabled"] == false {
                        "off"
                    } else {
                        "on"
                    };
                    name = format!("{name}  {on}");
                }
                if let Some(installed) = item["installed"].as_bool() {
                    let state = match (installed, item["enabled"] == true) {
                        (false, _) => "not installed",
                        (true, true) => "on",
                        (true, false) => "off",
                    };
                    name = format!("{name}  {state}");
                }
                let status = first(item, &["status"]);
                if !status.is_empty() {
                    name = format!("{name}  {status}");
                }
                out.push((row(id, word, &name), item.clone()));
            }
        }
        // Kept down the keeper's line, so offered only where there is one.
        if self.approver {
            for (id, name) in TOKENS {
                let row = row(format!("token:{id}"), "Token", name);
                out.push((row, json!({ "id": id, "name": name })));
            }
        }
        match self.listings.get(PAIRED) {
            None => {}
            Some(Err(why)) => {
                let id = format!("error:{PAIRED}");
                out.push((row(id, "Devices", why), Value::String(why.clone())));
            }
            Some(Ok(devices)) => {
                let remote = &devices["remote"];
                let line = if remote["on"] == true {
                    "on: a paired app can send prompts and start swarms"
                } else {
                    "off"
                };
                out.push((row("dev:remote".into(), "Remote", line), remote.clone()));
                match devices.get("pool") {
                    None => {
                        let add = row("dev:pool".into(), "Pool", "none: join one");
                        out.push((add, Value::Null));
                    }
                    Some(pool) => {
                        let shares = if pool["share"] == true {
                            "takes work"
                        } else {
                            "takes no work"
                        };
                        let line = format!("{}  {shares}", first(pool, &["pool"]));
                        out.push((row("dev:pool".into(), "Pool", &line), pool.clone()));
                        let add = row("dev:pair".into(), "Pool", "pair a device");
                        out.push((add, Value::Null));
                    }
                }
                for node in devices["paired"].as_array().into_iter().flatten() {
                    let id = first(node, &["node"]);
                    let line = format!("{id}  {}", first(node, &["code"]));
                    out.push((row(format!("dev:node:{id}"), "Paired", &line), node.clone()));
                }
            }
        }
        match self.listings.get(DEVICE) {
            None => {}
            Some(Err(why)) => {
                let id = format!("error:{DEVICE}");
                out.push((row(id, "Device", why), Value::String(why.clone())));
            }
            Some(Ok(device)) => {
                if let Some(caps) = device.get("caps") {
                    for (id, key, over) in [
                        ("cap:run", "runUsd", "per swarm"),
                        ("cap:hour", "hourlyUsd", "per hour"),
                    ] {
                        let line = match caps[key].as_f64() {
                            Some(usd) => format!("{over}: ${usd}"),
                            None => format!("{over}: none"),
                        };
                        out.push((row(id.into(), "Cap", &line), caps.clone()));
                    }
                }
                for model in device["models"].as_array().into_iter().flatten() {
                    let chosen = first(model, &["model"]);
                    let chosen = if chosen.is_empty() {
                        "the app's choice"
                    } else {
                        chosen
                    };
                    let line = format!("{}: {chosen}", first(model, &["name", "id"]));
                    let id = format!("model:{}", first(model, &["id"]));
                    out.push((row(id, "Model", &line), model.clone()));
                }
                if self.approver && device.get("mcp").is_some() {
                    let add = row("mcp:+".into(), "MCP", "add a server");
                    out.push((add, Value::Null));
                }
                for server in device["mcp"].as_array().into_iter().flatten() {
                    let unasked = if server["runsUnasked"] == true {
                        "  (runs unasked)"
                    } else {
                        ""
                    };
                    let line = format!(
                        "{}  {}{unasked}",
                        first(server, &["name", "id"]),
                        first(server, &["at"])
                    );
                    let id = format!("mcp:{}", first(server, &["id"]));
                    out.push((row(id, "MCP", &line), server.clone()));
                }
                if let Some(compute) = device.get("compute") {
                    let line = if compute["sharing"] == true {
                        "sharing on"
                    } else {
                        "sharing off"
                    };
                    out.push((row("compute".into(), "Compute", line), compute.clone()));
                }
            }
        }
        out
    }

    /// `/`, `e`, `o`, `n`, `c` and `D` on the More screen.
    pub(super) fn more_key(&mut self, k: Key) -> Vec<Ask> {
        if k == Key::Char('/') {
            let field = Field::text("Search for", &self.store_query, NAME_MAX);
            let form = Form::new("Search the Store", Purpose::Find, vec![field]);
            self.note.clear();
            self.mode = super::app::Mode::Form(Box::new(form));
            return Vec::new();
        }
        let Some(chosen) = self.chosen_in_list() else {
            return Vec::new();
        };
        if chosen.starts_with("/sources:") || chosen.starts_with("token:") {
            return self.source_key(k, &chosen);
        }
        if chosen.starts_with("dev:") {
            return self.device_key(k, &chosen);
        }
        if !self.keeper || chosen.starts_with("session:") {
            if k == Key::Char('D') {
                self.remove_session();
            }
            return Vec::new();
        }
        let Some((_, item)) = self.items().into_iter().find(|(row, _)| row.id == chosen) else {
            return Vec::new();
        };
        let keeper = |method: &'static str, path: String, body: Option<Value>, done: &str| {
            let mut ask = match body {
                Some(body) => Ask::act(method, path, body, done),
                None => Ask::bare(method, path, done),
            };
            ask.desk = true;
            ask
        };
        let name = first(&item, &["name", "id"]).to_owned();
        if let Some(id) = chosen.strip_prefix("/schedules:") {
            let path = format!("/keeper/schedules/{}", segment(id));
            match k {
                Key::Char('o') => {
                    let on = item["on"] != true;
                    return vec![keeper(
                        "POST",
                        format!("{path}/on"),
                        Some(json!({ "on": on })),
                        "Done.",
                    )];
                }
                Key::Char('n') => {
                    let ask = keeper("POST", format!("{path}/run"), None, "Asked.");
                    self.ask_first(format!("Run {name} now?"), ask);
                }
                _ => {}
            }
        } else if chosen.starts_with("cap:") && k == Key::Char('e') {
            let fields: Vec<Field> = [("Per swarm, $", "runUsd"), ("Per hour, $", "hourlyUsd")]
                .into_iter()
                .map(|(label, key)| {
                    let now = item[key]
                        .as_f64()
                        .map_or_else(String::new, |v| v.to_string());
                    Field::text(label, &now, NAME_MAX)
                })
                .collect();
            let was = fields.clone();
            let mut form = Form::new("Spend caps", Purpose::Caps { was }, fields);
            form.notes = vec![
                "Empty is no cap.".into(),
                "A swarm already stopped for spend stays stopped until lifted in the app.".into(),
            ];
            self.note.clear();
            self.mode = super::app::Mode::Form(Box::new(form));
        } else if let Some(source) = chosen.strip_prefix("model:") {
            if k == Key::Char('e') {
                let fields = vec![
                    Field::text("Model", first(&item, &["model"]), MODEL_MAX),
                    Field::text("Thinking", first(&item, &["thinking"]), NAME_MAX),
                ];
                let was = fields.clone();
                let mut form = Form::new(
                    format!("Model of {name}"),
                    Purpose::Model {
                        source: source.into(),
                        was,
                    },
                    fields,
                );
                form.notes = vec!["Empty leaves it to the app.".into()];
                self.note.clear();
                self.mode = super::app::Mode::Form(Box::new(form));
            }
        } else if chosen == "mcp:+" {
            if k == Key::Char('e') {
                self.add_server();
            }
        } else if let Some(id) = chosen.strip_prefix("mcp:") {
            let path = format!("/keeper/mcp/{}", segment(id));
            match k {
                // Down the keeper's line only: it lets a tool run with no question.
                Key::Char('o') if self.approver => {
                    let unasked = item["runsUnasked"] != true;
                    let message = json!({ "mcp": { "id": id, "unasked": unasked } });
                    let ask = Ask::line(Tag::Done("Done.".into()), message);
                    if !unasked {
                        return vec![ask];
                    }
                    self.ask_first(format!("Let {name} run its tools without asking?"), ask);
                }
                Key::Char('c') => {
                    self.note = "Checking.".into();
                    return vec![keeper("POST", format!("{path}/check"), None, "Checked.")];
                }
                Key::Char('D') => {
                    let ask = keeper("DELETE", path, None, "Removed.");
                    self.ask_first(format!("Remove the MCP server {name}?"), ask);
                }
                _ => {}
            }
        } else if chosen == "compute" && k == Key::Char('o') {
            let share = item["sharing"] != true;
            let ask = keeper(
                "POST",
                "/keeper/compute".into(),
                Some(json!({ "share": share })),
                "Done.",
            );
            if share {
                self.ask_first(
                    "Let paired devices use this computer's compute?".into(),
                    ask,
                );
            } else {
                return vec![ask];
            }
        }
        Vec::new()
    }

    /// The paired app (`o` on or off, `n` a new code), the pool (`e` join or
    /// change, `D` leave, `e` pair a device) and a paired device (`D`). Each
    /// goes down the keeper's line and is taken up when the engine starts again.
    fn device_key(&mut self, k: Key, chosen: &str) -> Vec<Ask> {
        let Some((_, item)) = self.items().into_iter().find(|(row, _)| row.id == chosen) else {
            return Vec::new();
        };
        let change = |body: Value| Ask::line(Tag::Source, json!({ "devices": body }));
        match (chosen, k) {
            ("dev:remote", Key::Char('o')) => {
                let on = item["on"] != true;
                let ask = change(json!({ "remote": on }));
                let question = if on {
                    "Let an app that has the code send prompts and start swarms here?"
                } else {
                    "Switch remote access off and drop its code?"
                };
                self.ask_first(question.into(), ask);
            }
            ("dev:remote", Key::Char('n')) if item["on"] == true => {
                let ask = change(json!({ "newCode": true }));
                self.ask_first("Make a new code? The old one stops working.".into(), ask);
            }
            ("dev:pool", Key::Char('e')) => self.pool_form(&item),
            ("dev:pool", Key::Char('D')) if !item.is_null() => {
                let ask = change(json!({ "leave": true }));
                self.ask_first("Leave the compute pool?".into(), ask);
            }
            ("dev:pair", Key::Char('e')) => {
                let fields = vec![
                    Field::text("Its node id", "", ADDRESS_MAX),
                    Field::text("Its pairing code", "", ADDRESS_MAX),
                ];
                let mut form = Form::new("Pair a device", Purpose::Pair, fields);
                form.notes = vec![
                    "Both are shown on the other device. Pair this one there too.".into(),
                    "A paired device is sent steps, and may send them here.".into(),
                ];
                self.note.clear();
                self.mode = super::app::Mode::Form(Box::new(form));
            }
            (_, Key::Char('D')) if chosen.starts_with("dev:node:") => {
                let node = first(&item, &["node"]).to_owned();
                let ask = change(json!({ "unpair": node }));
                self.ask_first(format!("Unpair {node}?"), ask);
            }
            _ => {}
        }
        Vec::new()
    }

    /// The form that joins a compute pool, or changes the one joined.
    fn pool_form(&mut self, now: &Value) {
        let mut token = Field::text("Pool token", "", TOKEN_MAX);
        token.hidden = true;
        let share = Field::new("Take work", Input::Flag(now["share"] == true));
        let fields = vec![
            Field::text("Relay", first(now, &["relay"]), ADDRESS_MAX),
            Field::text("Pool id", first(now, &["pool"]), ADDRESS_MAX),
            Field::text("This computer", first(now, &["name"]), NAME_MAX),
            token,
            Field::text("Invite code", "", ADDRESS_MAX),
            share,
        ];
        let mut form = Form::new("Compute pool", Purpose::Pool, fields);
        form.notes = vec![
            "An empty token keeps the one saved. The invite is needed once, to join.".into(),
            "Work taken here is repository operations on this engine's projects.".into(),
        ];
        self.note.clear();
        self.mode = super::app::Mode::Form(Box::new(form));
    }

    /// The form that adds an MCP server.
    fn add_server(&mut self) {
        let mut token = Field::text("Token", "", TOKEN_MAX);
        token.hidden = true;
        let fields = vec![
            Field::text("Name", "", NAME_MAX),
            Field::text("Address or command", "", COMMAND_MAX),
            token,
        ];
        let mut form = Form::new("Add an MCP server", Purpose::McpServer, fields);
        form.notes = vec![
            "An https:// address, or the command that starts a server on this computer.".into(),
            "A token is for an address only.".into(),
        ];
        self.note.clear();
        self.mode = super::app::Mode::Form(Box::new(form));
    }

    /// `o` switches a Source, `e` keeps a key for it and `D` forgets it.
    fn source_key(&mut self, k: Key, chosen: &str) -> Vec<Ask> {
        if !matches!(k, Key::Char('o' | 'e' | 'D')) {
            return Vec::new();
        }
        if !self.approver {
            self.note = if self.owned {
                "That needs your terminal passphrase: start aive-cli again and type it."
            } else {
                "Not changed from here: use `aive sources` where the engine runs, or the app."
            }
            .into();
            return Vec::new();
        }
        let Some((_, item)) = self.items().into_iter().find(|(row, _)| row.id == chosen) else {
            return Vec::new();
        };
        let id = first(&item, &["id"]).to_owned();
        let name = first(&item, &["name", "id"]).to_owned();
        let token = chosen.starts_with("token:");
        match k {
            Key::Char('o') if !token => {
                let on = item["enabled"] == false;
                let message = json!({ "source": { "id": id, "on": on } });
                return vec![Ask::line(Tag::Source, message)];
            }
            Key::Char('e') => {
                self.note.clear();
                self.mode = super::app::Mode::Secret {
                    source: id,
                    name,
                    text: String::new(),
                };
            }
            Key::Char('D') => {
                let message = json!({ "source": { "id": id, "forget": true } });
                let ask = Ask::line(Tag::Source, message);
                self.ask_first(format!("Forget the key kept for {name}?"), ask);
            }
            _ => {}
        }
        Vec::new()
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

#[cfg(test)]
mod tests {
    use super::super::app::Mode;
    use super::super::link::Answer;
    use super::*;
    use crate::input::Input as In;

    fn press(app: &mut Live, keys: &[Key]) -> Vec<Ask> {
        keys.iter()
            .flat_map(|k| app.handle(In::Key(*k), 0))
            .collect()
    }

    fn more(path: &'static str, value: Value) -> Live {
        let mut app = Live::new(false, (80, 24), 2.0);
        app.keeper = true;
        press(&mut app, &[Key::Char('6')]);
        app.answered(
            Answer {
                tag: Tag::Listing(path),
                result: Ok(value),
            },
            0,
        );
        press(&mut app, &[Key::Down]);
        app
    }

    #[test]
    fn a_schedule_is_switched_at_once_and_run_only_after_a_yes() {
        let listed = json!({ "schedules": [{ "id": "s", "name": "Nightly", "on": false }] });
        let mut app = more("/schedules", listed);
        let asks = press(&mut app, &[Key::Char('o')]);
        assert_eq!(asks[0].path, "/keeper/schedules/s/on");
        assert_eq!(asks[0].body.as_deref(), Some(r#"{"on":true}"#));
        assert!(asks[0].desk);
        assert!(press(&mut app, &[Key::Char('n')]).is_empty());
        assert!(matches!(app.mode, Mode::Confirm { .. }));
        app.drawn();
        let asks = press(&mut app, &[Key::Char('y')]);
        assert_eq!(asks[0].path, "/keeper/schedules/s/run");
    }

    #[test]
    fn only_the_cap_changed_is_sent_and_none_is_null() {
        let mut app = more(
            DEVICE,
            json!({ "caps": { "runUsd": 2.0, "hourlyUsd": null } }),
        );
        press(&mut app, &[Key::Char('e'), Key::Backspace]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].path, "/keeper/caps");
        assert_eq!(asks[0].body.as_deref(), Some(r#"{"runUsd":null}"#));
    }

    #[test]
    fn an_mcp_server_is_removed_only_after_a_yes() {
        let device = json!({ "mcp": [{ "id": "m", "name": "Files", "at": "npx" }] });
        let mut app = more(DEVICE, device);
        assert!(press(&mut app, &[Key::Char('D')]).is_empty());
        app.drawn();
        let asks = press(&mut app, &[Key::Char('y')]);
        assert_eq!(
            (asks[0].method, &asks[0].path[..]),
            ("DELETE", "/keeper/mcp/m")
        );
        assert!(asks[0].desk);
    }

    #[test]
    fn the_store_is_searched_and_an_older_answer_is_dropped() {
        let mut app = more("/schedules", json!({ "schedules": [] }));
        press(
            &mut app,
            &[
                Key::Char('/'),
                Key::Char('i'),
                Key::Char('n'),
                Key::Char('k'),
            ],
        );
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].path, "/packages?query=ink");
        app.took_store("", Ok(json!({ "packages": [{ "id": "old" }] })));
        assert!(app.more_rows().is_empty());
        app.took_store(
            "ink",
            Ok(json!({ "packages": [{ "id": "p", "name": "Ink" }] })),
        );
        assert_eq!(app.more_rows().len(), 1);
    }

    #[test]
    fn a_repository_is_read_on_enter_and_shown_in_full() {
        let listed = json!({ "repositories": [{ "id": "r", "name": "o/n" }] });
        let mut app = more("/repositories", listed);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].path, "/repositories/r");
        app.answered(
            Answer {
                tag: Tag::Repository("r".into()),
                result: Ok(json!({ "repository": { "id": "r", "branch": "main" } })),
            },
            0,
        );
        assert!(app.more_detail().contains(&"branch: main".to_owned()));
    }

    #[test]
    fn a_source_is_switched_and_given_a_key_down_the_keepers_line() {
        let listed = json!({ "sources": [{ "id": "openai", "name": "OpenAI", "enabled": true }] });
        let mut app = more("/sources", listed);
        assert!(press(&mut app, &[Key::Char('o')]).is_empty());
        assert!(app.note.contains("aive sources"), "{}", app.note);

        app.approver = true;
        let asks = press(&mut app, &[Key::Char('o')]);
        assert_eq!(asks[0].method, super::super::link::LINE);
        assert_eq!(
            serde_json::from_str::<Value>(asks[0].body.as_deref().unwrap()).unwrap(),
            json!({ "source": { "id": "openai", "on": false } })
        );
        let typed = [Key::Char('e'), Key::Char('s'), Key::Char('k'), Key::Enter];
        let asks = press(&mut app, &typed);
        assert_eq!(
            serde_json::from_str::<Value>(asks[0].body.as_deref().unwrap()).unwrap(),
            json!({ "source": { "id": "openai", "secret": "sk" } })
        );
        assert_eq!(app.mode, Mode::Browse);
    }

    #[test]
    fn a_server_is_added_only_down_the_keepers_line() {
        let mut app = more(DEVICE, json!({ "mcp": [] }));
        app.approver = true;
        app.cursor[super::super::app::Screen::More as usize] = Some("mcp:+".into());
        press(&mut app, &[Key::Char('e'), Key::Char('n'), Key::Down]);
        press(&mut app, &[Key::Char('x'), Key::Down, Key::Char('t')]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].method, super::super::link::LINE);
        assert_eq!(
            serde_json::from_str::<Value>(asks[0].body.as_deref().unwrap()).unwrap(),
            json!({ "mcp": { "add": { "name": "n", "at": "x", "token": "t" } } })
        );
    }

    #[test]
    fn remote_access_is_switched_only_after_a_yes_and_down_the_keepers_line() {
        let mut app = more(PAIRED, json!({ "remote": { "on": false }, "paired": [] }));
        app.cursor[super::super::app::Screen::More as usize] = Some("dev:remote".into());
        assert!(press(&mut app, &[Key::Char('o')]).is_empty());
        app.drawn();
        let asks = press(&mut app, &[Key::Char('y')]);
        assert_eq!(asks[0].method, super::super::link::LINE);
        assert_eq!(
            serde_json::from_str::<Value>(asks[0].body.as_deref().unwrap()).unwrap(),
            json!({ "devices": { "remote": true } })
        );
    }

    #[test]
    fn without_the_second_credential_nothing_is_offered() {
        let listed = json!({ "schedules": [{ "id": "s", "name": "Nightly", "on": false }] });
        let mut app = more("/schedules", listed);
        app.keeper = false;
        assert!(press(&mut app, &[Key::Char('o'), Key::Char('n')]).is_empty());
        assert_eq!(app.mode, Mode::Browse);
        assert!(app.listing_reads().iter().all(|a| a.path != DEVICE));
    }
}
