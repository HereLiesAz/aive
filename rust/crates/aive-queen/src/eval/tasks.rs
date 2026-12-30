//! A task set for the harness (docs/Collective-Evaluation.md). Every task is made from a seed and its right answer is
//! worked out here by trying every possibility, so no model and no person judges an answer. The same seed gives the
//! same tasks on every device.

use std::sync::LazyLock;

use aive_core::DetRng;
use indexmap::IndexMap;
use regex::Regex;
use serde::{Deserialize, Serialize};

use super::metrics::Verified;
use super::orders;
use crate::lifecycle::after_prefix;

/// What a reply is asked to end with.
pub(crate) const ANSWER_LINE: &str = "ANSWER:";

/// A small generator of its own, so the tasks of a seed never change with a library.
pub(crate) struct Draw {
    state: i64,
    /// When set, the numbers come from this and not from `state`: the dish draws from the core's generator.
    seeded: Option<DetRng>,
}

impl Draw {
    const MASK: i64 = 0xFFFF_FFFF;

    pub(crate) fn new(seed: i64) -> Self {
        let state = seed.wrapping_mul(2_654_435_761).wrapping_add(12_345) & Self::MASK;
        Self {
            state,
            seeded: None,
        }
    }

    pub(crate) fn seeded(rng: DetRng) -> Self {
        Self {
            state: 0,
            seeded: Some(rng),
        }
    }

    /// A number from 0 up to, not with, `bound`.
    pub(crate) fn up_to(&mut self, bound: i64) -> i64 {
        if let Some(rng) = &mut self.seeded {
            return (rng.next_u64() % bound as u64) as i64;
        }
        self.state = (self.state * 1_103_515_245 + 12_345) & Self::MASK;
        (self.state >> 12) % bound
    }

    /// A number from `low` to `high`, both with.
    pub(crate) fn from(&mut self, low: i64, high: i64) -> i64 {
        low + self.up_to(high - low + 1)
    }

    /// A place in a list of `len`.
    pub(crate) fn place(&mut self, len: usize) -> usize {
        self.up_to(len as i64) as usize
    }
}

/// Makes the question of a task and its right answer.
type Make = fn(&mut Draw) -> (String, i64);

/// The kinds of task, taken in turn.
const KINDS: [(&str, Make); 6] = [
    ("assignment", assignment),
    ("packing", packing),
    ("orderings", orderings),
    ("program", program),
    ("route", route),
    ("digits", digits),
];

/// How many tasks, of which seed.
#[derive(Deserialize)]
pub(crate) struct Set {
    count: usize,
    seed: i64,
}

/// One task and the whole number that is its right answer.
#[derive(Debug, PartialEq, Serialize)]
pub(crate) struct Task {
    id: String,
    prompt: String,
    answer: i64,
}

/// The tasks asked for, the kinds in turn.
pub(crate) fn of(set: Set) -> Vec<Task> {
    (0..set.count)
        .map(|index| {
            let (kind, make) = KINDS[index % KINDS.len()];
            let (prompt, answer) = make(&mut Draw::new(set.seed * 1_000 + index as i64 + 1));
            Task {
                id: format!("{kind}-{}-{}", set.seed, index + 1),
                prompt,
                answer,
            }
        })
        .collect()
}

/// An answer, and the right one for its task when the task is one of the set.
#[derive(Deserialize)]
pub(crate) struct Verify {
    expected: Option<i64>,
    answer: String,
}

/// Right only when the answer is the task's own number; anything else, no number included, is wrong.
pub(crate) fn verify(ask: Verify) -> Verified {
    match ask.expected {
        None => Verified::Unverified,
        Some(expected) if number_in(&ask.answer) == Some(expected) => Verified::Pass,
        Some(_) => Verified::Fail,
    }
}

/// What follows the first `ANSWER:`, in any case, on the last line of `reply` that has one.
pub(crate) fn after_mark(reply: &str) -> Option<&str> {
    reply.split(['\n', '\r']).rev().find_map(|line| {
        line.char_indices()
            .find_map(|(at, _)| after_prefix(&line[at..], ANSWER_LINE))
    })
}

/// The number on the last `ANSWER:` line of a model's reply, as plain digits, or "" when there is none.
pub(crate) fn final_answer(reply: &str) -> String {
    after_mark(reply)
        .and_then(number_in)
        .map_or_else(String::new, |n| n.to_string())
}

