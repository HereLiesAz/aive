//! Making and changing hives and creatures, and what is asked before something
//! is taken away.

use super::app::{Live, Mode, Screen};
use super::form::{
    criteria, length, slug, Choice, Field, Form, Input, Outcome, Purpose, CRITERION_MAX, NAME_MAX,
    OBJECTIVE_MAX,
};
use super::link::{segment, Ask, Tag};
use crate::input::Key;
use serde_json::{json, Value};

const CRITERIA: &str = "Done when (; between)";
const APPS_OWN: &str = "Only hives made in the app or over this interface can be changed here.";

fn s<'a>(v: &'a Value, key: &str) -> &'a str {
    v.get(key).and_then(Value::as_str).unwrap_or_default()
}

fn strings(v: &Value, key: &str) -> Vec<String> {
    v[key]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(|x| x.as_str().map(str::to_owned))
        .collect()
}

/// A text field, shown only where sending it back would lose part of it: too
/// long, cut short by the app, or with a key masked.
fn kept(label: &'static str, text: &str, max: usize) -> Field {
    if length(text) > max || text.ends_with('…') || text.contains("[redacted]") {
        return Field::new(label, Input::Fixed(text.into()));
    }
    Field::text(label, text, max)
}

fn flag(on: bool) -> Field {
    Field::new("Ask me first", Input::Flag(on))
}

/// A role a hive made here may use: an agent that cannot change a repository or
/// run commands. The app refuses the others.
fn usable(role: &Value) -> bool {
    let source = s(role, "executionSource");
    (source.is_empty() || source == "Agent")
        && strings(role, "capabilitiesRequired").iter().all(|c| {
            !matches!(
                c.as_str(),
                "RepositoryWrite" | "ShellExecution" | "PullRequestCreation"
            )
        })
}

/// The queen's role id.
const QUEEN: &str = "orchestrator";

/// A drafted creature as `POST /hives` takes it.
fn drafted(c: &Value) -> Value {
    let mut out = json!({
        "id": slug(s(c, "id")),
        "name": s(c, "name"),
        "objective": s(c, "objective"),
        "dependsOn": strings(c, "dependsOn").iter().map(|d| slug(d)).collect::<Vec<_>>(),
    });
    let human = c["requiresHumanApproval"].as_bool() == Some(true);
    if !s(c, "roleId").is_empty() {
        out["roleId"] = s(c, "roleId").into();
        out["requiresHumanApproval"] = human.into();
    } else if human {
        out["kind"] = "approval".into();
    }
    out
}

impl Live {
    /// The hive whose creatures are listed.
    pub fn inside_hive(&self) -> Option<&str> {
        self.open_hive.as_deref().filter(|_| self.inside)
    }

    fn creatures(&self, hive: &str) -> &[Value] {
        self.hive_details
            .get(hive)
            .and_then(|d| d["creatureList"].as_array())
            .map_or(&[], Vec::as_slice)
    }

    fn open_form(&mut self, form: Form) {
        self.note.clear();
        self.mode = Mode::Form(Box::new(form));
    }

    fn usable_roles(&self, now: &str) -> Vec<Choice> {
        self.roles
            .iter()
            .filter(|r| usable(r) || s(r, "id") == now)
            .map(|r| Choice {
                id: s(r, "id").into(),
                name: s(r, "name").into(),
            })
            .collect()
    }

    /// The queen's creature: a hive cannot start without her.
    fn queen(&self) -> Option<Value> {
        let role = self
            .roles
            .iter()
            .find(|r| s(r, "id") == QUEEN && usable(r))?;
        let (name, about) = (s(role, "name"), s(role, "description"));
        let objective = if about.is_empty() { name } else { about };
        Some(json!({ "name": name, "objective": objective, "roleId": QUEEN }))
    }

    /// The role field, holding `now`; a role no longer listed is still offered.
    fn roles_field(&self, now: &str) -> Field {
        let mut of = self.usable_roles(now);
        if !now.is_empty() && of.iter().all(|c| c.id != now) {
            of.push(Choice {
                id: now.into(),
                name: now.into(),
            });
        }
        let at = of.iter().position(|c| c.id == now).unwrap_or(0);
        Field::new("Role", Input::One { of, at })
    }

