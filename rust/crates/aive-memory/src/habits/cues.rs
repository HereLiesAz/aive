//! Cues from a session's events (`EventCues.kt`, `EventHabitCues.kt`): the text that recalls a memory may
//! come from what happened, not only from what an agent said. One generic function reads any event's
//! serialised form: its type name split into words, then every string in it, depth first, bounded.
//! A number, flag or null is not a cue (a timestamp is not a topic).

use super::json::Jv;
use crate::bank::codec::{java_string_hash, string_hash_hex};
use crate::text::{is_blank, take16};
use std::collections::{HashSet, VecDeque};

pub const MAX_CHARS: usize = 2_000;

fn collect(element: &Jv, out: &mut Vec<String>) {
    match element {
        Jv::Obj(entries) => entries.iter().for_each(|(_, v)| collect(v, out)),
        Jv::Arr(items) => items.iter().for_each(|v| collect(v, out)),
        Jv::Str(s) if !is_blank(s) => out.push(s.clone()),
        _ => {}
    }
}

/// The type name as lower-case words (`TaskFailed` is `task failed`): a break before an upper-case letter
/// that follows a lower-case letter or a digit.
fn type_words(name: &str) -> String {
    let mut words: Vec<String> = Vec::new();
    let mut current = String::new();
    let mut prev: Option<char> = None;
    for c in name.chars() {
        if c.is_ascii_uppercase()
            && prev.is_some_and(|p| p.is_ascii_lowercase() || p.is_ascii_digit())
        {
            words.push(std::mem::take(&mut current));
        }
        current.push(c);
        prev = Some(c);
    }
    words.push(current);
    words
        .iter()
        .map(|w| w.to_lowercase())
        .collect::<Vec<_>>()
        .join(" ")
}

/// The cue text of an event of `type_name` whose serialised form is `element`. Empty when the element
/// holds no string: its type alone is not a cue.
pub fn cue_text_of(type_name: Option<&str>, element: &Jv) -> String {
    let mut leaves = Vec::new();
    collect(element, &mut leaves);
    if leaves.is_empty() {
        return String::new();
    }
    let head = type_name.map(type_words).unwrap_or_default();
    let all: Vec<String> = std::iter::once(head)
        .chain(leaves)
        .filter(|s| !is_blank(s))
        .collect();
    take16(&all.join("\n"), MAX_CHARS).to_string()
}

fn collect_said(element: &Jv, out: &mut Vec<String>) {
    match element {
        Jv::Obj(entries) => {
            for (key, value) in entries {
                if key != "type" && !key.ends_with("Id") && !key.ends_with("Ids") {
                    collect_said(value, out);
                }
            }
        }
        Jv::Arr(items) => items.iter().for_each(|v| collect_said(v, out)),
        Jv::Str(s) if !is_blank(s) => out.push(s.clone()),
        _ => {}
    }
}

/// What an event says, for filling a slot of a macro from it: its strings without the names the app made
/// (any field whose name ends in `Id` or `Ids`, and the type tag).
pub fn fill_text_of(element: &Jv) -> String {
    let mut leaves = Vec::new();
    collect_said(element, &mut leaves);
    take16(&leaves.join("\n"), MAX_CHARS).to_string()
}

fn leaf_of(element: Option<&Jv>) -> Option<String> {
    match element? {
        Jv::Str(s) => Some(s.clone()),
        Jv::Obj(_) => leaf_of(element?.get("value")),
        _ => None,
    }
}

/// The first string under a key named `name` in the event's serialised form (for example `taskDefinitionId`).
pub fn string_of(element: &Jv, name: &str) -> Option<String> {
    match element {
        Jv::Obj(entries) => leaf_of(element.get(name))
            .or_else(|| entries.iter().find_map(|(_, v)| string_of(v, name))),
        Jv::Arr(items) => items.iter().find_map(|v| string_of(v, name)),
        _ => None,
    }
}

