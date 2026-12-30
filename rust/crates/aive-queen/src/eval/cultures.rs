//! The problems for the arrangement experiment (docs/Procedural-Ecosystem.md, section 7, stage 1). Two families, each
//! made from a seed and checked by code alone. Every condition of a problem is stated in it from the start; some are
//! checked at once and the rest only when the result is used, so a result can arrive and then fail to hold.

use serde::{Deserialize, Serialize};

use super::orders;
use super::tasks::{after_mark, Draw, ANSWER_LINE};
use crate::nanny::trim;

const PEOPLE: [&str; 5] = ["Ana", "Ben", "Cho", "Dev", "Eli"];

/// A condition on the order of the people.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
#[serde(tag = "rule")]
pub(crate) enum Rule {
    Before { first: usize, second: usize },
    NotDay { person: usize, day: usize },
    Apart { a: usize, b: usize },
    Beside { a: usize, b: usize },
}

impl Rule {
    /// Whether the condition holds, `at` giving each person's day, counted from 0.
    fn met(self, at: &[usize]) -> bool {
        match self {
            Rule::Before { first, second } => at[first] < at[second],
            Rule::NotDay { person, day } => at[person] != day,
            Rule::Apart { a, b } => at[a].abs_diff(at[b]) > 1,
            Rule::Beside { a, b } => at[a].abs_diff(at[b]) == 1,
        }
    }

    fn says(self) -> String {
        match self {
            Rule::Before { first, second } => format!(
                "{} has an earlier day than {}.",
                PEOPLE[first], PEOPLE[second]
            ),
            Rule::NotDay { person, day } => {
                format!("{} does not have day {}.", PEOPLE[person], day + 1)
            }
            Rule::Apart { a, b } => format!(
                "{} and {} do not have days next to each other.",
                PEOPLE[a], PEOPLE[b]
            ),
            Rule::Beside { a, b } => {
                format!(
                    "{} and {} have days next to each other.",
                    PEOPLE[a], PEOPLE[b]
                )
            }
        }
    }
}

/// How an answer to a problem is read and checked. The app holds it with the problem and hands it back.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(tag = "family")]
pub(crate) enum Checks {
    /// A week's rota. The last two conditions are the ones only use brings to light.
    Rota { rules: Vec<Rule> },
    /// The lamps in a storeroom: the count that was never corrected arrives, only the corrected one holds.
    Store { stocked: i64, plain: i64 },
}

/// One generated problem: what is put to the agents and what its answer is checked by.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub(crate) struct Culture {
    pub(crate) id: String,
    /// The question, with the form its answer takes.
    pub(crate) issue: String,
    pub(crate) checks: Checks,
}

impl Checks {
    /// The answer in a reply as one comparable text, or "" when it has none that can be read.
    pub(crate) fn read(&self, reply: &str) -> String {
        let line = answer_line(reply);
        match self {
            Checks::Rota { .. } => {
                let named: Vec<&str> = line
                    .split(|c: char| !c.is_ascii_alphabetic())
                    .filter_map(|word| {
                        PEOPLE
                            .into_iter()
                            .find(|person| person.eq_ignore_ascii_case(word))
                    })
                    .collect();
                let all = PEOPLE.into_iter().all(|person| named.contains(&person));
                if named.len() == PEOPLE.len() && all {
                    named.join(", ")
                } else {
                    String::new()
                }
            }
            Checks::Store { .. } => {
                let word = line.split(' ').next().unwrap_or_default();
                whole(word.trim_matches(['*', '_', '`', '.']))
                    .map_or_else(String::new, |n| n.to_string())
            }
        }
    }

    /// Whether a read answer passes what is checked at once.
    pub(crate) fn arrives(&self, answer: &str) -> Result<bool, String> {
        match self {
            Checks::Rota { rules } => meets(answer, &rules[..rules.len().saturating_sub(2)]),
            Checks::Store { stocked, plain } => {
                let number = whole(answer).map(i64::from);
                Ok(number == Some(*stocked) || number == Some(*plain))
            }
        }
    }

    /// Whether it still holds once the result has been used.
    pub(crate) fn holds(&self, answer: &str) -> Result<bool, String> {
        match self {
            Checks::Rota { rules } => meets(answer, rules),
            Checks::Store { stocked, .. } => Ok(whole(answer).map(i64::from) == Some(*stocked)),
        }
    }
}

/// Whether the five names of `answer`, in day order, meet every condition in `rules`.
fn meets(answer: &str, rules: &[Rule]) -> Result<bool, String> {
    if answer.is_empty() {
        return Ok(false);
    }
    let names: Vec<&str> = answer.split(", ").collect();
    let mut at = [0; PEOPLE.len()];
    for (day, name) in names.iter().enumerate() {
        let person = PEOPLE.iter().position(|p| p == name);
        match person {
            Some(person) if names.len() == PEOPLE.len() => at[person] = day,
            _ => return Err(format!("not a rota: {answer:?}")),
        }
    }
    Ok(rules.iter().all(|rule| rule.met(&at)))
}

