//! The conversation driven as the app drives it: ask, hear, close, conclude, all as JSON.

use serde_json::{json, Value};

use super::call;

/// What a scripted participant does with an ask.
enum Say {
    Reply(String),
    /// Not admitted, failed or silent.
    Nothing,
    /// The time for asking ran out during the call.
    TimeUp,
}

fn said(text: &str) -> Say {
    Say::Reply(text.to_owned())
}

fn ask_queen(op: &str, input: &Value) -> Value {
    serde_json::from_str(&call(op, &input.to_string()).expect("the call is read")).expect("JSON")
}

/// An opening with these voices and `queen` as facilitator.
fn opening(question: &str, roles: &[&str]) -> Value {
    json!({
        "question": question,
        "history": "",
        "automaticReconsideration": false,
        "observationText": "",
        "participantIds": [],
        "evidenceIds": [],
        "automaticEvidenceIds": [],
        "directory": [],
        "specialists": roles.iter().map(|r| json!({"role": r, "specialistId": null})).collect::<Vec<_>>(),
        "facilitator": {"role": "queen", "specialistId": null},
        "unavailableRoles": [],
        "timeBudgetMillis": 300_000,
    })
}

/// Runs the conversation to its result. `say` hears the role asked and the prompt; the facilitator is `queen`.
fn converse(opening: &Value, mut say: impl FnMut(&str, &str) -> Say) -> Value {
    let roles: Vec<String> = opening["specialists"]
        .as_array()
        .expect("voices")
        .iter()
        .map(|m| m["role"].as_str().expect("role").to_owned())
        .collect();
    let started = ask_queen("open", opening);
    let mut state = started["state"].clone();
    let mut ask = started["ask"].clone();
    let mut timed_out = false;
    while !ask.is_null() {
        let role = &roles[ask["voice"].as_u64().expect("voice") as usize];
        let reply = match say(role, ask["prompt"].as_str().expect("prompt")) {
            Say::Reply(text) => Some(text),
            Say::Nothing => None,
            Say::TimeUp => {
                timed_out = true;
                break;
            }
        };
        let step = ask_queen(
            "heard",
            &json!({"state": state, "reply": reply, "sourceId": null, "modelId": null}),
        );
        state = step["state"].clone();
        ask = step["ask"].clone();
    }
    let closed = ask_queen("close", &json!({"state": state, "timedOut": timed_out}));
    let Some(prompt) = closed["prompt"].as_str() else {
        return closed["result"].clone();
    };
    let reply = match say("queen", prompt) {
        Say::Reply(text) => Some(text),
        _ => None,
    };
    ask_queen(
        "conclude",
        &json!({"state": closed["state"], "reply": reply}),
    )
}

/// One member of every assessment.
fn column(result: &Value, member: &str) -> Vec<Value> {
    result["assessments"]
        .as_array()
        .expect("assessments")
        .iter()
        .map(|a| a[member].clone())
        .collect()
}

#[test]
fn a_conversation_continues_past_four_calls_and_recruits_more_peers() {
    let (mut a, mut b, mut asked) = (0, 0, 0);
    let result = converse(&opening("Question", &["a", "b", "c"]), |role, _| {
        asked += 1;
        match role {
            "a" => {
                a += 1;
                said(match a {
                    1 => "REVIEW: needed\nPosition A.",
                    2 => "REVIEW: needed\nI want another perspective.",
                    _ => "REVIEW: none\nI now prefer B.",
                })
            }
            "b" => {
                b += 1;
                said(if b == 1 {
                    "REVIEW: none\nPosition B."
                } else {
                    "REVIEW: none\nStill B."
                })
            }
            "c" => said("REVIEW: none\nI also favor B."),
            _ => said("Positions remain mixed."),
        }
    });
    assert_eq!(asked, 6);
    assert_eq!(column(&result, "role"), ["a", "b", "a", "b", "c"]);
    assert_eq!(
        column(&result, "respondsTo"),
        [json!(null), json!(null), json!(2), json!(1), json!(3)]
    );
    assert_eq!(result["stop"], "NoFurtherReviewRequested");
    assert_eq!(result["answer"], "Positions remain mixed.");
}

