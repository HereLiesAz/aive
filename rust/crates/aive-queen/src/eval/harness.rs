//! Who is asked next when the same tasks are done in the three modes under one budget. What the collective spent is
//! what the other two may spend, so that none does better or worse for having spent more. In every mode each agent
//! first answers alone, once.
//!
//! Collective: each agent then sees the others' answers and answers again (each only if the budget allows); the
//! majority of the last round stands and every distinct last-round position is kept as dissent.
//! Isolated: the agents go on answering alone, in turn, while the budget lasts; the majority of all answers stands.
//! Centralized: they go on in the same way until one more answer can be paid for; the first agent then decides after
//! seeing them all.

use indexmap::{IndexMap, IndexSet};
use serde::{Deserialize, Serialize};

use super::metrics::Mode;
use crate::nanny::trim;

/// A call the app has made for this task, in the order made.
#[derive(Deserialize)]
pub(crate) struct Made {
    /// What every agent expected one call to cost when this one was chosen.
    estimates: Vec<f64>,
    cost: f64,
    answer: String,
}

/// One task as far as it has gone.
#[derive(Deserialize)]
pub(crate) struct Task {
    budget: f64,
    /// For each agent, the place of the first agent that is the same one.
    same: Vec<usize>,
    /// What every agent expects one call to cost now.
    estimates: Vec<f64>,
    made: Vec<Made>,
}

/// A call to make: who, and which earlier calls' replies they are shown.
#[derive(Debug, PartialEq, Serialize)]
pub(crate) struct Ask {
    agent: usize,
    hears: Vec<usize>,
}

/// An agent and the call that holds its reply.
#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
pub(crate) struct Turn {
    agent: usize,
    reply: usize,
}

/// How one mode went on a task.
#[derive(Debug, Serialize)]
pub(crate) struct Way {
    mode: Mode,
    spent: f64,
    rounds: i64,
    shown: usize,
    /// The separate first answers.
    first: Vec<Turn>,
    /// The call whose answer stands; none when nobody answered.
    chosen: Option<usize>,
    /// The distinct positions still present at the end.
    positions: Vec<String>,
}

/// The next call to make, or, when the task is done, how each mode went.
#[derive(Debug, Serialize)]
pub(crate) struct Step {
    ask: Option<Ask>,
    ways: Vec<Way>,
}

struct Replay<'a> {
    task: &'a Task,
    next: usize,
}

impl Replay<'_> {
    fn estimate(&self, agent: usize) -> f64 {
        let made = self.task.made.get(self.next);
        made.map_or(&self.task.estimates, |m| &m.estimates)[agent]
    }

    /// The reply of `agent` if `allowed` covers one more; `Err` when the app has yet to get it.
    fn ask(
        &mut self,
        agent: usize,
        hears: &[Turn],
        spent: &mut f64,
        allowed: f64,
    ) -> Result<Option<Turn>, Ask> {
        if *spent + self.estimate(agent) > allowed {
            return Ok(None);
        }
        let Some(made) = self.task.made.get(self.next) else {
            return Err(Ask {
                agent,
                hears: hears.iter().map(|t| t.reply).collect(),
            });
        };
        *spent += made.cost;
        self.next += 1;
        Ok(Some(Turn {
            agent,
            reply: self.next - 1,
        }))
    }
}

/// The most common answer, ignoring case and the white space at the ends (ties go to the earliest), by its place; none
/// with no answers.
pub(crate) fn majority<S: AsRef<str>>(answers: &[S]) -> Option<usize> {
    let flat = |answer: &S| trim(answer.as_ref()).to_lowercase();
    let mut counts: IndexMap<String, usize> = IndexMap::new();
    for answer in answers {
        *counts.entry(flat(answer)).or_default() += 1;
    }
    let mut best: Option<(&String, usize)> = None;
    for (answer, &count) in &counts {
        if best.is_none_or(|(_, most)| count > most) {
            best = Some((answer, count));
        }
    }
    let (best, _) = best?;
    answers.iter().position(|answer| flat(answer) == *best)
}

fn ways(task: &Task) -> Result<Vec<Way>, Ask> {
    let agents = task.same.len();
    let mut replay = Replay { task, next: 0 };
    let mut allowed = task.budget;
    let mut ways = Vec::new();
    // The collective first: its spending is the others' budget.
    for mode in [Mode::Collective, Mode::Isolated, Mode::Centralized] {
        let mut spent = 0.0;
        let mut rounds = 0;
        let mut shown = 0;
        // Round one is the same in every mode: separate, independent answers.
        let mut first = Vec::new();
        for agent in 0..agents {
            first.extend(replay.ask(agent, &[], &mut spent, allowed)?);
        }
        if !first.is_empty() {
            rounds = 1;
        }
        let mut last = first.clone();
        if mode == Mode::Collective {
            let mut round = Vec::new();
            for agent in 0..agents {
                let said: Vec<Turn> = first
                    .iter()
                    .copied()
                    .filter(|t| task.same[t.agent] != task.same[agent])
                    .collect();
                if let Some(turn) = replay.ask(agent, &said, &mut spent, allowed)? {
                    shown += said.len();
                    round.push(turn);
                }
            }
            if !round.is_empty() {
                rounds = 2;
                last = round;
            }
        } else {
            // More separate answers, agent by agent, while one more and `kept` can be paid for. A free answer ends it:
            // it would never run out.
            let kept = match mode {
                Mode::Centralized => replay.estimate(0),
                _ => 0.0,
            };
            if first.len() >= agents {
                for agent in (0..agents).cycle() {
                    let affordable = spent + replay.estimate(agent) + kept <= allowed;
                    if !affordable {
                        break;
                    }
                    let before = spent;
                    let Some(turn) = replay.ask(agent, &[], &mut spent, allowed)? else {
                        break;
                    };
                    last.push(turn);
                    if spent <= before {
                        break;
                    }
                }
            }
            if mode == Mode::Centralized {
                let said = last.clone();
                if let Some(decided) = replay.ask(0, &said, &mut spent, allowed)? {
                    rounds = 2;
                    shown += said.len();
                    last = vec![decided];
                }
            }
        }
        let answers: Vec<&str> = last
            .iter()
            .map(|t| task.made[t.reply].answer.as_str())
            .collect();
        let chosen = majority(&answers);
        let flat = |answer: &str| trim(answer).to_lowercase();
        let positions: IndexSet<String> = if mode == Mode::Collective {
            answers.iter().map(|a| flat(a)).collect()
        } else {
            chosen.map(|at| flat(answers[at])).into_iter().collect()
        };
        ways.push(Way {
            mode,
            spent,
            rounds,
            shown,
            first,
            chosen: chosen.map(|at| last[at].reply),
            positions: positions.into_iter().collect(),
        });
        if mode == Mode::Collective {
            allowed = spent;
        }
    }
    Ok(ways)
}

