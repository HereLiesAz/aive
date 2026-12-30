//! The one place that says when she must hand a decision to the keeper.

use serde::{Deserialize, Serialize};

use super::gate::PriceStatus;

/// Why a decision is the keeper's. A closed list: nothing outside it makes her stop and ask, and nothing on it is hers to
/// decide.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize)]
pub(crate) enum KeeperReason {
    /// It would raise a cap, an allowance or a role budget.
    RaisesALimit,
    /// It would spend where the price is unknown and a dollar cap is set.
    SpendsUnpriced,
    /// It would pass an approval gate, the outside-content gate, a freeze or a spend stop.
    PassesAGate,
    /// It needs the keeper's recorded yes and there is none.
    NeedsApproval,
    /// It would change something only the keeper may change.
    BeyondHerAuthority,
    /// Two creatures disagree and neither the rules nor a valid ruling of hers settled it.
    Disputed,
    /// There is nothing readable to rule on, or the ruling cannot be read.
    UnreadableRuling,
    /// It would act on what the keeper pinned.
    KeeperPinned,
}

/// What only the keeper may change (her authority limits).
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) enum KeeperOwned {
    Role,
    Pin,
    Source,
    Limit,
    ApprovalPolicy,
    Loop,
    Nanny,
    Package,
}

/// What she is about to do, or has run into, as one closed set (see [`needs_keeper`]).
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all_fields = "camelCase")]
pub(crate) enum Situation {
    /// She would raise a cap, an allowance or a role budget.
    RaisesLimit,
    /// She would spend: what the model's price is known to be, and whether the keeper set a dollar cap.
    Spends {
        price: PriceStatus,
        dollar_cap: bool,
    },
    /// She would pass an approval gate, the outside-content gate, a freeze or a spend stop.
    PassesGate,
    /// She would adopt something that needs the keeper's recorded yes; `approved` says it is there, for exactly this.
    Adopts { approved: bool },
    /// She would change something only the keeper may change.
    Changes { thing: KeeperOwned },
    /// Two creatures disagree; `settled` when the rules, or a valid ruling of hers that keeps every gate, settled it.
    Disagreement { settled: bool },
    /// She must rule; `readable` when there is something readable to rule on.
    Ruling { readable: bool },
    /// She would act on something the keeper pinned.
    ActsOnPin,
}

/// Whether she must hand a decision to the keeper (deterministic: no clock, no model, and a model's answer is never an
/// input). None means it is hers to decide. Every path of hers that stops to ask the keeper (a priced call, an adoption,
/// a suggestion she cannot apply, a dispute, a ruling) asks here, so the list is in one place and cannot drift from its
/// callers.
pub(crate) fn needs_keeper(situation: &Situation) -> Option<KeeperReason> {
    match *situation {
        Situation::RaisesLimit => Some(KeeperReason::RaisesALimit),
        Situation::Spends { price, dollar_cap } => {
            (dollar_cap && price == PriceStatus::Unknown).then_some(KeeperReason::SpendsUnpriced)
        }
        Situation::PassesGate => Some(KeeperReason::PassesAGate),
        Situation::Adopts { approved } => (!approved).then_some(KeeperReason::NeedsApproval),
        Situation::Changes { thing } => Some(if thing == KeeperOwned::Pin {
            KeeperReason::KeeperPinned
        } else {
            KeeperReason::BeyondHerAuthority
        }),
        Situation::Disagreement { settled } => (!settled).then_some(KeeperReason::Disputed),
        Situation::Ruling { readable } => (!readable).then_some(KeeperReason::UnreadableRuling),
        Situation::ActsOnPin => Some(KeeperReason::KeeperPinned),
    }
}

