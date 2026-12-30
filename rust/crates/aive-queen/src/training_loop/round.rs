//! The round around the ruling: wait for the review, have the ruling made, settle a dispute if one is left, say what is
//! said, then launch the next round, stop, or offer the specialist and wait for the keeper. The keeper's waiting is never
//! counted against any creature.

use indexmap::IndexMap;
use serde::{Deserialize, Serialize};

use crate::dispute::Resolution;
use crate::training::ruling::{
    self, Call, Cited, Dispute, DisputeAsk, Next, NextAsk, NotesAsk, Ruling, Said, SettledAsk,
};
use crate::training::Score;

/// How often, and how many times, the review is looked for.
const REVIEW_POLL_MILLIS: i64 = 5_000;
const REVIEW_POLLS: u32 = 1_440;

/// How often, and how many times, the keeper's answer to an offer is looked for.
const OFFER_POLL_MILLIS: i64 = 30_000;
const OFFER_POLLS: u32 = 20_160;

/// What the round's deliberation came to, held until the round is over.
#[derive(Serialize, Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
struct Decided {
    domain: String,
    round: i32,
    rounds: i32,
    findings: Vec<String>,
    scores: Option<(Score, Score)>,
    /// The reason of the ruling that stood after the challenge: what is carried to the next swarm.
    reason: Option<String>,
    /// The ruling that stood, or was disputed, after the challenge.
    in_force: Option<Ruling>,
}

/// Where a round stands.
#[derive(Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub(super) struct State {
    run_id: String,
    /// Looks so far at what is being waited for.
    polls: u32,
    decided: Option<Decided>,
}

/// What the app heard since the last step.
#[derive(Deserialize)]
#[serde(tag = "type", rename_all_fields = "camelCase")]
pub(super) enum Heard {
    /// The driver starts for this run.
    Start { run_id: String },
    /// The app was opened again with this run unfinished; `offered` when its specialist had been put to the keeper.
    Resume { run_id: String, offered: bool },
    /// The run as it is now: there at all, its review complete, the run over.
    Review {
        found: bool,
        reviewed: bool,
        ended: bool,
    },
    /// The ruling and its one challenge are done.
    Deliberated {
        domain: String,
        round: i32,
        rounds: i32,
        findings: Vec<String>,
        scores: Option<(Score, Score)>,
        facts: IndexMap<String, String>,
        /// Why the keeper has it, when no ruling was made.
        why: Option<String>,
        ruled: Option<Ruling>,
        in_force: Option<Ruling>,
        challenge: Option<Cited>,
    },
    /// The dispute that was raised ended so.
    Settled { resolution: Resolution },
    /// The offer step as it is now: its run there at all, and the step's status.
    Offer { found: bool, status: Option<String> },
    /// The adoption's gate was passed, or not.
    Adopted { adopted: bool },
}

/// Something the app performs, in order. `ReadReview`, `Deliberate`, `Settle`, `ReadOffer` and `Adopt` are answered in
/// the next step; with none of them the round is over.
#[derive(Serialize, Debug)]
#[serde(tag = "type", rename_all_fields = "camelCase")]
pub(super) enum Effect {
    ReadReview,
    Wait {
        millis: i64,
    },
    /// Read the run's results and findings and have the ruling made.
    Deliberate,
    /// Raise this dispute between the Nanny and the Antagonist for the queen.
    Settle {
        dispute: Box<Dispute>,
        case_key: String,
        /// It has had its one investigation: she may not commission another.
        investigated: bool,
    },
    Notes {
        notes: Vec<Said>,
    },
    /// The specialist is offered to the keeper.
    MarkOffered,
    Republish,
    ReadOffer,
    /// Adopt the specialist, through the gate.
    Adopt,
    /// Say that the specialist was adopted.
    NoteAdopted,
    /// Cancel the round's run, so its offer can never be approved.
    Cancel,
    /// Carry what the round found to the next swarm.
    Carry {
        reason: Option<String>,
        findings: Vec<String>,
    },
    /// Launch the next round with the findings.
    Launch {
        round: i32,
        findings: Vec<String>,
    },
}

#[derive(Deserialize)]
pub(super) struct Ask {
    state: Option<State>,
    heard: Heard,
}

#[derive(Serialize)]
pub(super) struct Step {
    state: State,
    effects: Vec<Effect>,
}

