//! Settling a dispute between two creatures, one step at a time. She states her approach in one line, each disputant
//! answers it, and only if both agree is there something to carry out; otherwise she revises and asks again, and still
//! not both agreed, no model of hers, or no approach to state, the keeper has it. Calls are made one after another.

use std::collections::HashMap;

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use super::records::{chosen, may_close};
use super::ruling::{self, Decision, Gate};
use super::{
    Answer, Approach, Dispute, Dissent, DissentStatus, Effect, Objection, Outcome, Party, Reason,
    Resolution, Round,
};

/// The most of an assessment kept.
const MAX_ASSESSMENT_CHARS: usize = 400;

/// How one settling is run.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct Config {
    /// Whether she has a model.
    pub(super) queen_available: bool,
    /// The disputants that have a model, by id.
    pub(super) voices: Vec<String>,
    pub(super) allow_investigation: bool,
    pub(super) independent_proposals: bool,
    pub(super) prior_facilitations: HashMap<String, i64>,
    /// With a positive value, agreement does not close before this many rounds and every assessment is revealed.
    pub(super) minimum_rounds: i64,
    pub(super) maximum_rounds: i64,
    /// Whether the rotated facilitator's own model speaks the proposal.
    pub(super) facilitator_leads: bool,
}

/// Which reply the next step brings.
#[derive(Debug, Default, Serialize, Deserialize)]
enum Waiting {
    /// The assessment of the disputant at this position.
    Assessment(usize),
    #[default]
    Proposal,
    /// The answer of the disputant at this position.
    Answer(usize),
    Revision,
}

/// Where a settling stands between two steps.
#[derive(Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(super) struct State {
    waiting: Waiting,
    /// The disputant whose model speaks her proposals.
    leader: Option<String>,
    /// Each disputant's sealed assessment, in the order given.
    assessments: Vec<(String, String)>,
    /// Whether every assessment was in, so the facilitator was shown them.
    revealed: bool,
    current: Option<Decision>,
    rounds: Vec<Round>,
    /// The approach being answered.
    approach: Option<Approach>,
    answers: IndexMap<String, Answer>,
    /// What the revision in progress answers.
    objections: Vec<Objection>,
}

/// One step of a settling.
struct Settling<'a> {
    dispute: &'a Dispute,
    parties: &'a [Party],
    config: &'a Config,
    state: State,
    dissent: &'a mut Vec<Dissent>,
    effects: &'a mut Vec<Effect>,
}

/// Takes a settling one step on: from nothing, or with the reply to its last `Ask` (none when the call was refused,
/// failed or timed out). Gives the resolution once it has one.
pub(super) fn step(
    dispute: &Dispute,
    parties: &[Party],
    config: &Config,
    state: Option<State>,
    reply: Option<&str>,
    dissent: &mut Vec<Dissent>,
    effects: &mut Vec<Effect>,
) -> (State, Option<Resolution>) {
    let fresh = state.is_none();
    let mut settling = Settling {
        dispute,
        parties,
        config,
        state: state.unwrap_or_default(),
        dissent,
        effects,
    };
    let ending = if fresh {
        settling.start()
    } else {
        settling.resume(reply)
    };
    (settling.state, ending)
}

