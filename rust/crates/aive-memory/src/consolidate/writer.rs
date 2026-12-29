//! The sentences that could say what two sentences say, built from the words of both.
//!
//! Each sentence is read as who or what it is about, what that does, and the rest of it phrase by phrase ([`Parts`]). The ways of putting
//! those of both together are written out ([`candidates`]); the vectors then choose ([`super::consolidation`]): the one that is closest in
//! meaning to both. Nothing here decides which is right, and no word is added.

use super::contrast::turns;
use super::kt::len16;
use super::language::PosTagger;

/// Phrases of one sentence that are tried with and without: every one more doubles the sentences written out.
const MOST_PHRASES: usize = 3;

#[derive(Debug, Clone, PartialEq)]
struct Word {
    text: String,
    tag: String,
}

/// A sentence in its parts.
#[derive(Debug, Clone, PartialEq)]
struct Parts {
    subject: Vec<Word>,
    verb: Vec<Word>,
    rest: Vec<Vec<Word>>,
}

fn bare(word: &str) -> &str {
    word.trim_matches(|c: char| ".,;:!?\"()“”".contains(c))
}

fn words(sentence: &str, tagger: &dyn PosTagger) -> Vec<Word> {
    let texts: Vec<&str> = sentence.split_whitespace().collect();
    let plain: Vec<String> = texts.iter().map(|t| bare(t).to_string()).collect();
    texts
        .iter()
        .zip(tagger.tag(&plain))
        .map(|(text, tag)| Word {
            text: (*text).to_string(),
            tag,
        })
        .collect()
}

/// `sentence` in its parts, or none when it does not say that something does something.
fn parts(sentence: &str, tagger: &dyn PosTagger) -> Option<Parts> {
    let mut words = words(sentence.trim_end_matches(['.', '!']), tagger);
    // What comes before the subject ("At night, the server …") is one more phrase.
    let mut rest: Vec<Vec<Word>> = Vec::new();
    if matches!(words.first()?.tag.as_str(), "IN" | "WRB" | "TO") {
        let comma = words.iter().position(|w| w.text.ends_with(','))?;
        let mut lead: Vec<Word> = words.drain(..=comma).collect();
        if let Some(last) = lead.last_mut() {
            last.text.pop();
        }
        lower_first(&mut lead);
        rest.push(lead);
    }
    let acts = |w: &Word| w.tag.starts_with("VB") || w.tag == "MD";
    let verb_at = words.iter().position(acts).filter(|at| *at > 0)?;
    let after = words.split_off(verb_at);
    let mut end = 0;
    while end < after.len() {
        let w = &after[end];
        let to_do = w.tag == "TO" && after.get(end + 1).is_some_and(|n| n.tag == "VB");
        if !(acts(w)
            || to_do
            || matches!(w.tag.as_str(), "RB" | "RP")
            || turns(&w.text.to_lowercase()))
        {
            break;
        }
        end += 1;
        if after[end - 1].text.ends_with([',', ';', ':']) {
            break;
        }
    }
    let mut lead = std::mem::take(&mut rest);
    let mut phrases: Vec<Vec<Word>> = Vec::new();
    for word in &after[end..] {
        let opens = matches!(word.tag.as_str(), "IN" | "WRB" | "TO" | "CC" | "WDT" | "WP");
        let parted = phrases
            .last()
            .and_then(|p| p.last())
            .is_none_or(|w| w.text.ends_with([',', ';', ':']));
        if opens || parted {
            phrases.push(Vec::new());
        }
        if let Some(phrase) = phrases.last_mut() {
            phrase.push(word.clone());
        }
    }
    // The first phrases are the ones tried apart; whatever follows stays with the last of them.
    while phrases.len() > MOST_PHRASES {
        if let Some(last) = phrases.pop() {
            if let Some(before) = phrases.last_mut() {
                before.extend(last);
            }
        }
    }
    phrases.append(&mut lead);
    Some(Parts {
        subject: words,
        verb: after[..end].to_vec(),
        rest: phrases,
    })
}

/// The first word of a sentence, as it is written inside another.
fn lower_first(words: &mut [Word]) {
    if let Some(first) = words.first_mut() {
        if !first.tag.starts_with("NNP") && first.text != "I" && !first.text.starts_with("I'") {
            let second_is_lower = first.text.chars().nth(1).is_none_or(char::is_lowercase);
            if second_is_lower {
                first.text = first.text.to_lowercase();
            }
        }
    }
}

/// `a` and `b` as one thing: "the server" and "our backend" are "the backend server". None for a pronoun, or for more than a name.
fn one_thing(a: &[Word], b: &[Word]) -> Option<Vec<Word>> {
    let opens = |w: &Word| matches!(w.tag.as_str(), "DT" | "PRP$" | "CD");
    let names = |w: &Word| w.tag.starts_with("NN") || w.tag.starts_with("JJ");
    let split = |of: &[Word]| {
        let at = of.iter().position(|w| !opens(w)).unwrap_or(of.len());
        let (open, name) = of.split_at(at);
        (!name.is_empty() && name.iter().all(names)).then(|| (open.to_vec(), name.to_vec()))
    };
    let (mut a, mut b) = (a.to_vec(), b.to_vec());
    lower_first(&mut a);
    lower_first(&mut b);
    let ((mut open, name), (of_b, mut own)) = (split(&a)?, split(&b)?);
    own.retain(|w| !name.iter().any(|n| n.text.eq_ignore_ascii_case(&w.text)));
    if own.is_empty() {
        return None;
    }
    if open.is_empty() {
        open = of_b;
    }
    open.extend(own);
    open.extend(name);
    Some(open)
}

