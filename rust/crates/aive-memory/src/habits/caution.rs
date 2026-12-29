//! The programmatic recognizer of a `caution` (`CautionRecognizer.kt`): it reads what a model wrote while
//! handling the result of a habit's work and keeps the sentences in which the model warns about it. It
//! says what kind of statement a sentence is, never whether the warning is true, and never rewrites a
//! word. Deliberately conservative: a sentence counts only if it carries a warning cue and also refers
//! back to the thing that was done.

use super::hit;
use super::kotlin::replace_all;
use super::kotlin::KotlinStr;
use super::redact::scrub;
use std::collections::HashSet;

const MIN_SENTENCE_CHARS: usize = 12;

fn strong() -> &'static regex::Regex {
    find!(
        r"(?i)\b(unexpected(ly)?|failed|fails|failing|failure|error|errors|warning|careful|caution|assum(e|es|ed|ing)|had to|needed to|have to|workaround|flaky|broken|missing|not working|(does(n't| not)|did(n't| not)) work|unfortunately|watch out|beware|timed out|timeout|retried|reran|re-ran|stale|only works)\b"
    )
}

fn weak() -> &'static regex::Regex {
    find!(r"(?i)\b(but|however|turned out|although|except)\b")
}

/// Phrases that name a calm outcome; they are set aside so "no errors" is not an error.
fn calm() -> &'static regex::Regex {
    find!(
        r"(?i)\b(no (errors?|failures?|problems?|issues?|warnings?)|without (any )?(errors?|issues?|problems?|warnings?)|all (green|passed|tests passed)|passed|succeeded|successful(ly)?)\b"
    )
}

/// A calm word turned over ("has not passed yet", "unsuccessful"): a warning, so it is read before the calm phrases
/// are set aside.
fn negated() -> &'static regex::Regex {
    find!(
        r"(?i)\b((not|never|cannot|\w+n['\u{2019}]t)( (yet|all|been|fully|be))* (pass(ed|ing)?|succeed(ed)?|successful(ly)?|green)|(none|not all|no) (\w+ ){0,4}(passed|succeeded)|unsuccessful(ly)?)\b"
    )
}

/// Plain nouns for the thing that was done.
fn referent() -> &'static regex::Regex {
    find!(
        r"(?i)\b(build|builds|run|runs|job|jobs|deploy|deployment|workflow|test|tests|step|steps|pipeline|check|checks|merge|release|action|script|command|result|results|output)\b"
    )
}

/// `text` cut where white space follows `.`, `!` or `?`, and at every run of line feeds: the pieces between, empty ones kept.
fn split_sentences(text: &str) -> Vec<&str> {
    let mut out = Vec::new();
    let mut last = 0;
    let mut prev: Option<char> = None;
    let mut chars = text.char_indices().peekable();
    while let Some((i, c)) = chars.next() {
        let after_stop = prev.is_some_and(|p| matches!(p, '.' | '!' | '?'));
        let run: fn(char) -> bool = if after_stop && c.is_whitespace() {
            char::is_whitespace
        } else if c == '\n' {
            |c| c == '\n'
        } else {
            prev = Some(c);
            continue;
        };
        let mut end = i + c.len_utf8();
        while let Some(&(j, n)) = chars.peek() {
            if !run(n) {
                break;
            }
            end = j + n.len_utf8();
            chars.next();
        }
        out.push(&text[last..i]);
        last = end;
        prev = text[..end].chars().next_back();
    }
    out.push(&text[last..]);
    out
}

fn sentences(text: &str) -> Vec<String> {
    split_sentences(text)
        .into_iter()
        .map(|s| s.ktrim().to_string())
        .filter(|s| s.encode_utf16().count() >= MIN_SENTENCE_CHARS)
        .collect()
}

fn about(sentence: &str, cue_words: &HashSet<String>) -> bool {
    hit(referent(), sentence)
        || sentence
            .to_lowercase()
            .split(|c: char| !c.is_ascii_alphanumeric())
            .any(|w| cue_words.contains(w))
}

