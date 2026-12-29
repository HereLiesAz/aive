//! Picks the formed habits a task names and says what memory knows about each as
//! plain facts and counts (`HabitOffers.kt`). It does not score a habit as good or bad, and the text it
//! writes never tells the reader what to do: a habit is something the model may use or not.

use super::formation::{FormedHabit, HabitSettings};
use super::kotlin::KotlinStr;
use super::kotlin::{cmp_utf16, len_utf16, squash_spaces, take_utf16};
use super::sequences::FormedSequence;
use super::trace::ProcedureDeliberationOutcome;
use std::collections::HashSet;

/// A prompt has a size: this is how much of it one habits block may take. What does not fit is counted and named
/// ([`fit`]), and stays in the store and on the Habits screen.
pub const MAX_CHARS: usize = 1500;
const MILLIS_PER_DAY: i64 = 86_400_000;

/// Words every operation of a kind shares; matching on them would match everything.
const GENERIC_WORDS: &[&str] = &[
    "github",
    "action",
    "deployment",
    "repository",
    "service",
    "nested",
    "workflow",
    "yml",
    "yaml",
    "script",
    "test",
    "runner",
];

/// A formed habit chosen for a task, with why it matched. Nothing here runs anything.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitOffer<'a> {
    pub habit: &'a FormedHabit,
    /// The words of the habit's operation that the task also uses.
    pub matched_cues: Vec<String>,
}

fn words(text: &str) -> Vec<String> {
    text.to_lowercase()
        .split(|c: char| !c.is_ascii_alphanumeric())
        .filter(|w| w.len() >= 2)
        .map(String::from)
        .collect()
}

/// A habit's cue: the plain words of its operation, which are what a task would name.
pub fn cues_of(operation: &str) -> Vec<String> {
    let mut seen = HashSet::new();
    words(operation)
        .into_iter()
        .filter(|w| !GENERIC_WORDS.contains(&w.as_str()) && !w.chars().all(|c| c.is_ascii_digit()))
        .filter(|w| seen.insert(w.clone()))
        .collect()
}

/// The offered habits whose cue appears in `objective`, most matched first, then most used. A habit
/// still forming is never offered; one with an override is shown wherever its cue appears, even before that.
pub fn select<'a>(habits: &'a [FormedHabit], objective: &str) -> Vec<HabitOffer<'a>> {
    let task_words: HashSet<String> = words(objective).into_iter().collect();
    let mut offers: Vec<HabitOffer<'a>> = habits
        .iter()
        .filter(|h| h.offered() || h.habit_override.is_some())
        .filter_map(|habit| {
            let matched: Vec<String> = cues_of(&habit.operation)
                .into_iter()
                .filter(|c| task_words.contains(c))
                .collect();
            (!matched.is_empty()).then_some(HabitOffer {
                habit,
                matched_cues: matched,
            })
        })
        .collect();
    offers.sort_by(|a, b| {
        b.matched_cues
            .len()
            .cmp(&a.matched_cues.len())
            .then(b.habit.uses.cmp(&a.habit.uses))
            .then_with(|| cmp_utf16(&a.habit.operation, &b.habit.operation))
    });
    offers
}