/// A whole number alone, but for emphasis marks, a currency sign, a full stop and a `.0`.
static WHOLE_NUMBER: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"^[ \t\n\x0B\x0C\r*_`$]*(-?[0-9][0-9,]*)(?:\.0+)?[ \t\n\x0B\x0C\r*_`$.]*$")
        .expect("the number pattern is fixed and valid")
});

fn number_in(text: &str) -> Option<i64> {
    let digits = WHOLE_NUMBER.captures(text)?.get(1)?.as_str();
    digits.replace(',', "").parse().ok()
}

fn assignment(draw: &mut Draw) -> (String, i64) {
    let size = 6;
    let costs: Vec<Vec<i64>> = (0..size)
        .map(|_| (0..size).map(|_| draw.from(11, 99)).collect())
        .collect();
    let least = orders(size)
        .iter()
        .map(|jobs| {
            jobs.iter()
                .enumerate()
                .map(|(worker, &job)| costs[worker][job])
                .sum::<i64>()
        })
        .min()
        .unwrap_or_default();
    let rows: Vec<String> = costs
        .iter()
        .enumerate()
        .map(|(worker, row)| {
            let row: Vec<String> = row.iter().map(i64::to_string).collect();
            format!("Worker {}: {}", worker + 1, row.join(", "))
        })
        .collect();
    let prompt = format!(
        "Six workers each do exactly one of six jobs, and every job is done once. Each row lists what a worker charges for jobs 1 to 6 \
         in order.\n{}\nWhat is the least total the six jobs can cost?",
        rows.join("\n")
    );
    (prompt, least)
}

fn packing(draw: &mut Draw) -> (String, i64) {
    let items: Vec<(i64, i64)> = (0..11)
        .map(|_| {
            let weight = draw.from(7, 38);
            (weight, draw.from(12, 95))
        })
        .collect();
    let limit = items.iter().map(|item| item.0).sum::<i64>() * 45 / 100;
    let best = (0..1_u32 << items.len())
        .map(|chosen| {
            let taken = items
                .iter()
                .enumerate()
                .filter(|(at, _)| chosen & (1 << at) != 0)
                .map(|(_, item)| *item);
            let (weight, value) = taken.fold((0, 0), |sum, item| (sum.0 + item.0, sum.1 + item.1));
            if weight <= limit {
                value
            } else {
                0
            }
        })
        .max()
        .unwrap_or_default();
    let rows: Vec<String> = items
        .iter()
        .enumerate()
        .map(|(at, item)| format!("Item {}: weight {}, value {}", at + 1, item.0, item.1))
        .collect();
    let prompt = format!(
        "Choose any of these items, each at most once, with a total weight of at most {limit}.\n{}\n\
         What is the greatest total value possible?",
        rows.join("\n")
    );
    (prompt, best)
}

fn orderings(draw: &mut Draw) -> (String, i64) {
    let names = ["Ana", "Ben", "Cho", "Dev", "Eli", "Fay", "Gus"];
    let all = orders(names.len());
    let pairs = &all[draw.place(5_040)];
    let (a, b, c, d, e, end) = (pairs[0], pairs[1], pairs[2], pairs[3], pairs[4], pairs[5]);
    let gap = draw.from(2, 3);
    let apart = draw.from(2, 3);
    let first = draw.from(2, 6);
    let count = all
        .iter()
        .filter(|places| {
            let at = |who: usize| places[who] as i64;
            at(a) < at(b)
                && (at(c) - at(d)).abs() >= apart
                && (at(a) - at(e)).abs() >= gap
                && at(end) < first
        })
        .count() as i64;
    let prompt = format!(
        "Seven people, {}, stand in one line. {} is somewhere ahead of {}. \
         The positions of {} and {} differ by at least {apart}. The positions of {} and {} differ by at least {gap}. \
         {} is in one of the first {first} positions.\nIn how many different orders can they stand?",
        names.join(", "),
        names[a],
        names[b],
        names[c],
        names[d],
        names[a],
        names[e],
        names[end],
    );
    (prompt, count)
}

