//! Making and changing hives and creatures, and what is asked before something
//! is taken away.

use super::app::{Live, Mode, Screen};
use super::form::{slug, Choice, Field, Form, Input, Outcome, Purpose, NAME_MAX, OBJECTIVE_MAX};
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

/// A text field, shown only where changing it would lose part of it.
fn kept(label: &'static str, text: &str, max: usize) -> Field {
    if text.chars().count() > max {
        return Field {
            label,
            input: Input::Fixed(text.into()),
        };
    }
    Field::text(label, text, max)
}

fn flag(on: bool) -> Field {
    Field {
        label: "Ask me first",
        input: Input::Flag(on),
    }
}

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

    /// The role field, holding `now`; a role no longer listed is still offered.
    fn roles_field(&self, now: &str) -> Field {
        let mut of: Vec<Choice> = self
            .roles
            .iter()
            .map(|r| Choice {
                id: s(r, "id").into(),
                name: s(r, "name").into(),
            })
            .collect();
        if !now.is_empty() && of.iter().all(|c| c.id != now) {
            of.push(Choice {
                id: now.into(),
                name: now.into(),
            });
        }
        let at = of.iter().position(|c| c.id == now).unwrap_or(0);
        Field {
            label: "Role",
            input: Input::One { of, at },
        }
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
        Field {
            label: "After",
            input: Input::Any { of, on, at: 0 },
        }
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
        let fields = vec![
            Field::text("Name", "", NAME_MAX),
            Field::text("About", "", OBJECTIVE_MAX),
            Field::text("First creature", "", NAME_MAX),
            Field::text("Its objective", "", OBJECTIVE_MAX),
            self.roles_field(""),
        ];
        self.open_form(Form::new("A new hive", Purpose::NewHive, fields));
    }

    fn draft(&mut self) {
        if let Some(form) = self.drafted.take() {
            self.open_form(*form);
        } else if self.drafting {
            self.note = "The queen is still drafting.".into();
        } else {
            let fields = vec![Field::text("What is the swarm for?", "", OBJECTIVE_MAX)];
            self.open_form(Form::new("Draft with the queen", Purpose::Draft, fields));
        }
    }

    /// Takes the queen's draft. It is shown at once if the keys are free.
    pub(super) fn take_draft(&mut self, value: &Value) {
        self.drafting = false;
        self.dirty = true;
        let creatures: Vec<Value> = value["creatures"]
            .as_array()
            .into_iter()
            .flatten()
            .map(drafted)
            .collect();
        let name: String = s(value, "suggestedName").chars().take(NAME_MAX).collect();
        let mut form = Form::new(
            "The queen's draft (nothing is saved yet)",
            Purpose::SaveDraft { creatures },
            vec![Field::text("Name", &name, NAME_MAX)],
        );
        form.notes = strings(value, "notes");
        if self.mode == Mode::Browse && self.screen == Screen::Hives && self.inside_hive().is_none()
        {
            self.open_form(form);
        } else {
            self.drafted = Some(Box::new(form));
            self.note = "The draft is ready: d on Hives shows it.".into();
        }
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
            Field {
                label: "Role",
                input: Input::Fixed("an approval gate".into()),
            }
        };
        let approval = if kind == "approval" || s(&c, "approval") == "human" {
            Field {
                label: "Ask me first",
                input: Input::Fixed("yes (removed only in the app)".into()),
            }
        } else {
            flag(false)
        };
        let criteria = strings(&c, "acceptanceCriteria");
        let joined = criteria.join("; ");
        let criteria = if criteria.iter().any(|c| c.contains(';') || c.ends_with('…')) {
            Field {
                label: CRITERIA,
                input: Input::Fixed(joined),
            }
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

    fn ask_first(&mut self, question: String, ask: Ask) {
        self.note.clear();
        self.mode = Mode::Confirm {
            question,
            ask: Box::new(ask),
        };
    }

    /// Keys while a form is open.
    pub(super) fn fill(&mut self, k: Key, mut form: Box<Form>) -> Vec<Ask> {
        match form.key(k) {
            Outcome::Closed => return Vec::new(),
            Outcome::Wanting(why) => self.note = why.into(),
            Outcome::Send(ask) => {
                if ask.tag == Tag::Draft {
                    self.drafting = true;
                    self.note = "The queen is drafting.".into();
                } else {
                    self.note = "Sent.".into();
                    // Kept until the app agrees, so a refusal loses nothing.
                    self.sent = Some((ask.tag.clone(), form));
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
        let asks = press(&mut app, &[Key::Char('D'), Key::Char('y')]);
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
        let asks = press(
            &mut app,
            &[Key::Char('6'), Key::Down, Key::Char('D'), Key::Char('y')],
        );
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
