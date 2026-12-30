//! The gate on planning's calls and on her own: fail closed, anything it cannot see is not allowed. With it, the order
//! Sources are tried in, the price of a call, and whether a creature is waiting for room.

use serde::{Deserialize, Serialize};

use super::keeper::{needs_keeper, KeeperReason, Situation};

/// What planning and her own model calls may use. One object, so the numbers are tuned in one place. Planning is the
/// planner's call and the reviewer's calls; her own are rulings, checkpoints and wording.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Limits {
    /// Reviews of one plan on a keyless Source.
    pub(crate) rounds: i32,
    /// Reviews of one plan on a Source the keeper pays for with their own key.
    pub(crate) rounds_own_key: i32,
    /// Model calls for planning one swarm, hard: a plan, a review, and at most one rework and one re-review.
    pub(crate) max_calls: i32,
    /// What one planning call may be sent, in tokens.
    pub(crate) max_input_tokens: i32,
    /// What one planning call may answer, in tokens.
    pub(crate) max_output_tokens: i32,
    /// What one of her own calls may be sent, in tokens.
    pub(crate) queen_input_tokens: i32,
    /// What one of her own calls may answer, in tokens.
    pub(crate) queen_output_tokens: i32,
    /// How many calls of her own (checkpoints and wording; rulings are counted apart) one run may cost.
    pub(crate) queen_calls_per_run: i32,
    /// How far apart those calls are.
    pub(crate) queen_call_spacing_millis: i64,
    /// Her calls stay under this share of the keeper's hourly spend cap.
    pub(crate) hourly_share: f64,
}

/// The numbers in force.
pub(crate) const LIMITS: Limits = Limits {
    rounds: 2,
    rounds_own_key: 3,
    max_calls: 4,
    max_input_tokens: 6_000,
    max_output_tokens: 1_200,
    queen_input_tokens: 1_500,
    queen_output_tokens: 200,
    queen_calls_per_run: 3,
    queen_call_spacing_millis: 10 * 60_000,
    hourly_share: 0.5,
};

/// Reviews of one plan: more on a Source the keeper pays for with their own key.
pub(crate) fn rounds(own_key: bool) -> i32 {
    if own_key {
        LIMITS.rounds_own_key
    } else {
        LIMITS.rounds
    }
}

/// What a model's price is known to be. Free (a keyless Source or on-device), Priced (the price table has it), or
/// Unknown.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) enum PriceStatus {
    Free,
    Priced,
    Unknown,
}

/// Which planning creature is asking. The planner's call is needed for any plan; the reviewer's can be done by code
/// alone.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Deserialize)]
pub(crate) enum PlanningCaller {
    Planner,
    Reviewer,
}

/// Why a call was not made.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize, Deserialize)]
pub(crate) enum GateReason {
    UnpricedUnderCap,
    OverHourlyCap,
    NoRoom,
    CallLimit,
    UnpricedUsage,
}

/// What her own call is for. A ruling settles something that cannot wait; the rest are optional and yield to the
/// keeper's caps.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Deserialize)]
pub(crate) enum QueenCallKind {
    Ruling,
    Checkpoint,
}

/// How much she tells the keeper.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Deserialize)]
pub(crate) enum QueenLevel {
    Quiet,
    Helpful,
}

/// What a call would cost, the keeper's caps and what this hour has cost already.
#[derive(Clone, Copy, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Money {
    price: PriceStatus,
    estimate_usd: Option<f64>,
    run_cost_cap_usd: Option<f64>,
    hourly_spend_cap_usd: Option<f64>,
    known_usd: f64,
    unpriced_usage: bool,
}

/// What the gate says. No reason is leave to make the call; with one, `checklist_only` says the reviewer is skipped (the
/// checklist the code can tick is the whole review) and otherwise there is no call.
#[derive(Clone, Copy, PartialEq, Eq, Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Decision {
    reason: Option<GateReason>,
    checklist_only: bool,
}

const ALLOW: Decision = Decision {
    reason: None,
    checklist_only: false,
};

/// A planning call to be allowed or not.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct PlanningAsk {
    caller: PlanningCaller,
    money: Money,
    calls_so_far: i32,
    pacer_room: bool,
}

