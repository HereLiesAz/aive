//! The limits of a training. The trainer may set one; it can only tighten the keeper's caps, never loosen them.

use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Serialize};

use super::{marked, number, Limits, Results};
use crate::lifecycle::after_prefix;
use crate::nanny::{lines, trim};

/// The most rounds of draft, practice, review and ruling, unless the trainer sets a tighter number.
pub(crate) const MAX_ROUNDS: i32 = 3;

/// The practice tasks each round, unless the trainer sets fewer.
pub(crate) const PRACTICE_TASKS: i32 = 3;

/// What the app reads as a decimal number (ASCII digits only; `NaN` and `Infinity` in that spelling).
static DOUBLE: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r"^[\x00-\x20]*[+-]?(?:NaN|Infinity|",
        r"(?:(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?",
        r"|0[xX](?:[0-9a-fA-F]+\.?|[0-9a-fA-F]*\.[0-9a-fA-F]+)[pP][+-]?[0-9]+)[fFdD]?)[\x00-\x20]*$",
    ))
    .expect("the number pattern is fixed and valid")
});

/// A decimal digit of any script.
static DIGIT: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^\p{Nd}$").expect("the digit pattern is fixed and valid"));

/// A limit the trainer asked for. Any part may be absent.
#[derive(Default, PartialEq, Debug, Deserialize, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct TrainerLimit {
    rounds: Option<i32>,
    tasks: Option<i32>,
    spend_usd: Option<String>,
}

/// Limits in force and what the trainer asked.
#[derive(Deserialize)]
pub(crate) struct Asked {
    base: Limits,
    trainer: Option<TrainerLimit>,
}

/// A round's results against its limits.
#[derive(Deserialize)]
pub(crate) struct SpendAsk {
    results: Results,
    limits: Limits,
}

/// The keeper's hourly spend cap, and the rounds and tasks an agent queen set.
#[derive(Default, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub(crate) struct DefaultsAsk {
    keeper_cap: Option<String>,
    rounds: Option<i32>,
    tasks: Option<i32>,
}

/// The defaults, held to the keeper's hourly spend cap when there is one.
pub(crate) fn defaults(ask: DefaultsAsk) -> Limits {
    Limits {
        rounds: ask.rounds.unwrap_or(MAX_ROUNDS),
        tasks: ask.tasks.unwrap_or(PRACTICE_TASKS),
        spend_usd: ask.keeper_cap.filter(|cap| number(cap) > 0.0),
    }
}

/// The base tightened by the trainer: each number is the smaller of the two, never the larger. A value below one (or
/// not a number) is ignored. With no cap in the base, the trainer may set one (that is tighter than none).
pub(crate) fn tighten(ask: Asked) -> Limits {
    let Asked { base, trainer } = ask;
    let Some(trainer) = trainer else { return base };
    let tighter = |asked: Option<i32>, held: i32| match asked {
        Some(n) if n >= 1 => n.min(held),
        _ => held,
    };
    let spend_usd = match trainer.spend_usd.filter(|asked| number(asked) > 0.0) {
        None => base.spend_usd,
        Some(asked) => match base.spend_usd {
            Some(held) if number(&held).is_nan() || number(&held) <= number(&asked) => Some(held),
            _ => Some(asked),
        },
    };
    Limits {
        rounds: tighter(trainer.rounds, base.rounds),
        tasks: tighter(trainer.tasks, base.tasks),
        spend_usd,
    }
}

/// Whether the trainer asked for more than the base allows anywhere (it is ignored there; the app may say so).
pub(crate) fn loosens(ask: &Asked) -> bool {
    let Some(trainer) = &ask.trainer else {
        return false;
    };
    let spend = matches!(
        (&trainer.spend_usd, &ask.base.spend_usd),
        (Some(asked), Some(held)) if number(asked) > number(held)
    );
    trainer.rounds.unwrap_or(0) > ask.base.rounds
        || trainer.tasks.unwrap_or(0) > ask.base.tasks
        || spend
}

/// A whole number as the app reads one: a sign and decimal digits of any script, within 32 bits.
fn whole(text: &str) -> Option<i32> {
    let digits = text.strip_prefix(['+', '-']).unwrap_or(text);
    if digits.is_empty() {
        return None;
    }
    let is_digit = |c: char| DIGIT.is_match(c.encode_utf8(&mut [0; 4]));
    let sign = if text.starts_with('-') { -1 } else { 1 };
    digits.chars().try_fold(0i32, |sum, c| {
        if !is_digit(c) || c.len_utf16() != 1 {
            return None;
        }
        // Each script's digits are ten in a row, with none of another script's next to them.
        let before = (1..10)
            .map_while(|back| char::from_u32(u32::from(c) - back))
            .take_while(|&d| is_digit(d))
            .count() as i32;
        sum.checked_mul(10)?.checked_add(sign * before)
    })
}

