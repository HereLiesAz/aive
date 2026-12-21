//! The workflow engine's pure kernel, ported from Kotlin (`shared/.../workflow`).
//!
//! Kotlin's engine is not an event reducer: a `WorkflowRun` is rewritten in place and `WorkflowEvent`s are
//! an audit journal, so there is no fold to port. What is pure, deterministic and runs often is the graph
//! the run walks: the validator ([`graph`], `WorkflowGraphValidator.kt`). The types here are flat facts
//! about a task, already derived by the Kotlin side where they depend on its policy and domain objects.
//! Ids are Kotlin strings on the wire and stay strings here.

pub mod backoff;
pub mod cancel;
pub mod chain;
pub mod downstream;
pub mod failure;
pub mod fork;
pub mod graph;
pub mod readiness;
pub mod run;
pub mod status;
pub mod timeline;
pub mod transitions;
pub mod ui_journal;