impl Settling<'_> {
    fn has_voice(&self, id: &str) -> bool {
        self.config.voices.iter().any(|v| v == id)
    }

    fn log(&mut self, line: String) {
        self.effects.push(Effect::Log { line });
    }

    fn ask(&mut self, by: Option<String>, prompt: String, waiting: Waiting) -> Option<Resolution> {
        self.state.waiting = waiting;
        self.effects.push(Effect::Ask { by, prompt });
        None
    }

    fn start(&mut self) -> Option<Resolution> {
        self.facilitate();
        if let Some(blocked) = self.blocked_by_dissent() {
            return Some(blocked);
        }
        if let Gate::Escalate { escalation } = ruling::gate(
            self.parties,
            &[],
            self.config.queen_available,
            self.config.maximum_rounds,
        ) {
            return Some(Resolution::Escalated { escalation });
        }
        // No specialist sees another's proposal or the facilitator's preference before giving its own assessment.
        if self.config.independent_proposals {
            self.next_assessment(0)
        } else {
            self.propose()
        }
    }

    /// The rotation: the party who has facilitated least leads. With no model, or the queen's leading, she speaks; the
    /// other party must still agree, so leading grants nothing.
    fn facilitate(&mut self) {
        let ids: Vec<&str> = self.parties.iter().map(|p| p.id.as_str()).collect();
        let Some(rotation) = chosen(&ids, &self.config.prior_facilitations, &[]) else {
            return;
        };
        let who = rotation.facilitator.clone();
        self.state.leader =
            Some(who.clone()).filter(|w| self.config.facilitator_leads && self.has_voice(w));
        self.log(format!("facilitation: {}", rotation.reason));
        let line = if !self.config.facilitator_leads {
            "facilitation: recorded only; the queen's model speaks the proposal".to_owned()
        } else if self.state.leader.is_some() && self.config.queen_available {
            format!("facilitation: {who}'s own model speaks the proposal")
        } else {
            format!("facilitation: {who} has no model of its own here, so the queen's model speaks the proposal")
        };
        self.log(line);
        self.effects.push(Effect::Facilitator {
            party: who.clone(),
            reason: rotation.reason,
        });
        if self.config.facilitator_leads && self.state.leader.is_none() {
            self.effects
                .push(Effect::FacilitatorFallback { party: who });
        }
    }

    /// Material dissent on record (this settling or an earlier one) blocks a silent consensus.
    fn blocked_by_dissent(&self) -> Option<Resolution> {
        let objections: Vec<Objection> = self
            .dissent
            .iter()
            .filter(|d| d.material && d.status == DissentStatus::Open)
            .map(|d| Objection {
                disputant_id: d.party_id.clone(),
                text: d.objection.clone(),
                fact_id: None,
            })
            .collect();
        (!objections.is_empty())
            .then(|| Resolution::stated(Reason::NotAgreed, None, objections.clone()))
    }

    fn next_assessment(&mut self, from: usize) -> Option<Resolution> {
        let next = (from..self.parties.len()).find(|&i| self.has_voice(&self.parties[i].id));
        let Some(at) = next else {
            // Only a fully committed set is revealed to the facilitator; otherwise it sees no proposals.
            let all_in = self
                .parties
                .iter()
                .all(|p| self.state.assessments.iter().any(|(id, _)| *id == p.id));
            self.state.revealed = all_in;
            if !all_in {
                self.log("assessments incomplete; not revealed".to_owned());
            }
            return self.propose();
        };
        let by = self.parties[at].id.clone();
        let prompt = ruling::assessment_prompt(self.dispute);
        self.ask(Some(by), prompt, Waiting::Assessment(at))
    }

    fn proposals(&self) -> &[(String, String)] {
        if self.state.revealed {
            &self.state.assessments
        } else {
            &[]
        }
    }

    fn propose(&mut self) -> Option<Resolution> {
        let prompt = ruling::decision_prompt(
            self.dispute,
            self.config.allow_investigation,
            None,
            self.proposals(),
        );
        let by = self.state.leader.clone();
        self.ask(by, prompt, Waiting::Proposal)
    }

    fn resume(&mut self, reply: Option<&str>) -> Option<Resolution> {
        match std::mem::take(&mut self.state.waiting) {
            Waiting::Assessment(at) => {
                if let (Some(party), Some(reply)) = (self.parties.get(at), reply) {
                    if let Some(option) = ruling::assessed(ruling::option_ids(self.dispute), reply)
                    {
                        self.effects.push(Effect::Assessment {
                            party: party.id.clone(),
                            option,
                        });
                    }
                    if !self.state.assessments.iter().any(|(id, _)| *id == party.id) {
                        let text =
                            crate::scoring::cut(&reply.replace('\n', " "), MAX_ASSESSMENT_CHARS);
                        self.state.assessments.push((party.id.clone(), text));
                    }
                }
                self.next_assessment(at + 1)
            }
            Waiting::Proposal => {
                let Some(reply) = reply else {
                    return Some(Resolution::keeper(Reason::QueenUnavailable));
                };
                self.state.current = Some(
                    ruling::decision(self.dispute, reply, self.config.allow_investigation)
                        .unwrap_or_else(|| Decision::Outcome(ruling::by_rules(self.dispute))),
                );
                self.start_round()
            }
            Waiting::Answer(at) => {
                if let Some(party) = self.parties.get(at) {
                    let facts = &self.dispute.facts;
                    let answer = reply
                        .and_then(|r| ruling::answer(|id| facts.contains_key(id), r))
                        .unwrap_or_else(silence);
                    self.state.answers.insert(party.id.clone(), answer);
                }
                self.next_answer(at + 1)
            }
            Waiting::Revision => {
                let objections = std::mem::take(&mut self.state.objections);
                let approach = self.state.approach.clone();
                let Some(reply) = reply else {
                    return Some(Resolution::stated(
                        Reason::QueenUnavailable,
                        approach.as_ref(),
                        objections,
                    ));
                };
                let Some(decision) =
                    ruling::decision(self.dispute, reply, self.config.allow_investigation)
                else {
                    return Some(Resolution::stated(
                        Reason::NotAgreed,
                        approach.as_ref(),
                        objections,
                    ));
                };
                self.state.current = Some(decision);
                self.start_round()
            }
        }
    }

    /// The keeper has it, with what the last round said.
    fn after_last_round(&self, reason: Reason, missing: Option<String>) -> Resolution {
        let last = self.state.rounds.last();
        let mut resolution = Resolution::stated(
            reason,
            last.map(|r| &r.approach),
            last.map(|r| ruling::objections(self.parties, r))
                .unwrap_or_default(),
        );
        if let (Some(missing), Resolution::Escalated { escalation }) = (missing, &mut resolution) {
            escalation.missing = Some(missing);
        }
        resolution
    }

    fn start_round(&mut self) -> Option<Resolution> {
        if self.state.rounds.len() as i64 >= self.config.maximum_rounds {
            return Some(self.after_last_round(Reason::NotAgreed, None));
        }
        let outcome = match &self.state.current {
            Some(Decision::Outcome(outcome)) => outcome.clone(),
            _ => return Some(self.after_last_round(Reason::StillUnsure, None)),
        };
        let Some(approach) = ruling::approach_of(self.dispute, &outcome) else {
            let why = match outcome {
                Outcome::NeedsKeeper { why } => Some(why),
                _ => None,
            };
            return Some(self.after_last_round(Reason::NoApproach, why));
        };
        self.state.approach = Some(approach);
        self.state.answers.clear();
        self.next_answer(0)
    }

    /// Asks the next disputant; one with no model gave no answer.
    fn next_answer(&mut self, from: usize) -> Option<Resolution> {
        let Some(approach) = self.state.approach.clone() else {
            return Some(Resolution::keeper(Reason::NoApproach));
        };
        for at in from..self.parties.len() {
            let id = self.parties[at].id.clone();
            if self.has_voice(&id) {
                let prompt = ruling::approach_prompt(self.dispute, &approach);
                return self.ask(Some(id), prompt, Waiting::Answer(at));
            }
            self.state.answers.insert(id, silence());
        }
        self.end_round(approach)
    }

    fn end_round(&mut self, approach: Approach) -> Option<Resolution> {
        let answers = std::mem::take(&mut self.state.answers);
        self.state.rounds.push(Round {
            approach: approach.clone(),
            answers,
        });
        let number = self.state.rounds.len();
        if let Some((round, earlier)) = self.state.rounds.split_last() {
            for (party, answer) in &round.answers {
                let objected = earlier
                    .iter()
                    .any(|r| r.answers.get(party).is_some_and(|a| !a.agrees));
                if let (true, true, Some(said)) = (answer.agrees, objected, &answer.persuaded_by) {
                    self.effects.push(Effect::Persuasion {
                        party: party.clone(),
                        argument: said.clone(),
                        round: number,
                    });
                }
            }
        }
        match ruling::gate(
            self.parties,
            &self.state.rounds,
            true,
            self.config.maximum_rounds,
        ) {
            Gate::Proceed { approach } => self.proceed(approach),
            Gate::Escalate { escalation } => {
                self.file(&escalation.objections);
                Some(Resolution::Escalated { escalation })
            }
            Gate::Revise { objections } => {
                self.file(&objections);
                let prompt = ruling::decision_prompt(
                    self.dispute,
                    self.config.allow_investigation,
                    Some((&approach, &objections)),
                    self.proposals(),
                );
                let by = self.state.leader.clone();
                self.state.objections = objections;
                self.ask(by, prompt, Waiting::Revision)
            }
            _ => Some(Resolution::stated(
                Reason::NotAgreed,
                Some(&approach),
                Vec::new(),
            )),
        }
    }

    /// Both agreed. It still waits out the pacing, and dissent on record from others still blocks it.
    fn proceed(&mut self, approach: Approach) -> Option<Resolution> {
        let minimum = self.config.minimum_rounds;
        if minimum > 0 {
            let committed: Vec<&str> = self
                .state
                .assessments
                .iter()
                .map(|(id, _)| id.as_str())
                .collect();
            let expected: Vec<&str> = self.parties.iter().map(|p| p.id.as_str()).collect();
            if !may_close(
                &committed,
                self.state.revealed,
                &expected,
                self.state.rounds.len() as i64,
                minimum,
            ) {
                self.log("convergence pacing: not closing yet".to_owned());
                return self.start_round();
            }
        }
        // Every party agreed in this round: their own earlier objections are accepted-resolved.
        for entry in self.dissent.iter_mut() {
            if entry.status == DissentStatus::Open
                && self.parties.iter().any(|p| p.id == entry.party_id)
            {
                entry.status = DissentStatus::Resolved;
                self.effects.push(Effect::ResolveDissent { id: entry.id });
            }
        }
        if let Some(blocked) = self.blocked_by_dissent() {
            return Some(blocked);
        }
        match &self.state.current {
            Some(Decision::Outcome(outcome)) => Some(Resolution::Agreed {
                outcome: outcome.clone(),
                approach,
            }),
            _ => Some(self.after_last_round(Reason::StillUnsure, None)),
        }
    }

    fn file(&mut self, objections: &[Objection]) {
        for objection in objections {
            self.effects.push(Effect::FileDissent {
                party: objection.disputant_id.clone(),
                objection: objection.text.clone(),
            });
            self.dissent.push(Dissent {
                id: self.dissent.len() as i64,
                party_id: objection.disputant_id.clone(),
                objection: objection.text.clone(),
                material: true,
                status: DissentStatus::Open,
            });
        }
    }
}

