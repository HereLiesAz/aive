//! Criterion (e) of docs/RUST-ENGINE-RUNLOOP.md, measured: how many heap allocations one `RunMachine::step` makes when nothing
//! changed. The bound is none: a step that changes nothing, fed the facts Kotlin sends each cycle (the clock, the spend, the
//! flags), allocates nothing. (`cargo test -p aive-core --test runmachine_alloc -- --nocapture` prints the numbers; the
//! baseline before the change was about 11 per task.) This file holds one test, so the counter is not shared.

use std::alloc::{GlobalAlloc, Layout, System};
use std::sync::atomic::{AtomicUsize, Ordering};

use aive_core::workflow::graph::Condition;
use aive_core::workflow::readiness::RunStatus;
use aive_core::workflow::run::{
    Caps, Entry, Executor, Input, RunMachine, Spec, Spend, Task, TimeLimit,
};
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
fn an_idle_step_allocates_nothing() {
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
        let facts = [
            Input::Tick { now: 2_000 },
            Input::Clock {
                task: "t0".to_owned(),
                progress_at: Some(1_500),
                auto_millis: 0,
                auto_hard_millis: 0,
                awaits: false,
            },
            Input::Spending {
                caps: Caps::default(),
                spend: Spend::default(),
            },
            Input::Flags {
                paused: false,
                spend_stopped: false,
            },
        ];
        // The first step with these facts records them; the next, with the same, changes nothing.
        machine.step(&facts).unwrap();
        for (label, inputs) in [("a tick", &facts[..1]), ("a cycle's facts", &facts[..])] {
            let before = ALLOCS.load(Ordering::Relaxed);
            let out = machine.step(inputs).unwrap();
            let used = ALLOCS.load(Ordering::Relaxed) - before;
            assert!(!out.persist);
            println!("{n} tasks, {label}: {used} allocations for an idle step");
            assert_eq!(used, 0, "an idle step allocates for {n} tasks");
        }
    }
}
