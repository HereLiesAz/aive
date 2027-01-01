//! The collective-evaluation harness and the arrangement experiment (docs/Collective-Evaluation.md and
//! docs/Procedural-Ecosystem.md, section 7): the figures (`metrics`), who is asked next in the three ways (`harness`),
//! the generated tasks and how an answer to one is read (`tasks`), how a problem's answer is read and checked
//! (`cultures`) and the arrangement experiment (`experiment`). Its cultures are made by `crate::dish`.
//!
//! The app asks the models. A run that needs their replies is played again from the start on every call, over the
//! replies the app has so far, until it needs one the app does not have: that request is the answer. Nothing is kept
//! here between calls.

pub(crate) mod cultures;
pub(crate) mod experiment;
mod harness;
mod metrics;
pub(crate) mod tasks;

pub(crate) use experiment::{all as arrangements, Answering, Arrangement};
use serde::de::DeserializeOwned;
use serde::Serialize;

use crate::{read, unknown, write};

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "matched" => answer(json, metrics::matched),
        "qualityRate" => answer(json, |trials: Vec<metrics::Trial>| {
            metrics::quality_rate(&trials)
        }),
        "costPerSuccess" => answer(json, |trials: Vec<metrics::Trial>| {
            metrics::cost_per_success(&trials)
        }),
        "errorCorrelation" => answer(json, metrics::error_correlation),
        "disagreementRetention" => answer(json, |trials: Vec<metrics::Trial>| {
            metrics::disagreement_retention(&trials)
        }),
        "reportByMode" => answer(json, metrics::report_by_mode),
        "meanRounds" => answer(json, metrics::mean_rounds),
        "meanMessagesShown" => answer(json, metrics::mean_messages_shown),
        "majority" => answer(json, |answers: Vec<String>| harness::majority(&answers)),
        "harness" => write(&harness::step(&read(json)?)?),
        "tasks" => answer(json, tasks::of),
        "verify" => answer(json, tasks::verify),
        "finalAnswer" => answer(json, |reply: String| tasks::final_answer(&reply)),
        "rota" => answer(json, |ask: cultures::Which| {
            cultures::rota(ask.seed, ask.index)
        }),
        "store" => answer(json, |ask: cultures::Which| {
            cultures::store(ask.seed, ask.index)
        }),
        "answerLine" => answer(json, |reply: String| {
            cultures::answer_line(&reply).to_owned()
        }),
        "read" => answer(json, |ask: cultures::Reading| ask.checks.read(&ask.reply)),
        "arrives" => write(&read::<cultures::Checking>(json)?.arrives()?),
        "holds" => write(&read::<cultures::Checking>(json)?.holds()?),
        "arrangements" => write(&experiment::all()),
        "calls" => answer(json, |arrangement: experiment::Arrangement| {
            arrangement.calls()
        }),
        "takesUp" => answer(json, |ask: experiment::TakingUp| {
            experiment::takes_up(&ask.reply, &ask.claim)
        }),
        "trial" => write(&experiment::step(&read(json)?)?),
        _ => Err(unknown(op)),
    }
}

/// Reads the call as what `rule` takes and writes what it gives.
fn answer<I: DeserializeOwned, O: Serialize>(
    json: &str,
    rule: impl FnOnce(I) -> O,
) -> Result<String, String> {
    write(&rule(read(json)?))
}

/// The colonies the dish compares: the names of the arrangements.
pub(crate) fn colonies() -> Vec<String> {
    experiment::all().into_iter().map(|a| a.name).collect()
}

/// Every order of `0..size`, in the order the tasks and problems of a seed were first made from.
pub(crate) fn orders(size: usize) -> Vec<Vec<usize>> {
    if size == 0 {
        return vec![Vec::new()];
    }
    orders(size - 1)
        .into_iter()
        .flat_map(|shorter| {
            (0..size).map(move |at| {
                let mut order = shorter.clone();
                order.insert(at.min(order.len()), size - 1);
                order
            })
        })
        .collect()
}