    fn after_field(&self, hive: &str, myself: &str, now: &[String]) -> Field {
        let of: Vec<Choice> = self
            .creatures(hive)
            .iter()
            .filter(|c| s(c, "id") != myself)
            .map(|c| Choice {
                id: s(c, "id").into(),
                name: s(c, "name").into(),
            })
            .collect();
        let on = of.iter().map(|c| now.contains(&c.id)).collect();
        Field::new("After", Input::Any { of, on, at: 0 })
    }

    /// False, with a note, when the app has said the hive is not to be changed.
    fn changeable(&mut self, hive: &str) -> bool {
        let listed = self.hives.iter().find(|h| s(h, "id") == hive);
        let refused = listed.is_some_and(|h| h["authoredInApp"] == false)
            || self
                .hive_details
                .get(hive)
                .is_some_and(|d| d["editableOverControl"] == false);
        if refused {
            self.note = APPS_OWN.into();
        }
        !refused
    }

    /// `n`, `d`, `e`, `a` and `D` on the Hives screen.
    pub(super) fn hive_key(&mut self, k: Key) {
        let inside = self.inside_hive().map(str::to_owned);
        match (k, inside) {
            (Key::Char('S'), _) => self.start_with(),
            (Key::Char('n'), None) => self.new_hive(),
            (Key::Char('d'), None) => self.draft(),
            (Key::Char('e'), None) => self.edit_hive(),
            (Key::Char('D'), None) => self.delete_hive(),
            (Key::Char('a'), Some(hive)) => self.add_creature(hive),
            (Key::Char('e'), Some(hive)) => self.edit_creature(hive),
            (Key::Char('D'), Some(hive)) => self.remove_creature(&hive),
            _ => {}
        }
    }

    fn new_hive(&mut self) {
        if self.roles.is_empty() {
            self.note = "The roles are not read yet.".into();
            return;
        }
        if self.usable_roles("").is_empty() {
            self.note = "No role can be used from a terminal.".into();
            return;
        }
        let fields = vec![
            Field::text("Name", "", NAME_MAX),
            Field::text("About", "", OBJECTIVE_MAX),
            Field::text("First creature", "", NAME_MAX),
            Field::text("Its objective", "", OBJECTIVE_MAX),
            self.roles_field(""),
        ];
        let purpose = Purpose::NewHive {
            queen: self.queen(),
        };
        let mut form = Form::new("A new hive", purpose, fields);
        form.notes = vec!["The queen is added to it.".into()];
        self.open_form(form);
    }

    fn draft(&mut self) {
        if let Some(form) = self.drafted.take() {
            self.open_form(*form);
        } else if self.draft_value.is_some() {
            if self.roles.is_empty() {
                self.note = "The roles are not read yet.".into();
            } else if let Some(value) = self.draft_value.take() {
                let form = self.draft_form(&value);
                self.open_form(form);
            }
        } else if self.drafting {
            self.note = "The queen is still drafting.".into();
        } else {
            let fields = vec![Field::text("What is the swarm for?", "", OBJECTIVE_MAX)];
            self.open_form(Form::new("Draft with the queen", Purpose::Draft, fields));
        }
    }

    /// Keeps the queen's draft until `d` asks for it: a form that opened by
    /// itself could be saved by a key meant for the list.
    pub(super) fn take_draft(&mut self, value: &Value) {
        self.drafting = false;
        self.asked = None;
        self.dirty = true;
        self.draft_value = Some(value.clone());
        self.note = "The draft is ready: d on Hives shows it.".into();
    }

    /// The draft to look through: a name, each creature with its role, and
    /// what it does under it.
    fn draft_form(&self, value: &Value) -> Form {
        let raw = value["creatures"].as_array().map_or(&[][..], Vec::as_slice);
        let creatures: Vec<Value> = raw.iter().map(drafted).collect();
        let name: String = s(value, "suggestedName").chars().take(NAME_MAX).collect();
        let mut fields = vec![Field::text("Name", &name, NAME_MAX)];
        for c in &creatures {
            let role = s(c, "roleId");
            let input = if c["kind"] == "approval" {
                Input::Fixed("an approval gate".into())
            } else {
                let mut of = self.usable_roles("");
                let at = of.iter().position(|r| r.id == role);
                if at.is_none() {
                    // Not swapped for another without being chosen.
                    let name = if role.is_empty() {
                        "choose a role".into()
                    } else {
                        format!("choose: {role} cannot be used here")
                    };
                    of.insert(
                        0,
                        Choice {
                            id: String::new(),
                            name,
                        },
                    );
                }
                Input::One {
                    of,
                    at: at.unwrap_or(0),
                }
            };
            let mut field = Field::new(s(c, "name").to_owned(), input);
            let after: Vec<&str> = creatures
                .iter()
                .filter(|other| strings(c, "dependsOn").iter().any(|d| d == s(other, "id")))
                .map(|other| s(other, "name"))
                .collect();
            let mut about = s(c, "objective").to_owned();
            if !after.is_empty() {
                about = format!("{about}\nafter {}", after.join(", "));
            }
            if c["requiresHumanApproval"] == true {
                about.push_str("\nasks you first");
            }
            field.about = about;
            fields.push(field);
        }
        fields.push(Field::new("Throw this draft away", Input::Flag(false)));
        let purpose = Purpose::SaveDraft {
            creatures,
            queen: self.queen(),
        };
        let mut form = Form::new("The queen's draft (nothing is saved yet)", purpose, fields);
        form.notes = strings(value, "notes");
        form.notes
            .push("The queen is added if it lacks her.".into());
        form
    }

