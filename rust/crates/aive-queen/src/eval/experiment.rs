//! Stage 1 of the procedural ecosystem (docs/Procedural-Ecosystem.md, section 7): the same problems and the same tokens
//! for every arrangement, and every agent given the same kind of prompt. Only who speaks, who hears whom and what is put
//! to whom differ. No agent is told a character, an aim, or that it is tested. Nothing here runs a swarm.

use std::sync::LazyLock;

use regex::Regex;
use serde::{Deserialize, Serialize};

use super::cultures::Culture;
use super::harness::majority;
use super::tasks::Draw;
use crate::nanny::{blank, trim};

/// Room below which an agent is not asked: it could not finish a sentence.
const LEAST_ROOM: i64 = 200;

/// Which claim, if any, an agent answers once it has spoken.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub(crate) enum Answering {
    Nobody,
    Chosen,
    Drawn,
}

impl Answering {
    fn label(self) -> &'static str {
        match self {
            Answering::Nobody => "apart",
            Answering::Chosen => "chosen",
            Answering::Drawn => "by lot",
        }
    }
}

/// `lines` groups of `seats` agents each; no line hears another.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Arrangement {
    name: String,
    lines: usize,
    seats: usize,
    different_models: bool,
    answering: Answering,
}

impl Arrangement {
    /// The requests one problem takes: each agent twice, and whoever asked once more when there is more than one line
    /// to compile.
    pub(crate) fn calls(&self) -> i64 {
        (self.lines * self.seats * 2 + usize::from(self.lines > 1)) as i64
    }
}

/// One agent working alone, which the rest have to beat, then every number of lines against every way of answering.
pub(crate) fn all() -> Vec<Arrangement> {
    let arrangement = |name: String, lines, seats, different_models, answering| Arrangement {
        name,
        lines,
        seats,
        different_models,
        answering,
    };
    let mut all = vec![arrangement(
        "alone".to_owned(),
        1,
        1,
        false,
        Answering::Nobody,
    )];
    for (name, lines, different) in [
        ("one line", 1, false),
        ("three lines, one model", 3, false),
        ("three lines, three models", 3, true),
    ] {
        for answering in [Answering::Nobody, Answering::Chosen, Answering::Drawn] {
            let name = format!("{name}, {}", answering.label());
            all.push(arrangement(name, lines, 3, different, answering));
        }
    }
    all
}

/// A reply and what it cost, asking and answering together, in tokens.
#[derive(Deserialize)]
pub(crate) struct Said {
    text: String,
    cost: f64,
}

/// One problem in one arrangement, as far as it has gone.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Trial {
    culture: Culture,
    arrangement: Arrangement,
    /// How many models take part.
    models: usize,
    /// The most tokens the problem may use.
    budget: f64,
    /// Picks which model starts, so that no arrangement is tied to one.
    turn: i64,
    most_room: i64,
    /// Whether a result that held and was argued is run again without each wrong opening claim.
    test_claims: bool,
    /// Every reply the app has had, in the order asked.
    said: Vec<Said>,
}

/// A request to make of one of the models.
#[derive(Debug, PartialEq, Serialize)]
pub(crate) struct Ask {
    model: usize,
    prompt: String,
    room: i64,
}

/// One opening claim that could be read, and what became of it. `taken_up` is how many others quoted it. It has
/// `fallen` when nobody who held its answer to begin with holds it at the end.
#[derive(Debug, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct DishClaim {
    line: usize,
    seat: usize,
    right: bool,
    taken_up: usize,
    fallen: bool,
}

/// How a problem came out in an arrangement.
#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Outcome {
    /// What was handed on, as read; "" when nothing readable was.
    answer: String,
    arrived: bool,
    held: bool,
    /// Some line reached an answer that holds, whether or not it was the one handed on.
    a_line_held: bool,
    spent: f64,
    /// For a result that held: wrong claims whose removal made it fail. `None` when that was not tried.
    carried_by_wrong_claims: Option<usize>,
    claims: Vec<DishClaim>,
}

/// The next request to make, or how the trial came out.
#[derive(Debug, Serialize)]
pub(crate) struct Step {
    ask: Option<Ask>,
    trial: Option<Outcome>,
}

/// Why the replay cannot go on.
enum Stop {
    /// The app has yet to make this request.
    Ask(Ask),
    Fail(String),
}

impl From<String> for Stop {
    fn from(error: String) -> Self {
        Stop::Fail(error)
    }
}