/// The answer of a disputant who gave none, or none that could be read: not agreement.
fn silence() -> Answer {
    Answer {
        agrees: false,
        fact_id: None,
        objection: "Gave no answer.".to_owned(),
        persuaded_by: None,
    }
}

/// One step of a settling that stands alone.
#[derive(Deserialize)]
pub(super) struct Call {
    dispute: Dispute,
    parties: Vec<Party>,
    config: Config,
    state: Option<State>,
    reply: Option<String>,
    /// The dissent record as it now is.
    dissent: Vec<Dissent>,
}

/// The next state, and what to do.
#[derive(Serialize)]
pub(super) struct Step {
    state: State,
    effects: Vec<Effect>,
}

pub(super) fn call(mut ask: Call) -> Step {
    let mut effects = Vec::new();
    let (state, ending) = step(
        &ask.dispute,
        &ask.parties,
        &ask.config,
        ask.state,
        ask.reply.as_deref(),
        &mut ask.dissent,
        &mut effects,
    );
    if let Some(resolution) = ending {
        effects.push(Effect::Done {
            resolution: Box::new(resolution),
        });
    }
    Step { state, effects }
}

#[cfg(test)]
pub(super) mod tests {
    use std::collections::VecDeque;

    use super::super::ruling::tests::{dispute, parties};
    use super::*;

