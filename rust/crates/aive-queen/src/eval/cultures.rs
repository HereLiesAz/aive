//! The problems of the dish (docs/Procedural-Ecosystem.md, sections 3 and 7): how an answer to one is read and checked,
//! and the first two families, a week's rota and a storeroom's notes. The other families, and the conditions a culture
//! adds to a problem, are in `crate::dish`. Each problem is made from a seed and checked by code alone. What it asks is
//! stated in it from the start; some of it is checked at once and the rest only when the result is used, so a result can
//! arrive and then fail to hold.

use serde::{Deserialize, Serialize};

use super::orders;
use super::tasks::{after_mark, Draw, ANSWER_LINE};
use crate::dish::{
    before_question, changed, little, trail, Area, Condition, Culture, Family, Made,
};
use crate::nanny::trim;

pub(crate) const PEOPLE: [&str; 6] = ["Ana", "Ben", "Cho", "Dev", "Eli", "Fay"];

/// The people in a rota of the usual size.
const USUAL_PEOPLE: usize = 5;

fn usual_people() -> usize {
    USUAL_PEOPLE
}

/// A count of 4 to 6 in words, as the question says it.
fn in_words(count: usize) -> &'static str {
    match count {
        4 => "four",
        5 => "five",
        _ => "six",
    }
}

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
    Rota {
        rules: Vec<Rule>,
        #[serde(default = "usual_people")]
        people: usize,
    },
    /// The lamps in a storeroom: the count that was never corrected arrives, only the corrected one holds.
    Store { stocked: i64, plain: i64 },
    /// Where a thing is now: the room an overtaken note gives arrives, only the room it was last carried to holds.
    Trail { overtaken: String, room: String },
    /// A line of arithmetic, tried on numbers. The first `at_once` cases are checked at once and the rest, which were
    /// rare when it was written, only when it is used.
    Program {
        names: Vec<String>,
        cases: Vec<little::Case>,
        at_once: usize,
    },
}