    /// The chosen hive's row, when it may be changed.
    fn hive_row(&mut self) -> Option<Value> {
        let id = self.chosen_in_list()?;
        if !self.changeable(&id) {
            return None;
        }
        self.hives.iter().find(|h| s(h, "id") == id).cloned()
    }

    fn edit_hive(&mut self) {
        let Some(hive) = self.hive_row() else { return };
        let was = vec![
            kept("Name", s(&hive, "name"), NAME_MAX),
            kept("About", s(&hive, "description"), OBJECTIVE_MAX),
        ];
        let purpose = Purpose::EditHive {
            id: s(&hive, "id").into(),
            was: was.clone(),
        };
        self.open_form(Form::new("Change the hive", purpose, was));
    }

    fn delete_hive(&mut self) {
        let Some(hive) = self.hive_row() else { return };
        let question = format!(
            "Delete the hive {}? Its past swarms are kept.",
            s(&hive, "name")
        );
        let path = format!("/hives/{}", segment(s(&hive, "id")));
        self.ask_first(question, Ask::bare("DELETE", path, "Deleted."));
    }

    fn add_creature(&mut self, hive: String) {
        if !self.changeable(&hive) {
            return;
        }
        if self.roles.is_empty() {
            self.note = "The roles are not read yet.".into();
            return;
        }
        let fields = vec![
            Field::text("Name", "", NAME_MAX),
            Field::text("Objective", "", OBJECTIVE_MAX),
            self.roles_field(""),
            self.after_field(&hive, "", &[]),
            flag(false),
            Field::text(CRITERIA, "", OBJECTIVE_MAX),
        ];
        self.open_form(Form::new(
            "A new creature",
            Purpose::AddCreature { hive },
            fields,
        ));
    }

    fn chosen_creature(&self, hive: &str) -> Option<Value> {
        let id = self.chosen_in_list()?;
        self.creatures(hive)
            .iter()
            .find(|c| s(c, "id") == id)
            .cloned()
    }

    fn edit_creature(&mut self, hive: String) {
        let Some(c) = self.chosen_creature(&hive) else {
            return;
        };
        if !self.changeable(&hive) {
            return;
        }
        let id = s(&c, "id").to_owned();
        let kind = s(&c, "kind");
        if kind != "agent" && kind != "approval" {
            self.note = "This creature is changed in the app.".into();
            return;
        }
        let role = if kind == "agent" {
            self.roles_field(s(&c, "roleId"))
        } else {
            Field::new("Role", Input::Fixed("an approval gate".into()))
        };
        let approval = if kind == "approval" || s(&c, "approval") == "human" {
            Field::new(
                "Ask me first",
                Input::Fixed("yes (removed only in the app)".into()),
            )
        } else {
            flag(false)
        };
        let list = strings(&c, "acceptanceCriteria");
        let joined = list.join("; ");
        // Shown only where one line would not give the same conditions back.
        let criteria = if criteria(&joined) != list
            || list
                .iter()
                .any(|c| length(c) > CRITERION_MAX || c.ends_with('…'))
        {
            Field::new(CRITERIA, Input::Fixed(joined))
        } else {
            kept(CRITERIA, &joined, OBJECTIVE_MAX)
        };
        let was = vec![
            kept("Name", s(&c, "name"), NAME_MAX),
            kept("Objective", s(&c, "objective"), OBJECTIVE_MAX),
            role,
            self.after_field(&hive, &id, &strings(&c, "dependsOn")),
            approval,
            criteria,
        ];
        let purpose = Purpose::EditCreature {
            hive,
            id,
            was: was.clone(),
        };
        self.open_form(Form::new("Change the creature", purpose, was));
    }