/// The distinct lowercase content words of `text`: runs of `a-z`, digits, `_` and `-` that start with a letter and are three
/// characters or more.
pub fn words_of(text: &str) -> HashSet<String> {
    let lower = text.to_lowercase();
    let bytes = lower.as_bytes();
    let mut words = HashSet::new();
    let mut i = 0;
    while i < bytes.len() {
        if !bytes[i].is_ascii_lowercase() {
            i += 1;
            continue;
        }
        let mut j = i + 1;
        while j < bytes.len()
            && (bytes[j].is_ascii_lowercase()
                || bytes[j].is_ascii_digit()
                || bytes[j] == b'_'
                || bytes[j] == b'-')
        {
            j += 1;
        }
        if j - i >= 3 {
            words.insert(lower[i..j].to_string());
        }
        i = j;
    }
    words
}

/// The words an action's body can be recalled by: the words of its string arguments. Empty when the call
/// has no string argument: it has nothing to be cued by.
pub fn cue_words_of_args(args: &Jv) -> HashSet<String> {
    let mut leaves = Vec::new();
    collect(args, &mut leaves);
    words_of(&leaves.join(" "))
}

/// True when every cue word of an action is in `event_text`: the event says what the call was about.
pub fn matches(event_text: &str, cue_words: &HashSet<String>) -> bool {
    !cue_words.is_empty() && words_of(event_text).is_superset(cue_words)
}

pub const TASK_KEY: &str = "taskDefinitionId";
/// The id prefix of every task a habit adds to a run.
pub const HABIT_TASK_PREFIX: &str = "habit-";
/// How many events are remembered as read.
const MAX_SEEN: usize = 1_000;

/// The keys met lately, so that one thing is read once: when full it forgets the oldest, never all of them.
#[derive(Debug, Clone, Default)]
pub struct Recent {
    set: HashSet<String>,
    order: VecDeque<String>,
}

impl Recent {
    /// Whether `key` is new here; it is remembered, with at most `max` others.
    pub fn first_time(&mut self, key: String, max: usize) -> bool {
        if !self.set.insert(key.clone()) {
            return false;
        }
        self.order.push_back(key);
        while self.order.len() > max {
            if let Some(old) = self.order.pop_front() {
                self.set.remove(&old);
            }
        }
        true
    }
}

/// `text` as a part of a task id: letters, digits, `.` and `_` stay and the rest becomes `-`.
pub fn safe_id_part(text: &str) -> String {
    text.chars()
        .map(|c| {
            if c.is_alphanumeric() || c == '.' || c == '_' {
                c
            } else {
                '-'
            }
        })
        .collect()
}

/// A habit reference as it can appear in a task id: its name made safe, and for a sequence (many long
/// names) a short hash of them.
pub fn ref_tag(reference: &str) -> String {
    if reference.starts_with(super::sequences::REF_PREFIX) {
        format!("seq-{}", string_hash_hex(reference))
    } else {
        safe_id_part(reference.strip_prefix("proc:").unwrap_or(reference))
    }
}

/// A habit an event recalled or an agent chose, to be added after the task it is about once that task is finished.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitChoice {
    pub run_id: String,
    pub task_id: String,
    pub role_id: String,
    pub reference: String,
}

/// A habit an event recalled that has no run to be added to: `source` says what recalled it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct HabitLaunch {
    pub run_id: String,
    pub source: String,
    pub reference: String,
    pub at_epoch_millis: i64,
}

/// The state of the engine as a second reader of the cue cloud: once per event and habit, nothing
/// recalled is dropped from the queues, and a task a habit itself added is never a source of cues. It never changes a run and never fails an append.
#[derive(Debug, Default)]
pub struct EventHabitCues {
    queued: Vec<HabitChoice>,
    launches: Vec<HabitLaunch>,
    seen: Recent,
}

impl EventHabitCues {
    pub fn new() -> Self {
        Self::default()
    }