/// The round is over and nothing adopted: what it found is carried without a reason or findings.
fn closed() -> Vec<Effect> {
    vec![
        Effect::Carry {
            reason: None,
            findings: Vec::new(),
        },
        Effect::Republish,
    ]
}

/// One more look is owed after a wait, unless that was the last.
fn waited(state: &mut State, polls: u32, millis: i64, again: Effect) -> Vec<Effect> {
    state.polls = state.polls.saturating_add(1);
    let mut effects = vec![Effect::Wait { millis }];
    if state.polls < polls {
        effects.push(again);
    }
    effects
}

/// What the round's next step has the app do.
fn act(run_id: &str, decided: &Decided, next: Next) -> Vec<Effect> {
    let said_of_it = matches!(next.kind, "OfferToKeeper" | "Stop");
    let notes = ruling::notes(&NotesAsk {
        run_id: run_id.to_owned(),
        domain: decided.domain.clone(),
        kind: next.kind.to_owned(),
        reason: decided
            .in_force
            .as_ref()
            .filter(|_| said_of_it)
            .map(|r| r.reason.clone()),
        scores: decided.scores,
    });
    let mut effects = vec![Effect::Notes { notes }];
    if next.kind == "OfferToKeeper" {
        effects.extend([Effect::MarkOffered, Effect::Republish, Effect::ReadOffer]);
        return effects;
    }
    // This round is over: its offer is cancelled, so nothing it holds can be approved.
    effects.push(Effect::Cancel);
    effects.push(Effect::Carry {
        reason: decided.reason.clone(),
        findings: decided.findings.clone(),
    });
    if next.kind == "Refine" {
        effects.push(Effect::Launch {
            round: next.round,
            findings: next.findings,
        });
    }
    effects.push(Effect::Republish);
    effects
}