/// Whether a planning call may be made now. With any dollar cap set the model must be priced, there must be no unpriced
/// use this hour, and the known hourly spend plus this call stays under half the hourly cap. A reviewer with no room on a
/// Source's request limit, or past the call limit, is skipped (checklist only) instead of blocking the plan; a planner
/// past the limit is refused.
pub(crate) fn planning_may_call(ask: &PlanningAsk) -> Decision {
    let reviewer = ask.caller == PlanningCaller::Reviewer;
    let reason = if ask.calls_so_far >= LIMITS.max_calls {
        Some(GateReason::CallLimit)
    } else {
        resource_gate(&ask.money, !reviewer || ask.pacer_room)
    };
    reason.map_or(ALLOW, |reason| Decision {
        reason: Some(reason),
        checklist_only: reviewer,
    })
}

/// Shared monetary and Source-room safeguards, independent of any planning or dialogue round count.
fn resource_gate(money: &Money, pacer_room: bool) -> Option<GateReason> {
    if money.run_cost_cap_usd.is_some() || money.hourly_spend_cap_usd.is_some() {
        // An unknown price under a dollar cap is the keeper's to decide, never hers (see needs_keeper): no call is made.
        let spends = Situation::Spends {
            price: money.price,
            dollar_cap: true,
        };
        if needs_keeper(&spends) == Some(KeeperReason::SpendsUnpriced) {
            return Some(GateReason::UnpricedUnderCap);
        }
        if let Some(hourly_cap) = money.hourly_spend_cap_usd {
            if money.unpriced_usage {
                return Some(GateReason::UnpricedUsage);
            }
            let cost = if money.price == PriceStatus::Free {
                0.0
            } else if let Some(estimate) = money.estimate_usd {
                estimate
            } else {
                return Some(GateReason::UnpricedUnderCap);
            };
            if money.known_usd + cost >= hourly_cap * LIMITS.hourly_share {
                return Some(GateReason::OverHourlyCap);
            }
        }
    }
    (!pacer_room).then_some(GateReason::NoRoom)
}

/// A call of the advisory dialogue to be allowed or not.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct DeliberationAsk {
    money: Money,
    pacer_room: bool,
}

/// Advisory dialogue has no call-count quota. Each actual call still requires money and Source room.
pub(crate) fn deliberation_may_call(ask: &DeliberationAsk) -> Decision {
    resource_gate(&ask.money, ask.pacer_room).map_or(ALLOW, |reason| Decision {
        reason: Some(reason),
        checklist_only: false,
    })
}

/// One of her own calls to be allowed or not.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct QueenAsk {
    kind: QueenCallKind,
    level: QueenLevel,
    money: Money,
    checkpoint_calls: i32,
    last_checkpoint_at_epoch_millis: Option<i64>,
    now: i64,
    frozen_or_stopped: bool,
    objective_outside: bool,
    creature_waiting: bool,
}

/// Whether one of her own model calls may be made now. Quiet makes rulings only. A checkpoint needs Helpful, a run that
/// is neither frozen nor stopped, the objective the keeper's own (outside content is never sent to her wording), the
/// per-run count and spacing, and no Source creature waiting for room. Every call needs a known price under any dollar
/// cap and half the hourly cap left, as planning does.
pub(crate) fn queen_may_call(ask: &QueenAsk) -> bool {
    if ask.kind == QueenCallKind::Checkpoint {
        if ask.level != QueenLevel::Helpful
            || ask.frozen_or_stopped
            || ask.objective_outside
            || ask.creature_waiting
        {
            return false;
        }
        if ask.checkpoint_calls >= LIMITS.queen_calls_per_run {
            return false;
        }
        if ask
            .last_checkpoint_at_epoch_millis
            .is_some_and(|last| ask.now.wrapping_sub(last) < LIMITS.queen_call_spacing_millis)
        {
            return false;
        }
    }
    // The shared money rule: one place for planning and for her, so they cannot disagree.
    let as_planner = planning_may_call(&PlanningAsk {
        caller: PlanningCaller::Planner,
        money: ask.money,
        calls_so_far: 0,
        pacer_room: true,
    });
    as_planner == ALLOW
}

/// What she needs to know about one linked Source to order them.
#[derive(Deserialize)]
pub(crate) struct SourceTraits {
    id: String,
    keyed: bool,
    priced: bool,
    healthy: bool,
}

/// The Sources her own calls may try, and the keeper's pin.
#[derive(Deserialize)]
pub(crate) struct SourceOrderAsk {
    pin: Option<String>,
    linked: Vec<SourceTraits>,
}