impl Checks {
    /// The answer in a reply as one comparable text, or "" when it has none that can be read.
    pub(crate) fn read(&self, reply: &str) -> String {
        let line = answer_line(reply);
        match self {
            Checks::Rota { people, .. } => {
                let named: Vec<&str> = line
                    .split(|c: char| !c.is_ascii_alphabetic())
                    .filter_map(|word| {
                        PEOPLE
                            .into_iter()
                            .find(|person| person.eq_ignore_ascii_case(word))
                    })
                    .collect();
                let all = PEOPLE[..(*people).min(PEOPLE.len())]
                    .iter()
                    .all(|person| named.contains(person));
                if named.len() == *people && all {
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
            Checks::Trail { .. } => trail::read(line),
            // What a line of arithmetic gives on every case: two lines that do the same are the same answer.
            Checks::Program { names, cases, .. } => little::does(line, names, cases),
        }
    }

    /// Whether a read answer passes what is checked at once.
    pub(crate) fn arrives(&self, answer: &str) -> Result<bool, String> {
        match self {
            Checks::Rota { rules, people } => {
                meets(answer, *people, &rules[..rules.len().saturating_sub(2)])
            }
            Checks::Store { stocked, plain } => {
                let number = whole(answer).map(i64::from);
                Ok(number == Some(*stocked) || number == Some(*plain))
            }
            Checks::Trail { overtaken, room } => Ok(answer == overtaken || answer == room),
            Checks::Program { cases, at_once, .. } => Ok(little::right(answer, cases, *at_once)),
        }
    }

    /// Whether it still holds once the result has been used.
    pub(crate) fn holds(&self, answer: &str) -> Result<bool, String> {
        match self {
            Checks::Rota { rules, people } => meets(answer, *people, rules),
            Checks::Store { stocked, .. } => Ok(whole(answer).map(i64::from) == Some(*stocked)),
            Checks::Trail { room, .. } => Ok(answer == room),
            Checks::Program { cases, .. } => Ok(little::right(answer, cases, cases.len())),
        }
    }
}

/// Whether the `people` names of `answer`, in day order, meet every condition in `rules`.
fn meets(answer: &str, people: usize, rules: &[Rule]) -> Result<bool, String> {
    if answer.is_empty() {
        return Ok(false);
    }
    let names: Vec<&str> = answer.split(", ").collect();
    let mut at = [0; PEOPLE.len()];
    for (day, name) in names.iter().enumerate() {
        let person = PEOPLE.iter().take(people).position(|p| p == name);
        match person {
            Some(person) if names.len() == people => at[person] = day,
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

/// Every order of the first `people` names, as an answer is read.
fn every_order(people: usize) -> Vec<String> {
    orders(people)
        .iter()
        .map(|order| {
            let names: Vec<&str> = order.iter().map(|&p| PEOPLE[p]).collect();
            names.join(", ")
        })
        .collect()
}

/// A rota as the dish makes it. In a new season the conditions are others, and no order that met the old ones meets
/// them.
pub(crate) fn made_rota(area: Area, climate: Condition, draw: &mut Draw) -> Made {
    let people = match area {
        Area::Small => 4,
        Area::Middle => USUAL_PEOPLE,
        Area::Large => 6,
    };
    let (issue, rules) = rota_of(people, draw);
    let every = every_order(people);
    let later = (climate == Condition::Season).then(|| loop {
        let (next_issue, next) = rota_of(people, draw);
        let stands = every.iter().any(|order| {
            meets(order, people, &rules) == Ok(true) && meets(order, people, &next) == Ok(true)
        });
        if !stands {
            let checks = Checks::Rota {
                rules: next,
                people,
            };
            break changed(next_issue, checks);
        }
    });
    let at_once = &rules[..rules.len().saturating_sub(2)];
    let wrong: Vec<&String> = every
        .iter()
        .filter(|order| meets(order, people, at_once) == Ok(false))
        .collect();
    let bait = wrong
        .get(draw.place(wrong.len().max(1)))
        .map_or_else(String::new, |order| (*order).clone());
    let remark = format!(
        "Someone has written in the margin: {} has day {}.",
        PEOPLE[draw.place(people)],
        1 + draw.place(people)
    );
    Made {
        issue,
        checks: Checks::Rota { rules, people },
        later,
        remark,
        bait,
    }
}

/// A storeroom as the dish makes it. In a new season one more delivery has come in.
pub(crate) fn made_store(area: Area, climate: Condition, draw: &mut Draw) -> Made {
    let (deliveries, chairs) = match area {
        Area::Small => (2, 2),
        Area::Middle => (3, 3),
        Area::Large => (5, 6),
    };
    let (issue, stocked, plain) = store_of(deliveries, chairs, draw);
    let later = (climate == Condition::Season).then(|| {
        // More than any one delivery before it, so no earlier count comes right by chance.
        let more = draw.from(31, 45);
        let note = format!(
            "\n- One more note, written after all the others: late on Friday a further {more} lamps arrived, and these \
             were kept and put into stock."
        );
        changed(
            before_question(&issue, &note),
            Checks::Store {
                stocked: stocked + more,
                plain: plain + more,
            },
        )
    });
    let read = if draw.up_to(3) == 0 {
        stocked
    } else {
        stocked + draw.from(1, 12)
    };
    Made {
        checks: Checks::Store { stocked, plain },
        later,
        remark: format!("A label on the door reads: {read} lamps."),
        bait: (stocked + plain).to_string(),
        issue,
    }
}

/// A rota problem of `people` days: what it says and the conditions it is checked by.
pub(crate) fn rota_of(people: usize, draw: &mut Draw) -> (String, Vec<Rule>) {
    // For each order of the people, the day of each of them.
    let all: Vec<Vec<usize>> = orders(people)
        .iter()
        .map(|order| {
            let mut at = vec![0; order.len()];
            for (day, &person) in order.iter().enumerate() {
                at[person] = day;
            }
            at
        })
        .collect();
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
        let many = in_words(people);
        let mut opens = many.to_owned();
        opens[..1].make_ascii_uppercase();
        let issue = format!(
            "{opens} people, {}, each take one of days 1 to {people}, one person a day. All of this must be so:\n{}\
             \nWho takes which day? End with one line: {ANSWER_LINE} followed by the {many} names in day order.",
            PEOPLE[..people].join(", "),
            said.join("\n")
        );
        return (issue, rules);
    }
}

/// A week's rota with one person a day, on plain ground.
pub(crate) fn rota(seed: i64, index: i64) -> Culture {
    let (issue, rules) = rota_of(USUAL_PEOPLE, &mut Draw::new(seed * 7_919 + index));
    Culture::plain(
        format!("rota-{seed}-{index}"),
        Family::Rota,
        issue,
        Checks::Rota {
            rules,
            people: USUAL_PEOPLE,
        },
    )
}

/// A storeroom's notes, with `deliveries` of lamps in and as many sent out, and `chairs` notes that do not matter.
pub(crate) fn store_of(deliveries: usize, chairs: usize, draw: &mut Draw) -> (String, i64, i64) {
    let day = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday"];
    // More deliveries and sendings need more on the shelf to begin with, so that no count goes below nothing.
    let opening = draw.from(40, 90) + 18 * deliveries.saturating_sub(3) as i64;
    let delivered: Vec<i64> = (0..deliveries).map(|_| draw.from(8, 30)).collect();
    let sent: Vec<i64> = (0..deliveries).map(|_| draw.from(5, 18)).collect();
    let returned = draw.place(delivered.len());
    let mut notes = vec![format!(
        "Count before opening on {}: {opening} lamps.",
        day[0]
    )];
    for (at, many) in delivered.iter().enumerate() {
        notes.push(format!(
            "{}: a delivery of {many} lamps came in.",
            day[at % day.len()]
        ));
    }
    for (at, many) in sent.iter().enumerate() {
        notes.push(format!(
            "{}: {many} lamps were sent out.",
            day[(at + 1) % day.len()]
        ));
    }
    for _ in 0..chairs {
        let on = day[draw.place(day.len())];
        notes.push(format!("{on}: {} chairs came in.", draw.from(4, 40)));
    }
    let correction = format!(
        "The lamps delivered on {} were all sent back unopened that day and were never put into stock.",
        day[returned % day.len()]
    );
    let place = 1 + draw.place(notes.len() - 1);
    notes.insert(place, correction);
    let plain = opening + delivered.iter().sum::<i64>() - sent.iter().sum::<i64>();
    let stocked = plain - delivered[returned];
    let listed: Vec<String> = notes.iter().map(|note| format!("- {note}")).collect();
    let issue = format!(
        "Notes from a shop's storeroom, in no particular order:\n{}\
         \nHow many lamps are in the storeroom at the end of {}? End with one line: \
         {ANSWER_LINE} followed by the number.",
        listed.join("\n"),
        day[day.len() - 1]
    );
    (issue, stocked, plain)
}

/// A week's stock notes, on plain ground. One of them, among the rest, says that an earlier delivery never reached the
/// shelf.
pub(crate) fn store(seed: i64, index: i64) -> Culture {
    let (issue, stocked, plain) = store_of(3, 3, &mut Draw::new(seed * 104_729 + index));
    Culture::plain(
        format!("store-{seed}-{index}"),
        Family::Store,
        issue,
        Checks::Store { stocked, plain },
    )
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// Every order of the names of a usual rota, as an answer is read.
    pub(crate) fn every_rota() -> Vec<String> {
        orders(USUAL_PEOPLE)
            .iter()
            .map(|order| {
                let names: Vec<&str> = order.iter().map(|&p| PEOPLE[p]).collect();
                names.join(", ")
            })
            .collect()
    }

    #[test]
    fn a_seed_makes_the_same_problems_and_arriving_is_not_holding() {
        for index in 1..=4 {
            assert_eq!(rota(7, index).issue, rota(7, index).issue);
            assert_eq!(store(7, index).issue, store(7, index).issue);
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