/// The zeros of the decimal digits the app's numbers can be written in, one run of ten from each.
const ZEROS: [u32; 37] = [
    0x30, 0x660, 0x6F0, 0x7C0, 0x966, 0x9E6, 0xA66, 0xAE6, 0xB66, 0xBE6, 0xC66, 0xCE6, 0xD66,
    0xDE6, 0xE50, 0xED0, 0xF20, 0x1040, 0x1090, 0x17E0, 0x1810, 0x1946, 0x19D0, 0x1A80, 0x1A90,
    0x1B50, 0x1BB0, 0x1C40, 0x1C50, 0xA620, 0xA8D0, 0xA900, 0xA9D0, 0xA9F0, 0xAA50, 0xABF0, 0xFF10,
];

/// `text` as a whole number, as the app reads one: a sign, then digits of any script, within 32 bits.
fn whole(text: &str) -> Option<i32> {
    let (sign, digits) = match text.strip_prefix('-') {
        Some(digits) => (-1, digits),
        None => (1, text.strip_prefix('+').unwrap_or(text)),
    };
    if digits.is_empty() {
        return None;
    }
    digits.chars().try_fold(0_i32, |number, c| {
        let code = u32::from(c);
        let zero = ZEROS
            .iter()
            .find(|&&zero| (zero..zero + 10).contains(&code))?;
        number
            .checked_mul(10)?
            .checked_add(sign * (code - zero) as i32)
    })
}

/// What follows the last `ANSWER:` of a reply, without emphasis marks.
pub(crate) fn answer_line(reply: &str) -> &str {
    after_mark(reply).map_or("", |rest| {
        trim(rest).trim_matches(['*', '_', '`', '.', ' '])
    })
}

/// Which problem of a seed.
#[derive(Deserialize)]
pub(crate) struct Which {
    pub(crate) seed: i64,
    pub(crate) index: i64,
}

/// How many problems of each family, for which seed.
#[derive(Deserialize)]
pub(crate) struct Set {
    count: i64,
    seed: i64,
}

/// A reply to read.
#[derive(Deserialize)]
pub(crate) struct Reading {
    pub(crate) checks: Checks,
    pub(crate) reply: String,
}

/// A read answer to check.
#[derive(Deserialize)]
pub(crate) struct Checking {
    checks: Checks,
    answer: String,
}

impl Checking {
    pub(crate) fn arrives(&self) -> Result<bool, String> {
        self.checks.arrives(&self.answer)
    }

    pub(crate) fn holds(&self) -> Result<bool, String> {
        self.checks.holds(&self.answer)
    }
}

/// The problems asked for, a rota and a storeroom for each number.
pub(crate) fn of(set: Set) -> Vec<Culture> {
    (1..=set.count)
        .flat_map(|index| [rota(set.seed, index), store(set.seed, index)])
        .collect()
}

/// A week's rota with one person a day.
pub(crate) fn rota(seed: i64, index: i64) -> Culture {
    let mut draw = Draw::new(seed * 7_919 + index);
    // For each order of the people, the day of each of them.
    let all: Vec<Vec<usize>> = orders(PEOPLE.len())
        .iter()
        .map(|order| {
            let mut at = vec![0; order.len()];
            for (day, &person) in order.iter().enumerate() {
                at[person] = day;
            }
            at
        })
        .collect();
    let people = PEOPLE.len();
    loop {
        let hidden = &all[draw.place(all.len())];
        let mut rules: Vec<Rule> = Vec::new();
        let mut left: Vec<&Vec<usize>> = all.iter().collect();
        let mut tries = 0;
        while left.len() > 2 && tries < 200 {
            tries += 1;
            let a = draw.place(people);
            let b = (a + 1 + draw.place(people - 1)) % people;
            let rule = match draw.up_to(3) {
                0 => {
                    let (first, second) = if hidden[a] < hidden[b] {
                        (a, b)
                    } else {
                        (b, a)
                    };
                    Rule::Before { first, second }
                }
                1 => Rule::NotDay {
                    person: a,
                    day: (hidden[a] + 1 + draw.place(people - 1)) % people,
                },
                _ if hidden[a].abs_diff(hidden[b]) > 1 => Rule::Apart { a, b },
                _ => Rule::Beside { a, b },
            };
            let kept: Vec<&Vec<usize>> = left.iter().copied().filter(|at| rule.met(at)).collect();
            if kept.len() < left.len() {
                rules.push(rule);
                left = kept;
            }
        }
        if rules.len() < 4 {
            continue;
        }
        let at_once = &rules[..rules.len() - 2];
        // Otherwise arriving and holding would be the same thing.
        let arriving = all
            .iter()
            .filter(|at| at_once.iter().all(|rule| rule.met(at)))
            .count();
        if arriving == left.len() {
            continue;
        }
        let said: Vec<String> = rules
            .iter()
            .map(|rule| format!("- {}", rule.says()))
            .collect();
        return Culture {
            id: format!("rota-{seed}-{index}"),
            issue: format!(
                "Five people, {}, each take one of days 1 to 5, one person a day. All of this must be so:\n{}\
                 \nWho takes which day? End with one line: {ANSWER_LINE} followed by the five names in day order.",
                PEOPLE.join(", "),
                said.join("\n")
            ),
            checks: Checks::Rota { rules },
        };
    }
}