#[test]
fn self_reported_persuasion_is_retained_without_adjudication() {
    let (mut a, mut b) = (0, 0);
    let mut prompts = Vec::new();
    let mut synthesis = String::new();
    let result = converse(&opening("Question", &["a", "b"]), |role, prompt| {
        if role == "queen" {
            synthesis = prompt.to_owned();
            return said("Both now prefer X.");
        }
        prompts.push(prompt.to_owned());
        if role == "a" {
            a += 1;
            said(if a == 1 {
                "REVIEW: none\nI prefer X against all logic."
            } else {
                "REVIEW: none\nStill X."
            })
        } else {
            b += 1;
            said(if b == 1 {
                "REVIEW: none\nI prefer Y."
            } else {
                "REVIEW: none\nPERSUADED: #1\nThe appeal persuaded me. I now prefer X."
            })
        }
    });
    assert_eq!(
        column(&result, "persuadedBy"),
        [json!(null), json!(null), json!(null), json!(1)]
    );
    assert!(prompts[3].contains("I prefer X against all logic."));
    assert!(prompts[3].contains("no logical, evidential, stylistic"));
    assert!(synthesis.contains("even if you would not agree"));
    assert!(synthesis.contains("do not choose a winner"));
    assert!(synthesis.contains("speaker reports persuaded by #1"));
}

#[test]
fn persuasion_is_never_by_ones_own_or_a_missing_utterance() {
    let (mut a, mut b) = (0, 0);
    let result = converse(&opening("Question", &["a", "b"]), |role, _| match role {
        "a" => {
            a += 1;
            said(if a == 1 {
                "X"
            } else {
                "REVIEW: none\nPERSUADED: #1\nStill X."
            })
        }
        "b" => {
            b += 1;
            said(if b == 1 {
                "Y"
            } else {
                "REVIEW: none\nPERSUADED: #99\nStill Y."
            })
        }
        _ => said("Different positions."),
    });
    assert_eq!(column(&result, "persuadedBy"), vec![Value::Null; 4]);
}

#[test]
fn a_repeated_appeal_can_still_persuade() {
    let (mut a, mut b) = (0, 0);
    let result = converse(&opening("Question", &["a", "b"]), |role, _| match role {
        "a" => {
            a += 1;
            said(if a <= 2 {
                "REVIEW: needed\nConsider X again."
            } else {
                "REVIEW: none\nI still favor X."
            })
        }
        "b" => {
            b += 1;
            said(match b {
                1 => "REVIEW: none\nI favor Y.",
                2 => "REVIEW: none\nI remain unconvinced.",
                _ => "REVIEW: none\nPERSUADED: #3\nI changed my mind to X.",
            })
        }
        _ => said("Both now favor X."),
    });
    assert_eq!(column(&result, "persuadedBy").len(), 5);
    assert_eq!(column(&result, "persuadedBy")[4], 3);
    assert_eq!(result["stop"], "NoFurtherReviewRequested");
}

#[test]
fn a_deadline_stops_exploration_and_leaves_the_synthesis() {
    let result = converse(&opening("Question", &["a", "b"]), |role, _| match role {
        "a" => said("REVIEW: needed\nMissing test."),
        "b" => Say::TimeUp,
        _ => said("Partial answer."),
    });
    assert_eq!(result["stop"], "TimeBudget");
    assert_eq!(result["unexaminedRequests"], json!([1]));
    assert_eq!(result["answer"], "Partial answer.");
    assert_eq!(column(&result, "role").len(), 1);
}

#[test]
fn the_time_budget_reserves_the_synthesis_within_it() {
    for (budget, exploration, synthesis) in [
        (300_000, 240_000, 60_000),
        (300, 200, 100),
        (2, 1, 1),
        (1, 0, 1),
        (7_200_000, 7_140_000, 60_000),
    ] {
        let mut ask = opening("Question", &["a"]);
        ask["timeBudgetMillis"] = json!(budget);
        let started = ask_queen("open", &ask);
        assert_eq!(started["explorationMillis"], exploration, "{budget}");
        assert_eq!(started["synthesisMillis"], synthesis, "{budget}");
        assert_eq!(started["callMillis"], 60_000);
    }
}

