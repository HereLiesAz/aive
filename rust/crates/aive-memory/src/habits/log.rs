//! The ledger a habit is computed from, in plain words (`HabitLog.kt`): one line per receipt, newest first,
//! and one for the runs that were folded into the habit.
//! Nothing here is a summary or a score; it is what was recorded.

use super::trace::*;
use crate::bank::codec::cmp_utf16;
use crate::text::squash_spaces;
use std::collections::HashSet;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LogKind {
    Started,
    Finished,
    Reviewed,
    Flag,
    Decision,
}

impl LogKind {
    pub fn name(self) -> &'static str {
        match self {
            Self::Started => "Started",
            Self::Finished => "Finished",
            Self::Reviewed => "Reviewed",
            Self::Flag => "Flag",
            Self::Decision => "Decision",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitLogEntry {
    pub at_epoch_millis: i64,
    pub operation: String,
    pub kind: LogKind,
    pub text: String,
    pub workflow_id: String,
}

pub const DEFAULT_LIMIT: usize = 100;

/// `Instant.fromEpochMilliseconds(ms).toString().take(16).replace('T', ' ')`: `yyyy-MM-dd HH:mm` in UTC.
pub fn minute_text(epoch_millis: i64) -> String {
    let days = epoch_millis.div_euclid(86_400_000);
    let ms = epoch_millis.rem_euclid(86_400_000);
    // Civil date from days since 1970-01-01 (Howard Hinnant's algorithm).
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = if m <= 2 { y + 1 } else { y };
    format!(
        "{y:04}-{m:02}-{d:02} {:02}:{:02}",
        ms / 3_600_000,
        (ms / 60_000) % 60
    )
}

impl HabitLogEntry {
    /// One line for a screen or a copied log.
    pub fn line(&self) -> String {
        format!(
            "{} UTC  {:<8} {}  {}",
            minute_text(self.at_epoch_millis),
            self.kind.name().to_lowercase(),
            self.operation,
            self.text
        )
    }
}

/// Newest first; equal instants by text.
pub fn order(a: &HabitLogEntry, b: &HabitLogEntry) -> std::cmp::Ordering {
    b.at_epoch_millis
        .cmp(&a.at_epoch_millis)
        .then_with(|| cmp_utf16(&a.text, &b.text))
}

fn quoted(text: &str) -> String {
    squash_spaces(&text.replace('"', "'"))
}

/// The receipts for `operation` (all named operations when none), newest first, at most `limit`. A
/// receipt kept twice appears once.
pub fn entries(
    traces: &[ProcedureTrace],
    operation: Option<&str>,
    limit: usize,
) -> Vec<HabitLogEntry> {
    let mut seen = HashSet::new();
    let mut out: Vec<HabitLogEntry> = traces
        .iter()
        .filter(|t| {
            t.operation.is_some() && operation.is_none_or(|o| t.operation.as_deref() == Some(o))
        })
        .filter(|t| seen.insert(t.receipt_key()))
        .map(entry_of)
        .collect();
    out.sort_by(order);
    out.truncate(limit);
    out
}

pub fn render(entries: &[HabitLogEntry]) -> String {
    entries
        .iter()
        .map(HabitLogEntry::line)
        .collect::<Vec<_>>()
        .join("\n")
}

fn entry_of(trace: &ProcedureTrace) -> HabitLogEntry {
    let place = trace
        .environment
        .as_ref()
        .map(|e| format!(" in {e}"))
        .unwrap_or_default();
    let values = if trace.slots.is_empty() {
        String::new()
    } else {
        format!(
            " ({})",
            trace
                .slots
                .iter()
                .map(|s| format!("{}={}", s.name, s.value))
                .collect::<Vec<_>>()
                .join("; ")
        )
    };
    let (kind, text) = if let Some(flag) = &trace.flag {
        let mut t = format!(
            "{} flag by {}: \"{}\"",
            flag.source.name().to_lowercase(),
            flag.author,
            quoted(&flag.text)
        );
        if flag.tainted {
            t.push_str(" (written with untrusted content in view)");
        }
        (LogKind::Flag, t)
    } else if let Some(d) = &trace.deliberation {
        let mut t = format!(
            "{} by {}: \"{}\"",
            d.outcome.name().to_lowercase(),
            d.author,
            quoted(&d.text)
        );
        if let Some(a) = &d.alternative {
            t.push_str(&format!(" Instead: \"{}\"", quoted(a)));
        }
        if let Some(op) = &d.alternative_operation {
            t.push_str(&format!(" ({op})"));
        }
        (LogKind::Decision, t)
    } else if let Some(folded) = &trace.folded {
        let times = match folded.uses {
            1 => "once".to_string(),
            n => format!("{n} times"),
        };
        let reviewed = match trace.verification {
            ProcedureTraceVerification::Unknown => "",
            ProcedureTraceVerification::Verified => ", approved by a reviewer",
            ProcedureTraceVerification::Rejected => ", turned back by a reviewer",
        };
        (
            LogKind::Finished,
            format!(
                "{} {times}{place}{values}{reviewed}, first at {} UTC, run {}",
                trace.outcome.name().to_lowercase(),
                minute_text(folded.first_at_epoch_millis),
                trace.workflow_id
            ),
        )
    } else if trace.phase == ProcedureTracePhase::Verification {
        let t = if trace.executor_kind == super::formation::KEEPER_DECLINE_KIND {
            format!("you declined its approval task{place}")
        } else if trace.verification == ProcedureTraceVerification::Rejected {
            format!("a reviewer turned it back{place}")
        } else {
            format!("a reviewer approved it{place}")
        };
        (LogKind::Reviewed, t)
    } else if trace.phase == ProcedureTracePhase::Dispatch {
        (
            LogKind::Started,
            format!("started{place}{values}, run {}", trace.workflow_id),
        )
    } else {
        (
            LogKind::Finished,
            format!(
                "{}{place}{values}, run {}",
                trace.outcome.name().to_lowercase(),
                trace.workflow_id
            ),
        )
    };
    HabitLogEntry {
        at_epoch_millis: trace.recorded_at_epoch_millis,
        operation: trace.operation.clone().expect("a named receipt"),
        kind,
        text,
        workflow_id: trace.workflow_id.clone(),
    }
}

#[cfg(test)]
mod tests;

#[cfg(test)]
mod tests_minute {
    use super::*;

    #[test]
    fn the_minute_is_read_in_utc() {
        assert_eq!(minute_text(0), "1970-01-01 00:00");
        assert_eq!(minute_text(1_700_000_000_000), "2023-11-14 22:13");
        assert_eq!(minute_text(951_782_400_000), "2000-02-29 00:00");
    }
}