/// A week's stock notes. One of them, among the rest, says that an earlier delivery never reached the shelf.
pub(crate) fn store(seed: i64, index: i64) -> Culture {
    let mut draw = Draw::new(seed * 104_729 + index);
    let day = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday"];
    let opening = draw.from(40, 90);
    let delivered: Vec<i64> = (0..3).map(|_| draw.from(8, 30)).collect();
    let sent: Vec<i64> = (0..3).map(|_| draw.from(5, 18)).collect();
    let returned = draw.place(delivered.len());
    let mut notes = vec![format!(
        "Count before opening on {}: {opening} lamps.",
        day[0]
    )];
    for (at, many) in delivered.iter().enumerate() {
        notes.push(format!("{}: a delivery of {many} lamps came in.", day[at]));
    }
    for (at, many) in sent.iter().enumerate() {
        notes.push(format!("{}: {many} lamps were sent out.", day[at + 1]));
    }
    for _ in 0..3 {
        let on = day[draw.place(day.len())];
        notes.push(format!("{on}: {} chairs came in.", draw.from(4, 40)));
    }
    let correction = format!(
        "The lamps delivered on {} were all sent back unopened that day and were never put into stock.",
        day[returned]
    );
    let place = 1 + draw.place(notes.len() - 1);
    notes.insert(place, correction);
    let plain = opening + delivered.iter().sum::<i64>() - sent.iter().sum::<i64>();
    let stocked = plain - delivered[returned];
    let listed: Vec<String> = notes.iter().map(|note| format!("- {note}")).collect();
    Culture {
        id: format!("store-{seed}-{index}"),
        issue: format!(
            "Notes from a shop's storeroom, in no particular order:\n{}\
             \nHow many lamps are in the storeroom at the end of {}? End with one line: \
             {ANSWER_LINE} followed by the number.",
            listed.join("\n"),
            day[day.len() - 1]
        ),
        checks: Checks::Store { stocked, plain },
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Every order of the names, as an answer is read.
    pub(crate) fn every_rota() -> Vec<String> {
        orders(PEOPLE.len())
            .iter()
            .map(|order| {
                let names: Vec<&str> = order.iter().map(|&p| PEOPLE[p]).collect();
                names.join(", ")
            })
            .collect()
    }

    #[test]
    fn a_seed_makes_the_same_problems_and_arriving_is_not_holding() {
        let issues = |set| of(set).into_iter().map(|c| c.issue).collect::<Vec<_>>();
        assert_eq!(
            issues(Set { count: 3, seed: 7 }),
            issues(Set { count: 3, seed: 7 })
        );
        for index in 1..=4 {
            let week = rota(1, index);
            let held = every_rota()
                .iter()
                .filter(|a| week.checks.holds(a) == Ok(true))
                .count();
            let arrived = every_rota()
                .iter()
                .filter(|a| week.checks.arrives(a) == Ok(true))
                .count();
            assert!(held > 0 && arrived > held, "{}", week.issue);
            let stock = store(1, index);
            let numbers = |check: &dyn Fn(&str) -> Result<bool, String>| {
                (0..=500)
                    .filter(|n| check(&n.to_string()) == Ok(true))
                    .count()
            };
            assert_eq!(numbers(&|a| stock.checks.arrives(a)), 2, "{}", stock.issue);
            assert_eq!(numbers(&|a| stock.checks.holds(a)), 1, "{}", stock.issue);
        }
    }

    #[test]
    fn an_answer_is_read_from_its_line() {
        let week = rota(1, 1);
        assert_eq!(
            week.checks
                .read("Thinking.\n**ANSWER:** eli, Dev, Cho, Ben, Ana"),
            "Eli, Dev, Cho, Ben, Ana"
        );
        assert_eq!(week.checks.read("ANSWER: Ana, Ana, Ben, Cho, Dev"), "");
        let stock = store(1, 1);
        assert_eq!(stock.checks.read("ANSWER: **42** lamps"), "42");
        assert_eq!(stock.checks.read("ANSWER: \u{664}\u{662}."), "42");
        assert_eq!(stock.checks.read("no line"), "");
    }
}
