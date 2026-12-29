//! The ledger on disk: it keeps everything, writes only what changed, and never opens unreadable.

use super::super::replay::{
    decide, ProcedureSideEffect, ReplayDecision, ReplayInputs, ReplayQuery,
};
use super::*;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU32, Ordering};

fn file() -> PathBuf {
    static NEXT: AtomicU32 = AtomicU32::new(0);
    let name = format!(
        "aive-replay-{}-{}.db",
        std::process::id(),
        NEXT.fetch_add(1, Ordering::Relaxed)
    );
    let path = std::env::temp_dir().join(name);
    let _ = std::fs::remove_file(&path);
    path
}

fn open(path: &Path) -> Done<HabitReplayLedger> {
    HabitReplayLedger::open(
        Connection::open(path).unwrap(),
        HabitFormationSettings::default(),
    )
}

fn run(role: &str, i: i64) -> ReplaySourceRun {
    ReplaySourceRun {
        workflow_run_id: format!("w{i}"),
        task_run_id: format!("{role}-t{i}"),
        attempt: 1,
        role_id: role.into(),
        inputs: ReplayInputs {
            objective: format!("Write the status update for item{i}"),
            criteria: vec![],
            context: vec![],
        },
        artifact_kind: "Research".into(),
        output: format!("Status update for item{i} - all checks passed and the team approved it."),
        prompt_tokens: 100,
        output_tokens: 40,
        at_epoch_millis: i,
    }
}

fn learned(path: &Path) -> (HabitReplayLedger, String) {
    let mut l = open(path).unwrap();
    for i in 1..=3 {
        assert!(l.record_source(run("writer", i)).unwrap());
    }
    let id = l.state().habits[0].id().to_string();
    (l, id)
}

#[test]
fn everything_is_there_after_a_reopen() {
    let path = file();
    let (mut l, id) = learned(&path);
    l.mark_seen("task:1").unwrap();
    l.decline(&id, "turned back", 5).unwrap();
    l.revoke(&id).unwrap();
    l.record_replay(&id, 7).unwrap();
    l.record_miss(&format!("proc:{id}@1")).unwrap();
    l.record_miss("proc:nothing:here@1").unwrap();
    l.approve_continued_use("github-action:ci.yml").unwrap();
    l.approve_continued_use("deployment:staging").unwrap();
    l.revoke_continued_use("deployment:staging").unwrap();
    let bounds = ReplayPermissions {
        max_side_effect: ProcedureSideEffect::Reversible,
        allowed_executor_kinds: Some(vec![]),
    };
    assert!(l
        .bound_operation("github-action:ci.yml", bounds.clone())
        .unwrap());
    let before = l.state().clone();
    drop(l);
    let again = open(&path).unwrap();
    assert_eq!(*again.state(), before);
    let habit = &again.state().habits[0];
    assert_eq!(
        (habit.status, habit.declines, habit.matcher_misses),
        (ReplayStatus::Revoked, 1, 1)
    );
    assert_eq!(again.state().operation_matcher_misses, 1);
    assert_eq!(
        again.state().operation_bounds["github-action:ci.yml"],
        bounds
    );
    assert_eq!(
        again.state().continued_use_operations,
        ["github-action:ci.yml"]
    );
    assert!(again.has_seen("task:1").unwrap() && !again.has_seen("task:2").unwrap());
    assert_eq!(again.source_count().unwrap(), 3);
}

#[test]
fn no_source_class_or_seen_key_is_ever_dropped() {
    let path = file();
    let mut l = open(&path).unwrap();
    l.atomically(|l| {
        for c in 0..30 {
            for i in 0..12 {
                l.record_source(run(&format!("role{c}"), i))?;
            }
        }
        for n in 0..2100 {
            l.mark_seen(&format!("run{n}:1"))?;
        }
        Ok(())
    })
    .unwrap();
    drop(l);
    let l = open(&path).unwrap();
    assert_eq!(
        (l.source_count().unwrap(), l.state().habits.len()),
        (360, 30)
    );
    assert!(l.has_seen("run0:1").unwrap() && l.has_seen("run2099:1").unwrap());
}

