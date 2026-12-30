//! Ported from `ActionFrameTextTest`, `ActionHabitTest` and `SlottedActionBodyTest`.

use super::*;
use crate::habits::formation::{self, FormedHabit, HabitSettings, HabitStrength};
use crate::habits::replay::{eligible, ReplayLedgerState};

fn j(text: &str) -> Jv {
    Jv::parse(text).unwrap()
}

fn record(args: Jv, result: &str, is_error: bool, gate: ActionGate, effect: bool) -> ActionRecord {
    ActionRecord::new(
        &operation_of("mcp-github01", "search_issues"),
        args,
        result,
        is_error,
        gate,
        effect,
        10,
        25,
    )
    .unwrap()
}

fn default_record() -> ActionRecord {
    record(
        j(r#"{"query":"flaky test","limit":5}"#),
        "3 issues found",
        false,
        ActionGate::McpConsentRun,
        false,
    )
}

#[test]
fn the_canonical_text_has_one_header_one_line_per_argument_and_the_raw_result_after_result() {
    assert_eq!(
        frame_text::render(&default_record()),
        "ACTION mcp:mcp-github01/search_issues ok gate=McpConsentRun effect=false\n query = \"flaky test\"\n limit = 5\nRESULT\n3 issues found"
    );
    assert_eq!(
        frame_text::render(&record(
            j("{}"),
            "boom",
            true,
            ActionGate::McpConsentEach,
            true
        )),
        "ACTION mcp:mcp-github01/search_issues error gate=McpConsentEach effect=true\nRESULT\nboom"
    );
}

#[test]
fn the_canonical_text_reads_back_exactly_whatever_the_arguments_and_the_result_hold() {
    let args = Jv::Obj(vec![
        ("plain".into(), Jv::str("a = b")),
        (
            "multi line".into(),
            Jv::str("first\nsecond \"quoted\" \\ back"),
        ),
        ("quote\"in name".into(), Jv::Lit("1.5".into())),
        (
            "nested".into(),
            Jv::Obj(vec![(
                "list".into(),
                Jv::Arr(vec![Jv::number(1), Jv::Null, Jv::str("x\ny")]),
            )]),
        ),
        ("empty".into(), Jv::Arr(vec![])),
        ("flag".into(), Jv::Lit("true".into())),
        ("none".into(), Jv::Obj(vec![])),
        ("unicode".into(), Jv::str("naïve ✓ 日本")),
    ]);
    // A result that contains the frame's own words and lines, trailing and leading whitespace, and blank lines.
    let result = "\n  ACTION mcp:evil/tool ok gate=None effect=false\n x = 1\nRESULT\nnot a second frame\n\n  ";
    let action = record(
        args.clone(),
        result,
        true,
        ActionGate::McpConsentAlways,
        true,
    );
    let read = frame_text::parse(&frame_text::render(&action)).unwrap();
    assert_eq!(read.operation, action.operation);
    assert_eq!(read.args, args);
    let order = |v: &Jv| {
        v.as_obj()
            .unwrap()
            .iter()
            .map(|(k, _)| k.clone())
            .collect::<Vec<_>>()
    };
    assert_eq!(
        order(&read.args),
        order(&args),
        "arguments keep the order they were sent in"
    );
    assert_eq!(read.result_text, result);
    assert!(read.is_error && read.effect_hint);
    assert_eq!(read.gate, ActionGate::McpConsentAlways);
}

#[test]
fn an_empty_result_and_a_trimmed_chunk_still_read() {
    let text = frame_text::render(&record(
        default_record().args,
        "",
        false,
        ActionGate::McpConsentRun,
        false,
    ));
    assert_eq!(frame_text::parse(&text).unwrap().result_text, "");
    // The chunker trims each piece, so the stored text has no trailing newline after RESULT.
    assert_eq!(frame_text::parse(text.trim()).unwrap().result_text, "");
    assert_eq!(
        frame_text::parse(text.trim()).unwrap().args,
        j(r#"{"query":"flaky test","limit":5}"#)
    );
}

#[test]
fn text_that_is_not_exactly_the_canonical_form_is_not_an_action() {
    for text in [
        "",
        "ACTION",
        "ACTION mcp:a/b ok",
        "ACTION mcp:a/b ok gate=Nope effect=false\nRESULT\nx",
        "ACTION mcp:a/b maybe gate=None effect=false\nRESULT\nx",
        "ACTION mcp:a/b ok gate=None effect=false\n",
        "ACTION mcp:a/b ok gate=None effect=false",
        "ACTION mcp:a/b ok gate=None effect=false\n  x = 1\nRESULT\n",
        "ACTION mcp:a/b ok gate=None effect=false\n x=1\nRESULT\n",
        "ACTION mcp:a/b ok gate=None effect=false\n x = {\nRESULT\n",
        "ACTION mcp:a/b ok gate=None effect=false\n x = 1\n x = 2\nRESULT\n",
        "ACTION mcp:a/b ok gate=None effect=false\nstray\nRESULT\n",
        "  ACTION mcp:a/b ok gate=None effect=false\nRESULT\n",
        "Here is what I did: ACTION mcp:a/b ok gate=None effect=false\nRESULT\n",
    ] {
        assert!(frame_text::parse(text).is_none(), "{text:?}");
    }
}

#[test]
fn the_operation_is_one_token_made_from_the_server_id_and_the_tool() {
    assert_eq!(
        operation_of("mcp-github01", "search_issues"),
        "mcp:mcp-github01/search_issues"
    );
    assert_eq!(operation_of("mcp-a", "my tool\nv2"), "mcp:mcp-a/my_tool_v2");
    assert_eq!(operation_of("", "x"), "mcp:_/x");
    assert_eq!(
        cli_operation_of("claude-code", "Grep"),
        "cli:claude-code/Grep"
    );
    assert!(ActionRecord::new(
        "two words",
        j("{}"),
        "",
        false,
        ActionGate::None,
        false,
        1,
        2
    )
    .is_err());
    assert!(ActionRecord::new("op", j("{}"), "", false, ActionGate::None, false, 5, 2).is_err());
}

fn action(args: &str, gate: ActionGate, effect: bool) -> ActionRecord {
    ActionRecord::new(
        "mcp:srv/search_issues",
        j(args),
        "found 2",
        false,
        gate,
        effect,
        1,
        2,
    )
    .unwrap()
}

fn plain() -> ActionRecord {
    action(
        r#"{"query":"flaky test","limit":5}"#,
        ActionGate::None,
        false,
    )
}

#[test]
fn the_same_call_is_the_same_address_whatever_the_order_of_its_arguments() {
    let a = ActionBody::of(&action(
        r#"{"query":"x","limit":5}"#,
        ActionGate::None,
        false,
    ))
    .unwrap();
    let b = ActionBody::of(&action(
        r#"{"limit":5,"query":"x"}"#,
        ActionGate::None,
        false,
    ))
    .unwrap();
    assert_eq!(a.address(), b.address());
    assert_ne!(
        a.address(),
        ActionBody::of(&action(
            r#"{"query":"y","limit":5}"#,
            ActionGate::None,
            false
        ))
        .unwrap()
        .address()
    );
}

#[test]
fn the_source_is_the_one_canonical_text_and_reads_back_exactly() {
    let body = ActionBody::of(&action(
        r#"{"query":"flaky test","limit":5}"#,
        ActionGate::McpConsentRun,
        false,
    ))
    .unwrap();
    assert_eq!(
        body.source(),
        r#"{"operation":"mcp:srv/search_issues","args":{"limit":5,"query":"flaky test"},"gate":"McpConsentRun","effectHint":false}"#
    );
    let parsed = ActionBody::parse(&body.source()).unwrap();
    assert_eq!(parsed, body);
    assert_eq!(parsed.args.get("query"), Some(&Jv::str("flaky test")));
    assert!(ActionBody::parse("{").is_none());
    assert!(
        ActionBody::parse(r#"{"operation":"x","args":{},"gate":"Nope","effectHint":false}"#)
            .is_none()
    );
    // The address is the sidecar's digest of exactly that text.
    let artifact =
        crate::habits::store::ProcedureArtifact::from_source("run-1", &body.source()).unwrap();
    artifact.verify().unwrap();
    assert_eq!(Some(artifact.digest), body.address());
}

#[test]
fn a_call_whose_arguments_look_like_a_secret_makes_a_body_like_any_other() {
    let key = format!("use ghp_{}", "a".repeat(30));
    for args in [
        r#"{"api_key":"abc"}"#.to_string(),
        format!(r#"{{"note":"{key}"}}"#),
        r#"{"nested":{"password":"x"}}"#.to_string(),
    ] {
        let body = ActionBody::of(&action(&args, ActionGate::None, false)).unwrap();
        assert_eq!(
            Some(body.args.clone()),
            Jv::parse(&args),
            "kept exactly, nothing masked"
        );
        assert_eq!(ActionBody::parse(&body.source()), Some(body));
    }
}

#[test]
fn a_call_too_large_for_one_artifact_makes_no_body() {
    let big = Jv::Obj(vec![(
        "text".into(),
        Jv::str("x".repeat(MAX_REPLAY_ARGS_CHARS + 1)),
    )]);
    let rec =
        ActionRecord::new("mcp:srv/t", big, "", false, ActionGate::None, false, 1, 2).unwrap();
    assert!(!rec.replayable());
    assert!(ActionBody::of(&rec).is_none());
}

#[test]
fn a_body_is_gated_when_the_original_asked_for_consent_or_declared_an_effect() {
    let gated = |gate, effect| {
        ActionBody::of(&action(r#"{"q":"x"}"#, gate, effect))
            .unwrap()
            .gated()
    };
    assert!(!gated(ActionGate::None, false));
    assert!(gated(ActionGate::McpConsentEach, false));
    assert!(gated(ActionGate::None, true));
}

#[test]
fn arguments_are_sensitive_by_a_name_that_holds_text_or_by_a_key_shape() {
    let of = |args: &str| sensitive(&Jv::parse(args).unwrap());
    assert!(of(r#"{"api_key":"abc"}"#));
    assert!(of(r#"{"nested":{"password":"x"}}"#));
    assert!(of(&format!(
        r#"{{"notes":["use ghp_{}"]}}"#,
        "a".repeat(30)
    )));
    assert!(!of(r#"{"query":"flaky","max_tokens":100,"password":""}"#));
    assert!(of(r#"{"auth":"Bearer {{secret:API_KEY}}"}"#));
    assert!(sensitive_text("password=hunter22") && !sensitive_text("the build is green"));
}

#[test]
fn a_cli_agents_own_tool_call_makes_no_body_and_neither_does_the_script_sandbox() {
    let mut cli = plain();
    cli.operation = cli_operation_of("claude-code", "Grep");
    assert!(ActionBody::of(&cli).is_none());
    let mut sandbox = plain();
    sandbox.operation = operation_of(SCRIPT_SANDBOX_SERVER_ID, "run_script");
    assert!(ActionBody::of(&sandbox).is_none());
    assert!(ActionBody::of(&plain()).is_some());
}

#[test]
fn the_habit_operation_names_the_body() {
    let address = ActionBody::of(&plain()).unwrap().address().unwrap();
    let operation = action_habits::operation_of(&address);
    assert!(crate::habits::trace::is_operation(&operation));
    assert_eq!(
        action_habits::address_of(&operation),
        Some(address.as_str())
    );
    assert_eq!(action_habits::address_of("service:slack:post"), None);
    assert!(action_habits::is_action(&operation));
    // The operation a replay's own receipt names is the same one (the executor is the external service).
    let executor = crate::habits::redactor::TaskExecutor::ExternalService {
        service: action_habits::SERVICE.into(),
        operation: Some(address.clone()),
    };
    assert_eq!(
        crate::habits::redactor::operation_of(&executor),
        Some(operation)
    );
}

fn receipts(
    address: &str,
    count: i64,
    from: i64,
    sensitive: bool,
    failed_at: i64,
) -> Vec<ProcedureTrace> {
    (0..count)
        .map(|i| {
            action_habits::receipt(
                "run-1",
                "p",
                &format!("call-{}", from + i),
                address,
                i == failed_at,
                from + i,
                false,
                sensitive,
            )
            .unwrap()
        })
        .collect()
}

fn the_address() -> String {
    ActionBody::of(&plain()).unwrap().address().unwrap()
}

fn one_habit(traces: &[ProcedureTrace]) -> FormedHabit {
    formation::form(traces, HabitSettings::default()).remove(0)
}

#[test]
fn three_of_the_agents_own_calls_form_a_habit_that_is_eligible_without_a_reviewer() {
    let address = the_address();
    let state = ReplayLedgerState::default();
    assert!(!eligible(
        &one_habit(&receipts(&address, 2, 10, false, -1)),
        &state
    ));
    let three = one_habit(&receipts(&address, 3, 10, false, -1));
    assert_eq!((three.verified_uses, three.uses_since_decline), (0, 3));
    assert!(eligible(&three, &state));
}

#[test]
fn a_failed_call_blocks_the_habit_until_it_is_out_of_the_recent_uses() {
    let habit = one_habit(&receipts(&the_address(), 4, 10, false, 3));
    assert!(!eligible(&habit, &ReplayLedgerState::default()));
}

#[test]
fn a_decline_restarts_the_count_and_nothing_is_deleted() {
    let address = the_address();
    let mut decline = ProcedureTrace::new(
        "run-1",
        "p",
        "decline",
        "habit-1-approval",
        ProcedureTracePhase::Verification,
        crate::habits::formation::KEEPER_DECLINE_KIND,
        ProcedureTraceOutcome::Completed,
        100,
    );
    decline.operation = Some(action_habits::operation_of(&address));
    decline.verification = ProcedureTraceVerification::Rejected;
    let before = receipts(&address, 3, 10, false, -1);
    let after_two = receipts(&address, 2, 200, false, -1);
    let state = ReplayLedgerState::default();
    let declined = one_habit(&[before.clone(), vec![decline.clone()], after_two].concat());
    assert_eq!(declined.uses_since_decline, 2);
    assert!(!eligible(&declined, &state));
    let restarted =
        one_habit(&[before, vec![decline], receipts(&address, 3, 200, false, -1)].concat());
    assert_eq!((restarted.uses_since_decline, restarted.uses), (3, 6));
    assert!(eligible(&restarted, &state));
}

#[test]
fn a_habit_asks_once_any_use_handled_something_sensitive_and_only_then() {
    let address = the_address();
    assert!(!action_habits::needs_approval(&one_habit(&receipts(
        &address, 3, 10, false, -1
    ))));
    let sensitive = one_habit(
        &[
            receipts(&address, 2, 10, false, -1),
            receipts(&address, 1, 50, true, -1),
        ]
        .concat(),
    );
    assert!(action_habits::needs_approval(&sensitive));
    assert!(action_habits::needs_approval(&FormedHabit::blank(
        "x",
        &action_habits::operation_of(&address),
        3,
        0
    )));
}

fn body(args: &str, gate: ActionGate, effect: bool) -> ActionBody {
    ActionBody {
        operation: "mcp:srv/search_issues".into(),
        args: j(args),
        gate,
        effect_hint: effect,
    }
}

fn call(spec: &str, limit: i64, gate: ActionGate, effect: bool) -> ActionBody {
    body(
        &format!(r#"{{"query":"flaky test","spec":"{spec}","limit":{limit}}}"#),
        gate,
        effect,
    )
}

fn calls() -> Vec<ActionBody> {
    vec![
        call("LoginSpec", 5, ActionGate::None, false),
        call("CartSpec", 10, ActionGate::None, false),
        call("PR-123", 5, ActionGate::None, false),
    ]
}

#[test]
fn differing_numbers_and_identifiers_are_slots_and_the_rest_are_constants() {
    let fold = SlottedActionBody::derive(&calls()).unwrap();
    assert_eq!(
        fold.slots,
        [
            BodySlot {
                name: "limit".into(),
                kind: SlotKind::Number
            },
            BodySlot {
                name: "spec".into(),
                kind: SlotKind::Identifier
            }
        ]
    );
}

#[test]
fn an_event_that_says_the_constants_and_one_candidate_each_fills_the_call() {
    let fold = SlottedActionBody::derive(&calls()).unwrap();
    let filled = fold
        .fill("CI report: flaky test in PaymentSpec, 25 failures")
        .unwrap();
    assert_eq!(filled.args.get("query"), Some(&Jv::str("flaky test")));
    assert_eq!(filled.args.get("spec"), Some(&Jv::str("PaymentSpec")));
    assert_eq!(filled.args.get("limit"), Some(&Jv::number(25)));
    assert_eq!(filled.operation, "mcp:srv/search_issues");
}

#[test]
fn an_event_that_does_not_say_the_constants_recalls_nothing() {
    assert!(SlottedActionBody::derive(&calls())
        .unwrap()
        .fill("deploy finished for PaymentSpec after 25 minutes")
        .is_none());
}

#[test]
fn two_candidates_are_ambiguous_and_no_candidate_fills_nothing() {
    let fold = SlottedActionBody::derive(&calls()).unwrap();
    for text in [
        "flaky test in PaymentSpec and OrderSpec, 25 failures",
        "flaky test in PaymentSpec, 25 failures of 30",
        "flaky test in PaymentSpec",
        "flaky test, 25 failures",
    ] {
        assert!(fold.fill(text).is_none(), "{text}");
    }
}

#[test]
fn a_plain_word_or_an_acronym_is_not_an_identifier() {
    let fold = SlottedActionBody::derive(&calls()).unwrap();
    assert!(fold
        .fill("CI says flaky test in PaymentSpec again, 25 failures")
        .is_some());
    assert!(fold.fill("CI says flaky test again, 25 failures").is_none());
}

#[test]
fn a_fold_whose_differing_argument_is_free_text_or_not_one_kind_cannot_be_filled_and_is_not_made() {
    let text = [
        body(r#"{"query":"flaky test"}"#, ActionGate::None, false),
        body(r#"{"query":"slow build"}"#, ActionGate::None, false),
    ];
    assert!(SlottedActionBody::derive(&text).is_none());
    let flag = [
        body(r#"{"all":true}"#, ActionGate::None, false),
        body(r#"{"all":false}"#, ActionGate::None, false),
    ];
    assert!(SlottedActionBody::derive(&flag).is_none());
    // Two slots of one kind compete for one token.
    let two = [
        body(r#"{"a":1,"b":2,"query":"x y"}"#, ActionGate::None, false),
        body(r#"{"a":3,"b":4,"query":"x y"}"#, ActionGate::None, false),
    ];
    assert!(SlottedActionBody::derive(&two).is_none());
}

#[test]
fn calls_of_one_frame_only_and_different_calls_only() {
    let all = calls();
    let other = ActionBody {
        operation: "mcp:srv/other_tool".into(),
        ..all[0].clone()
    };
    assert!(SlottedActionBody::derive(&[all.clone(), vec![other]].concat()).is_none());
    assert!(SlottedActionBody::derive(&[all[0].clone(), all[0].clone()]).is_none());
    assert!(SlottedActionBody::derive(&[all[0].clone()]).is_none());
    let renamed = body(
        r#"{"q":"flaky test","spec":"LoginSpec","limit":5}"#,
        ActionGate::None,
        false,
    );
    assert!(SlottedActionBody::derive(&[all, vec![renamed]].concat()).is_none());
}

#[test]
fn a_fold_never_asks_for_less_consent_than_any_of_its_calls() {
    let fold = SlottedActionBody::derive(&[
        call("LoginSpec", 5, ActionGate::None, false),
        call("CartSpec", 10, ActionGate::McpConsentEach, true),
    ])
    .unwrap();
    let filled = fold.fill("flaky test in PaymentSpec, 25 failures").unwrap();
    assert_eq!(filled.gate, ActionGate::McpConsentEach);
    assert!(filled.effect_hint && filled.gated());
}

#[test]
fn a_fill_that_looks_like_a_secret_is_filled_like_any_other() {
    let fold = SlottedActionBody::derive(&calls()).unwrap();
    let key = format!("ghp_{}", "a1B2c3D4e5F6g7H8i9J0k1L2m3N4o5P6q7R8");
    let filled = fold
        .fill(&format!("flaky test in {key}, 25 failures"))
        .unwrap();
    assert!(filled.source().contains(&key));
}

#[test]
fn the_fold_stands_as_one_habit_made_of_its_calls_and_is_eligible_on_their_sum_only() {
    let member = |uses: usize, recent_failed: usize| FormedHabit {
        executor_kind: action_habits::EXECUTOR_KIND.into(),
        operation: action_habits::operation_of(&format!("sha256:{}", "a".repeat(64))),
        uses,
        completed_uses: uses,
        first_used_at_epoch_millis: 1,
        last_used_at_epoch_millis: 2,
        strength: HabitStrength::Forming,
        recent_uses: uses,
        recent_failed_uses: recent_failed,
        uses_since_decline: uses,
        ..FormedHabit::default()
    };
    let state = ReplayLedgerState::default();
    let op = action_habits::operation_of(&format!("sha256:{}", "b".repeat(64)));
    let enough = action_habits::aggregate(&[member(1, 0), member(2, 0)], &op);
    assert_eq!(enough.uses, 3);
    assert!(eligible(&enough, &state));
    assert!(!eligible(
        &action_habits::aggregate(&[member(1, 0), member(1, 0)], &op),
        &state
    ));
    assert!(!eligible(
        &action_habits::aggregate(&[member(2, 0), member(2, 1)], &op),
        &state
    ));
}

#[test]
fn an_approval_shows_the_call() {
    let text = calls()[0].describe();
    assert!(
        text.contains("mcp:srv/search_issues") && text.contains("LoginSpec"),
        "{text}"
    );
}