/// The order her own calls try Sources in. A keeper's pin is the only one tried (a pinned Source never switches
/// silently). Otherwise a Source with the keeper's own key and a known price first, then any keyed one, then a healthy
/// keyless one; an unhealthy Source is last. Ties keep the order given. Empty means she has no model.
pub(crate) fn source_order(ask: SourceOrderAsk) -> Vec<String> {
    if let Some(pin) = ask.pin {
        return vec![pin];
    }
    let mut linked = ask.linked;
    linked.sort_by_key(|s| (!s.healthy, !(s.keyed && s.priced), !s.keyed));
    linked.into_iter().map(|s| s.id).collect()
}

/// The planner's Source, the reviewer's pin and the linked Sources.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct ReviewerOrderAsk {
    planner_source: Option<String>,
    reviewer_pin: Option<String>,
    linked: Vec<String>,
}

/// The order the reviewer tries Sources in: a pin alone, else every linked Source other than the planner's first (a
/// second opinion from another Source is truer), then the planner's own Source as the last resort, which the keeper is
/// told of.
pub(crate) fn reviewer_order(ask: ReviewerOrderAsk) -> Vec<String> {
    if let Some(pin) = ask.reviewer_pin {
        return vec![pin];
    }
    let mut others: Vec<String> = ask
        .linked
        .iter()
        .filter(|id| Some(id.as_str()) != ask.planner_source.as_deref())
        .cloned()
        .collect();
    if let Some(planner) = ask.planner_source {
        if ask.linked.contains(&planner) {
            others.push(planner);
        }
    }
    others
}

/// One Source a call may be sent to: whether it bills per token, and what the call would cost there (none when the price
/// table has no price for its model).
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct CallPrice {
    bills_per_token: bool,
    cost_usd: Option<f64>,
}

/// The price status of the Sources a call may try, and the dearest estimate among them (none when Unknown).
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct PriceRead {
    status: PriceStatus,
    estimate_usd: Option<f64>,
}

const UNPRICED: PriceRead = PriceRead {
    status: PriceStatus::Unknown,
    estimate_usd: None,
};

/// What a call costs. Free only when no Source it may try bills per token; Unknown when there is none listed, or when any
/// Source that bills has no price (never free); otherwise Priced, with the dearest estimate among the Sources, since the
/// call may move to any of them.
pub(crate) fn price_read(uses: &[CallPrice]) -> PriceRead {
    if uses.is_empty() {
        return UNPRICED;
    }
    let mut dearest = 0.0_f64;
    let mut billed = false;
    for one in uses.iter().filter(|one| one.bills_per_token) {
        let Some(cost) = one.cost_usd else {
            return UNPRICED;
        };
        billed = true;
        dearest = dearest.max(cost);
    }
    PriceRead {
        status: if billed {
            PriceStatus::Priced
        } else {
            PriceStatus::Free
        },
        estimate_usd: Some(dearest),
    }
}

/// One step of a run: where it stands and the Source it has, by name.
#[derive(Deserialize)]
pub(crate) struct WaitingStep {
    status: String,
    provider: Option<String>,
}

/// The steps of a run and the Sources at their request limit.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct WaitingAsk {
    steps: Vec<WaitingStep>,
    no_room: Vec<String>,
}

