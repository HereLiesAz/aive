//! A raised dispute from start to end, one step at a time: it is settled by agreement; an agreed investigation is
//! started; what a research or a test found becomes listed facts for one more agreed ruling, which may not commission
//! another; and what she says, and what is recorded, follows.

use std::collections::HashMap;

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use super::records::replication_of;
use super::settle::{self, Config};
use super::{
    notes, ruling, Dispute, Dissent, Effect, Investigation, InvestigationKind, Outcome, Party,
    Persuaded, Reason, ReplicationEntry, Resolution,
};

/// Agreement in a raised dispute does not close before this many rounds (every assessment revealed too). It must not
/// exceed the rounds a dispute is allowed.
pub(crate) const MINIMUM_ROUNDS: i64 = 2;

/// What the next step brings.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
enum Stage {
    /// A reply in the first settling.
    First,
    /// The id the investigation got.
    Launch,
    /// What the research found.
    Findings,
    /// A reply in the settling on the research.
    Second,
    /// What the test run reported.
    Test,
    /// A reply in the settling on the test.
    Third,
}

/// Where a case stands between two steps.
#[derive(Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct State {
    stage: Stage,
    settle: Option<settle::State>,
    /// Who the rotation chose to facilitate.
    chosen: Option<String>,
    /// What each party held before it heard the other or any findings.
    assessed: IndexMap<String, String>,
    persuaded: Vec<Persuaded>,
    fallback: Option<String>,
    resolution: Option<Resolution>,
    /// The investigation both agreed to.
    request: Option<Investigation>,
    investigation: Option<String>,
    /// What was found, listed beside the dispute's own facts.
    found: Vec<String>,
}

impl Default for State {
    fn default() -> Self {
        Self {
            stage: Stage::First,
            settle: None,
            chosen: None,
            assessed: IndexMap::new(),
            persuaded: Vec::new(),
            fallback: None,
            resolution: None,
            request: None,
            investigation: None,
            found: Vec::new(),
        }
    }
}

/// What the app knows of a case, and what came of the last effect.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Call {
    run_id: String,
    case_key: String,
    dispute: Dispute,
    parties: Vec<Party>,
    queen_available: bool,
    voices: Vec<String>,
    /// The dispute already had its one investigation.
    investigated: bool,
    /// The most rounds the keeper's rules allow.
    rounds: i64,
    /// [`MINIMUM_ROUNDS`] as an agent queen set it.
    #[serde(default)]
    minimum_rounds: Option<i64>,
    prior_facilitations: HashMap<String, i64>,
    /// Whether a test run's report can be read back.
    can_read_tests: bool,
    state: Option<State>,
    /// The reply to an `Ask`, or the id a `Launch` got.
    text: Option<String>,
    /// What `Findings` or `ReadTest` gave.
    lines: Vec<String>,
    /// The dissent record as it now is.
    dissent: Vec<Dissent>,
}

/// The next state, and what to do.
#[derive(Serialize)]
pub(super) struct Step {
    state: State,
    effects: Vec<Effect>,
}

struct Case {
    ask: Call,
    state: State,
    effects: Vec<Effect>,
}

pub(super) fn call(mut ask: Call) -> Step {
    let state = ask.state.take();
    let fresh = state.is_none();
    let mut case = Case {
        ask,
        state: state.unwrap_or_default(),
        effects: Vec::new(),
    };
    if fresh {
        case.settle(None);
    } else {
        let text = case.ask.text.take();
        let lines = std::mem::take(&mut case.ask.lines);
        match case.state.stage {
            Stage::First | Stage::Second | Stage::Third => case.settle(text),
            Stage::Launch => case.launched(text),
            Stage::Findings => case.found(lines),
            Stage::Test => case.tested(lines),
        }
    }
    Step {
        state: case.state,
        effects: case.effects,
    }
}