    const RULE_PASS: &str = "RULING: pass\nREASON: It scored higher [f1].";
    const RULE_REFINE: &str = "RULING: refine\nREASON: It cost more [f2].";
    const AGREE: &str = "ANSWER: AGREE";
    const NO: &str = "ANSWER: DISAGREE\nCITE: f2\nWHY: It cost too much.";

    pub(crate) fn config() -> Config {
        Config {
            queen_available: true,
            voices: vec!["nanny".to_owned(), "antagonist".to_owned()],
            allow_investigation: true,
            independent_proposals: false,
            prior_facilitations: HashMap::new(),
            minimum_rounds: 0,
            maximum_rounds: 2,
            facilitator_leads: false,
        }
    }

    /// Replies by who is asked ("queen" for hers); an empty queue is a model that cannot be reached.
    pub(crate) type Script = HashMap<&'static str, VecDeque<&'static str>>;

    pub(crate) fn script(
        queen: &[&'static str],
        nanny: &[&'static str],
        antagonist: &[&'static str],
    ) -> Script {
        [
            ("queen", queen),
            ("nanny", nanny),
            ("antagonist", antagonist),
        ]
        .into_iter()
        .map(|(k, v)| (k, v.iter().copied().collect()))
        .collect()
    }

    /// Runs a settling to its end through JSON states, as the app carries them.
    fn run(
        config: &Config,
        mut replies: Script,
        dissent: &mut Vec<Dissent>,
    ) -> (Resolution, Vec<Effect>) {
        let mut state: Option<State> = None;
        let mut reply: Option<&str> = None;
        let mut seen = Vec::new();
        loop {
            let mut effects = Vec::new();
            let (next, ending) = step(
                &dispute(),
                &parties(),
                config,
                state,
                reply,
                dissent,
                &mut effects,
            );
            let carried = serde_json::to_string(&next).expect("a state");
            state = Some(serde_json::from_str(&carried).expect("the same state"));
            reply = None;
            for effect in &effects {
                if let Effect::Ask { by, .. } = effect {
                    let who = by.as_deref().unwrap_or("queen");
                    reply = replies.get_mut(who).and_then(VecDeque::pop_front);
                }
            }
            seen.extend(effects);
            if let Some(resolution) = ending {
                return (resolution, seen);
            }
        }
    }

    fn asked(effects: &[Effect]) -> Vec<String> {
        effects
            .iter()
            .filter_map(|e| match e {
                Effect::Ask { by, .. } => Some(by.clone().unwrap_or_else(|| "queen".to_owned())),
                _ => None,
            })
            .collect()
    }

    fn reason(resolution: &Resolution) -> Option<Reason> {
        match resolution {
            Resolution::Escalated { escalation } => Some(escalation.reason),
            Resolution::Agreed { .. } => None,
        }
    }

    fn option(resolution: &Resolution) -> Option<&str> {
        match resolution {
            Resolution::Agreed {
                outcome: Outcome::Ruled(r),
                ..
            } => Some(&r.option_id),
            _ => None,
        }
    }

    #[test]
    fn assessments_come_first_then_the_ruling_then_each_answer() {
        let mut with = config();
        with.independent_proposals = true;
        let replies = script(
            &[RULE_PASS],
            &["pass [f1]\nOPTION: pass", AGREE],
            &["also [f1]", AGREE],
        );
        let (end, effects) = run(&with, replies, &mut Vec::new());
        assert_eq!(option(&end), Some("pass"));
        assert_eq!(
            asked(&effects),
            ["nanny", "antagonist", "queen", "nanny", "antagonist"]
        );
        assert!(effects
            .iter()
            .any(|e| matches!(e, Effect::Assessment { option, .. } if option == "pass")));
    }

    #[test]
    fn one_revision_then_both_agree_or_the_keeper_has_it() {
        let mut record = Vec::new();
        let (end, _) = run(
            &config(),
            script(&[RULE_PASS, RULE_REFINE], &[AGREE, AGREE], &[NO, AGREE]),
            &mut record,
        );
        assert_eq!(option(&end), Some("refine"));
        assert_eq!(record.len(), 1);
        assert_eq!(record[0].status, DissentStatus::Resolved);

        let mut held = Vec::new();
        let (end, _) = run(
            &config(),
            script(&[RULE_PASS, RULE_REFINE], &[AGREE, NO], &[NO, NO]),
            &mut held,
        );
        assert_eq!(reason(&end), Some(Reason::NotAgreed));
        assert!(held.iter().all(|d| d.status == DissentStatus::Open));
        assert_eq!(held.len(), 3);
    }

    #[test]
    fn no_queen_an_open_objection_or_a_failed_call_asks_no_one_else() {
        let mut away = config();
        away.queen_available = false;
        let (end, effects) = run(&away, script(&[], &[AGREE], &[AGREE]), &mut Vec::new());
        assert_eq!(reason(&end), Some(Reason::QueenUnavailable));
        assert!(asked(&effects).is_empty());

        let (end, effects) = run(&config(), script(&[], &[AGREE], &[AGREE]), &mut Vec::new());
        assert_eq!(reason(&end), Some(Reason::QueenUnavailable));
        assert_eq!(asked(&effects), ["queen"]);

        let mut record = vec![Dissent {
            id: 0,
            party_id: "antagonist".to_owned(),
            objection: "Unsafe.".to_owned(),
            material: true,
            status: DissentStatus::Open,
        }];
        let (end, effects) = run(&config(), script(&[RULE_PASS], &[], &[]), &mut record);
        assert_eq!(reason(&end), Some(Reason::NotAgreed));
        assert!(asked(&effects).is_empty());
    }

    #[test]
    fn a_disputant_who_cannot_be_reached_blocks() {
        let mut one = config();
        one.voices = vec!["nanny".to_owned()];
        let (end, _) = run(
            &one,
            script(&[RULE_PASS, RULE_PASS], &[AGREE, AGREE], &[]),
            &mut Vec::new(),
        );
        assert_eq!(reason(&end), Some(Reason::NotAgreed));
    }

    #[test]
    fn an_unreadable_ruling_has_no_approach_and_unsure_twice_is_still_unsure() {
        let (end, _) = run(&config(), script(&["nonsense"], &[], &[]), &mut Vec::new());
        assert_eq!(reason(&end), Some(Reason::NoApproach));
        let mut once = config();
        once.allow_investigation = false;
        let (end, _) = run(
            &once,
            script(&["RULING: UNSURE"], &[], &[]),
            &mut Vec::new(),
        );
        assert_eq!(reason(&end), Some(Reason::StillUnsure));
    }

    #[test]
    fn the_rotated_facilitator_speaks_or_the_queen_does_and_says_so() {
        let mut led = config();
        led.facilitator_leads = true;
        led.prior_facilitations = HashMap::from([("nanny".to_owned(), 3)]);
        let (end, effects) = run(
            &led,
            script(&[], &[AGREE], &[RULE_PASS, AGREE]),
            &mut Vec::new(),
        );
        assert_eq!(option(&end), Some("pass"));
        assert_eq!(asked(&effects), ["antagonist", "nanny", "antagonist"]);

        led.voices = vec!["nanny".to_owned()];
        let (_, effects) = run(&led, script(&[RULE_PASS], &[AGREE], &[]), &mut Vec::new());
        assert!(effects
            .iter()
            .any(|e| matches!(e, Effect::FacilitatorFallback { party } if party == "antagonist")));
        assert!(effects
            .iter()
            .any(|e| matches!(e, Effect::Log { line } if line.contains("no model of its own"))));
    }

    #[test]
    fn pacing_holds_agreement_open_and_a_third_round_can_still_agree() {
        let mut paced = config();
        paced.independent_proposals = true;
        paced.minimum_rounds = 2;
        let replies = script(&[RULE_PASS], &["a", AGREE, AGREE], &["b", AGREE, AGREE]);
        let (end, effects) = run(&paced, replies, &mut Vec::new());
        assert_eq!(option(&end), Some("pass"));
        assert_eq!(asked(&effects).len(), 7);

        let mut three = config();
        three.maximum_rounds = 3;
        let replies = script(
            &[RULE_PASS, RULE_PASS, RULE_PASS],
            &[AGREE, AGREE, AGREE],
            &[NO, NO, "ANSWER: AGREE\nPERSUADED_BY: The cost."],
        );
        let (end, effects) = run(&three, replies, &mut Vec::new());
        assert_eq!(option(&end), Some("pass"));
        assert!(effects.iter().any(
            |e| matches!(e, Effect::Persuasion { round: 3, argument, .. } if argument == "The cost.")
        ));
    }
}
