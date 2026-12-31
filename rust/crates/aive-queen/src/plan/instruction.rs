//! What the planner is told to do with a new objective. A linked repository is named, with the limit of what a step sees
//! of it; an objective to teach or explain gets the shape of a lesson, since the minimal plan for it is one step that
//! cannot read the repository.

use std::sync::LazyLock;

use regex::Regex;
use serde::Deserialize;

use super::pattern;
use super::shape::SMALLEST_PLAN_INSTRUCTION;

static TEACHING_WORDS: LazyLock<Regex> = LazyLock::new(|| {
    pattern(r"\b(teach|taught|tutor|learn|explain|walk me through|ins and outs|show me how)")
});

/// A step is put as a situation (docs/Procedural-Ecosystem.md, section A): the planner names what is at issue and who is
/// to be asked, and writes no part for them to play.
const AT_ISSUE_INSTRUCTION: &str = concat!(
    " A step's objective says what is at issue and what is needed from the answer, and its role says who is asked.",
    " Write nothing in an objective about what the one asked is, or how well to do it.",
);

/// The linked repository: its name, and where it lives by the app's name for it.
#[derive(Deserialize)]
pub(crate) struct Repository {
    name: String,
    source: String,
}

/// The objective, and what only the app knows of it.
#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct Ask {
    objective: String,
    repository: Option<Repository>,
    /// Research left leads for the planner.
    has_tools: bool,
    /// The goal is to be taught the app.
    tutorial_goal: bool,
    /// The ids of the app's controls.
    control_ids: Vec<String>,
    /// How a step says what it works from.
    resources_instruction: String,
    /// How research leads are to be read.
    research_instruction: String,
}

/// The instruction for a new plan.
pub(crate) fn new_workflow(ask: &Ask) -> String {
    let mut out = "Create the minimal executable dependency-correct workflow DAG needed to satisfy the objective.".to_owned();
    out.push_str(SMALLEST_PLAN_INSTRUCTION);
    out.push_str(AT_ISSUE_INSTRUCTION);
    out.push_str(&ask.resources_instruction);
    if let Some(repository) = &ask.repository {
        out.push_str(" A repository is linked (");
        out.push_str(&repository.name);
        out.push_str("). A step sees only short excerpts of it, its README and docs first,");
        out.push_str(" so name the files or parts each step should read in that step's objective.");
        let source = repository.source.as_str();
        if matches!(source, "GitHub" | "GitLab" | "Local") {
            out.push_str(" For a read-only question about known repository files, choose the read-repository-files template, ");
            out.push_str(" declare the literal paths in repository_files, and leave the target input empty. Aive supplies the files. ");
            if matches!(source, "GitHub" | "GitLab") {
                out.push_str(" If exact paths are unknown, omit repository_files for that read template; Aive discovers and reads a bounded relevant sample. ");
                out.push_str(" Never invent paths or claim that the sample is exhaustive.");
            }
            out.push_str(" Do not assign repository edits merely to answer a question.");
        }
        if matches!(source, "GitHub" | "Local") {
            out.push_str(" For a file-editing objective with known exact paths, choose the prepare-files-for-repository template and ");
            out.push_str(" declare those literal paths in its repository_files resource (no globs). Aive reads and commits the files ");
            out.push_str(" itself after reviewing the proposed contents; leave the target branch input empty unless the user specifies one. ");
            out.push_str(
                " Do not request repository editing for a task that only answers a question.",
            );
        }
    }
    if TEACHING_WORDS.is_match(&ask.objective) {
        out.push_str(" The objective is to teach: plan a survey of the material, a curriculum ordered by prerequisites, then one step per major part");
        out.push_str(" that explains it with examples (size the plan to the material). Each step's result is text the user reads, so require no approval unless a step changes something.");
        out.push_str(" The user is never tested: the only thing ever asked of them is qualitative, like \"With me so far?\", and that is asked outside the plan.");
        out.push_str(" Plan no quiz, no question about what the user knows, no verification of understanding and no step that judges whether the user did a task or answered,");
        out.push_str(" because no step can see the user and a reviewer asked to judge that can only reject it, which fails the swarm.");
        if ask.tutorial_goal {
            // The tutorial hive is both the lesson and its writer: each lesson creature hands in the overlay itself.
            out.push_str(" Each step that teaches one control of the app must END its output with exactly one JSON line, a lesson payload, and nothing after it:");
            out.push_str(" {\"target\":\"<a registered control id>\",\"sentence\":\"<one short instruction>\",\"expect\":{\"type\":\"tapped\",\"target\":\"<the same id>\"},");
            out.push_str("\"explain\":\"<a few sentences>\",\"ifMissed\":\"<a hint>\",\"checkIn\":\"<one short question ending in ?>\",\"anotherWay\":\"<the same, said another way>\",");
            out.push_str("\"smaller\":[\"<tiny move one>\",\"<tiny move two>\"]}.");
            out.push_str(" The registered control ids are: ");
            let ids: Vec<&str> = ask
                .control_ids
                .iter()
                .map(String::as_str)
                .filter(|id| *id != "HIVE_CREATURES")
                .collect();
            out.push_str(&ids.join(", "));
            out.push_str(". Use only those.");
            out.push_str(" The checkIn only asks how the user feels (for example \"With me so far?\"), never what they know. A payload that breaks the lesson rules is turned back and the step is done again.");
        }
    }
    if ask.has_tools {
        out.push_str(&ask.research_instruction);
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    const BASE: &str = "Create the minimal executable dependency-correct workflow DAG needed to satisfy the objective.";

    fn ask(objective: &str, source: Option<&str>) -> Ask {
        Ask {
            objective: objective.to_owned(),
            repository: source.map(|source| Repository {
                name: "aive".to_owned(),
                source: source.to_owned(),
            }),
            has_tools: false,
            tutorial_goal: false,
            control_ids: vec!["HIVE_CREATURES".to_owned(), "SEND".to_owned()],
            resources_instruction: " RESOURCES".to_owned(),
            research_instruction: " RESEARCH".to_owned(),
        }
    }

    #[test]
    fn no_repository_and_no_lesson_keeps_the_original_instruction() {
        assert_eq!(
            new_workflow(&ask("Fix the login bug", None)),
            format!("{BASE}{SMALLEST_PLAN_INSTRUCTION}{AT_ISSUE_INSTRUCTION} RESOURCES")
        );
    }

    #[test]
    fn a_linked_repository_is_named_with_what_a_step_sees_of_it() {
        let text = new_workflow(&ask("Fix the login bug", Some("Local")));
        assert!(text.contains("(aive)") && text.contains("short excerpts"));
        assert!(!text.contains("teach") && !text.contains("discovers and reads"));
        assert!(new_workflow(&ask("Fix it", Some("GitLab"))).contains("discovers and reads"));
    }

    #[test]
    fn an_objective_to_teach_gets_the_shape_of_a_lesson() {
        for objective in [
            "Teach me the ins and outs of this app",
            "Explain how the planner works",
            "I want to learn Kotlin",
        ] {
            let text = new_workflow(&ask(objective, Some("Local")));
            assert!(text.contains("curriculum") && text.contains("require no approval"));
            assert!(!text.contains("lesson payload"));
        }
        let mut tutorial = ask("Teach me the app", None);
        tutorial.tutorial_goal = true;
        tutorial.has_tools = true;
        let text = new_workflow(&tutorial);
        assert!(text.contains("control ids are: SEND. Use only those."));
        assert!(text.ends_with(" RESEARCH"));
        assert_eq!(
            text.matches("Prefer the smallest sufficient plan").count(),
            1
        );
    }
}