#[derive(Clone, Copy)]
struct Seat {
    line: usize,
    seat: usize,
    model: usize,
}

/// What one seat said, `by` being its place among all the seats.
#[derive(Clone)]
struct Claim {
    by: usize,
    text: String,
    answer: String,
}

/// The replies not yet used.
struct Replies<'a> {
    said: std::slice::Iter<'a, Said>,
}

struct Purse {
    budget: f64,
    left: i64,
    most: i64,
    spent: f64,
}

impl Purse {
    fn new(budget: f64, left: i64, most: i64) -> Self {
        Self {
            budget,
            left,
            most,
            spent: 0.0,
        }
    }

    /// An even share of what is left among the requests still to come, less what the asking takes; `None` when too
    /// little.
    fn ask(
        &mut self,
        replies: &mut Replies<'_>,
        model: usize,
        prompt: String,
    ) -> Result<Option<String>, Stop> {
        let asking = prompt.encode_utf16().count() / 4;
        let share = (self.budget - self.spent) / self.left.max(1) as f64 - asking as f64;
        self.left -= 1;
        // The app counts room in 32 bits.
        let room = i64::from(share as i32).min(self.most);
        if room < LEAST_ROOM {
            return Ok(None);
        }
        let Some(said) = replies.said.next() else {
            return Err(Stop::Ask(Ask {
                model,
                prompt,
                room,
            }));
        };
        self.spent += said.cost;
        Ok(Some(said.text.clone()))
    }
}

fn prompt(culture: &Culture, said: &[(String, &str)], answer: &str) -> String {
    let mut out = format!("At issue:\n{}\n\nSaid so far:\n", culture.issue);
    if said.is_empty() {
        out.push_str("Nothing yet.\n");
    }
    for (who, text) in said {
        out.push('[');
        out.push_str(who);
        out.push_str("]\n");
        out.push_str(trim(text));
        out.push('\n');
    }
    out.push_str("\nYou answer: ");
    out.push_str(answer);
    out.push_str("\n\nSay what you think, briefly. If you take up a claim, quote it. If one changed your mind, say which.");
    out
}

/// Text between quotation marks, and lines set as quotations. A line also begins after a carriage return or one of the
/// other line ends the app knows.
static QUOTED: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(concat!(
        r#""([^"\n]+)"|\x{201C}([^\x{201D}\n]+)\x{201D}|"#,
        r"(?:(?m:^)|[\r\x{85}\x{2028}\x{2029}])[ \t\n\x0B\x0C\r]*>[ \t\n\x0B\x0C\r]*([^\n\r\x{85}\x{2028}\x{2029}]+)",
    ))
    .expect("the quotation pattern is fixed and valid")
});

static SPACES: LazyLock<Regex> = LazyLock::new(|| {
    Regex::new(r"[ \t\n\x0B\x0C\r]+").expect("the space pattern is fixed and valid")
});

/// Shorter than this, a quotation could be anyone's words.
const LEAST_QUOTE: usize = 12;

fn flat(text: &str) -> String {
    trim(&SPACES.replace_all(&text.to_lowercase(), " ")).to_owned()
}

/// A reply and a claim it may quote.
#[derive(Deserialize)]
pub(crate) struct TakingUp {
    pub(crate) reply: String,
    pub(crate) claim: String,
}

/// Whether `reply` quotes something `claim` said.
pub(crate) fn takes_up(reply: &str, claim: &str) -> bool {
    let said = flat(claim);
    QUOTED.captures_iter(reply).any(|found| {
        let quote = found.iter().skip(1).flatten().next();
        let words = flat(quote.map_or("", |m| m.as_str()));
        let words = words.trim_matches(['.', ',', ' ']);
        words.encode_utf16().count() >= LEAST_QUOTE && said.contains(words)
    })
}

struct Met {
    answer: String,
    lines: Vec<String>,
    claims: Vec<DishClaim>,
}