fn program(draw: &mut Draw) -> (String, i64) {
    let start_x = draw.from(3, 40);
    let start_y = draw.from(3, 40);
    let turns = draw.from(14, 19);
    let factor = draw.from(3, 7);
    let add = draw.from(5, 29);
    let modulus = draw.from(83, 199);
    let divisor = draw.from(3, 5);
    let (mut x, mut y) = (start_x, start_y);
    for i in 1..=turns {
        if (x + i) % divisor == 0 {
            y += x;
        } else {
            x = (x * factor + add) % modulus;
        }
        if y > x {
            y -= i;
        }
    }
    let prompt = [
        "What does this program print? All values are whole numbers and % is the remainder."
            .to_owned(),
        format!("x = {start_x}"),
        format!("y = {start_y}"),
        format!("for i from 1 to {turns}, inclusive:"),
        format!("    if (x + i) % {divisor} == 0:"),
        "        y = y + x".to_owned(),
        "    else:".to_owned(),
        format!("        x = (x * {factor} + {add}) % {modulus}"),
        "    if y > x:".to_owned(),
        "        y = y - i".to_owned(),
        "print(x * 1000 + y)".to_owned(),
    ]
    .join("\n");
    (prompt, x * 1_000 + y)
}

fn route(draw: &mut Draw) -> (String, i64) {
    const SIZE: usize = 8;
    let mut roads: IndexMap<(usize, usize), i64> = IndexMap::new();
    // A way through always exists; the other roads make it worth looking for a shorter one.
    for at in 0..SIZE - 1 {
        roads.insert((at, at + 1), draw.from(9, 30));
    }
    while roads.len() < 18 {
        let from = draw.place(SIZE);
        let to = draw.place(SIZE);
        if from != to && !roads.contains_key(&(from, to)) {
            roads.insert((from, to), draw.from(4, 60));
        }
    }
    let far = i64::from(i32::MAX / 4);
    let mut best = [far; SIZE];
    best[0] = 0;
    for _ in 0..SIZE {
        for (&(from, to), &length) in &roads {
            best[to] = best[to].min(best[from] + length);
        }
    }
    let name = |at: usize| char::from(b'A' + at as u8);
    let rows: Vec<String> = roads
        .iter()
        .map(|(&(from, to), length)| format!("{} to {}: {length}", name(from), name(to)))
        .collect();
    let prompt = format!(
        "These roads each run one way only, with their lengths.\n{}\nWhat is the length of the shortest route from A to {}?",
        rows.join("\n"),
        name(SIZE - 1)
    );
    (prompt, best[SIZE - 1])
}

fn digits(draw: &mut Draw) -> (String, i64) {
    let low = draw.from(1_000, 4_000);
    let high = low + draw.from(2_500, 5_000);
    let sum = draw.from(7, 11);
    let divisor = draw.from(3, 7);
    let digit_sum = |mut number: i64| {
        let mut total = 0;
        while number > 0 {
            total += number % 10;
            number /= 10;
        }
        total
    };
    let count = (low..=high)
        .filter(|&number| number % divisor == 0 && digit_sum(number) % sum == 0)
        .count() as i64;
    let prompt = format!(
        "How many whole numbers from {low} to {high}, both included, are divisible by {divisor} and have digits that add up to a multiple of {sum}?"
    );
    (prompt, count)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashSet;

    fn set(count: usize, seed: i64) -> Vec<Task> {
        of(Set { count, seed })
    }

    #[test]
    fn a_seed_always_gives_the_same_tasks_and_another_gives_others() {
        let tasks = set(12, 1);
        assert_eq!(tasks, set(12, 1));
        assert!(tasks
            .iter()
            .zip(set(12, 2))
            .any(|(a, b)| a.prompt != b.prompt));
        let ids: HashSet<&str> = tasks.iter().map(|t| t.id.as_str()).collect();
        let prompts: HashSet<&str> = tasks.iter().map(|t| t.prompt.as_str()).collect();
        assert_eq!((ids.len(), prompts.len()), (12, 12));
    }

    #[test]
    fn only_the_tasks_own_number_is_right() {
        for task in set(6, 3) {
            let of = |answer: String| {
                verify(Verify {
                    expected: Some(task.answer),
                    answer,
                })
            };
            assert_eq!(of(task.answer.to_string()), Verified::Pass);
            assert_eq!(of((task.answer + 1).to_string()), Verified::Fail);
            assert_eq!(of(String::new()), Verified::Fail);
        }
        let unknown = Verify {
            expected: None,
            answer: "1".to_owned(),
        };
        assert_eq!(verify(unknown), Verified::Unverified);
    }

    #[test]
    fn the_answer_is_read_from_the_last_answer_line() {
        let reply = "ANSWER: 7 was my first try\nI checked it.\n**Answer: 1,234**";
        assert_eq!(final_answer(reply), "1234");
        assert_eq!(final_answer("ANSWER: -5"), "-5");
        assert_eq!(final_answer("It is 12."), "");
        assert_eq!(final_answer("ANSWER: 12 or 13"), "");
    }
}