impl Case {
    /// One step of the settling in progress. The first has the facilitator's turn and investigation; those after
    /// findings are spoken by the queen and may commission nothing.
    fn settle(&mut self, reply: Option<String>) {
        let first = self.state.stage == Stage::First;
        let config = Config {
            queen_available: self.ask.queen_available,
            voices: self.ask.voices.clone(),
            allow_investigation: first && !self.ask.investigated,
            independent_proposals: true,
            prior_facilitations: if first {
                self.ask.prior_facilitations.clone()
            } else {
                HashMap::new()
            },
            minimum_rounds: self
                .ask
                .minimum_rounds
                .unwrap_or(MINIMUM_ROUNDS)
                .min(self.ask.rounds),
            maximum_rounds: self.ask.rounds,
            facilitator_leads: first,
        };
        let dispute = ruling::with_findings(&self.ask.dispute, &self.state.found);
        let mut effects = Vec::new();
        let (settling, ending) = settle::step(
            &dispute,
            &self.ask.parties,
            &config,
            self.state.settle.take(),
            reply.as_deref(),
            &mut self.ask.dissent,
            &mut effects,
        );
        self.state.settle = Some(settling);
        for effect in effects {
            match effect {
                Effect::Facilitator { party, .. } => {
                    if first {
                        self.state.chosen = Some(party);
                    }
                }
                Effect::FacilitatorFallback { party } => {
                    if first {
                        self.state.fallback = Some(party);
                    }
                }
                Effect::Assessment { party, option } => {
                    if first {
                        self.state.assessed.insert(party, option);
                    }
                }
                Effect::Persuasion {
                    party,
                    argument,
                    round,
                } => self.state.persuaded.push(Persuaded {
                    case_key: self.ask.case_key.clone(),
                    party_id: party,
                    argument,
                    round,
                }),
                other => self.effects.push(other),
            }
        }
        if let Some(resolution) = ending {
            self.state.settle = None;
            self.settled(resolution);
        }
    }

    fn settled(&mut self, resolution: Resolution) {
        match self.state.stage {
            Stage::Second => {
                self.settled_again(resolution, "research findings");
                self.test_or_finish();
            }
            Stage::Third => {
                self.settled_again(resolution, "test findings");
                self.finish();
            }
            _ => {
                if let Some(party) = self.state.chosen.take() {
                    self.effects.push(Effect::RecordFacilitation { party });
                }
                self.effects.push(Effect::SaveDissent);
                self.state.request = match &resolution {
                    Resolution::Agreed {
                        outcome: Outcome::Investigate { request },
                        ..
                    } => Some(request.clone()),
                    _ => None,
                };
                self.state.resolution = Some(resolution);
                match self.state.request.clone() {
                    Some(request) => {
                        self.state.stage = Stage::Launch;
                        self.effects.push(Effect::Launch { request });
                    }
                    None => self.launched(None),
                }
            }
        }
    }

    /// The ruling made on findings: what it says of what each party first held is recorded, and it is said.
    fn settled_again(&mut self, resolution: Resolution, by: &str) {
        if !self.state.assessed.is_empty() {
            let entries = self
                .state
                .assessed
                .iter()
                .map(|(party, option)| ReplicationEntry {
                    result: replication_of(option, &resolution),
                    note: format!("{party} first held {option}"),
                })
                .collect();
            self.effects.push(Effect::Replicate {
                claim_id: format!("dispute:{}", self.ask.case_key),
                by: by.to_owned(),
                entries,
            });
        }
        self.effects.push(Effect::SaveDissent);
        self.state.resolution = Some(resolution);
        self.say(None);
    }

    fn say(&mut self, investigation: Option<&str>) {
        if let Some(resolution) = &self.state.resolution {
            let notes = notes::dispute(
                &self.ask.run_id,
                &self.ask.dispute.question,
                &self.ask.parties,
                resolution,
                investigation,
            );
            self.effects.push(Effect::Notes { notes });
        }
    }

    fn launched(&mut self, id: Option<String>) {
        if let (Some(request), None, Some(Resolution::Agreed { approach, .. })) =
            (&self.state.request, &id, &self.state.resolution)
        {
            let mut cannot =
                Resolution::stated(Reason::CannotInvestigate, Some(approach), Vec::new());
            if let Resolution::Escalated { escalation } = &mut cannot {
                escalation.missing = Some(request.missing_fact.clone());
            }
            self.state.resolution = Some(cannot);
        }
        self.state.investigation.clone_from(&id);
        self.say(id.as_deref());
        match (&self.state.request, id) {
            (Some(request), Some(id)) if request.kind == InvestigationKind::Research => {
                self.state.stage = Stage::Findings;
                self.effects.push(Effect::Findings { id });
            }
            _ => self.found(Vec::new()),
        }
    }

