//! The sentences that could say what two sentences say, built from the words of both.
//!
//! Each sentence is read as who or what it is about, what that does, and the rest of it ([`Parts`]). The graphs tell whether the two are
//! about one thing and whether they say one act ([`super::names`]); what is one is said once, and everything else of both stands. The
//! vectors then choose between the ways that leaves ([`super::consolidation`]). No word is added.

use super::contrast::turns;
use super::kt::len16;
use super::language::PosTagger;
use super::names::Names;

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

fn opens(word: &Word) -> bool {
    matches!(word.tag.as_str(), "DT" | "PRP$")
}

/// The name a subject is, in lower case, or none when it is more than a name ("the change to the build").
fn name_of(subject: &[Word]) -> Option<String> {
    let name: Vec<&Word> = subject.iter().skip_while(|w| opens(w)).collect();
    let named = name
        .iter()
        .all(|w| w.tag.starts_with("NN") || w.tag.starts_with("JJ") || w.tag == "CD");
    (named && !name.is_empty()).then(|| {
        let words: Vec<String> = name.iter().map(|w| bare(&w.text).to_lowercase()).collect();
        words.join(" ")
    })
}

/// What an act is, in lower case: its last verb, with the particle after it. "keeps going down" is "going down".
fn act_of(verb: &[Word]) -> Option<String> {
    let at = verb.iter().rposition(|w| w.tag.starts_with("VB"))?;
    let words: Vec<String> = verb[at..]
        .iter()
        .filter(|w| w.tag.starts_with("VB") || w.tag == "RP")
        .map(|w| bare(&w.text).to_lowercase())
        .collect();
    Some(words.join(" "))
}

/// The subject of both sentences when they are about one thing, with what each calls it: "the server" and "our backend" are "the
/// backend server".
fn one_thing(a: &[Word], b: &[Word], names: &Names<'_>) -> Option<Vec<Word>> {
    let (name_a, name_b) = (name_of(a)?, name_of(b)?);
    if !names.same_thing(&name_a, &name_b) {
        return None;
    }
    let (mut a, mut b) = (a.to_vec(), b.to_vec());
    lower_first(&mut a);
    lower_first(&mut b);
    let at = a.iter().take_while(|w| opens(w)).count();
    let own = b.into_iter().skip_while(opens).filter(|w| {
        !a.iter()
            .any(|n| bare(&n.text).eq_ignore_ascii_case(bare(&w.text)))
    });
    let own: Vec<Word> = own.collect();
    a.splice(at..at, own);
    Some(a)
}

/// Whether a sentence of `a` and a sentence of `b` say one act of one thing.
pub fn say_the_same(a: &[String], b: &[String], tagger: &dyn PosTagger, names: &Names<'_>) -> bool {
    let read =
        |of: &[String]| -> Vec<Parts> { of.iter().filter_map(|s| parts(s, tagger)).collect() };
    let (a, b) = (read(a), read(b));
    a.iter().any(|x| {
        b.iter()
            .any(|y| one_act(x, y, names) && one_thing(&x.subject, &y.subject, names).is_some())
    })
}

/// Whether both say one act in one way, so that either's verb says it for both: "might crash", "rarely crashes", "crashed" and "does not
/// crash" each say something that "crashes" does not.
fn one_act(a: &Parts, b: &Parts, names: &Names<'_>) -> bool {
    let way = |p: &Parts| -> Vec<String> {
        let mut words: Vec<String> = p
            .verb
            .iter()
            .filter(|w| matches!(w.tag.as_str(), "MD" | "TO" | "RB" | "VBD"))
            .map(|w| match w.tag.as_str() {
                "VBD" => "VBD".to_string(),
                _ => bare(&w.text).to_lowercase(),
            })
            .collect();
        words.sort();
        words
    };
    match (act_of(&a.verb), act_of(&b.verb)) {
        (Some(x), Some(y)) => way(a) == way(b) && names.same_act(&x, &y),
        _ => false,
    }
}