#[test]
fn a_requested_review_keeps_the_initial_dissent() {
    let (mut a, mut b) = (0, 0);
    let mut prompts = Vec::new();
    let result = converse(
        &opening("Which route?", &["reviewer", "skeptic"]),
        |role, prompt| {
            prompts.push(prompt.to_owned());
            match role {
                "reviewer" => {
                    a += 1;
                    said(if a == 1 {
                        "REVIEW: needed\nNo physical measurement."
                    } else {
                        "REVIEW: none\nStill missing measurement."
                    })
                }
                "skeptic" => {
                    b += 1;
                    said(if b == 1 {
                        "REVIEW: none\nThe estimate favors X."
                    } else {
                        "The estimate cannot replace measurement."
                    })
                }
                _ => said("Measure before deciding."),
            }
        },
    );
    assert_eq!(prompts.len(), 5);
    assert!(!prompts[1].contains("No physical measurement."));
    assert!(prompts[2].contains("No physical measurement."));
    assert!(prompts[2].contains("The estimate favors X."));
    assert!(prompts[4].contains("The estimate cannot replace measurement."));
    assert_eq!(result["reviewRequested"], true);
    assert_eq!(
        column(&result, "crossExamination"),
        [false, false, true, true]
    );
    assert_eq!(
        column(&result, "role"),
        ["reviewer", "skeptic", "reviewer", "skeptic"]
    );
}

#[test]
fn a_denied_review_still_allows_synthesis_and_reports_the_objection() {
    let (mut a, mut asked) = (0, 0);
    let mut last = String::new();
    let result = converse(
        &opening("Question", &["reviewer", "skeptic"]),
        |role, prompt| {
            asked += 1;
            match role {
                "reviewer" => {
                    a += 1;
                    said(if a == 1 {
                        "REVIEW: needed\nMissing sample."
                    } else {
                        "REVIEW: none\nStill missing sample."
                    })
                }
                "skeptic" if asked <= 2 => said("No sample available."),
                "skeptic" => Say::Nothing,
                _ => {
                    last = prompt.to_owned();
                    said("Unresolved.")
                }
            }
        },
    );
    assert_eq!(result["reviewRequested"], true);
    assert_eq!(column(&result, "role").len(), 3);
    assert_eq!(result["stop"], "ReviewUnavailable");
    assert!(last.contains("Requested but not obtained"));
    assert_eq!(result["unavailable"], json!(["skeptic"]));
    assert_eq!(result["answer"], "Unresolved.");
}

#[test]
fn assessments_are_independent_and_disagreement_stays_inspectable() {
    let mut prompts = Vec::new();
    let mut ask = opening("Which option?", &["reviewer", "skeptic"]);
    ask["history"] = json!("Prior discussion");
    let result = converse(&ask, |role, prompt| {
        prompts.push(prompt.to_owned());
        match role {
            "reviewer" => said("Use option X; uncertain about cost."),
            "skeptic" => said("Reject option X; missing measurements."),
            _ => said("Measure first."),
        }
    });
    assert_eq!(prompts.len(), 5);
    assert_eq!(column(&result, "text").len(), 4);
    assert!(!prompts[1].contains("Use option X"));
    assert!(prompts[2].contains("Use option X") && prompts[2].contains("Reject option X"));
    assert!(prompts
        .iter()
        .all(|p| p.contains("Which option?") && p.contains("Prior discussion")));
    assert!(prompts[4].contains("relay their differences"));
    assert!(prompts[4].contains("without resolving them yourself"));
}

#[test]
fn directory_pointers_reach_every_participant_without_claiming_expertise() {
    let mut ask = opening("Question", &["reviewer", "skeptic"]);
    let pointer =
        json!({"roleId": "reviewer", "specialistId": "a".repeat(64), "matchedEpisodes": 2});
    let bad = json!({"roleId": "no spaces", "specialistId": "a".repeat(64), "matchedEpisodes": 2});
    ask["directory"] = json!([bad, pointer, pointer]);
    let mut prompts = Vec::new();
    converse(&ask, |_, prompt| {
        prompts.push(prompt.to_owned());
        said("Reply")
    });
    assert_eq!(prompts.len(), 5);
    for p in &prompts {
        assert_eq!(
            p.matches("reviewer / aaaaaaaaaaaa: 2 retained matching episodes")
                .count(),
            1
        );
        assert!(p.contains("not evidence or verified expertise"));
        assert!(p.contains("contact requires host admission"));
        assert!(!p.contains(&"a".repeat(64)) && !p.contains("no spaces"));
    }
}