    /// Whether an event about `task_id` is skipped before the cue sink is asked: a macro's own events do
    /// not call another macro up.
    pub fn is_habit_task(task_id: Option<&str>) -> bool {
        task_id.is_some_and(|t| !t.is_empty() && t.starts_with(HABIT_TASK_PREFIX))
    }

    fn first_time(&mut self, key: String) -> bool {
        self.seen.first_time(key, MAX_SEEN)
    }

    /// An event of `event_type` in run `run_id` (about `task_id`, or none) at `occurred_at` recalled `refs`.
    /// An event that names no task has nothing to follow, so each habit becomes a launch.
    pub fn on_event(
        &mut self,
        event_type: &str,
        run_id: &str,
        task_id: Option<&str>,
        occurred_at: i64,
        refs: &[String],
    ) {
        let task_id = task_id.filter(|t| !is_blank(t));
        if Self::is_habit_task(task_id) || refs.is_empty() {
            return;
        }
        let identity = format!(
            "{event_type}:{run_id}:{}:{occurred_at}",
            task_id.unwrap_or("")
        );
        let mut distinct: Vec<&String> = Vec::new();
        for r in refs {
            if !distinct.contains(&r) {
                distinct.push(r);
            }
        }
        for reference in distinct {
            if !self.first_time(format!("{identity}|{reference}")) {
                continue;
            }
            match task_id {
                None => self.launches.push(HabitLaunch {
                    run_id: run_id.into(),
                    source: format!("event:{event_type}"),
                    reference: reference.clone(),
                    at_epoch_millis: occurred_at,
                }),
                Some(task) => self.queued.push(HabitChoice {
                    run_id: run_id.into(),
                    task_id: task.into(),
                    role_id: format!("event:{event_type}"),
                    reference: reference.clone(),
                }),
            }
        }
    }

    /// A message the keeper sent to an agent of `run_id`, read as a cue; it names no task, so a habit it
    /// recalls is a launch (source `keeper`). Once per message and habit.
    pub fn on_keeper_message(
        &mut self,
        run_id: &str,
        text: &str,
        at_epoch_millis: i64,
        refs: &[String],
    ) {
        if is_blank(text) || refs.is_empty() {
            return;
        }
        let identity = format!(
            "keeper:{run_id}:{}:{at_epoch_millis}",
            java_string_hash(text)
        );
        let mut distinct: Vec<&String> = Vec::new();
        for r in refs {
            if !distinct.contains(&r) {
                distinct.push(r);
            }
        }
        for reference in distinct {
            if self.first_time(format!("{identity}|{reference}")) {
                self.launches.push(HabitLaunch {
                    run_id: run_id.into(),
                    source: "keeper".into(),
                    reference: reference.clone(),
                    at_epoch_millis,
                });
            }
        }
    }

    /// Turns a choice that has nothing to follow (its run finished) into a launch of its own.
    pub fn launch_instead(&mut self, choice: &HabitChoice, at_epoch_millis: i64) {
        self.launches.push(HabitLaunch {
            run_id: choice.run_id.clone(),
            source: choice.role_id.clone(),
            reference: choice.reference.clone(),
            at_epoch_millis,
        });
    }

    /// Puts back a launch that must wait for the run on screen to finish.
    pub fn requeue_launch(&mut self, launch: HabitLaunch) {
        self.launches.push(launch);
    }

    /// Puts back a choice whose task has not finished yet; kept until then.
    pub fn requeue(&mut self, choice: HabitChoice) {
        self.queued.push(choice);
    }

    /// The launches events made that nobody has acted on yet; each is returned once.
    pub fn take_launches(&mut self) -> Vec<HabitLaunch> {
        std::mem::take(&mut self.launches)
    }

    /// The choices events made that nobody has acted on yet; each is returned once.
    pub fn take(&mut self) -> Vec<HabitChoice> {
        std::mem::take(&mut self.queued)
    }
}

