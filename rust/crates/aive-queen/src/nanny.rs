//! The Nanny as the queen reads her: where her report has got, what the queen says about it and suggests from it, the
//! template changes it asks for, the Orchestrator's review of it, and the queen's check of a quarantined output.
//!
//! The app decodes the Nanny's report and sends what these rules read of the swarm and the run; artifact text stays
//! behind unless a rule reads it.

use serde::Deserialize;

use crate::{read, unknown, write};

mod findings;
mod relay;
mod review;
mod template;

pub(crate) use relay::{has_nanny, phase, Phase};

pub(crate) fn call(op: &str, json: &str) -> Result<String, String> {
    match op {
        "hasNanny" => write(&relay::has_nanny(&read(json)?)),
        "phase" => write(&relay::phase(&read(json)?)),
        "latestReport" => write(&relay::latest_report(&read(json)?).map(|found| found.at)),
        "relay" => write(&relay::relay(&read(json)?)),
        "dispute" => write(&relay::dispute(&read(json)?)),
        "findings" => write(&findings::place_all(&read(json)?)),
        "candidates" => write(&findings::candidates(&read(json)?)),
        "carriedId" => write(&findings::carried_id(&read(json)?)),
        "findingFor" => write(&findings::finding_for(&read(json)?)),
        "carryForward" => write(&findings::carry_forward(&read(json)?)),
        "tally" => write(&template::tally_of(&read(json)?)),
        "aim" => write(&template::aim(&read(json)?)),
        "templateSubjects" => write(&template::subjects(&read::<Vec<String>>(json)?)),
        "splitToolCeiling" => write(&template::split(&read(json)?)),
        "templateDraft" => write(&template::draft_of(&read(json)?)),
        "templateOffer" => write(&template::offer(&read(json)?)),
        "orchestratorReview" => write(&review::orchestrator_review(&read(json)?)),
        "orchestratorVerdict" => write(&review::orchestrator_verdict(&read::<String>(json)?)),
        "quarantinePrompt" => write(&review::quarantine_prompt(&read(json)?)),
        "quarantineRuling" => write(&review::quarantine_ruling(&read(json)?)),
        _ => Err(unknown(op)),
    }
}

/// The Nanny's role id.
pub(crate) const NANNY_ROLE: &str = "hall-monitor";

/// The Antagonist's role id.
pub(crate) const ANTAGONIST_ROLE: &str = "antagonist";

/// One step of the swarm, as far as these rules read it.
#[derive(Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Step {
    id: String,
    name: String,
    role_id: Option<String>,
    /// The template the step was made from.
    template_id: Option<String>,
}

/// One artifact of a step's run, without its text.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Artifact {
    id: String,
    kind: String,
    created_at: i64,
    /// The report it is, or is about.
    report_id: Option<String>,
    verdict: Option<String>,
}

/// One step's run.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct TaskRun {
    task_id: String,
    role: Option<String>,
    status: String,
    artifacts: Vec<Artifact>,
    attempt: i64,
    blocking_code: Option<String>,
    tokens: i64,
}

/// A run, its steps' runs in the app's order.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Run {
    id: String,
    status: String,
    /// Whether the run is globally paused.
    frozen: bool,
    task_runs: Vec<TaskRun>,
}

impl Run {
    fn finished(&self) -> bool {
        matches!(self.status.as_str(), "Completed" | "Failed" | "Cancelled")
    }
}

/// A swarm and one run of it.
#[derive(Deserialize)]
pub(crate) struct Scene {
    steps: Vec<Step>,
    run: Run,
}

/// Whitespace as the app counts it: it differs from Rust's at U+001C to U+001F and U+0085.
pub(crate) fn space(c: char) -> bool {
    (c.is_whitespace() && c != '\u{85}') || matches!(c, '\u{1C}'..='\u{1F}')
}

pub(crate) fn trim(text: &str) -> &str {
    text.trim_matches(space)
}

pub(crate) fn blank(text: &str) -> bool {
    text.chars().all(space)
}

/// The lines of `text`, broken at `\r\n`, `\n` or `\r`.
pub(crate) fn lines(text: &str) -> Vec<String> {
    text.replace("\r\n", "\n")
        .split(['\n', '\r'])
        .map(str::to_owned)
        .collect()
}