/// What accepting a suggestion of hers (by the action's name) would be, when it is the keeper's to do: she only leads to
/// where the keeper changes it (a Source for a creature, a budget, an allowance). None for what she applies herself or
/// only keeps for next time; an action she does not know is refused.
pub(crate) fn keeper_situation(action: &str) -> Result<Option<Situation>, String> {
    Ok(match action {
        "SwapSource" => Some(Situation::Changes {
            thing: KeeperOwned::Source,
        }),
        "RaiseBudget" | "RaiseAllowance" => Some(Situation::RaisesLimit),
        "RewordStep" | "RedoFromStep" | "Rest" | "AddCheck" | "SplitStep" | "ReorderSteps"
        | "AddApproval" | "TemplateChange" => None,
        // She only leads to the Roster; adopting what comes of it is never hers without the keeper's approval.
        "TrainSpecialist" => Some(Situation::Adopts { approved: false }),
        _ => return Err(format!("the queen has no suggestion {action:?}")),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_limit_a_gate_and_a_pin_are_always_the_keepers() {
        for (situation, reason) in [
            (Situation::RaisesLimit, KeeperReason::RaisesALimit),
            (Situation::PassesGate, KeeperReason::PassesAGate),
            (Situation::ActsOnPin, KeeperReason::KeeperPinned),
            (
                Situation::Changes {
                    thing: KeeperOwned::Pin,
                },
                KeeperReason::KeeperPinned,
            ),
        ] {
            assert_eq!(needs_keeper(&situation), Some(reason));
        }
    }

    #[test]
    fn everything_only_the_keeper_may_change_is_beyond_her_authority() {
        use KeeperOwned::{ApprovalPolicy, Limit, Loop, Nanny, Package, Role, Source};
        for thing in [Role, Source, Limit, ApprovalPolicy, Loop, Nanny, Package] {
            assert_eq!(
                needs_keeper(&Situation::Changes { thing }),
                Some(KeeperReason::BeyondHerAuthority),
                "{thing:?}"
            );
        }
    }

    #[test]
    fn an_unknown_price_is_the_keepers_only_under_a_dollar_cap() {
        let spends = |price, dollar_cap| needs_keeper(&Situation::Spends { price, dollar_cap });
        assert_eq!(
            spends(PriceStatus::Unknown, true),
            Some(KeeperReason::SpendsUnpriced)
        );
        assert_eq!(spends(PriceStatus::Unknown, false), None);
        assert_eq!(spends(PriceStatus::Priced, true), None);
        assert_eq!(spends(PriceStatus::Free, true), None);
    }

    #[test]
    fn an_adoption_needs_a_yes_and_a_dispute_or_ruling_only_when_nothing_settled_it() {
        assert_eq!(
            needs_keeper(&Situation::Adopts { approved: false }),
            Some(KeeperReason::NeedsApproval)
        );
        assert_eq!(needs_keeper(&Situation::Adopts { approved: true }), None);
        assert_eq!(
            needs_keeper(&Situation::Disagreement { settled: false }),
            Some(KeeperReason::Disputed)
        );
        assert_eq!(
            needs_keeper(&Situation::Disagreement { settled: true }),
            None
        );
        assert_eq!(
            needs_keeper(&Situation::Ruling { readable: false }),
            Some(KeeperReason::UnreadableRuling)
        );
        assert_eq!(needs_keeper(&Situation::Ruling { readable: true }), None);
    }

    #[test]
    fn a_suggestion_of_the_keepers_is_named_and_an_unknown_one_refused() {
        let reason = |action| {
            keeper_situation(action)
                .expect("a known action")
                .and_then(|s| needs_keeper(&s))
        };
        assert_eq!(reason("RaiseAllowance"), Some(KeeperReason::RaisesALimit));
        assert_eq!(reason("RaiseBudget"), Some(KeeperReason::RaisesALimit));
        assert_eq!(reason("SwapSource"), Some(KeeperReason::BeyondHerAuthority));
        assert_eq!(reason("TrainSpecialist"), Some(KeeperReason::NeedsApproval));
        assert_eq!(keeper_situation("AddCheck"), Ok(None));
        assert!(keeper_situation("Nothing").is_err());
    }

    #[test]
    fn a_situation_crosses_as_json() {
        let ask =
            r#"{"kind":"Spends","price":"Unknown","dollarCap":true,"approved":false,"thing":null}"#;
        assert_eq!(
            crate::call("planning.needsKeeper", ask),
            Ok("\"SpendsUnpriced\"".to_owned())
        );
        let unit = r#"{"kind":"RaisesLimit","price":null,"dollarCap":false,"thing":null}"#;
        assert_eq!(
            crate::call("planning.needsKeeper", unit),
            Ok("\"RaisesALimit\"".to_owned())
        );
        assert_eq!(
            crate::call("planning.keeperSituation", "\"SwapSource\""),
            Ok(r#"{"kind":"Changes","thing":"Source"}"#.to_owned())
        );
    }
}