/// The limit a trainer states in its reply: lines `LIMIT ROUNDS: n`, `LIMIT TASKS: n`, `LIMIT SPEND: x` (USD). None
/// when it states none (then the keeper's caps are the only limit). The sum is left as written, for the app to read.
pub(crate) fn trainer_limit(reply: &str) -> Option<TrainerLimit> {
    let mut limit = TrainerLimit::default();
    for raw in lines(reply) {
        let line = trim(&raw).trim_matches(marked);
        if after_prefix(line, "LIMIT").is_none() {
            continue;
        }
        let Some((key, value)) = line.split_once(':') else {
            continue;
        };
        let value = trim(value);
        match trim(key).to_uppercase().as_str() {
            // A line that cannot be read leaves what an earlier one set.
            "LIMIT ROUNDS" => limit.rounds = whole(value).or(limit.rounds),
            "LIMIT TASKS" => limit.tasks = whole(value).or(limit.tasks),
            "LIMIT SPEND" => {
                let sum = trim(value.trim_start_matches('$'));
                // Only a sum with an end is a limit.
                if DOUBLE.is_match(sum) && number(sum).is_finite() {
                    limit.spend_usd = Some(sum.to_owned());
                }
            }
            _ => {}
        }
    }
    (limit != TrainerLimit::default()).then_some(limit)
}

/// Whether the round's spend reached the cap, or cannot be trusted against one (a cap fails closed on unpriced spend).
pub(crate) fn over_spend(results: &Results, limits: &Limits) -> bool {
    let Some(cap) = &limits.spend_usd else {
        return false;
    };
    let spent = results.spent_usd.as_deref().map_or(0.0, number);
    results.unpriced || spent >= number(cap)
}

/// [`over_spend`] as the app asks it.
pub(crate) fn over_spend_asked(ask: &SpendAsk) -> bool {
    over_spend(&ask.results, &ask.limits)
}

#[cfg(test)]
mod tests {
    use super::super::fixtures::{limits, results};
    use super::*;

    fn asked(rounds: Option<i32>, tasks: Option<i32>, spend: Option<&str>) -> Asked {
        Asked {
            base: limits(3, 3, Some("1.0")),
            trainer: Some(TrainerLimit {
                rounds,
                tasks,
                spend_usd: spend.map(str::to_owned),
            }),
        }
    }

    #[test]
    fn a_trainer_can_only_tighten() {
        assert_eq!(
            tighten(asked(Some(2), Some(9), Some("5.0"))),
            limits(2, 3, Some("1.0"))
        );
        assert!(loosens(&asked(None, Some(9), None)));
        assert!(!loosens(&asked(Some(1), None, None)));
        assert_eq!(
            tighten(asked(Some(0), None, Some("-1.0"))),
            limits(3, 3, Some("1.0"))
        );
        let open = Asked {
            base: limits(3, 3, None),
            ..asked(None, None, Some("0.5"))
        };
        assert_eq!(tighten(open), limits(3, 3, Some("0.5")));
        let none = Asked {
            trainer: None,
            ..asked(None, None, None)
        };
        assert_eq!(tighten(none), limits(3, 3, Some("1.0")));
        let capped = |cap: &str| DefaultsAsk {
            keeper_cap: Some(cap.to_owned()),
            ..DefaultsAsk::default()
        };
        assert_eq!(defaults(capped("0.0")), limits(3, 3, None));
        let set = DefaultsAsk {
            rounds: Some(5),
            tasks: Some(1),
            ..capped("2.0")
        };
        assert_eq!(defaults(set), limits(5, 1, Some("2.0")));
    }

    #[test]
    fn a_trainer_limit_is_parsed_from_its_reply() {
        assert_eq!(
            trainer_limit("LIMIT ROUNDS: 2\nLIMIT SPEND: $0.25"),
            Some(TrainerLimit {
                rounds: Some(2),
                tasks: None,
                spend_usd: Some("0.25".to_owned())
            })
        );
        assert_eq!(trainer_limit("no limit"), None);
        assert_eq!(trainer_limit("LIMIT SPEND: inf"), None);
        assert_eq!(whole("\u{663}\u{FF11}"), Some(31));
        assert_eq!(whole("-2147483648"), Some(i32::MIN));
        assert_eq!(whole("2147483648"), None);
        assert_eq!(whole("+"), None);
    }

    #[test]
    fn a_cap_fails_closed_on_unpriced_spend() {
        let capped = limits(3, 3, Some("1.0"));
        assert!(over_spend(&results(1, 3, "2.0", false), &capped));
        assert!(over_spend(&results(1, 3, "0.0", true), &capped));
        assert!(!over_spend(&results(1, 3, "0.1", false), &capped));
        assert!(!over_spend(
            &results(1, 3, "9.0", true),
            &limits(3, 3, None)
        ));
    }
}