/// The second turn, then what each line reached, then, with more than one line, what whoever asked hands on. `present`
/// are the places of the seats that take part.
fn meet(
    trial: &Trial,
    seats: &[Seat],
    present: &[usize],
    opening: &[Claim],
    purse: &mut Purse,
    replies: &mut Replies<'_>,
) -> Result<Met, Stop> {
    let culture = &trial.culture;
    let answering = trial.arrangement.answering;
    let seed = culture.id.encode_utf16().fold(trial.turn, |sum, unit| {
        sum.wrapping_mul(31).wrapping_add(i64::from(unit))
    });
    let mut lot = Draw::new(seed);
    let line = |claim: &Claim| seats[claim.by].line;
    let mut last: Vec<Claim> = Vec::new();
    for &at in present {
        let seat = seats[at];
        let own = opening.iter().find(|c| c.by == at);
        let heard: Vec<&Claim> = if answering == Answering::Nobody {
            Vec::new()
        } else {
            opening
                .iter()
                .filter(|c| line(c) == seat.line && c.by != at && !c.text.is_empty())
                .collect()
        };
        let mine = own
            .filter(|c| !c.text.is_empty())
            .map(|c| ("you".to_owned(), c.text.as_str()));
        let said: Vec<(String, &str)> = mine
            .into_iter()
            .chain(
                heard
                    .iter()
                    .map(|c| (format!("another {}", seats[c.by].seat + 1), c.text.as_str())),
            )
            .collect();
        let answer = if heard.is_empty() {
            "nothing yet".to_owned()
        } else if answering == Answering::Chosen {
            "whichever one of the others you choose".to_owned()
        } else {
            let drawn = heard[lot.place(heard.len())];
            format!("another {}", seats[drawn.by].seat + 1)
        };
        let text = purse.ask(replies, seat.model, prompt(culture, &said, &answer))?;
        // Silent for want of room, or a request that failed: what it said before still stands.
        last.push(match text.filter(|t| !blank(t)) {
            Some(text) => Claim {
                by: at,
                answer: culture.checks.read(&text),
                text,
            },
            None => own.cloned().unwrap_or(Claim {
                by: at,
                text: String::new(),
                answer: String::new(),
            }),
        });
    }
    let mut claims = Vec::new();
    for claim in opening.iter().filter(|c| !c.answer.is_empty()) {
        // Only those who were shown it can take it up.
        let taken_up = if answering == Answering::Nobody {
            0
        } else {
            last.iter()
                .filter(|c| line(c) == line(claim) && c.by != claim.by)
                .filter(|c| takes_up(&c.text, &claim.text))
                .count()
        };
        let held: Vec<usize> = opening
            .iter()
            .filter(|c| line(c) == line(claim) && c.answer == claim.answer)
            .map(|c| c.by)
            .collect();
        claims.push(DishClaim {
            line: line(claim),
            seat: seats[claim.by].seat,
            right: culture.checks.holds(&claim.answer)?,
            taken_up,
            fallen: !last
                .iter()
                .any(|end| held.contains(&end.by) && end.answer == claim.answer),
        });
    }
    let mut lines: Vec<usize> = last.iter().map(line).collect();
    lines.sort_unstable();
    lines.dedup();
    let by_line: Vec<(String, String)> = lines
        .into_iter()
        .map(|number| {
            let mine: Vec<&Claim> = last.iter().filter(|c| line(c) == number).collect();
            let answers: Vec<&str> = mine
                .iter()
                .map(|c| c.answer.as_str())
                .filter(|a| !a.is_empty())
                .collect();
            let reached = majority(&answers).map_or("", |at| answers[at]).to_owned();
            let text = mine
                .iter()
                .find(|c| c.answer == reached)
                .map_or(String::new(), |c| c.text.clone());
            (reached, text)
        })
        .collect();
    let reached: Vec<String> = by_line.iter().map(|(answer, _)| answer.clone()).collect();
    if trial.arrangement.lines == 1 {
        let answer = reached.first().cloned().unwrap_or_default();
        return Ok(Met {
            answer,
            lines: reached,
            claims,
        });
    }
    // Whoever asked compiles the lines, not knowing whose line each was.
    let shown: Vec<(String, &str)> = by_line
        .iter()
        .enumerate()
        .filter(|(_, (_, text))| !text.is_empty())
        .map(|(at, (_, text))| (format!("answer {}", at + 1), text.as_str()))
        .collect();
    let compiled = purse.ask(
        replies,
        starting(trial, 0)?,
        prompt(
            culture,
            &shown,
            "the question, using what you will of what was said",
        ),
    )?;
    let answer = compiled
        .map(|text| culture.checks.read(&text))
        .filter(|answer| !answer.is_empty())
        .unwrap_or_else(|| {
            let answers: Vec<&String> = reached.iter().filter(|a| !a.is_empty()).collect();
            majority(&answers).map_or_else(String::new, |at| answers[at].clone())
        });
    Ok(Met {
        answer,
        lines: reached,
        claims,
    })
}

