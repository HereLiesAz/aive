//! The failure rules of one streamed generation that Kotlin kept after the reasoning-option retry and per-source
//! pacing moved: what a failed or abandoned generation still owes in billed tokens, and the rule that lets memory
//! interrupt a generation and restart it. Ported from `InterruptibleGeneration` (`StreamingTextGeneration.kt`) and the
//! tool loop's `spend` (`ToolCalling.kt`). Pure.
//!
//! `docs/RUST-RUNTIME-DESIGN.md` 3.5: "carrying billed tokens on a failure, the memory-interrupt restart of a generation".

/// What starts a message from memory. A generation takes only messages that begin with it
/// (`MEMORY_MESSAGE_MARKER`, `MemorySessionObserver.kt`).
pub const MEMORY_MESSAGE_MARKER: &str = "⟦memory⟧";

/// Input and output tokens one or more attempts were billed. `None` is "not reported", which is not zero: a total
/// that never saw a count stays `None`, so a failure with no count carries nothing.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Spent {
    /// Billed prompt tokens, when any attempt reported them.
    pub input: Option<u64>,
    /// Billed reply tokens, when any attempt reported them.
    pub output: Option<u64>,
}

impl Spent {
    /// This total plus one more attempt's counts; a missing count adds nothing and keeps the total as it was
    /// (`spend` in `ToolCalling.kt`).
    pub fn plus(self, input: Option<u64>, output: Option<u64>) -> Self {
        Self {
            input: add(self.input, input),
            output: add(self.output, output),
        }
    }

    /// True when a failure with this total owes something: either count was seen. A failure that owes nothing is
    /// rethrown as it came (`ToolCalling.kt`: `inputTokens == null && outputTokens == null`).
    pub fn is_owed(self) -> bool {
        self.input.is_some() || self.output.is_some()
    }

    /// The usage of a finished attempt plus the estimate for the attempts memory abandoned before it. A stream that
    /// was cut off reported nothing but was billed, so with anything abandoned each count is the reported one (or
    /// zero) plus the estimate; with nothing abandoned the reported usage is returned as it was.
    pub fn with_abandoned(self, abandoned_input: u64, abandoned_output: u64) -> Self {
        if abandoned_input == 0 && abandoned_output == 0 {
            return self;
        }
        Self {
            input: Some(self.input.unwrap_or(0).saturating_add(abandoned_input)),
            output: Some(self.output.unwrap_or(0).saturating_add(abandoned_output)),
        }
    }
}

fn add(total: Option<u64>, more: Option<u64>) -> Option<u64> {
    match (total, more) {
        (None, None) => None,
        (total, more) => Some(total.unwrap_or(0).saturating_add(more.unwrap_or(0))),
    }
}

/// A deliberately high estimate, three characters a token (rounded up), for a stream that was cut off and so
/// reported no usage. `InterruptibleGeneration.estimateTokens`.
pub fn estimate_tokens(chars: u64) -> u64 {
    chars.saturating_add(2) / 3
}

/// Whether a running generation takes `message` from memory: it must be running, the message must start with
/// [`MEMORY_MESSAGE_MARKER`], and fewer than `max_interrupts` interrupts may have happened already. Anything else is
/// declined, since each run is one generation. `InterruptibleGeneration.offer`.
pub fn accepts_recall(active: bool, message: &str, interrupts: u32, max_interrupts: u32) -> bool {
    active && message.starts_with(MEMORY_MESSAGE_MARKER) && interrupts < max_interrupts
}