    fn found(&mut self, lines: Vec<String>) {
        if lines.is_empty() {
            self.test_or_finish();
        } else {
            self.state.found = lines;
            self.state.stage = Stage::Second;
            self.settle(None);
        }
    }

    fn test_or_finish(&mut self) {
        let test = self
            .state
            .request
            .as_ref()
            .is_some_and(|r| r.kind == InvestigationKind::Test);
        let agreed = matches!(self.state.resolution, Some(Resolution::Agreed { .. }));
        match self.state.investigation.clone() {
            Some(id) if test && agreed && self.ask.can_read_tests => {
                self.state.stage = Stage::Test;
                self.effects.push(Effect::ReadTest { id });
            }
            _ => self.finish(),
        }
    }

    fn tested(&mut self, lines: Vec<String>) {
        if lines.is_empty() {
            self.finish();
        } else {
            self.state.found = lines;
            self.state.stage = Stage::Third;
            self.settle(None);
        }
    }

    fn finish(&mut self) {
        let Some(resolution) = self.state.resolution.clone() else {
            return;
        };
        self.effects.push(Effect::NoteEnding {
            resolution: Box::new(resolution.clone()),
        });
        let reports = self.state.persuaded.clone();
        let mut said: Vec<notes::Note> =
            notes::persuaded(&self.ask.run_id, &self.ask.case_key, &reports)
                .into_iter()
                .collect();
        self.effects.push(Effect::RecordPersuasion { reports });
        if let Some(id) = &self.state.fallback {
            let name = self
                .ask
                .parties
                .iter()
                .find(|p| p.id == *id)
                .map_or(id, |p| &p.name);
            said.push(notes::fallback(&self.ask.run_id, &self.ask.case_key, name));
        }
        self.effects.push(Effect::Notes { notes: said });
        if matches!(resolution, Resolution::Agreed { .. }) {
            self.effects.push(Effect::Anchor {
                facts: ruling::findings(&self.state.found),
                resolution: Box::new(resolution.clone()),
            });
        }
        self.effects.push(Effect::Done {
            resolution: Box::new(resolution),
        });
    }
}

#[cfg(test)]
mod tests {
    use std::collections::VecDeque;

    use serde_json::{json, Value};

    const RULE: &str = "RULING: pass\nREASON: It scored higher [f1].";
    const AGREE: &str = "ANSWER: AGREE";

    /// Drives the case as the app does, answering each effect; gives the effects' names in order.
    fn drive(
        queen: &[&str],
        launched: Option<&str>,
        lines: &[&str],
        can_read_tests: bool,
    ) -> (Vec<String>, Vec<Value>) {
        let mut queen: VecDeque<&str> = queen.iter().copied().collect();
        let mut state = Value::Null;
        let mut text = Value::Null;
        let mut given: Vec<&str> = Vec::new();
        let mut names = Vec::new();
        let mut all = Vec::new();
        for _ in 0..80 {
            let ask = json!({
                "runId": "r", "caseKey": "k",
                "dispute": {"question": "Which?", "options": [
                    {"id": "pass", "summary": "Pass", "safe": true},
                    {"id": "refine", "summary": "Refine", "safe": true}],
                    "facts": {"f1": "One."}},
                "parties": [{"id": "nanny", "name": "Nanny"}, {"id": "antagonist", "name": "Antagonist"}],
                "queenAvailable": true, "voices": ["nanny", "antagonist"], "investigated": false, "rounds": 2,
                "priorFacilitations": {"nanny": 1}, "canReadTests": can_read_tests,
                "state": state, "text": text, "lines": given, "dissent": [],
            });
            let answer = crate::call("dispute.case", &ask.to_string()).expect("a step");
            let mut step: Value = serde_json::from_str(&answer).expect("JSON");
            state = step["state"].take();
            text = Value::Null;
            given = Vec::new();
            for effect in step["effects"].as_array().expect("effects").clone() {
                let name = effect["type"].as_str().expect("a name").to_owned();
                match name.as_str() {
                    "Ask" => {
                        let prompt = effect["prompt"].as_str().expect("a prompt");
                        text = if effect["by"].is_null() || prompt.starts_with("You are the queen")
                        {
                            queen.pop_front().map_or(Value::Null, Value::from)
                        } else if prompt.starts_with("Give your independent") {
                            "OPTION: pass".into()
                        } else {
                            AGREE.into()
                        };
                    }
                    "Launch" => text = launched.map_or(Value::Null, Value::from),
                    "Findings" | "ReadTest" => given = lines.to_vec(),
                    _ => {}
                }
                names.push(name.clone());
                let done = name == "Done";
                all.push(effect);
                if done {
                    return (names, all);
                }
            }
        }
        panic!("the case never ended");
    }

