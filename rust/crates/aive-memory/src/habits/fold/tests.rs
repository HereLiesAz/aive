use super::*;
use crate::habits::testkit::*;

fn records(times: &[i64]) -> Vec<ProcedureTrace> {
    let receipts: Vec<ProcedureTrace> = times
        .iter()
        .map(|at| {
            with(receipt("w", *at, CI), |t| {
                t.task_run_id = format!("tr-{at}")
            })
        })
        .collect();
    let runs = finished(&receipts);
    (0..runs.len()).map(|i| record_of(&runs, i, true)).collect()
}

#[test]
fn runs_on_either_side_of_a_boundary_are_counted_apart_until_it_moves() {
    let apart = merge(records(&[1, 2, 3, 4, 5]), &[2]);
    let counts = |r: &[ProcedureTrace]| r.iter().map(|t| fold(t).uses).collect::<Vec<_>>();
    assert_eq!(counts(&apart), [2, 3]);
    assert_eq!(counts(&merge(apart, &[9])), [5]);
}

#[test]
fn a_record_keeps_its_first_time_and_its_newest() {
    let one = merge(records(&[1, 2, 3, 4, 5]), &[]);
    let kept = fold(&one[0]);
    assert_eq!(kept.first_at_epoch_millis, 1);
    assert_eq!(kept.newest_at_epoch_millis, [5, 4, 3]);
    assert_eq!(one[0].task_run_id, "tr-5");
    assert!(one[0].validate().is_ok());
    assert_eq!(
        ProcedureTrace::from_json(&one[0].to_json()).unwrap(),
        one[0]
    );
}

#[test]
fn nothing_is_said_to_follow_two_that_finished_at_the_same_instant() {
    let r = records(&[1, 2, 2]);
    assert_eq!(fold(&r[0]).followed_by[0].operations.len(), 1);
    assert!(fold(&r[1]).followed_by.is_empty());
}

#[test]
fn a_fold_whose_counts_and_times_disagree_is_refused() {
    let good = merge(records(&[1, 2, 3]), &[]).remove(0);
    let bad: [fn(&mut ProcedureTrace); 4] = [
        |t| t.recorded_at_epoch_millis = 9,
        |t| t.operation = None,
        |t| fold_mut(t).uses = 1,
        |t| fold_mut(t).first_at_epoch_millis = 8,
    ];
    for change in bad {
        assert!(with(good.clone(), change).validate().is_err());
    }
}