/// What no sentence may leave out: a number, a name written in code, a word that turns the sentence round.
fn must_stand(word: &str) -> bool {
    word.contains(|c: char| c.is_ascii_digit() || c == '_' || c == '/')
        || turns(&word.to_lowercase())
}

/// Every way of saying `a` and `b` in one sentence out of their parts, shorter than the two, each once. Empty when either cannot be read.
pub fn candidates(a: &str, b: &str, tagger: &dyn PosTagger) -> Vec<String> {
    let (Some(first), Some(second)) = (parts(a, tagger), parts(b, tagger)) else {
        return Vec::new();
    };
    let kept: Vec<&str> = a
        .split_whitespace()
        .chain(b.split_whitespace())
        .map(bare)
        .filter(|w| must_stand(w))
        .collect();
    let mut out: Vec<String> = Vec::new();
    for (x, y) in [(&first, &second), (&second, &first)] {
        let mut subjects = vec![x.subject.clone()];
        subjects.extend(one_thing(&x.subject, &y.subject));
        for subject in &subjects {
            for left_out in 0..1usize << y.rest.len() {
                let more: Vec<&Vec<Word>> = y
                    .rest
                    .iter()
                    .enumerate()
                    .filter(|(i, _)| left_out & (1 << i) == 0)
                    .map(|(_, p)| p)
                    .collect();
                // The same act said once, or both acts, one after the other. A verb keeps the words it was said with.
                for verbs in [vec![&x.verb], vec![&x.verb, &y.verb]] {
                    let mut said: Vec<Word> = subject.clone();
                    said.extend(verbs[0].iter().cloned());
                    said.extend(x.rest.iter().flatten().cloned());
                    let second_act: Vec<Word> = verbs
                        .get(1)
                        .into_iter()
                        .flat_map(|v| v.iter())
                        .chain(more.iter().flat_map(|p| p.iter()))
                        .cloned()
                        .collect();
                    if let (Some(last), false) = (said.last_mut(), second_act.is_empty()) {
                        if !last.text.ends_with([',', ';', ':']) {
                            last.text.push(',');
                        }
                    }
                    said.extend(second_act);
                    lower_first(&mut said);
                    let text: Vec<&str> = said.iter().map(|w| w.text.as_str()).collect();
                    let text = text.join(" ");
                    let mut letters = text.trim_end_matches([',', ';', ':']).chars();
                    let Some(initial) = letters.next() else {
                        continue;
                    };
                    let one = if a.starts_with(char::is_uppercase) {
                        format!("{}{}.", initial.to_uppercase(), letters.as_str())
                    } else {
                        format!("{initial}{}", letters.as_str())
                    };
                    let whole = kept
                        .iter()
                        .all(|k| one.split_whitespace().any(|w| bare(w) == *k));
                    if whole && len16(&one) < len16(a) + len16(b) && !out.contains(&one) {
                        out.push(one);
                    }
                }
            }
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Tags;

    impl PosTagger for Tags {
        fn tag(&self, words: &[String]) -> Vec<String> {
            words
                .iter()
                .map(|w| {
                    match w.to_lowercase().as_str() {
                        "the" | "a" | "every" => "DT",
                        "our" => "PRP$",
                        "crashes" | "keeps" | "starts" | "is" => "VBZ",
                        "going" => "VBG",
                        "was" => "VBD",
                        "moved" => "VBN",
                        "down" => "RP",
                        "not" => "RB",
                        "around" | "once" | "on" => "IN",
                        "to" => "TO",
                        "new" | "late" => "JJ",
                        "8080" | "9090" => "CD",
                        _ => "NN",
                    }
                    .to_string()
                })
                .collect()
        }
    }

    const CRASHES: &str = "The server crashes every night around midnight.";
    const GOES_DOWN: &str = "Our backend keeps going down once the late backup job starts.";

    #[test]
    fn sentences_that_share_no_word_can_be_said_in_one() {
        let made = candidates(CRASHES, GOES_DOWN, &Tags);
        for one in [
            "The backend server crashes every night around midnight, once the late backup job starts.",
            "The backend server crashes every night around midnight, keeps going down once the late backup job starts.",
        ] {
            assert!(made.iter().any(|m| m == one), "{one} not in {made:#?}");
        }
    }

    #[test]
    fn every_word_is_theirs_and_every_sentence_is_shorter_than_the_two() {
        let words = |t: &str| -> Vec<String> {
            t.split_whitespace()
                .map(|w| bare(w).to_lowercase())
                .collect()
        };
        let theirs = [words(CRASHES), words(GOES_DOWN)].concat();
        for one in candidates(CRASHES, GOES_DOWN, &Tags) {
            assert!(words(&one).iter().all(|w| theirs.contains(w)), "{one}");
            assert!(len16(&one) < len16(CRASHES) + len16(GOES_DOWN), "{one}");
        }
    }

    #[test]
    fn a_number_or_a_not_is_never_left_out() {
        let made = candidates("The port is 8080.", "The port is not 9090.", &Tags);
        assert!(!made.is_empty());
        for one in made {
            for word in ["8080", "not", "9090"] {
                assert!(one.contains(word), "{one}");
            }
        }
    }

    #[test]
    fn what_does_not_say_that_something_does_something_is_not_written() {
        assert!(candidates("Port 8080", GOES_DOWN, &Tags).is_empty());
    }
}
