//! Criterion (e) of docs/RUST-ENGINE-RUNLOOP.md, measured: how many heap allocations one `RunMachine::step` makes when nothing
//! changed. Not part of the default run (`cargo test -p aive-core --test runmachine_alloc -- --ignored --nocapture`), like
//! `graph_bench`: it prints the numbers and fails only if a step with no change allocates more per task than the bound below,
//! which is about the measured baseline (11 per task) and the number a later change must not exceed.

use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicUsize, Ordering};

use aive_core::workflow::graph::Condition;
use aive_core::workflow::readiness::RunStatus;
use aive_core::workflow::run::{Entry, Executor, Input, RunMachine, Spec, Task, TimeLimit};
use aive_core::workflow::status::WorkflowStatus;

struct Counting;
static ALLOCS: AtomicUsize = AtomicUsize::new(0);

unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        ALLOCS.fetch_add(1, Ordering::Relaxed);
        unsafe { System.alloc(layout) }
    }
    unsafe fn dealloc(&self, ptr: *mut u8, layout: Layout) {
        unsafe { System.dealloc(ptr, layout) }
    }
}

#[global_allocator]
static GLOBAL: Counting = Counting;

fn entry(i: usize, status: RunStatus) -> Entry {
    let id = format!("t{i}");
    Entry {
        task: Task {
            id: id.clone(),
            status,
            attempt: 1,
            code: String::new(),
            message: String::new(),
            undecided_failure: false,
            role: String::new(),
            tokens: 0,
            held_attempts: 0,
            artifacts: Vec::new(),
            timed_out_attempts: 0,
            provider: String::new(),
            provider_run: String::new(),
            retry_not_before: None,
            estimate: 0,
            external_run: String::new(),
            unavailable: false,
            clock: None,
            progress_at: None,
            auto_millis: 0,
            auto_hard_millis: 0,
            awaits: false,
        },
        spec: Spec {
            id,
            depends_on: if i == 0 {
                Vec::new()
            } else {
                vec![format!("t{}", i - 1)]
            },
            condition: Condition::Always,
            human_approval: false,
            release_check: false,
            executor: Executor::Other,
            effectful: false,
            time_limit: TimeLimit::Off,
            budget_role: String::new(),
            allowance: None,
        },
    }
}

#[test]
#[ignore = "a measurement: run with --ignored --nocapture"]
fn an_idle_step_allocations_per_task() {
    for n in [20usize, 200] {
        // A chain whose head is Running: nothing is due, nothing settles, nothing is asked.
        let entries: Vec<Entry> = (0..n)
            .map(|i| {
                entry(
                    i,
                    if i == 0 {
                        RunStatus::Running
                    } else {
                        RunStatus::Blocked
                    },
                )
            })
            .collect();
        let mut machine = RunMachine::open(WorkflowStatus::Running, entries);
        machine.step(&[Input::Tick { now: 1_000 }]).unwrap();
        let before = ALLOCS.load(Ordering::Relaxed);
        let out = machine.step(&[Input::Tick { now: 2_000 }]).unwrap();
        let used = ALLOCS.load(Ordering::Relaxed) - before;
        assert!(!out.persist);
        println!(
            "{n} tasks: {used} allocations for an idle step ({:.1} per task)",
            used as f64 / n as f64
        );
        assert!(
            used <= 14 * n,
            "an idle step allocates {used} times for {n} tasks"
        );
    }
}
