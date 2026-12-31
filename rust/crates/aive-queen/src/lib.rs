//! The queen's rules: her decisions, the prompts they are asked in and the parsers of what comes back (the owner,
//! 2026-12-30). The app calls her models, keeps what is decided and draws it.
//!
//! One call is one operation, `module.name`, JSON in and JSON out. The JSON is the app's own serialised types, read
//! here field by field: a module declares only what its rules use, and never writes a record back whole.
#![forbid(unsafe_code)]

use serde::de::DeserializeOwned;
use serde::Serialize;

mod authority;
mod collective;
mod dish;
mod dispute;
mod eval;
mod evidence;
mod evolution;
mod improvement;
mod lifecycle;
mod nanny;
mod plan;
mod plan_loop;
mod planning;
mod residual;
mod review;
mod revision;
mod scoring;
mod signals;
mod situation;
mod text;
mod training;
mod training_loop;

/// Runs `op` on `json`. The error says what was wrong with the call; nothing is kept between calls.
pub fn call(op: &str, json: &str) -> Result<String, String> {
    match op.split_once('.') {
        Some(("authority", name)) => authority::call(name, json),
        Some(("collective", name)) => collective::call(name, json),
        Some(("planning", name)) => planning::call(name, json),
        Some(("revision", name)) => revision::call(name, json),
        Some(("lifecycle", name)) => lifecycle::call(name, json),
        Some(("improvement", name)) => improvement::call(name, json),
        Some(("scoring", name)) => scoring::call(name, json),
        Some(("evidence", name)) => evidence::call(name, json),
        Some(("signals", name)) => signals::call(name, json),
        Some(("situation", name)) => situation::call(name, json),
        Some(("text", name)) => text::call(name, json),
        Some(("nanny", name)) => nanny::call(name, json),
        Some(("review", name)) => review::call(name, json),
        Some(("training", name)) => training::call(name, json),
        Some(("training_loop", name)) => training_loop::call(name, json),
        Some(("plan", name)) => plan::call(name, json),
        Some(("eval", name)) => eval::call(name, json),
        Some(("evolution", name)) => evolution::call(name, json),
        Some(("dish", name)) => dish::call(name, json),
        Some(("plan_loop", name)) => plan_loop::call(name, json),
        Some(("dispute", name)) => dispute::call(name, json),
        Some(("residual", name)) => residual::call(name, json),
        _ => Err(unknown(op)),
    }
}

pub(crate) fn unknown(op: &str) -> String {
    format!("the queen has no operation {op:?}")
}

pub(crate) fn read<T: DeserializeOwned>(json: &str) -> Result<T, String> {
    serde_json::from_str(json).map_err(|e| format!("the queen could not read the call: {e}"))
}

pub(crate) fn write<T: Serialize + ?Sized>(value: &T) -> Result<String, String> {
    serde_json::to_string(value).map_err(|e| format!("the queen could not answer: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_unknown_operation_is_refused_by_name() {
        for op in ["text", "text.nothing", "nothing.line", ""] {
            assert!(call(op, "null").is_err(), "{op}");
        }
    }
}