    fn count(names: &[String], name: &str) -> usize {
        names.iter().filter(|n| *n == name).count()
    }

    #[test]
    fn an_agreed_ruling_is_recorded_noted_and_anchored() {
        let (names, _) = drive(&[RULE], None, &[], false);
        let rest: Vec<&str> = names
            .iter()
            .map(String::as_str)
            .filter(|n| !matches!(*n, "Ask" | "Log"))
            .collect();
        assert_eq!(
            rest,
            [
                "RecordFacilitation",
                "SaveDissent",
                "Notes",
                "NoteEnding",
                "RecordPersuasion",
                "Notes",
                "Anchor",
                "Done"
            ]
        );
    }

    #[test]
    fn an_investigation_that_cannot_start_goes_to_the_keeper() {
        let unsure = "RULING: UNSURE\nINVESTIGATE: research\nMISSING: The cost.";
        let (names, all) = drive(&[unsure], None, &[], false);
        assert_eq!(count(&names, "Launch"), 1);
        assert_eq!(count(&names, "Anchor"), 0);
        let done = all.last().expect("done");
        assert_eq!(
            done["resolution"]["escalation"]["reason"],
            "CannotInvestigate"
        );
        assert_eq!(done["resolution"]["escalation"]["missing"], "The cost.");
    }

    #[test]
    fn research_findings_are_cited_in_one_more_ruling_and_replications_recorded() {
        let unsure = "RULING: UNSURE\nINVESTIGATE: research\nMISSING: The cost.";
        let after = "RULING: refine\nREASON: Cheaper [i1].";
        let (names, all) = drive(&[unsure, after], Some("research-1"), &["Two cents."], false);
        assert_eq!(count(&names, "Findings"), 1);
        assert_eq!(count(&names, "SaveDissent"), 2);
        let replicated = all
            .iter()
            .find(|e| e["type"] == "Replicate")
            .expect("replications");
        assert_eq!(replicated["claimId"], "dispute:k");
        assert_eq!(replicated["by"], "research findings");
        assert_eq!(replicated["entries"][0]["result"], "Failed");
        // By name: the state goes through a `Value` here, which sorts its keys.
        let notes: Vec<&Value> = replicated["entries"]
            .as_array()
            .expect("entries")
            .iter()
            .map(|e| &e["note"])
            .collect();
        assert!(notes.contains(&&json!("nanny first held pass")));
        assert_eq!(
            all.last().expect("done")["resolution"]["outcome"]["optionId"],
            "refine"
        );
    }

    #[test]
    fn a_test_is_read_back_only_when_it_can_be() {
        let unsure = "RULING: UNSURE\nINVESTIGATE: test\nMISSING: Which works.";
        let (names, _) = drive(&[unsure, RULE], Some("run-1"), &["It works."], true);
        assert_eq!(count(&names, "ReadTest"), 1);
        assert_eq!(count(&names, "Replicate"), 1);
        let (names, _) = drive(&[unsure], Some("run-1"), &[], false);
        assert_eq!(count(&names, "ReadTest"), 0);
        assert_eq!(count(&names, "Done"), 1);
    }
}