/// One step of the round.
pub(super) fn step(ask: Ask) -> Result<Step, String> {
    let mut state = ask.state.unwrap_or_default();
    let effects = match ask.heard {
        Heard::Start { run_id } => {
            state = State {
                run_id,
                ..State::default()
            };
            vec![Effect::ReadReview]
        }
        Heard::Resume { run_id, offered } => {
            state = State {
                run_id,
                ..State::default()
            };
            // An offer already made is waited on, not ruled again.
            vec![if offered {
                Effect::ReadOffer
            } else {
                Effect::ReadReview
            }]
        }
        Heard::Review { found: false, .. } => Vec::new(),
        Heard::Review { reviewed: true, .. } => vec![Effect::Deliberate],
        Heard::Review { ended: true, .. } => Vec::new(),
        Heard::Review { .. } => waited(
            &mut state,
            REVIEW_POLLS,
            REVIEW_POLL_MILLIS,
            Effect::ReadReview,
        ),
        Heard::Deliberated {
            domain,
            round,
            rounds,
            findings,
            scores,
            facts,
            why,
            ruled,
            in_force,
            challenge,
        } => {
            let decided = Decided {
                domain,
                round,
                rounds,
                findings,
                scores,
                reason: in_force
                    .as_ref()
                    .map(|r| r.reason.clone())
                    .or_else(|| ruled.map(|r| r.reason)),
                in_force,
            };
            let next = ruling::next(NextAsk {
                round,
                rounds,
                findings: decided.findings.clone(),
                why,
                call: decided.in_force.as_ref().map(|r| r.call),
                disputed: challenge.is_some(),
            });
            let effects = match (next.kind, &decided.in_force, challenge) {
                ("SettleDispute", Some(in_force), Some(challenge)) => {
                    let raised = ruling::dispute(&DisputeAsk {
                        call: in_force.call,
                        reason: in_force.reason.clone(),
                        fact_id: challenge.fact_id,
                        text: challenge.text,
                    });
                    // The listed facts first, then what the dispute adds beside them.
                    let mut listed = facts;
                    listed.extend(raised.facts.clone());
                    let mut dispute = Box::new(raised);
                    dispute.facts = listed;
                    vec![Effect::Settle {
                        dispute,
                        case_key: format!("training:{}:{round}", state.run_id),
                        investigated: true,
                    }]
                }
                _ => act(&state.run_id, &decided, next),
            };
            state.decided = Some(decided);
            state.polls = 0;
            effects
        }
        Heard::Settled { resolution } => {
            let decided = state
                .decided
                .as_ref()
                .ok_or("the queen was told of a settling with no round under way")?;
            let call: Call = decided
                .in_force
                .as_ref()
                .ok_or("the queen was told of a settling with no ruling in dispute")?
                .call;
            let next = ruling::next_after_dispute(SettledAsk {
                option_id: resolution.ruled_option().map(str::to_owned),
                call,
                round: decided.round,
                rounds: decided.rounds,
                findings: decided.findings.clone(),
            });
            act(&state.run_id, decided, next)
        }
        Heard::Offer { found: false, .. } => vec![Effect::Republish],
        Heard::Offer { status, .. } => match status.as_deref() {
            Some("Completed") => vec![Effect::Adopt],
            Some("Failed" | "Escalated" | "Cancelled") => closed(),
            _ => {
                let mut effects = waited(
                    &mut state,
                    OFFER_POLLS,
                    OFFER_POLL_MILLIS,
                    Effect::ReadOffer,
                );
                if state.polls >= OFFER_POLLS {
                    effects.push(Effect::Republish);
                }
                effects
            }
        },
        Heard::Adopted { adopted } => {
            let mut effects = closed();
            if adopted {
                effects.insert(0, Effect::NoteAdopted);
            }
            effects
        }
    };
    Ok(Step { state, effects })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{json, Value};

    /// Takes one step from `state` on `heard`, both as the app writes them.
    fn take_step(state: &Value, heard: Value) -> (Value, Vec<Value>) {
        let ask: Ask = serde_json::from_value(json!({"state": state, "heard": heard}))
            .expect("the call is read");
        let next = serde_json::to_value(step(ask).expect("a step")).expect("written");
        let effects = next["effects"].as_array().expect("effects").clone();
        (next["state"].clone(), effects)
    }

    fn kinds(effects: &[Value]) -> Vec<&str> {
        effects
            .iter()
            .map(|e| e["type"].as_str().expect("a type"))
            .collect()
    }

    fn started() -> Value {
        let (state, effects) = take_step(&Value::Null, json!({"type": "Start", "runId": "r1"}));
        assert_eq!(kinds(&effects), ["ReadReview"]);
        state
    }

    fn review(found: bool, reviewed: bool, ended: bool) -> Value {
        json!({"type": "Review", "found": found, "reviewed": reviewed, "ended": ended})
    }

    fn ruling(call: &str, reason: &str) -> Value {
        json!({"call": call, "reason": reason, "factId": "f2", "byModel": true})
    }

    fn deliberated(round: i32, ruled: Value, in_force: Value, challenge: Value) -> Value {
        json!({
            "type": "Deliberated", "domain": "tax law", "round": round, "rounds": 3,
            "findings": ["missed X"],
            "scores": [{"met": 1, "of": 3}, {"met": 3, "of": 3}],
            "facts": {"f1": "a", "f2": "b"}, "why": null,
            "ruled": ruled, "inForce": in_force, "challenge": challenge,
        })
    }

    fn offered() -> Value {
        let pass = ruling("Pass", "Won [f2]");
        let (state, effects) =
            take_step(&started(), deliberated(1, pass.clone(), pass, Value::Null));
        assert_eq!(
            kinds(&effects),
            ["Notes", "MarkOffered", "Republish", "ReadOffer"]
        );
        assert_eq!(effects[0]["notes"][0]["voice"], "TrainingOffer");
        assert_eq!(
            effects[0]["notes"][0]["args"],
            json!(["tax law", "1/3", "3/3"])
        );
        state
    }

    #[test]
    fn the_review_is_waited_for_until_it_is_in_the_run_ends_or_the_looks_run_out() {
        let state = started();
        assert_eq!(
            kinds(&take_step(&state, review(true, true, true)).1),
            ["Deliberate"]
        );
        assert!(take_step(&state, review(true, false, true)).1.is_empty());
        assert!(take_step(&state, review(false, false, false)).1.is_empty());
        let (mut next, effects) = take_step(&state, review(true, false, false));
        assert_eq!(kinds(&effects), ["Wait", "ReadReview"]);
        assert_eq!(effects[0]["millis"], REVIEW_POLL_MILLIS);
        next["polls"] = json!(REVIEW_POLLS - 1);
        assert_eq!(
            kinds(&take_step(&next, review(true, false, false)).1),
            ["Wait"]
        );
    }

    #[test]
    fn a_resumed_round_waits_on_its_offer_or_looks_for_its_review() {
        let resumed = |offered| {
            let heard = json!({"type": "Resume", "runId": "r1", "offered": offered});
            take_step(&Value::Null, heard).1
        };
        assert_eq!(kinds(&resumed(true)), ["ReadOffer"]);
        assert_eq!(kinds(&resumed(false)), ["ReadReview"]);
    }

    #[test]
    fn a_refine_cancels_carries_and_launches_the_next_round_and_the_last_round_stops() {
        let refine = ruling("Refine", "More [f2]");
        let heard = |round| deliberated(round, refine.clone(), refine.clone(), Value::Null);
        let effects = take_step(&started(), heard(1)).1;
        assert_eq!(
            kinds(&effects),
            ["Notes", "Cancel", "Carry", "Launch", "Republish"]
        );
        assert_eq!(effects[0]["notes"], json!([]));
        assert_eq!(effects[2]["reason"], "More [f2]");
        assert_eq!(effects[3]["round"], 2);
        assert_eq!(effects[3]["findings"], json!(["missed X"]));
        let effects = take_step(&started(), heard(3)).1;
        assert_eq!(kinds(&effects), ["Notes", "Cancel", "Carry", "Republish"]);
        assert_eq!(effects[0]["notes"][0]["voice"], "TrainingStopped");
        // Her quote is one safe line: the brackets are markup and are taken out.
        assert_eq!(effects[0]["notes"][0]["quote"], "More f2");
    }

    #[test]
    fn a_dispute_is_raised_and_only_a_named_option_moves_it_from_the_keeper() {
        let pass = ruling("Pass", "Won [f2]");
        let revised = ruling("Refine", "Again [f2]");
        let challenge = json!({"factId": "f2", "text": "Only three tasks."});
        let (state, effects) = take_step(&started(), deliberated(1, pass, revised, challenge));
        assert_eq!(kinds(&effects), ["Settle"]);
        assert_eq!(effects[0]["caseKey"], "training:r1:1");
        assert_eq!(effects[0]["investigated"], true);
        let facts = effects[0]["dispute"]["facts"].as_object().expect("facts");
        assert_eq!(facts.len(), 4);
        let settled = |resolution: Value| {
            take_step(&state, json!({"type": "Settled", "resolution": resolution})).1
        };
        let ruled = |option: &str| {
            json!({
                "type": "Agreed",
                "outcome": {"type": "Ruled", "optionId": option, "reason": "f2", "byModel": true},
                "approach": {"kind": "Rule", "line": "x", "factIds": [], "missing": null},
            })
        };
        let effects = settled(ruled("uphold"));
        assert_eq!(kinds(&effects)[3], "Launch");
        // What is carried is the reason that stood, not the one first settled on.
        assert_eq!(effects[2]["reason"], "Again [f2]");
        assert_eq!(
            kinds(&settled(ruled("stop"))),
            ["Notes", "Cancel", "Carry", "Republish"]
        );
        let keeper = settled(json!({
            "type": "Escalated",
            "escalation": {"reason": "NotAgreed", "approach": null, "objections": [], "missing": null},
        }));
        assert_eq!(keeper[0]["notes"][0]["voice"], "TrainingNeedsYou");
        assert_eq!(kinds(&keeper), ["Notes", "Cancel", "Carry", "Republish"]);
    }

    #[test]
    fn only_a_completed_offer_adopts_and_the_wait_is_bounded() {
        let state = offered();
        let offer = |state: &Value, found: bool, status: Value| {
            take_step(
                state,
                json!({"type": "Offer", "found": found, "status": status}),
            )
        };
        assert_eq!(kinds(&offer(&state, true, json!("Completed")).1), ["Adopt"]);
        for status in ["Failed", "Escalated", "Cancelled"] {
            assert_eq!(
                kinds(&offer(&state, true, json!(status)).1),
                ["Carry", "Republish"],
                "{status}"
            );
        }
        assert_eq!(kinds(&offer(&state, false, Value::Null).1), ["Republish"]);
        let (mut next, effects) = offer(&state, true, json!("AwaitingApproval"));
        assert_eq!(kinds(&effects), ["Wait", "ReadOffer"]);
        next["polls"] = json!(OFFER_POLLS - 1);
        assert_eq!(
            kinds(&offer(&next, true, Value::Null).1),
            ["Wait", "Republish"]
        );
        let adopted = |yes: bool| take_step(&state, json!({"type": "Adopted", "adopted": yes})).1;
        assert_eq!(kinds(&adopted(true)), ["NoteAdopted", "Carry", "Republish"]);
        assert_eq!(kinds(&adopted(false)), ["Carry", "Republish"]);
    }
}