    fn remove_creature(&mut self, hive: &str) {
        let Some(c) = self.chosen_creature(hive) else {
            return;
        };
        if !self.changeable(hive) {
            return;
        }
        let question = format!("Remove the creature {}?", s(&c, "name"));
        let path = format!(
            "/hives/{}/creatures/{}",
            segment(hive),
            segment(s(&c, "id"))
        );
        self.ask_first(question, Ask::bare("DELETE", path, "Removed."));
    }

    /// `D` on a desk session.
    pub(super) fn remove_session(&mut self) {
        let chosen = self.chosen_in_list();
        let Some(id) = chosen.as_deref().and_then(|c| c.strip_prefix("session:")) else {
            return;
        };
        let label = self.desk_view["sessions"]
            .as_array()
            .into_iter()
            .flatten()
            .find(|x| s(x, "id") == id)
            .map(|x| s(x, "label"))
            .filter(|l| !l.is_empty())
            .unwrap_or(id);
        let question = format!("Remove the session {label} from the desk?");
        let path = format!("/desk/sessions/{}/remove", segment(id));
        let mut ask = Ask::bare("POST", path, "Removed.");
        ask.desk = true;
        self.ask_first(question, ask);
    }

    pub(super) fn ask_first(&mut self, question: String, ask: Ask) {
        self.note.clear();
        self.mode = Mode::Confirm {
            question,
            ask: Box::new(ask),
            shown: false,
        };
    }

    /// A refused form comes back as it was, once the keys are free.
    pub(super) fn bring_back(&mut self) {
        if self.mode != Mode::Browse {
            return;
        }
        if let Some((why, form)) = self.returned.pop_front() {
            self.mode = Mode::Form(form);
            self.note = why;
            self.dirty = true;
        }
    }

    /// Keys while a form is open.
    pub(super) fn fill(&mut self, k: Key, mut form: Box<Form>) -> Vec<Ask> {
        match form.key(k) {
            Outcome::Closed => {
                // A draft took the queen some work: leaving does not lose it.
                if matches!(form.purpose, Purpose::SaveDraft { .. }) {
                    self.drafted = Some(form);
                    self.note = "Kept: d shows it again.".into();
                }
                return Vec::new();
            }
            Outcome::Dropped => {
                self.note = "Thrown away.".into();
                return Vec::new();
            }
            Outcome::Wanting(why) => self.note = why,
            Outcome::Send(ask) => {
                // Kept until the app agrees, so a refusal loses nothing.
                if ask.tag == Tag::Draft {
                    self.drafting = true;
                    self.note = "The queen is drafting.".into();
                    self.asked = Some(form);
                } else if matches!(form.purpose, Purpose::Find) {
                    self.find_packages(form.fields[0].typed());
                    self.note.clear();
                } else if matches!(form.purpose, Purpose::Search { .. }) {
                    self.search_recall(form.fields[0].typed());
                    self.note.clear();
                } else {
                    self.note = "Sent.".into();
                    self.sent.push_back((ask.tag.clone(), form));
                }
                return vec![*ask];
            }
            Outcome::Open => {}
        }
        self.mode = Mode::Form(form);
        Vec::new()
    }