/// How long a launch waits for the run on screen to finish before it is dropped.
pub const MAX_LAUNCH_WAIT_MILLIS: i64 = 60 * 60_000;

#[cfg(test)]
mod tests {
    use super::*;

    fn obj(text: &str) -> Jv {
        Jv::parse(text).unwrap()
    }

    #[test]
    fn an_event_cues_by_its_type_words_and_every_string_and_nothing_else() {
        let e = obj(
            r#"{"type":"x","taskDefinitionId":"build","at":5,"reason":"Flaky Test failed","nested":[{"m":" "},"second"]}"#,
        );
        assert_eq!(
            cue_text_of(Some("TaskFailed"), &e),
            "task failed\nx\nbuild\nFlaky Test failed\nsecond"
        );
        assert_eq!(
            cue_text_of(Some("TaskFailed"), &obj(r#"{"at":5,"ok":true,"n":null}"#)),
            ""
        );
        assert_eq!(fill_text_of(&e), "Flaky Test failed\nsecond");
        assert_eq!(string_of(&e, TASK_KEY).as_deref(), Some("build"));
        assert_eq!(
            string_of(
                &obj(r#"{"a":{"taskDefinitionId":{"value":"t1"}}}"#),
                TASK_KEY
            )
            .as_deref(),
            Some("t1")
        );
    }

    #[test]
    fn cue_words_need_every_word_in_the_event() {
        let words = cue_words_of_args(&obj(r#"{"query":"flaky test","limit":5}"#));
        assert_eq!(words.len(), 2);
        assert!(matches("The Flaky TEST again", &words));
        assert!(!matches("a flaky thing", &words));
        assert!(!matches("anything", &HashSet::new()));
    }

    #[test]
    fn a_choice_is_made_once_per_event_and_habit_and_none_is_dropped() {
        let mut cues = EventHabitCues::new();
        let refs = vec![
            "proc:a@1".to_string(),
            "proc:a@1".to_string(),
            "proc:b@1".to_string(),
        ];
        cues.on_event("TaskFailed", "r", Some("build"), 5, &refs);
        cues.on_event("TaskFailed", "r", Some("build"), 5, &refs);
        cues.on_event("TaskFailed", "r", Some("habit-x"), 6, &refs);
        cues.on_event("RunFinished", "r", None, 7, &refs);
        assert_eq!(cues.take().len(), 2);
        assert_eq!(cues.take_launches().len(), 2);
        assert!(cues.take().is_empty());
        for n in 0..40 {
            cues.on_event("E", "r", None, n, &["proc:z@1".to_string()]);
        }
        assert_eq!(cues.take_launches().len(), 40);
        // Every habit one event recalls is kept, and so is a choice put back while many wait.
        let many: Vec<String> = (0..7).map(|n| format!("proc:m{n}@1")).collect();
        cues.on_event("E", "r", Some("build"), 99, &many);
        let waiting = cues.take();
        assert_eq!(waiting.len(), 7);
        for n in 0..30 {
            for c in &waiting {
                let mut c = c.clone();
                c.task_id = format!("t{n}");
                cues.requeue(c);
            }
        }
        assert_eq!(cues.take().len(), 210);
    }

    #[test]
    fn a_full_memory_forgets_the_oldest_key_and_not_the_rest() {
        let mut recent = Recent::default();
        for k in ["a", "b", "c"] {
            assert!(recent.first_time(k.into(), 2));
        }
        assert!(!recent.first_time("c".into(), 2));
        assert!(!recent.first_time("b".into(), 2));
        assert!(recent.first_time("a".into(), 2));
    }

    #[test]
    fn tags_are_safe_in_a_task_id() {
        assert_eq!(
            ref_tag("proc:service:mcp-action:sha256:ab@1"),
            "service-mcp-action-sha256-ab-1"
        );
        assert!(ref_tag("seq:a>b").starts_with("seq-"));
    }
}