/// The dynamic part of the prompt the generation restarts with after memory interrupted it: the original prompt, the
/// reasoning and answer so far (each only when not blank), and what memory brought back.
/// `InterruptibleGeneration.continuationText`.
pub fn continuation_text(
    prompt: &str,
    reasoning: &str,
    answer: &str,
    recalls: &[String],
) -> String {
    let mut out = String::with_capacity(prompt.len() + reasoning.len() + answer.len() + 256);
    out.push_str(prompt);
    out.push_str("\n\n");
    if !reasoning.trim().is_empty() {
        out.push_str("YOUR REASONING SO FAR\n");
        out.push_str(reasoning.trim());
        out.push_str("\n\n");
    }
    if !answer.trim().is_empty() {
        out.push_str("YOUR ANSWER SO FAR\n");
        out.push_str(answer.trim());
        out.push_str("\n\n");
    }
    out.push_str("MEMORY\n");
    let recalled: Vec<&str> = recalls.iter().map(|recall| recall.trim()).collect();
    out.push_str(&recalled.join("\n\n"));
    out.push_str(
        "\n\nYou were interrupted by memory. Continue from where you stopped, with what memory brought back in view, ",
    );
    out.push_str("and return the complete work product.");
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_count_that_was_never_reported_stays_unreported() {
        let total = Spent::default().plus(None, None);
        assert_eq!(total, Spent::default());
        assert!(!total.is_owed());
    }

    #[test]
    fn counts_add_and_a_missing_one_adds_nothing() {
        let total = Spent::default()
            .plus(Some(10), None)
            .plus(None, Some(4))
            .plus(Some(5), Some(1));
        assert_eq!(
            total,
            Spent {
                input: Some(15),
                output: Some(5)
            }
        );
        assert!(total.is_owed());
    }

    #[test]
    fn one_seen_count_is_enough_to_owe() {
        assert!(Spent {
            input: None,
            output: Some(0)
        }
        .is_owed());
        assert!(Spent {
            input: Some(0),
            output: None
        }
        .is_owed());
    }

    #[test]
    fn nothing_abandoned_returns_the_reported_usage_as_it_was() {
        let reported = Spent {
            input: None,
            output: Some(7),
        };
        assert_eq!(reported.with_abandoned(0, 0), reported);
    }

    #[test]
    fn an_abandoned_stream_is_added_even_to_a_report_with_no_counts() {
        assert_eq!(
            Spent::default().with_abandoned(30, 12),
            Spent {
                input: Some(30),
                output: Some(12)
            }
        );
        assert_eq!(
            Spent {
                input: Some(100),
                output: None
            }
            .with_abandoned(0, 5),
            Spent {
                input: Some(100),
                output: Some(5)
            }
        );
    }

    #[test]
    fn totals_saturate_instead_of_wrapping() {
        let total = Spent {
            input: Some(u64::MAX),
            output: None,
        }
        .plus(Some(1), None);
        assert_eq!(total.input, Some(u64::MAX));
    }

    #[test]
    fn the_estimate_is_three_characters_a_token_rounded_up() {
        assert_eq!(estimate_tokens(0), 0);
        assert_eq!(estimate_tokens(1), 1);
        assert_eq!(estimate_tokens(3), 1);
        assert_eq!(estimate_tokens(4), 2);
        assert_eq!(estimate_tokens(u64::MAX), u64::MAX / 3);
    }

    #[test]
    fn only_a_running_generation_takes_a_memory_message_within_the_limit() {
        let message = format!("{MEMORY_MESSAGE_MARKER} ledger: rebuilt");
        assert!(accepts_recall(true, &message, 0, 3));
        assert!(accepts_recall(true, &message, 2, 3));
        assert!(!accepts_recall(true, &message, 3, 3));
        assert!(!accepts_recall(false, &message, 0, 3));
        assert!(!accepts_recall(true, "ledger: rebuilt", 0, 3));
        assert!(!accepts_recall(true, &format!(" {message}"), 0, 3));
        assert!(!accepts_recall(true, &message, 0, 0));
    }

    #[test]
    fn the_continuation_names_what_was_said_and_what_memory_brought() {
        let text = continuation_text(
            "TASK",
            "  thinking it over \n",
            "",
            &["  a recall ".to_string(), "another".to_string()],
        );
        assert_eq!(
            text,
            "TASK\n\nYOUR REASONING SO FAR\nthinking it over\n\nMEMORY\na recall\n\nanother\n\nYou were interrupted by memory. \
             Continue from where you stopped, with what memory brought back in view, and return the complete work product."
        );
    }

    #[test]
    fn a_blank_answer_and_reasoning_are_left_out_and_both_present_come_in_order() {
        let bare = continuation_text("P", " ", "\n", &["m".to_string()]);
        assert!(!bare.contains("SO FAR"));
        let both = continuation_text("P", "r", "a", &["m".to_string()]);
        assert!(
            both.find("YOUR REASONING SO FAR").unwrap() < both.find("YOUR ANSWER SO FAR").unwrap()
        );
        assert!(both.find("YOUR ANSWER SO FAR").unwrap() < both.find("MEMORY").unwrap());
    }
}