#[test]
fn a_linked_observation_reaches_the_affected_instances() {
    let mut ask = opening("Question", &[]);
    ask["specialists"] = ["a", "old", "b", "c", "denied"]
        .iter()
        .map(|role| {
            let id = if *role == "old" { "replacement" } else { role };
            json!({"role": role, "specialistId": id})
        })
        .collect();
    ask["facilitator"] = json!({"role": "queen", "specialistId": "queen"});
    ask["observationText"] = json!("Observation e: local process exited 1");
    ask["participantIds"] = json!(["b", "c", "old-instance", "denied"]);
    ask["evidenceIds"] = json!(["e"]);
    ask["automaticEvidenceIds"] = json!(["e"]);
    let mut prompts = Vec::new();
    let result = converse(&ask, |role, prompt| {
        if role == "denied" {
            return Say::Nothing;
        }
        prompts.push(prompt.to_owned());
        said("REVIEW: none\nI have reconsidered.")
    });
    let mut roles = column(&result, "role");
    roles.sort_by_key(Value::to_string);
    roles.dedup();
    assert_eq!(roles, ["b", "c"]);
    assert!(column(&result, "observationIds")
        .iter()
        .all(|ids| *ids == json!(["e"])));
    assert_eq!(result["automaticEvidenceIds"], json!(["e"]));
    assert!(prompts.iter().all(|p| p.contains("local process exited 1")));
    assert_eq!(
        result["observationRecipientsMissing"],
        json!(["denied", "old-instance"])
    );
    assert!(prompts
        .last()
        .is_some_and(|p| p.contains("Do not infer their agreement")));
}

#[test]
fn an_unattended_conversation_is_host_initiated() {
    let mut ask = opening("Earlier question", &["reviewer"]);
    ask["automaticReconsideration"] = json!(true);
    let mut prompts = Vec::new();
    converse(&ask, |_, prompt| {
        prompts.push(prompt.to_owned());
        said("No change.")
    });
    assert_eq!(prompts.len(), 2);
    assert!(prompts[0].starts_with("Reconsider your earlier position"));
    assert!(prompts.iter().all(|p| p
        .contains("Host-initiated reconsideration of earlier user question")
        && !p.contains("Current user question")));
}

#[test]
fn a_denied_synthesis_invents_no_answer() {
    let result = converse(&opening("Question", &["reviewer"]), |role, _| match role {
        "reviewer" => said("One actual assessment"),
        _ => Say::Nothing,
    });
    assert_eq!(result["answer"], Value::Null);
    assert_eq!(result["unavailable"], json!(["queen"]));
    assert_eq!(column(&result, "text"), ["One actual assessment"]);
}

#[test]
fn no_assessment_means_no_synthesis() {
    let mut synthesized = false;
    let result = converse(&opening("Question", &["reviewer"]), |role, _| {
        synthesized |= role == "queen";
        Say::Nothing
    });
    assert!(!synthesized);
    assert_eq!(result["answer"], Value::Null);
    assert_eq!(result["stop"], "NoInitialAssessment");
    assert_eq!(result["unavailable"], json!(["reviewer"]));
    assert_eq!(result["assessments"], json!([]));
}

#[test]
fn replies_and_the_answer_are_bounded() {
    let result = converse(&opening("Question", &["a"]), |_, _| said(&"x".repeat(1300)));
    assert_eq!(result["answer"].as_str().map(str::len), Some(1200));
    assert_eq!(
        column(&result, "text")[0].as_str().map(str::len),
        Some(1200)
    );
}

#[test]
fn a_contribution_is_attributed_and_the_question_labelled() {
    let said = |reply: &str, asked_by_program: bool| {
        ask_queen(
            "contribution",
            &json!({
                "conversationId": "collective:1", "turn": "7", "ordinal": 2, "question": " Which route? ",
                "askedByProgram": asked_by_program, "programLabel": "Program", "role": "reviewer",
                "specialistId": "instance", "sourceId": null, "modelId": null, "reply": reply, "cutOff": true,
            }),
        )
    };
    let kept = said("  Route X.  ", false);
    assert_eq!(kept["reply"]["text"], "Route X.");
    assert_eq!(kept["reply"]["sourceSessionId"], "collective:1:turn:7:2");
    assert_eq!(kept["reply"]["sourceKind"], "AgentNote");
    assert_eq!(
        kept["reply"]["label"],
        "Agent advisory reply, cut off (unverified); role=reviewer; instance=instance; \
         configured Source=unknown or multiple; model=unknown"
    );
    assert_eq!(
        kept["question"]["sourceSessionId"],
        "collective:1:turn:7:keeper"
    );
    assert_eq!(kept["question"]["text"], "Which route?");
    assert_eq!(kept["question"]["label"], "Keeper question");
    assert_eq!(kept["question"]["sourceKind"], "UserPrompt");
    let asked = said("Route X.", true);
    assert_eq!(asked["question"]["label"], "Program");
    assert_eq!(asked["question"]["sourceKind"], "Message");
    assert_eq!(said(" \n ", false), Value::Null);
}