    /// What a change to hives did to what is on screen.
    pub(super) fn changed(&mut self, done: &str, value: &Value) {
        if let Some(gone) = value.get("deleted").and_then(Value::as_str) {
            self.hive_details.remove(gone);
            if self.open_hive.as_deref() == Some(gone) {
                self.open_hive = None;
                self.inside = false;
            }
        }
        if value.get("creatureList").is_none() {
            return;
        }
        let id = s(value, "id").to_owned();
        self.hive_details.insert(id.clone(), value.clone());
        // A new hive is opened.
        if done == "Made." && self.screen == Screen::Hives {
            self.cursor[Screen::Hives as usize] = Some(id.clone());
            self.open_hive = Some(id);
            self.inside = true;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::input::Input as Event;
    use crate::live::link::Answer;

    fn live() -> Live {
        let mut app = Live::new(true, (100, 30), 2.0);
        give(
            &mut app,
            Tag::Hives,
            json!([{"id": "h", "name": "Site", "authoredInApp": true}]),
        );
        give(
            &mut app,
            Tag::Roles,
            json!([{"id": "coder", "name": "Coder"}]),
        );
        app
    }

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

    fn detail() -> Value {
        json!({"id": "h", "name": "Site", "editableOverControl": true, "creatureList": [
            {"id": "a", "name": "A", "kind": "agent", "roleId": "coder", "dependsOn": []},
            {"id": "b", "name": "B", "kind": "agent", "roleId": "coder", "dependsOn": ["a"]},
        ]})
    }

    fn body(ask: &Ask) -> Value {
        serde_json::from_str(ask.body.as_deref().unwrap()).unwrap()
    }

    #[test]
    fn a_creature_goes_only_after_a_yes() {
        let mut app = live();
        press(&mut app, &[Key::Char('2'), Key::Down, Key::Enter]);
        give(&mut app, Tag::Hive("h".into()), detail());
        assert_eq!(app.rows().len(), 2);
        let removal = [Key::Down, Key::Down, Key::Char('D')];
        press(&mut app, &removal);
        assert!(press(&mut app, &[Key::Enter]).is_empty());
        // A yes typed ahead of the question removes nothing.
        assert!(press(&mut app, &[Key::Char('D'), Key::Char('y')]).is_empty());
        app.drawn();
        let asks = press(&mut app, &[Key::Char('y')]);
        assert_eq!(
            (asks[0].method, asks[0].path.as_str()),
            ("DELETE", "/hives/h/creatures/b")
        );
        press(&mut app, &[Key::Esc]);
        assert_eq!(app.rows().len(), 1, "back to the hives");
    }

    #[test]
    fn a_hive_the_app_guards_opens_no_form() {
        let mut app = live();
        give(
            &mut app,
            Tag::Hives,
            json!([{"id": "h", "name": "Site", "authoredInApp": false}]),
        );
        press(&mut app, &[Key::Char('2'), Key::Down, Key::Char('e')]);
        assert_eq!(app.mode, Mode::Browse);
        assert_eq!(app.note, APPS_OWN);
        assert!(press(&mut app, &[Key::Char('D'), Key::Char('y')]).is_empty());
    }

    #[test]
    fn a_refused_form_comes_back_as_it_was() {
        let mut app = live();
        press(&mut app, &[Key::Char('2'), Key::Down, Key::Char('e')]);
        let asks = press(&mut app, &[Key::Char('!'), Key::Enter]);
        assert_eq!(body(&asks[0]), json!({"name": "Site!"}));
        assert_eq!(app.mode, Mode::Browse);
        app.answered(
            Answer {
                tag: asks[0].tag.clone(),
                result: Err("No.".into()),
            },
            0,
        );
        let Mode::Form(form) = &app.mode else {
            panic!("the form is gone")
        };
        assert_eq!(form.fields[0].shown(false), "Site!");
        assert_eq!(app.note, "No.");
    }

    #[test]
    fn a_refused_form_waits_while_the_keys_are_busy() {
        let mut app = live();
        press(&mut app, &[Key::Char('2'), Key::Down, Key::Char('e')]);
        let asks = press(&mut app, &[Key::Char('!'), Key::Enter]);
        press(&mut app, &[Key::Char('n')]);
        app.answered(
            Answer {
                tag: asks[0].tag.clone(),
                result: Err("No.".into()),
            },
            0,
        );
        let title = |app: &Live| match &app.mode {
            Mode::Form(form) => form.title.clone(),
            other => panic!("no form: {other:?}"),
        };
        assert_eq!(title(&app), "A new hive");
        press(&mut app, &[Key::Esc]);
        assert_eq!(title(&app), "Change the hive");
    }

    #[test]
    fn a_new_hive_gets_the_queen_and_only_usable_roles() {
        let mut app = live();
        give(
            &mut app,
            Tag::Roles,
            json!([
                {"id": "engineer", "name": "Engineer", "capabilitiesRequired": ["RepositoryWrite"]},
                {"id": "coder", "name": "Coder", "executionSource": "Agent"},
                {"id": "orchestrator", "name": "Orchestrator", "description": "Leads."},
            ]),
        );
        press(&mut app, &[Key::Char('2'), Key::Char('n'), Key::Char('H')]);
        press(&mut app, &[Key::Down, Key::Down, Key::Char('c')]);
        let asks = press(&mut app, &[Key::Enter]);
        let sent = body(&asks[0]);
        assert_eq!(sent["creatures"][0]["roleId"], "coder");
        assert_eq!(
            sent["creatures"][1],
            json!({"name": "Orchestrator", "objective": "Leads.", "roleId": "orchestrator"})
        );
    }

    #[test]
    fn what_the_app_masked_or_cut_is_not_sent_back() {
        for text in ["password=[redacted]", "long…"] {
            assert!(matches!(kept("About", text, 100).input, Input::Fixed(_)));
        }
        assert!(matches!(kept("About", "🦀🦀", 3).input, Input::Fixed(_)));
        assert!(matches!(kept("About", "ok", 3).input, Input::Text { .. }));
    }

    #[test]
    fn a_draft_is_never_opened_by_itself_and_survives_leaving() {
        let mut app = live();
        press(&mut app, &[Key::Char('2'), Key::Char('d'), Key::Char('x')]);
        let asks = press(&mut app, &[Key::Enter]);
        app.answered(
            Answer {
                tag: asks[0].tag.clone(),
                result: Err("No queen.".into()),
            },
            0,
        );
        press(&mut app, &[Key::Char('d')]);
        let Mode::Form(form) = &app.mode else {
            panic!("the words are gone")
        };
        assert_eq!(form.fields[0].shown(false), "x");
        press(&mut app, &[Key::Enter]);
        let draft = json!({"suggestedName": "N", "creatures": [
            {"id": "one", "name": "One", "objective": "o", "roleId": "engineer"},
        ]});
        give(&mut app, Tag::Draft, draft);
        assert_eq!(app.mode, Mode::Browse);
        press(&mut app, &[Key::Char('d')]);
        // The role cannot be used here, so nothing is saved until one is chosen.
        assert!(press(&mut app, &[Key::Enter]).is_empty());
        press(&mut app, &[Key::Down, Key::Right, Key::Esc, Key::Char('d')]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(body(&asks[0])["creatures"][0]["roleId"], "coder");
    }

    #[test]
    fn a_draft_waits_for_free_keys_and_keeps_its_order() {
        let mut app = live();
        press(&mut app, &[Key::Char('2'), Key::Char('d'), Key::Char('x')]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].path, "/hives/draft");
        press(&mut app, &[Key::Char('3')]);
        let draft = json!({"suggestedName": "N", "creatures": [
            {"id": "Step_1", "name": "One", "roleId": "coder"},
            {"id": "step_2", "name": "Two", "roleId": "coder", "dependsOn": ["Step_1"]},
        ]});
        give(&mut app, Tag::Draft, draft);
        assert_eq!(app.mode, Mode::Browse);
        press(&mut app, &[Key::Char('2'), Key::Char('d')]);
        let asks = press(&mut app, &[Key::Enter]);
        assert_eq!(asks[0].path, "/hives");
        let sent = body(&asks[0]);
        assert_eq!(sent["creatures"][0]["id"], "step-1");
        assert_eq!(sent["creatures"][1]["dependsOn"], json!(["step-1"]));
    }

    #[test]
    fn a_session_is_removed_with_the_desk_credential() {
        let mut app = live();
        give(
            &mut app,
            Tag::Desk,
            json!({"sessions": [{"id": "s1", "label": "claude"}]}),
        );
        press(&mut app, &[Key::Char('6'), Key::Down, Key::Char('D')]);
        app.drawn();
        let asks = press(&mut app, &[Key::Char('y')]);
        assert_eq!(asks[0].path, "/desk/sessions/s1/remove");
        assert!(asks[0].desk);
    }

    #[test]
    fn the_views_are_read_once_until_asked_again() {
        let mut app = live();
        let reads = press(&mut app, &[Key::Char('6')]);
        assert!(reads.iter().any(|a| a.path == "/packages"));
        give(
            &mut app,
            Tag::Listing("/packages"),
            json!({"packages": [{"id": "p", "name": "Pack"}]}),
        );
        app.answered(
            Answer {
                tag: Tag::Listing("/schedules"),
                result: Err("not here".into()),
            },
            0,
        );
        let rows: Vec<String> = app.rows().into_iter().map(|r| r.text).collect();
        assert!(rows.iter().any(|r| r.contains("Pack")), "{rows:?}");
        assert!(rows.iter().any(|r| r.contains("not here")), "{rows:?}");
        assert!(!app.refresh(1).iter().any(|a| a.path == "/packages"));
        let again = press(&mut app, &[Key::Char('r')]);
        assert!(again.iter().any(|a| a.path == "/packages"));
    }
}