/// The ways of saying `a` and `b` in one sentence, each shorter than the two. Empty when either cannot be read, or when they are neither
/// about one thing nor of one act.
pub fn candidates(a: &str, b: &str, tagger: &dyn PosTagger, names: &Names<'_>) -> Vec<String> {
    let (Some(first), Some(second)) = (parts(a, tagger), parts(b, tagger)) else {
        return Vec::new();
    };
    let one_act = one_act(&first, &second, names);
    let mut out: Vec<String> = Vec::new();
    for (x, y) in [(&first, &second), (&second, &first)] {
        let thing = one_thing(&x.subject, &y.subject, names);
        let mut other = y.subject.clone();
        lower_first(&mut other);
        let rest = |p: &Parts| p.rest.iter().flatten().cloned().collect::<Vec<Word>>();
        let after = match (&thing, one_act) {
            (Some(_), true) => rest(y),
            (Some(_), false) => [y.verb.clone(), rest(y)].concat(),
            // Another thing of which the same is said: "the phone app crashes on launch, the server every night".
            (None, true) if !y.rest.is_empty() => [other, rest(y)].concat(),
            (None, _) => continue,
        };
        let mut said = [
            thing.unwrap_or_else(|| x.subject.clone()),
            x.verb.clone(),
            rest(x),
        ]
        .concat();
        if let (Some(last), false) = (said.last_mut(), after.is_empty()) {
            if !last.text.ends_with([',', ';', ':']) {
                last.text.push(',');
            }
        }
        said.extend(after);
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
        if len16(&one) < len16(a) + len16(b) && !out.contains(&one) {
            out.push(one);
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::super::names::tests as names;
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
                        "not" | "rarely" => "RB",
                        "might" => "MD",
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

    fn said(a: &str, b: &str, graph: &[&[&str]]) -> Vec<String> {
        let bank = names::graph(graph);
        candidates(a, b, &Tags, &Names::of(&bank, &names::Dictionary))
    }

    #[test]
    fn one_act_of_one_thing_is_said_once_with_all_else_both_say() {
        assert_eq!(
            said(CRASHES, GOES_DOWN, names::SERVER_IS_BACKEND),
            [
                "The backend server crashes every night around midnight, once the late backup job starts.",
                "Our server backend keeps going down once the late backup job starts, every night around midnight.",
            ]
        );
    }

    #[test]
    fn things_the_graph_does_not_connect_are_never_made_one() {
        assert_eq!(
            said(CRASHES, GOES_DOWN, &[])[0],
            "The server crashes every night around midnight, our backend once the late backup job starts."
        );
    }

    #[test]
    fn two_memories_say_the_same_when_a_sentence_of_each_does() {
        let same = |graph: &[&[&str]]| {
            let bank = names::graph(graph);
            let a = ["The rack was moved.".to_string(), CRASHES.to_string()];
            say_the_same(
                &a,
                &[GOES_DOWN.to_string()],
                &Tags,
                &Names::of(&bank, &names::Dictionary),
            )
        };
        assert!(same(names::SERVER_IS_BACKEND));
        assert!(!same(&[]));
    }

    #[test]
    fn a_verb_that_says_more_is_never_dropped() {
        for more in ["might", "rarely"] {
            let b = format!("Our backend {more} crashes on launch.");
            for one in said(CRASHES, &b, names::SERVER_IS_BACKEND) {
                assert!(one.contains(more), "{one}");
            }
        }
    }

    #[test]
    fn two_acts_of_one_thing_both_stand() {
        assert_eq!(
            said(
                "The server crashes every night.",
                "The server was moved to a new rack.",
                &[]
            )[0],
            "The server crashes every night, was moved to a new rack."
        );
    }

    #[test]
    fn what_is_neither_one_thing_nor_one_act_is_not_written() {
        assert!(said(CRASHES, "The rack was moved to a new room.", &[]).is_empty());
        assert!(said("Port 8080", GOES_DOWN, &[]).is_empty());
    }
}
