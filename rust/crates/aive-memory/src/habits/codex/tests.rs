use super::*;

const AT: i64 = 1_000;

fn one(line: &str) -> Option<ActionRecord> {
    action_of_line(line, "cli-codex", AT)
}

#[test]
fn a_finished_command_is_a_shell_action_with_its_output() {
    let a = one(r#"{"type":"item.completed","item":{"id":"item_1","type":"command_execution","command":"bash -lc ls","aggregated_output":"a\nb\n","exit_code":0,"status":"completed"}}"#).unwrap();
    assert_eq!(a.operation, "cli:cli-codex/shell");
    assert_eq!(a.args, Jv::parse(r#"{"command":"bash -lc ls"}"#).unwrap());
    assert_eq!(a.result_text, "a\nb\n");
    assert!(!a.is_error);
    assert_eq!((a.gate, a.effect_hint), (ActionGate::None, false));
    assert_eq!((a.started_at, a.finished_at), (AT, AT));
    // A cli call makes no replayable body.
    assert!(crate::habits::action::ActionBody::of(&a).is_none());
}

#[test]
fn a_command_that_failed_is_an_error_action() {
    let a = one(r#"{"type":"item.completed","item":{"type":"command_execution","command":"false","aggregated_output":"","exit_code":1,"status":"failed"}}"#).unwrap();
    assert!(a.is_error);
    let b = one(r#"{"type":"item.completed","item":{"type":"command_execution","command":"x","aggregated_output":"","exit_code":2}}"#).unwrap();
    assert!(b.is_error);
}

#[test]
fn an_mcp_call_keeps_its_arguments_in_the_order_sent_and_its_text_blocks() {
    let a = one(r#"{"type":"item.completed","item":{"type":"mcp_tool_call","server":"docs","tool":"search","arguments":{"zeta":1,"alpha":"x"},"result":{"content":[{"type":"text","text":"one"},{"type":"image","data":"…"},{"type":"text","text":"two"}]},"error":null,"status":"completed"}}"#).unwrap();
    assert_eq!(a.operation, "cli:cli-codex/docs__search");
    assert_eq!(
        a.args.to_string(),
        Jv::parse(r#"{"zeta":1,"alpha":"x"}"#).unwrap().to_string()
    );
    assert_eq!(a.result_text, "one\ntwo");
    assert!(!a.is_error);
    let e = one(r#"{"type":"item.completed","item":{"type":"mcp_tool_call","server":"docs","tool":"search","arguments":{},"error":{"message":"no such page"},"status":"failed"}}"#).unwrap();
    assert!(e.is_error);
    assert_eq!(e.result_text, "no such page");
}

#[test]
fn searches_and_file_changes_are_actions_and_nothing_else_is() {
    let s = one(r#"{"type":"item.completed","item":{"type":"web_search","query":"rust jsonl"}}"#)
        .unwrap();
    assert_eq!(s.operation, "cli:cli-codex/web_search");
    let f = one(r#"{"type":"item.completed","item":{"type":"file_change","changes":[{"path":"a.rs","kind":"update"}],"status":"completed"}}"#).unwrap();
    assert_eq!(f.operation, "cli:cli-codex/file_change");
    for line in [
        r#"{"type":"item.started","item":{"type":"command_execution","command":"ls","status":"in_progress"}}"#,
        r#"{"type":"item.completed","item":{"type":"command_execution","command":"ls","status":"declined"}}"#,
        r#"{"type":"item.completed","item":{"type":"agent_message","text":"done"}}"#,
        r#"{"type":"item.completed","item":{"type":"reasoning","text":"hm"}}"#,
        r#"{"type":"turn.completed","usage":{"input_tokens":1}}"#,
        r#"{"type":"item.completed","item":{"type":"mcp_tool_call","server":"s"}}"#,
        "not json",
        "",
    ] {
        assert!(one(line).is_none(), "{line}");
    }
}

#[test]
fn a_stream_yields_its_actions_in_order_and_cuts_a_long_answer() {
    let long = "x".repeat(MAX_RESULT_CHARS + 50);
    let stream = format!(
        "{}\n{}\n{}\n",
        r#"{"type":"thread.started","thread_id":"t"}"#,
        format_args!(
            r#"{{"type":"item.completed","item":{{"type":"command_execution","command":"cat big","aggregated_output":"{long}","exit_code":0}}}}"#
        ),
        r#"{"type":"item.completed","item":{"type":"web_search","query":"q"}}"#,
    );
    let list = actions_of(&stream, "cli-codex", AT);
    assert_eq!(list.len(), 2);
    assert_eq!(list[0].result_text.len(), MAX_RESULT_CHARS);
    assert_eq!(list[1].operation, "cli:cli-codex/web_search");
}

#[test]
fn a_captured_action_banks_as_the_frame_text_every_action_does() {
    let a = one(r#"{"type":"item.completed","item":{"type":"command_execution","command":"ls","aggregated_output":"ok","exit_code":0}}"#).unwrap();
    let text = crate::habits::action::frame_text::render(&a);
    let parsed = crate::habits::action::frame_text::parse(&text).unwrap();
    assert_eq!(parsed.operation, "cli:cli-codex/shell");
}