fn distinct(items: Vec<String>) -> Vec<String> {
    let mut seen = HashSet::new();
    items
        .into_iter()
        .filter(|s| seen.insert(s.clone()))
        .collect()
}

fn warns(sentence: &str) -> bool {
    let body = replace_all(calm(), sentence, " ");
    hit(negated(), sentence) || hit(strong(), &body) || hit(weak(), &body)
}

/// Whether `sentence` says nothing beyond a calm outcome of the work ("The build passed.").
fn only_calm(sentence: &str, cue_words: &HashSet<String>) -> bool {
    hit(calm(), sentence)
        && replace_all(calm(), sentence, " ")
            .to_lowercase()
            .split(|c: char| !c.is_alphanumeric())
            .filter(|w| !w.is_empty())
            .all(|w| {
                cue_words.contains(w)
                    || hit(referent(), w)
                    || hit(
                        full!("the|a|an|all|my|its?|this|that|and|with|then|is|are|was|were|has|have|of|in|on|for|to"),
                        w,
                    )
            })
}

/// Every caution sentence in `text`, verbatim. `cues` are the words of the
/// habit's operation (see `offers::cues_of`).
pub fn recognize(text: &str, cues: &[String]) -> Vec<String> {
    let cue_words: HashSet<String> = cues.iter().map(|c| c.to_lowercase()).collect();
    let kept: Vec<String> = sentences(text)
        .into_iter()
        .filter(|s| about(s, &cue_words) && warns(s))
        .map(|s| scrub(&s))
        .collect();
    distinct(kept)
}

/// Sentences that are about the work but that [`recognize`] did not keep, scrubbed: what a clerk could be asked
/// about. A sentence that says only a calm outcome is not one.
pub fn candidates(text: &str, cues: &[String]) -> Vec<String> {
    let cue_words: HashSet<String> = cues.iter().map(|c| c.to_lowercase()).collect();
    let kept: HashSet<String> = recognize(text, cues).into_iter().collect();
    let found: Vec<String> = sentences(text)
        .into_iter()
        .filter(|s| about(s, &cue_words) && !only_calm(s, &cue_words))
        .map(|s| scrub(&s))
        .filter(|s| !kept.contains(s))
        .collect();
    distinct(found)
}

#[cfg(test)]
mod tests_inline {
    use super::*;

    #[test]
    fn keeps_a_warning_about_the_work_and_not_a_calm_outcome() {
        let text = "The build passed with no errors. The deploy step failed unexpectedly after a retry. I like tea.";
        let kept = recognize(text, &[]);
        assert_eq!(
            kept,
            vec!["The deploy step failed unexpectedly after a retry."]
        );
        assert!(recognize("All fine. The build passed.", &[]).is_empty());
    }

    #[test]
    fn a_cue_word_makes_a_sentence_about_the_work() {
        let kept = recognize(
            "Unfortunately ci.yml needed to be rerun twice.",
            &["ci".into()],
        );
        assert_eq!(kept.len(), 1);
    }

    #[test]
    fn a_calm_word_turned_over_is_a_warning() {
        for text in [
            "The tests have not passed yet.",
            "The deploy hasn't succeeded so far.",
            "The release run was unsuccessful.",
        ] {
            assert_eq!(recognize(text, &[]), vec![text]);
        }
    }

    #[test]
    fn a_sentence_with_a_calm_word_and_something_more_is_asked_about() {
        let c = candidates("The build passed, yet the log shows odd timings.", &[]);
        assert_eq!(c, vec!["The build passed, yet the log shows odd timings."]);
    }

    #[test]
    fn candidates_are_the_sentences_recognize_set_aside() {
        let c = candidates("The release notes read oddly. The build passed.", &[]);
        assert_eq!(c, vec!["The release notes read oddly."]);
    }
}