#[test]
fn the_same_run_is_counted_once() {
    let (mut l, _) = learned(&file());
    assert!(!l.record_source(run("writer", 3)).unwrap());
    assert_eq!(l.source_count().unwrap(), 3);
}

#[test]
fn a_ledger_that_cannot_be_read_does_not_open_and_is_left_as_it_is() {
    let path = file();
    std::fs::write(&path, "this is not a database, but it was a ledger").unwrap();
    assert!(open(&path).is_err());
    assert_eq!(
        std::fs::read_to_string(&path).unwrap(),
        "this is not a database, but it was a ledger"
    );
    for damage in [
        "UPDATE replay_habit SET body = '{'",
        "UPDATE replay_bound SET body = '{'",
    ] {
        let path = file();
        let (mut l, _) = learned(&path);
        l.bound_operation("deployment:x", ReplayPermissions::default())
            .unwrap();
        l.conn.execute(damage, []).unwrap();
        drop(l);
        assert!(open(&path).is_err(), "{damage}");
        assert!(open(&path).is_err(), "opening it again repaired nothing");
    }
}

#[test]
fn a_template_altered_on_disk_does_not_replay() {
    let path = file();
    let (l, _) = learned(&path);
    let changed = l
        .conn
        .execute(
            "UPDATE replay_habit SET body = replace(body, 'approved it', 'rejected it')",
            [],
        )
        .unwrap();
    assert_eq!(changed, 1);
    drop(l);
    let query = ReplayQuery {
        role_id: "writer".into(),
        inputs: run("writer", 9).inputs,
        required_artifact_kinds: Default::default(),
        constrained: false,
    };
    let ReplayDecision::NotApplicable(reason) = decide(&open(&path).unwrap(), true, &query) else {
        panic!("an altered template replayed")
    };
    assert_eq!(reason, "the version digest does not match");
}

#[test]
fn an_edit_that_cannot_be_written_changes_nothing() {
    let (mut l, id) = learned(&file());
    let before = l.state().clone();
    l.conn.execute_batch("PRAGMA query_only = ON").unwrap();
    assert!(l.revoke(&id).is_err());
    assert!(l.approve_continued_use("deployment:x").is_err());
    assert!(l
        .bound_operation("deployment:x", ReplayPermissions::default())
        .is_err());
    assert!(l.record_source(run("writer", 9)).is_err());
    assert_eq!(*l.state(), before);
    l.conn.execute_batch("PRAGMA query_only = OFF").unwrap();
    assert!(l.revoke(&id).unwrap());
}

#[test]
fn a_pass_that_fails_half_way_keeps_nothing_of_it() {
    let path = file();
    let (mut l, id) = learned(&path);
    let before = l.state().clone();
    let failed: Done = l.atomically(|l| {
        l.mark_seen("d:x:1")?;
        l.decline(&id, "turned back", 9)?;
        Err(LedgerError("the disk is full".into()))
    });
    assert!(failed.is_err());
    assert_eq!(*l.state(), before);
    assert!(!l.has_seen("d:x:1").unwrap());
    drop(l);
    assert_eq!(*open(&path).unwrap().state(), before);
}

#[test]
fn an_edit_writes_its_own_row_only() {
    let mut l = open(&file()).unwrap();
    for role in ["writer", "editor"] {
        for i in 1..=3 {
            l.record_source(run(role, i)).unwrap();
        }
    }
    let id = l.state().habits[0].id().to_string();
    let changes = |l: &HabitReplayLedger| l.conn.total_changes();
    let start = changes(&l);
    l.revoke(&id).unwrap();
    assert_eq!(changes(&l) - start, 1);
    l.mark_seen("k").unwrap();
    assert_eq!(changes(&l) - start, 2);
}

#[test]
fn a_decline_counts_the_runs_accepted_after_it() {
    let (mut l, id) = learned(&file());
    l.decline(&id, "turned back", 2).unwrap();
    assert_eq!(
        l.state().habits[0].accepted_since_decline,
        1,
        "the run at 3 is later"
    );
    l.record_source(run("writer", 10)).unwrap();
    assert_eq!(l.state().habits[0].accepted_since_decline, 2);
    l.decline(&id, "again", 11).unwrap();
    assert_eq!(l.state().habits[0].accepted_since_decline, 0);
    assert_eq!(l.state().habits[0].declines, 2);
}