/// The first `max` UTF-16 units of `text`; a character cut in half becomes U+FFFD, as it does at the boundary.
pub(crate) fn take(text: &str, max: usize) -> String {
    let mut out = String::new();
    let mut used = 0;
    for c in text.chars() {
        if used >= max {
            break;
        }
        used += c.len_utf16();
        out.push(if used > max { '\u{FFFD}' } else { c });
    }
    out
}

/// Equality ignoring case, one character against one, as the app compares.
pub(crate) fn same_ignoring_case(a: &str, b: &str) -> bool {
    fn single(mut mapped: impl Iterator<Item = char>, otherwise: char) -> char {
        match (mapped.next(), mapped.next()) {
            (Some(one), None) => one,
            _ => otherwise,
        }
    }
    fn upper(c: char) -> char {
        single(c.to_uppercase(), c)
    }
    fn lower(c: char) -> char {
        if c == '\u{130}' {
            'i'
        } else {
            single(c.to_lowercase(), c)
        }
    }
    a.chars().count() == b.chars().count()
        && a.chars()
            .zip(b.chars())
            .all(|(x, y)| x == y || upper(x) == upper(y) || lower(upper(x)) == lower(upper(y)))
}

#[cfg(test)]
pub(crate) mod fixtures {
    use super::*;

    pub(crate) fn step(id: &str, role: &str) -> Step {
        Step {
            id: id.to_owned(),
            name: format!("Task {id}"),
            role_id: Some(role.to_owned()),
            template_id: None,
        }
    }

    pub(crate) fn task_run(id: &str, status: &str, role: &str) -> TaskRun {
        TaskRun {
            task_id: id.to_owned(),
            role: Some(role.to_owned()),
            status: status.to_owned(),
            artifacts: Vec::new(),
            attempt: 1,
            blocking_code: None,
            tokens: 0,
        }
    }

    pub(crate) fn report_artifact() -> Artifact {
        Artifact {
            id: "report".to_owned(),
            kind: "HallMonitorReport".to_owned(),
            created_at: 10,
            report_id: Some("rep".to_owned()),
            verdict: None,
        }
    }

    pub(crate) fn review_artifact(verdict: &str) -> Artifact {
        Artifact {
            id: "review".to_owned(),
            kind: "HallMonitorReview".to_owned(),
            created_at: 20,
            report_id: Some("rep".to_owned()),
            verdict: Some(verdict.to_owned()),
        }
    }

    /// A working step, a completed Nanny with her report, and a completed Antagonist review.
    pub(crate) fn scene(verdict: Option<&str>) -> Scene {
        let mut nanny = task_run("nanny", "Completed", NANNY_ROLE);
        nanny.artifacts.push(report_artifact());
        let mut review = task_run("review", "Completed", ANTAGONIST_ROLE);
        review.artifacts.extend(verdict.map(review_artifact));
        Scene {
            steps: vec![
                step("work", "engineer"),
                step("nanny", NANNY_ROLE),
                step("review", ANTAGONIST_ROLE),
            ],
            run: Run {
                id: "r1".to_owned(),
                status: "Running".to_owned(),
                frozen: false,
                task_runs: vec![task_run("work", "Running", "engineer"), nanny, review],
            },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn whitespace_lines_and_cuts_are_counted_as_the_app_counts_them() {
        assert_eq!(trim("\u{1C}\u{A0}a\u{85}\u{202F}"), "a\u{85}");
        assert_eq!(lines("a\r\nb\rc\n\r\r\n"), ["a", "b", "c", "", "", ""]);
        assert_eq!(take("ab😀", 3), "ab\u{FFFD}");
        assert_eq!(take("ab😀", 4), "ab😀");
        assert!(same_ignoring_case("VERD\u{131}CT:", "verdict:"));
        assert!(same_ignoring_case("\u{130}", "i"));
        assert!(!same_ignoring_case("ss", "\u{DF}"));
    }

    #[test]
    fn a_call_crosses_as_json() {
        // The phase is asked of a swarm and its plan; a report is looked for in the swarm alone.
        let run = r#"{"id":"r","status":"Running","frozen":false,"taskRuns":[]}"#;
        let scene = format!(r#"{{"steps":[],"run":{run}}}"#);
        assert_eq!(call("phase", &scene), Ok("\"None\"".to_owned()));
        assert_eq!(call("latestReport", run), Ok("null".to_owned()));
        assert!(call("nothing", "null").is_err());
    }
}