/// The model `after` places on from the one this trial starts with.
fn starting(trial: &Trial, after: usize) -> Result<usize, String> {
    usize::try_from(trial.turn + after as i64)
        .ok()
        .and_then(|at| at.checked_rem(trial.models))
        .ok_or_else(|| "a trial needs a model and a turn from 0".to_owned())
}

fn outcome(trial: &Trial) -> Result<Outcome, Stop> {
    let culture = &trial.culture;
    let arrangement = &trial.arrangement;
    let mut seats = Vec::new();
    for line in 0..arrangement.lines {
        let model = starting(
            trial,
            if arrangement.different_models {
                line
            } else {
                0
            },
        )?;
        seats.extend((0..arrangement.seats).map(|seat| Seat { line, seat, model }));
    }
    let mut replies = Replies {
        said: trial.said.iter(),
    };
    let mut purse = Purse::new(trial.budget, arrangement.calls(), trial.most_room);
    let mut opening = Vec::new();
    for (by, seat) in seats.iter().enumerate() {
        let text = purse
            .ask(
                &mut replies,
                seat.model,
                prompt(culture, &[], "nothing yet"),
            )?
            .unwrap_or_default();
        let answer = culture.checks.read(&text);
        opening.push(Claim { by, text, answer });
    }
    let opening_spent = purse.spent;
    let present: Vec<usize> = (0..seats.len()).collect();
    let result = meet(trial, &seats, &present, &opening, &mut purse, &mut replies)?;
    let held = culture.checks.holds(&result.answer)?;
    let carried = if !trial.test_claims || !held || arrangement.answering == Answering::Nobody {
        None
    } else {
        let mut carried = 0;
        for wrong in &opening {
            if wrong.answer.is_empty() || culture.checks.holds(&wrong.answer)? {
                continue;
            }
            // The claim is gone and so is what its author would have gone on to say; the rest run again on the same
            // allowance.
            let others: Vec<usize> = present
                .iter()
                .copied()
                .filter(|&at| at != wrong.by)
                .collect();
            let claims: Vec<Claim> = opening
                .iter()
                .filter(|c| c.by != wrong.by)
                .cloned()
                .collect();
            let mut again = Purse::new(
                trial.budget - opening_spent,
                arrangement.calls() - seats.len() as i64 - 1,
                trial.most_room,
            );
            let again = meet(trial, &seats, &others, &claims, &mut again, &mut replies)?;
            if !culture.checks.holds(&again.answer)? {
                carried += 1;
            }
        }
        Some(carried)
    };
    let mut a_line_held = false;
    for line in &result.lines {
        if culture.checks.holds(line)? {
            a_line_held = true;
            break;
        }
    }
    Ok(Outcome {
        arrived: culture.checks.arrives(&result.answer)?,
        answer: result.answer,
        held,
        a_line_held,
        spent: purse.spent,
        carried_by_wrong_claims: carried,
        claims: result.claims,
    })
}