/// Plays the task over the calls made so far.
pub(crate) fn step(task: &Task) -> Result<Step, String> {
    let agents = task.same.len();
    let whole = |estimates: &Vec<f64>| estimates.len() == agents;
    if agents == 0 || !whole(&task.estimates) || !task.made.iter().all(|m| whole(&m.estimates)) {
        return Err("every agent needs one estimate".to_owned());
    }
    Ok(match ways(task) {
        Ok(ways) => Step { ask: None, ways },
        Err(ask) => Step {
            ask: Some(ask),
            ways: Vec::new(),
        },
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Runs a task as the app does, with agents that answer from `answers` and cost `estimate`; a yielding agent takes
    /// what the others say when they all say the same. Returns the ways and how often each agent was called.
    fn run(
        answers: &[&str],
        yields: &[bool],
        estimate: f64,
        budget: f64,
    ) -> (Vec<Way>, Vec<usize>) {
        let agents = answers.len();
        let mut task = Task {
            budget,
            same: (0..agents).collect(),
            estimates: vec![estimate; agents],
            made: Vec::new(),
        };
        let mut calls = vec![0; agents];
        loop {
            let next = step(&task).expect("a whole task");
            let Some(ask) = next.ask else {
                return (next.ways, calls);
            };
            let heard: Vec<&str> = ask
                .hears
                .iter()
                .map(|&at| task.made[at].answer.as_str())
                .collect();
            let agreed = heard.windows(2).all(|w| w[0] == w[1]);
            let answer = match heard.first() {
                Some(&said) if yields[ask.agent] && agreed => said,
                _ => answers[ask.agent],
            }
            .to_owned();
            calls[ask.agent] += 1;
            task.made.push(Made {
                estimates: task.estimates.clone(),
                cost: estimate,
                answer,
            });
        }
    }

    fn way(ways: &[Way], mode: Mode) -> &Way {
        ways.iter().find(|w| w.mode == mode).expect("every mode")
    }

    #[test]
    fn every_mode_may_spend_what_the_collective_spent_and_does() {
        let (ways, _) = run(&["r", "r", "r"], &[false; 3], 10.0, 1_000.0);
        assert!(ways.iter().all(|w| w.spent == 60.0 && w.first.len() == 3));
        assert_eq!(way(&ways, Mode::Isolated).rounds, 1);
        assert_eq!(way(&ways, Mode::Isolated).shown, 0);
        assert_eq!(way(&ways, Mode::Centralized).shown, 5);
        assert_eq!(way(&ways, Mode::Collective).rounds, 2);
        assert_eq!(way(&ways, Mode::Collective).shown, 6);
    }

    #[test]
    fn an_answer_that_costs_nothing_is_not_asked_for_without_end() {
        let (_, calls) = run(&["r", "r"], &[false; 2], 0.0, 10.0);
        assert!(calls.iter().all(|&n| n < 10));
    }

    #[test]
    fn a_mode_that_cannot_afford_a_step_skips_it() {
        let (ways, _) = run(&["r", "r"], &[false; 2], 10.0, 20.0);
        assert!(ways.iter().all(|w| w.spent == 20.0));
        assert_eq!(way(&ways, Mode::Collective).rounds, 1);
        assert_eq!(way(&ways, Mode::Centralized).rounds, 1);
    }

    #[test]
    fn no_budget_means_no_answer() {
        let (ways, calls) = run(&["r", "r"], &[false; 2], 10.0, 5.0);
        assert!(ways.iter().all(|w| w.chosen.is_none() && w.spent == 0.0));
        assert_eq!(calls, [0, 0]);
    }

    #[test]
    fn the_collective_keeps_dissent_that_the_other_modes_fold_away() {
        let (ways, _) = run(&["right", "other"], &[false; 2], 10.0, 1_000.0);
        assert_eq!(way(&ways, Mode::Collective).positions.len(), 2);
        assert_eq!(way(&ways, Mode::Isolated).positions.len(), 1);
    }

    #[test]
    fn a_tie_goes_to_the_earliest_answer() {
        assert_eq!(majority(&["b", " A", "a", "B "]), Some(0));
        assert_eq!(majority(&["b", " A", "a"]), Some(1));
        assert_eq!(majority::<&str>(&[]), None);
    }
}