/// The offer as text for a prompt, or none when there is nothing to offer.
pub fn render(offers: &[HabitOffer<'_>], now_epoch_millis: i64) -> Option<String> {
    if offers.is_empty() {
        return None;
    }
    let entries: Vec<(String, String)> = offers
        .iter()
        .map(|o| (o.habit.reference(), entry(o.habit, now_epoch_millis)))
        .collect();
    Some(fit(
        "Habits formed from earlier runs. This is information only: nothing here runs, and you may use one of them or not.",
        &entries,
    ))
}

/// `header` and the entries (each a name and its text) on lines below it, in at most [`MAX_CHARS`]. When they do not
/// all fit, whole entries are shown while there is room and a last line counts and names the others, so a reader
/// always knows there is more.
pub fn fit(header: &str, entries: &[(String, String)]) -> String {
    /// Kept free for the last line.
    const NOTE: usize = 240;
    let whole = std::iter::once(header)
        .chain(entries.iter().map(|e| e.1.as_str()))
        .collect::<Vec<_>>()
        .join("\n");
    if len_utf16(&whole) <= MAX_CHARS {
        return whole;
    }
    let room = MAX_CHARS - NOTE;
    let mut out = header.to_string();
    let mut shown = 0;
    for (_, text) in entries {
        if len_utf16(&out) + 1 + len_utf16(text) > room {
            break;
        }
        out.push('\n');
        out.push_str(text);
        shown += 1;
    }
    if shown == 0 {
        let left = room.saturating_sub(len_utf16(&out) + 1);
        out.push('\n');
        out.push_str(&take_utf16(&entries[0].1, left));
        out.push_str(" ... (cut here for length)");
        shown = 1;
    }
    let rest: Vec<&str> = entries[shown..].iter().map(|e| e.0.as_str()).collect();
    if !rest.is_empty() {
        let names = rest.join(", ");
        let most = NOTE - 80;
        let named = if len_utf16(&names) > most {
            format!("{} ...", take_utf16(&names, most))
        } else {
            names
        };
        out.push_str(&format!(
            "\nNot shown here for length, {} more: {named}",
            rest.len()
        ));
    }
    out
}

/// The `Habits` block text: offered habits, then offered sequences, or none when neither applies.
pub fn offer_text(
    habits: &[FormedHabit],
    sequences: &[FormedSequence],
    objective: &str,
    now_epoch_millis: i64,
) -> Option<String> {
    let habit_text = render(&select(habits, objective), now_epoch_millis);
    let sequence_text = render_sequences(&select_sequences(sequences, objective), now_epoch_millis);
    let joined = [habit_text, sequence_text]
        .into_iter()
        .flatten()
        .collect::<Vec<_>>()
        .join("\n");
    (!joined.kblank()).then_some(joined)
}

/// The sequences whose first step a task names.
pub fn select_sequences<'a>(
    sequences: &'a [FormedSequence],
    objective: &str,
) -> Vec<&'a FormedSequence> {
    let task_words: HashSet<String> = words(objective).into_iter().collect();
    sequences
        .iter()
        .filter(|s| {
            cues_of(&s.operations[0])
                .iter()
                .any(|c| task_words.contains(c))
        })
        .collect()
}

/// Sequences as text for a prompt, or none. The order is observed, not a dependency.
pub fn render_sequences(sequences: &[&FormedSequence], now_epoch_millis: i64) -> Option<String> {
    if sequences.is_empty() {
        return None;
    }
    let entries: Vec<(String, String)> = sequences
        .iter()
        .map(|s| {
            let steps = s.operations.join(", then ");
            let text = format!(
                "- {steps}: in {} runs, {} of them with every step clean. Last seen {}.",
                s.runs,
                s.clean_runs,
                ago(s.last_seen_at_epoch_millis, now_epoch_millis)
            );
            (steps, text)
        })
        .collect();
    Some(fit(
        "Done together, in this order, in earlier runs (the order is observed, not a dependency):",
        &entries,
    ))
}

/// What the habits add up to, as counts only, so the keeper can see whether the machinery is doing anything.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Stats {
    pub habits: usize,
    pub offered: usize,
    pub uses: usize,
    pub failed_uses: usize,
    pub flags_used: usize,
    pub flags_handled: usize,
    pub flags_keeper: usize,
    pub open_contrasts_unanswered: usize,
    pub overrides: usize,
    pub sequences: usize,
}

pub fn stats(habits: &[FormedHabit], sequences: &[FormedSequence]) -> Stats {
    Stats {
        habits: habits.len(),
        offered: habits.iter().filter(|h| h.offered()).count(),
        uses: habits.iter().map(|h| h.uses).sum(),
        failed_uses: habits.iter().map(|h| h.failed_uses).sum(),
        flags_used: habits.iter().map(|h| h.flags.used).sum(),
        flags_handled: habits.iter().map(|h| h.flags.handled).sum(),
        flags_keeper: habits.iter().map(|h| h.flags.keeper).sum(),
        open_contrasts_unanswered: habits
            .iter()
            .filter(|h| !h.open_contrasts.is_empty() && h.last_deliberation.is_none())
            .count(),
        overrides: habits.iter().filter(|h| h.habit_override.is_some()).count(),
        sequences: sequences.len(),
    }
}

/// One habit as the facts the offer states, for a screen that lists habits.
pub fn describe(habit: &FormedHabit, now_epoch_millis: i64) -> String {
    entry(habit, now_epoch_millis)
}

fn times(n: usize) -> &'static str {
    if n == 1 {
        "time"
    } else {
        "times"
    }
}