/// Whether a creature of the run is waiting for room on a Source: some step is ready (or being retried) to start, and
/// either it has no Source yet or its Source is one of the keyless Sources at their stated request limit now.
pub(crate) fn creature_waiting(ask: &WaitingAsk) -> bool {
    !ask.no_room.is_empty()
        && ask.steps.iter().any(|step| {
            matches!(step.status.as_str(), "Ready" | "Retrying")
                && step
                    .provider
                    .as_ref()
                    .is_none_or(|provider| ask.no_room.contains(provider))
        })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn money(
        price: PriceStatus,
        estimate: Option<f64>,
        run: Option<f64>,
        hourly: Option<f64>,
        known: f64,
        unpriced: bool,
    ) -> Money {
        Money {
            price,
            estimate_usd: estimate,
            run_cost_cap_usd: run,
            hourly_spend_cap_usd: hourly,
            known_usd: known,
            unpriced_usage: unpriced,
        }
    }

    fn plan(caller: PlanningCaller, money: Money, calls: i32, room: bool) -> Decision {
        planning_may_call(&PlanningAsk {
            caller,
            money,
            calls_so_far: calls,
            pacer_room: room,
        })
    }

    fn free() -> Money {
        money(PriceStatus::Free, Some(0.01), None, None, 0.0, false)
    }

    fn refuse(reason: GateReason) -> Decision {
        Decision {
            reason: Some(reason),
            checklist_only: false,
        }
    }

    fn checklist(reason: GateReason) -> Decision {
        Decision {
            reason: Some(reason),
            checklist_only: true,
        }
    }

    #[test]
    fn unpriced_under_a_cap_refuses_the_planner_and_skips_the_reviewer() {
        let m = money(
            PriceStatus::Unknown,
            Some(0.01),
            Some(1.0),
            None,
            0.0,
            false,
        );
        assert_eq!(
            plan(PlanningCaller::Planner, m, 0, true),
            refuse(GateReason::UnpricedUnderCap)
        );
        assert_eq!(
            plan(PlanningCaller::Reviewer, m, 0, true),
            checklist(GateReason::UnpricedUnderCap)
        );
    }

    #[test]
    fn priced_under_half_the_hourly_cap_is_allowed_and_over_is_not() {
        let at = |known, unpriced| {
            money(
                PriceStatus::Priced,
                Some(0.01),
                None,
                Some(1.0),
                known,
                unpriced,
            )
        };
        let planner = |m| plan(PlanningCaller::Planner, m, 0, true);
        assert_eq!(planner(at(0.2, false)), ALLOW);
        assert_eq!(planner(at(0.5, false)), refuse(GateReason::OverHourlyCap));
        assert_eq!(planner(at(0.0, true)), refuse(GateReason::UnpricedUsage));
    }

    #[test]
    fn free_is_allowed_under_a_cap_and_no_cap_allows_anything() {
        let capped = money(PriceStatus::Free, Some(0.01), None, Some(1.0), 0.0, false);
        let unknown = money(PriceStatus::Unknown, Some(0.01), None, None, 0.0, false);
        assert_eq!(plan(PlanningCaller::Planner, capped, 0, true), ALLOW);
        assert_eq!(plan(PlanningCaller::Planner, unknown, 0, true), ALLOW);
    }

    #[test]
    fn no_room_skips_only_the_reviewer_and_the_call_limit_is_hard() {
        assert_eq!(
            plan(PlanningCaller::Reviewer, free(), 0, false),
            checklist(GateReason::NoRoom)
        );
        assert_eq!(plan(PlanningCaller::Planner, free(), 0, false), ALLOW);
        assert_eq!(
            plan(PlanningCaller::Planner, free(), LIMITS.max_calls, true),
            refuse(GateReason::CallLimit)
        );
    }

    #[test]
    fn deliberation_uses_the_resource_gate_without_the_planning_quota() {
        let may = |money, pacer_room| deliberation_may_call(&DeliberationAsk { money, pacer_room });
        let zero = money(PriceStatus::Free, Some(0.0), None, None, 0.0, false);
        assert_eq!(may(zero, true), ALLOW);
        assert_eq!(may(zero, false), refuse(GateReason::NoRoom));
        assert_eq!(
            may(
                money(PriceStatus::Unknown, None, None, Some(1.0), 0.0, false),
                true
            ),
            refuse(GateReason::UnpricedUnderCap)
        );
        assert_eq!(
            may(
                money(PriceStatus::Priced, Some(0.2), None, Some(1.0), 0.4, false),
                true
            ),
            refuse(GateReason::OverHourlyCap)
        );
    }

    fn checkpoint() -> QueenAsk {
        QueenAsk {
            kind: QueenCallKind::Checkpoint,
            level: QueenLevel::Helpful,
            money: money(PriceStatus::Free, None, None, None, 0.0, false),
            checkpoint_calls: 0,
            last_checkpoint_at_epoch_millis: None,
            now: 1_000_000_000,
            frozen_or_stopped: false,
            objective_outside: false,
            creature_waiting: false,
        }
    }

    #[test]
    fn her_checkpoints_need_helpful_spacing_and_the_keepers_own_goal() {
        let may = |change: fn(&mut QueenAsk)| {
            let mut ask = checkpoint();
            change(&mut ask);
            queen_may_call(&ask)
        };
        assert!(may(|_| {}));
        assert!(!may(|a| a.level = QueenLevel::Quiet));
        assert!(!may(|a| a.checkpoint_calls = LIMITS.queen_calls_per_run));
        assert!(!may(
            |a| a.last_checkpoint_at_epoch_millis = Some(999_999_000)
        ));
        assert!(!may(|a| a.objective_outside = true));
        assert!(!may(|a| a.creature_waiting = true));
        assert!(!may(|a| a.frozen_or_stopped = true));
    }

    #[test]
    fn a_ruling_is_made_at_quiet_but_never_unpriced_under_a_cap() {
        let mut ask = checkpoint();
        ask.kind = QueenCallKind::Ruling;
        ask.level = QueenLevel::Quiet;
        ask.frozen_or_stopped = true;
        ask.objective_outside = true;
        ask.creature_waiting = true;
        assert!(queen_may_call(&ask));
        ask.money = money(PriceStatus::Unknown, None, Some(1.0), None, 0.0, false);
        assert!(!queen_may_call(&ask));
    }

    #[test]
    fn her_source_is_the_pin_or_the_best_order_and_the_reviewer_prefers_another_source() {
        let traits = |id: &str, keyed, priced, healthy| SourceTraits {
            id: id.to_owned(),
            keyed,
            priced,
            healthy,
        };
        let linked = || {
            vec![
                traits("free", false, false, true),
                traits("paid", true, true, true),
                traits("down", true, true, false),
            ]
        };
        let order = |pin: Option<&str>, linked| {
            source_order(SourceOrderAsk {
                pin: pin.map(str::to_owned),
                linked,
            })
        };
        assert_eq!(order(Some("pinned"), linked()), ["pinned"]);
        assert_eq!(order(None, linked()), ["paid", "free", "down"]);
        assert!(order(None, vec![]).is_empty());
        let reviewer = |planner: &str, pin: Option<&str>, linked: &[&str]| {
            reviewer_order(ReviewerOrderAsk {
                planner_source: Some(planner.to_owned()),
                reviewer_pin: pin.map(str::to_owned),
                linked: linked.iter().map(|s| (*s).to_owned()).collect(),
            })
        };
        assert_eq!(reviewer("a", None, &["a", "b"]), ["b", "a"]);
        assert_eq!(reviewer("a", None, &["a"]), ["a"]);
        assert_eq!(reviewer("a", Some("z"), &["a", "b"]), ["z"]);
    }

    #[test]
    fn a_call_is_priced_by_the_dearest_source_and_never_free_when_unlisted() {
        let one = |bills_per_token, cost_usd| CallPrice {
            bills_per_token,
            cost_usd,
        };
        assert_eq!(price_read(&[]).status, PriceStatus::Unknown);
        let free = price_read(&[one(false, None)]);
        assert_eq!(
            (free.status, free.estimate_usd),
            (PriceStatus::Free, Some(0.0))
        );
        let unlisted = price_read(&[one(false, None), one(true, None)]);
        assert_eq!(
            (unlisted.status, unlisted.estimate_usd),
            (PriceStatus::Unknown, None)
        );
        let priced = price_read(&[one(true, Some(0.0014)), one(true, Some(0.0028))]);
        assert_eq!(
            (priced.status, priced.estimate_usd),
            (PriceStatus::Priced, Some(0.0028))
        );
    }

    #[test]
    fn a_creature_is_waiting_when_a_ready_step_has_no_room_on_its_source() {
        let waiting = |statuses: &[&str], no_room: &[&str]| {
            creature_waiting(&WaitingAsk {
                steps: statuses
                    .iter()
                    .map(|status| WaitingStep {
                        status: (*status).to_owned(),
                        provider: None,
                    })
                    .collect(),
                no_room: no_room.iter().map(|s| (*s).to_owned()).collect(),
            })
        };
        assert!(waiting(&["Ready", "Completed"], &["ovh"]));
        assert!(!waiting(&["Ready", "Completed"], &[]));
        assert!(!waiting(&["Running"], &["ovh"]));
    }

    #[test]
    fn a_decision_crosses_as_json() {
        let json = r#"{"caller":"Reviewer","callsSoFar":4,"pacerRoom":true,"money":{"price":"Free",
            "estimateUsd":null,"runCostCapUsd":null,"hourlySpendCapUsd":null,"knownUsd":0.0,"unpricedUsage":false}}"#;
        assert_eq!(
            crate::call("planning.mayCall", json),
            Ok(r#"{"reason":"CallLimit","checklistOnly":true}"#.to_owned())
        );
    }
}