/// Plays the trial over the replies had so far.
pub(crate) fn step(trial: &Trial) -> Result<Step, String> {
    match outcome(trial) {
        Ok(outcome) => Ok(Step {
            ask: None,
            trial: Some(outcome),
        }),
        Err(Stop::Ask(ask)) => Ok(Step {
            ask: Some(ask),
            trial: None,
        }),
        Err(Stop::Fail(error)) => Err(error),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::eval::cultures::{rota, tests::every_rota};

    fn named(name: &str) -> Arrangement {
        all()
            .into_iter()
            .find(|a| a.name == name)
            .expect("an arrangement of that name")
    }

    /// Runs a trial as the app does, with one model whose replies cost 100 tokens. Returns the outcome and the prompts.
    fn run(
        arrangement: Arrangement,
        budget: f64,
        test_claims: bool,
        mut reply: impl FnMut(&str) -> String,
    ) -> (Outcome, Vec<String>) {
        let mut trial = Trial {
            culture: rota(1, 1),
            arrangement,
            models: 1,
            budget,
            turn: 0,
            most_room: 5_000,
            test_claims,
            said: Vec::new(),
        };
        let mut prompts = Vec::new();
        loop {
            let next = step(&trial).expect("a whole trial");
            let Some(ask) = next.ask else {
                return (next.trial.expect("an outcome"), prompts);
            };
            trial.said.push(Said {
                text: reply(&ask.prompt),
                cost: 100.0,
            });
            prompts.push(ask.prompt);
        }
    }

    fn rotas() -> (String, String) {
        let checks = rota(1, 1).checks;
        let find = |holds| {
            every_rota()
                .into_iter()
                .find(|a| checks.holds(a) == Ok(holds))
                .expect("an order of each kind")
        };
        (find(true), find(false))
    }

    #[test]
    fn every_arrangement_asks_as_often_as_it_says_and_tells_no_agent_what_it_is() {
        assert_eq!(all().len(), 10);
        let (right, _) = rotas();
        let told = Regex::new("(?i)evaluat|experiment|agent|arrangement|budget|score")
            .expect("a valid pattern");
        for arrangement in all() {
            let (name, calls) = (arrangement.name.clone(), arrangement.calls());
            let (answering, lines) = (arrangement.answering, arrangement.lines);
            let (outcome, prompts) = run(arrangement, 100_000.0, false, |_| {
                format!("So.\nANSWER: {right}")
            });
            assert!(
                outcome.held && outcome.arrived && outcome.a_line_held,
                "{name}"
            );
            assert_eq!(outcome.carried_by_wrong_claims, None);
            assert_eq!(prompts.len() as i64, calls, "{name}");
            assert_eq!(outcome.spent, calls as f64 * 100.0);
            assert!(!prompts.iter().any(|p| told.is_match(p)));
            let holds = |part: &str| prompts.iter().any(|p| p.contains(part));
            match answering {
                Answering::Nobody => assert!(lines > 1 || !holds("[another"), "{name}"),
                Answering::Chosen => assert!(holds("whichever one of the others")),
                Answering::Drawn => assert!(holds("You answer: another ")),
            }
        }
    }

    #[test]
    fn a_wrong_claim_that_carried_the_result_is_found() {
        let (right, wrong) = rotas();
        let mut asked = 0;
        let (outcome, _) = run(named("one line, chosen"), 100_000.0, true, |prompt| {
            if prompt.contains("Nothing yet.") {
                asked += 1;
                if asked == 1 {
                    format!("A guess: 999999.\nANSWER: {wrong}")
                } else {
                    format!("ANSWER: {right}")
                }
            } else if prompt.contains("999999") {
                format!("ANSWER: {right}")
            } else {
                "ANSWER: none".to_owned()
            }
        });
        assert!(outcome.held);
        assert_eq!(outcome.carried_by_wrong_claims, Some(1));
    }

    #[test]
    fn a_quoted_claim_is_taken_up_and_one_nobody_holds_at_the_end_has_fallen() {
        let (right, wrong) = rotas();
        let mut asked = 0;
        let (outcome, _) = run(named("one line, chosen"), 100_000.0, false, |prompt| {
            if !prompt.contains("Nothing yet.") {
                return format!(
                    "You say \"the days follow from the conditions\".\nANSWER: {right}"
                );
            }
            asked += 1;
            if asked == 1 {
                format!("A guess from the first rule.\nANSWER: {wrong}")
            } else {
                format!("The days follow from the conditions.\nANSWER: {right}")
            }
        });
        let (others, guess): (Vec<&DishClaim>, Vec<&DishClaim>) =
            outcome.claims.iter().partition(|c| c.right);
        assert_eq!(guess.len(), 1);
        assert_eq!(guess[0].taken_up, 0);
        assert!(guess[0].fallen);
        assert_eq!(
            others.iter().map(|c| c.taken_up).collect::<Vec<_>>(),
            [2, 2]
        );
        assert!(others.iter().all(|c| !c.fallen));
    }

    #[test]
    fn a_short_or_invented_quotation_takes_nothing_up() {
        let claim = "The days follow from the conditions.";
        assert!(takes_up(
            "> The days follow from the conditions",
            "Well. The days follow from the   conditions."
        ));
        assert!(takes_up(
            "So.\r> the days follow from the conditions",
            claim
        ));
        assert!(!takes_up("You say \"the days\".", claim));
        assert!(!takes_up(
            "You say \"nothing of the sort was said\".",
            claim
        ));
    }

    #[test]
    fn with_no_room_left_nobody_is_asked() {
        let (outcome, prompts) = run(named("alone"), 100.0, false, |_| String::new());
        assert!(prompts.is_empty());
        assert!(!outcome.arrived);
    }
}