fn entry(habit: &FormedHabit, now: i64) -> String {
    let mut out = format!(
        "- {}: used {} {} ({} completed, {} failed). ",
        habit.operation,
        habit.uses,
        times(habit.uses),
        habit.completed_uses,
        habit.failed_uses
    );
    if habit.last_decline_at_epoch_millis.is_none() {
        out.push_str(&format!(
            "Reviewed: {} approved, {} turned back, {} not reviewed. ",
            habit.verified_uses,
            habit.rejected_uses,
            habit.unreviewed_uses()
        ));
    } else {
        // A decline restarts the count; every earlier approval stays in the receipts and is stated here as a fact.
        out.push_str(&format!(
            "Reviewed: {} approved before the last decline and {} since, {} turned back, {} declined at its approval task, {} not reviewed. ",
            habit.verified_uses_before_decline,
            habit.verified_uses,
            habit.rejected_uses,
            habit.keeper_declines,
            habit.unreviewed_uses()
        ));
    }
    if habit.recent_uses > 0 {
        out.push_str(&format!(
            "Newest {}{}{} failed. ",
            habit.recent_uses,
            if habit.recent_uses == 1 {
                " use: "
            } else {
                " uses: "
            },
            habit.recent_failed_uses
        ));
    }
    out.push_str(&format!(
        "Last used {}. Strength: {}.",
        ago(habit.last_used_at_epoch_millis, now),
        habit.strength.name().to_lowercase()
    ));
    if !habit.environments.is_empty() {
        let places: Vec<String> = habit
            .environments
            .iter()
            .map(|e| format!("{} ({})", e.name, e.uses))
            .collect();
        out.push_str(&format!("\n  Done in {}.", places.join(", ")));
    }
    for slot in &habit.slots {
        let values: Vec<String> = slot
            .values
            .iter()
            .map(|v| format!("{} ({})", v.value, v.count))
            .collect();
        out.push_str(&format!(
            "\n  {} has been {}.",
            slot.name,
            values.join(", ")
        ));
    }
    for c in &habit.open_contrasts {
        out.push_str(&format!(
            "\n  Open contrast: with {}, it has completed {} {} and been failed or turned back {} {}.",
            c.signature,
            c.completed,
            times(c.completed),
            c.turned_back,
            times(c.turned_back)
        ));
    }
    for c in &habit.contrasts_before_decline {
        out.push_str(&format!(
            "\n  Contrast before the last decline (history, not open): with {}, it had completed {} {} and been failed or turned back {} {}.",
            c.signature,
            c.completed,
            times(c.completed),
            c.turned_back,
            times(c.turned_back)
        ));
    }
    if let Some(o) = &habit.habit_override {
        out.push_str(&format!(
            "\n  Override by {}: \"{}\" Instead: \"{}\". Since it was written this habit has been used {} {}",
            o.author,
            quoted(&o.text),
            quoted(&o.alternative),
            o.uses_since,
            times(o.uses_since)
        ));
        if let (Some(op), Some(uses), Some(completed)) = (
            &o.alternative_operation,
            o.alternative_uses,
            o.alternative_completed_uses,
        ) {
            out.push_str(&format!(
                " and {op} {uses} {} ({completed} completed; any operation is offered as a habit at {} uses)",
                times(uses),
                HabitSettings::default().offer_at_uses
            ));
        }
        out.push('.');
    }
    if let Some(d) = habit
        .last_deliberation
        .as_ref()
        .filter(|d| d.outcome != ProcedureDeliberationOutcome::Overrides)
    {
        out.push_str(&format!(
            "\n  Latest decision ({}, {}): \"{}\"",
            d.outcome.name().to_lowercase(),
            d.author,
            quoted(&d.text)
        ));
    }
    if !habit.open_contrasts.is_empty() && habit.last_deliberation.is_none() {
        out.push_str("\n  No decision about it has been written.");
    }
    let flags = &habit.flags;
    if flags.total() == 0 {
        out.push_str("\n  Flags: none yet.");
    } else {
        out.push_str(&format!(
            "\n  Flags: {} by models that used it, {} by models that handled its results, {} by the user. Quoted as written, newest first:",
            flags.used, flags.handled, flags.keeper
        ));
        for flag in &flags.newest {
            out.push_str(&format!(
                "\n    \"{}\" ({}, {}{}",
                quoted(&flag.text),
                flag.source.name().to_lowercase(),
                flag.author,
                if flag.tainted {
                    ", written with untrusted content in view)"
                } else {
                    ")"
                }
            ));
        }
    }
    out
}

/// A flag is data: one line, with no quote mark that could end the quotation early.
fn quoted(text: &str) -> String {
    squash_spaces(&text.replace('"', "'"))
}

fn ago(then: i64, now: i64) -> String {
    let days = ((now - then) / MILLIS_PER_DAY).max(0);
    match days {
        0 => "today".into(),
        1 => "yesterday".into(),
        n => format!("{n} days ago"),
    }
}

#[cfg(test)]
mod tests;
