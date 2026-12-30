//! The small rules of a dispute's calls: the Source the keeper pinned on her, what a creature's voice is sent, whether
//! the hourly cap leaves room, and how long one call may wait for a Source's turn.

use serde::Deserialize;

/// One role and the Source pinned on it, if any.
#[derive(Deserialize)]
pub(crate) struct RolePin {
    id: String,
    pin: Option<String>,
}

/// The roles, and which of them is hers.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct PinAsk {
    orchestrator_id: String,
    roles: Vec<RolePin>,
}

/// The Source the keeper pinned on her role, or none. A pinned Source never switches silently.
pub(crate) fn orchestrator_pin(ask: PinAsk) -> Option<String> {
    ask.roles
        .into_iter()
        .find(|role| role.id == ask.orchestrator_id)
        .and_then(|role| role.pin)
}

/// The most of a role's own text a voice is sent, in UTF-16 units.
const VOICE_ROLE_TEXT_MAX: usize = 600;

/// A creature asked in a dispute, and the question.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct VoiceAsk {
    role_name: String,
    role_text: String,
    prompt: String,
}

/// What the app calls white space: the space, line and paragraph separators and U+0009..U+000D and U+001C..U+001F.
fn space(c: char) -> bool {
    matches!(c, '\u{1C}'..='\u{1F}') || (c.is_whitespace() && c != '\u{85}')
}

/// The first `max` UTF-16 units of `text`; a character cut in half is left as the replacement character.
fn take(text: &str, max: usize) -> String {
    let mut out = String::new();
    let mut used = 0;
    for c in text.chars() {
        if used + c.len_utf16() > max {
            if used < max {
                out.push('\u{FFFD}');
            }
            break;
        }
        used += c.len_utf16();
        out.push(c);
    }
    out
}

/// The prompt a creature's voice sends: its own role text first, then the queen's question (data to judge).
pub(crate) fn voice_prompt(ask: &VoiceAsk) -> String {
    let role = ask.role_text.replace('\n', " ");
    format!(
        "You answer as the {}. Your role (stay within it): {}\n\n{}",
        ask.role_name,
        take(role.trim_matches(space), VOICE_ROLE_TEXT_MAX),
        ask.prompt
    )
}

/// The keeper's hourly cap and what this hour has cost.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct CapAsk {
    hourly_cap_usd: Option<f64>,
    known_usd: f64,
    unpriced_usage: bool,
}

/// True when the hourly spend cap leaves room for one more call: no cap, or known spend under it with nothing unpriced.
pub(crate) fn hourly_cap_allows(ask: &CapAsk) -> bool {
    ask.hourly_cap_usd
        .is_none_or(|cap| ask.known_usd < cap && !ask.unpriced_usage)
}

/// A wait budget: the total, what has been waited and the limit of one call.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct PacingAsk {
    total_millis: i64,
    waited_millis: i64,
    call_millis: i64,
}

/// What one call may wait: its own limit, but never more than what is left of the total.
pub(crate) fn pacing_budget(ask: &PacingAsk) -> i64 {
    ask.call_millis
        .min(ask.total_millis.wrapping_sub(ask.waited_millis).max(0))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn her_pin_is_the_first_orchestrators_or_none() {
        let role = |id: &str, pin: Option<&str>| RolePin {
            id: id.to_owned(),
            pin: pin.map(str::to_owned),
        };
        let pin = |roles| {
            orchestrator_pin(PinAsk {
                orchestrator_id: "orchestrator".to_owned(),
                roles,
            })
        };
        assert_eq!(
            pin(vec![role("a", Some("x")), role("orchestrator", Some("y"))]),
            Some("y".to_owned())
        );
        assert_eq!(pin(vec![role("orchestrator", None)]), None);
        assert_eq!(pin(vec![role("a", Some("x"))]), None);
    }

    #[test]
    fn a_voice_is_sent_its_role_text_on_one_line_and_bounded() {
        let ask = |role_text: String| {
            voice_prompt(&VoiceAsk {
                role_name: "Nanny".to_owned(),
                role_text,
                prompt: "Agree?".to_owned(),
            })
        };
        assert_eq!(
            ask(" watch\nthe run \u{1F}".to_owned()),
            "You answer as the Nanny. Your role (stay within it): watch the run\n\nAgree?"
        );
        assert_eq!(take(&"x".repeat(700), VOICE_ROLE_TEXT_MAX).len(), 600);
        assert_eq!(take("ab😀", 3), "ab\u{FFFD}");
        assert_eq!(take("ab😀", 4), "ab😀");
    }

    #[test]
    fn the_hourly_cap_allows_only_known_spend_under_it() {
        let allows = |hourly_cap_usd, known_usd, unpriced_usage| {
            hourly_cap_allows(&CapAsk {
                hourly_cap_usd,
                known_usd,
                unpriced_usage,
            })
        };
        assert!(allows(None, 9.0, true));
        assert!(allows(Some(1.0), 0.9, false));
        assert!(!allows(Some(1.0), 1.0, false));
        assert!(!allows(Some(1.0), 0.0, true));
    }

    #[test]
    fn a_call_waits_its_limit_but_never_past_the_total() {
        let budget = |total_millis, waited_millis, call_millis| {
            pacing_budget(&PacingAsk {
                total_millis,
                waited_millis,
                call_millis,
            })
        };
        assert_eq!(budget(600_000, 0, 90_000), 90_000);
        assert_eq!(budget(600_000, 550_000, 90_000), 50_000);
        assert_eq!(budget(600_000, 700_000, 90_000), 0);
    }
}
