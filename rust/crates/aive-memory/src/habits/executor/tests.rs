//! Ported from `McpActionExecutorIntegrationTest`: replaying an action habit with the recorded call, its
//! arguments, no model, and the MCP host's own consent. An interrupted attempt is uncertain, never resent.

use super::*;
use crate::habits::action::{ActionGate, ActionRecord};
use crate::habits::store::InMemoryAttemptJournal;
use std::cell::RefCell;
use std::rc::Rc;

fn args() -> Jv {
    Jv::parse(r#"{"query":"flaky test","limit":5}"#).unwrap()
}

fn body() -> ActionBody {
    let rec = ActionRecord::new(
        &operation_of("srv", "search_issues"),
        args(),
        "old",
        false,
        ActionGate::None,
        false,
        1,
        2,
    )
    .unwrap();
    ActionBody::of(&rec).unwrap()
}

#[derive(Debug)]
struct Box_ {
    offers: Vec<ToolOffer>,
    calls: Calls,
    answer: CallOutcome,
}

impl Toolbox for Box_ {
    fn offers(&self) -> Vec<ToolOffer> {
        self.offers.clone()
    }

    fn call(&mut self, name: &str, args: &Jv) -> Result<CallOutcome, String> {
        self.calls
            .borrow_mut()
            .push((name.to_string(), args.clone()));
        Ok(self.answer.clone())
    }
}

fn offer(server: &str) -> ToolOffer {
    ToolOffer {
        server_id: server.into(),
        tool_name: "search_issues".into(),
        name: "m1_search_issues".into(),
    }
}

fn ok(text: &str) -> CallOutcome {
    CallOutcome {
        is_error: false,
        text: text.into(),
    }
}

type Calls = Rc<RefCell<Vec<(String, Jv)>>>;

fn toolbox(offers: Vec<ToolOffer>, answer: CallOutcome) -> (Box_, Calls) {
    let calls = Rc::new(RefCell::new(Vec::new()));
    (
        Box_ {
            offers,
            calls: calls.clone(),
            answer,
        },
        calls,
    )
}

fn run<'a>(
    b: Option<&'a mut (dyn Toolbox + 'a)>,
    found: Option<ActionBody>,
    address: Option<&'a str>,
    journal: &mut dyn AttemptJournal,
) -> StepExecution {
    dispatch(
        DispatchContext {
            address,
            body: found,
            toolbox: b,
            task_run_id: "tr",
            task_attempt: 1,
        },
        journal,
    )
}

#[test]
fn it_calls_the_recorded_tool_with_the_recorded_arguments_and_no_model() {
    let (mut b, calls) = toolbox(vec![offer("srv")], ok("found 3"));
    let address = body().address().unwrap();
    let done = run(
        Some(&mut b),
        Some(body()),
        Some(&address),
        &mut InMemoryAttemptJournal::default(),
    );
    assert_eq!(done.status, StepStatus::Completed);
    assert_eq!(*calls.borrow(), [("m1_search_issues".to_string(), args())]);
    assert!(done.artifacts[0].text.contains("found 3"));
    assert_eq!(done.artifacts[0].source, action_habits::SERVICE);
    assert_eq!(done.artifacts[0].id, "tr:mcp-action:1");
}

#[test]
fn a_server_or_tool_that_is_no_longer_offered_fails_the_step_and_calls_nothing() {
    let (mut b, calls) = toolbox(vec![offer("other")], ok("x"));
    let address = body().address().unwrap();
    let mut j = InMemoryAttemptJournal::default();
    assert_eq!(
        run(Some(&mut b), Some(body()), Some(&address), &mut j).status,
        StepStatus::Failed
    );
    assert!(calls.borrow().is_empty());
    assert_eq!(
        run(None, Some(body()), Some(&address), &mut j).status,
        StepStatus::Failed
    );
}

#[test]
fn a_refusal_or_a_failed_call_is_a_failed_step_never_a_completed_one() {
    let (mut b, _) = toolbox(
        vec![offer("srv")],
        CallOutcome {
            is_error: true,
            text: "The user did not allow tools from S in this run.".into(),
        },
    );
    let address = body().address().unwrap();
    let done = run(
        Some(&mut b),
        Some(body()),
        Some(&address),
        &mut InMemoryAttemptJournal::default(),
    );
    assert_eq!(done.status, StepStatus::Failed);
    assert!(done.progress_message.unwrap().contains("did not allow"));
}

#[test]
fn a_missing_body_or_an_unnamed_step_fails_before_any_call() {
    let (mut b, calls) = toolbox(vec![offer("srv")], ok("x"));
    let address = body().address().unwrap();
    let mut j = InMemoryAttemptJournal::default();
    assert_eq!(
        run(Some(&mut b), None, Some(&address), &mut j).status,
        StepStatus::Failed
    );
    assert_eq!(
        run(Some(&mut b), Some(body()), None, &mut j).status,
        StepStatus::Failed
    );
    assert!(calls.borrow().is_empty());
}

#[test]
fn a_restart_in_the_middle_is_reported_not_repeated() {
    assert_eq!(reconcile().status, StepStatus::Failed);
}

#[test]
fn a_call_interrupted_after_it_began_is_never_sent_again_and_reconciles_as_uncertain() {
    let mut journal = InMemoryAttemptJournal::default();
    let address = body().address().unwrap();
    let (mut first, _) = toolbox(vec![offer("srv")], ok("x"));
    assert_eq!(
        run(Some(&mut first), Some(body()), Some(&address), &mut journal).status,
        StepStatus::Completed
    );
    // The app restarted before the result was saved: the same task run and attempt is dispatched again.
    let (mut second, calls) = toolbox(vec![offer("srv")], ok("x"));
    let again = run(
        Some(&mut second),
        Some(body()),
        Some(&address),
        &mut journal,
    );
    assert_eq!(again.status, StepStatus::Running);
    assert_eq!(again.external_run_id.as_deref(), Some("tr#1"));
    assert!(calls.borrow().is_empty());
    assert_eq!(reconcile().status, StepStatus::Failed);
}

#[test]
fn the_attempt_is_recorded_before_the_server_is_contacted() {
    #[derive(Debug)]
    struct Spy {
        journal: Rc<RefCell<InMemoryAttemptJournal>>,
        recorded_when_called: Rc<RefCell<bool>>,
    }
    impl Toolbox for Spy {
        fn offers(&self) -> Vec<ToolOffer> {
            vec![offer("srv")]
        }

        fn call(&mut self, _: &str, _: &Jv) -> Result<CallOutcome, String> {
            *self.recorded_when_called.borrow_mut() = !self.journal.borrow_mut().begin("tr#1");
            Ok(ok("x"))
        }
    }
    struct Shared(Rc<RefCell<InMemoryAttemptJournal>>);
    impl AttemptJournal for Shared {
        fn begin(&mut self, attempt: &str) -> bool {
            self.0.borrow_mut().begin(attempt)
        }
    }
    let journal = Rc::new(RefCell::new(InMemoryAttemptJournal::default()));
    let flag = Rc::new(RefCell::new(false));
    let mut spy = Spy {
        journal: journal.clone(),
        recorded_when_called: flag.clone(),
    };
    let address = body().address().unwrap();
    run(
        Some(&mut spy),
        Some(body()),
        Some(&address),
        &mut Shared(journal),
    );
    assert!(*flag.borrow());
}
