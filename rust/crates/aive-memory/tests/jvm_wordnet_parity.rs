//! The packed WordNet (`WordNetLexicon.kt`) against the real Kotlin jar driven from Java (the Kotlin and the generator are gone; the fixture is frozen), both reading
//! the repository's own resource (`aive-wordnet-v1.txt.gz`): for 3,780 words (lemmas with every inflection suffix, mangled and capitalised ones, the
//! irregular-form exceptions, adjectives and adverbs, non-ASCII) the base forms, membership and senses under each part of speech and `partsOfSpeech`; for
//! 2,500 synsets (a quarter of them computing-domain ones) the part of speech, lemmas, hypernyms, derivations, lexicographer file and `isComputing`.

use aive_memory::consolidate::language::{Pos, WordNet, WordNetLexicon};
use aive_memory::consolidate::wordnet::PackedWordNet;
use aive_memory::recall::index::keyword_forms;

fn dec(h: &str) -> String {
    if h == "-" {
        return String::new();
    }
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn hex(s: &str) -> String {
    format!(
        "h{}",
        s.bytes().map(|b| format!("{b:02x}")).collect::<String>()
    )
}

fn hs(xs: &[String]) -> String {
    if xs.is_empty() {
        "-".into()
    } else {
        xs.iter().map(|x| hex(x)).collect::<Vec<_>>().join(",")
    }
}

fn ints(xs: &[i32]) -> String {
    if xs.is_empty() {
        "-".into()
    } else {
        xs.iter()
            .map(|x| x.to_string())
            .collect::<Vec<_>>()
            .join(",")
    }
}

fn load() -> PackedWordNet {
    let path = concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../../../shared/src/commonMain/composeResources/files/aive-wordnet-v1.txt.gz"
    );
    PackedWordNet::from_gz(&std::fs::read(path).expect("the repository's WordNet resource"))
        .expect("a WordNet that parses")
}

#[test]
fn the_packed_wordnet_matches_the_kotlin_jar() {
    let wn = load();
    let fixture = include_str!("data/jvm_memory_wordnet_fixture.txt");
    let mut lines = fixture.lines();
    let (mut words, mut synsets, mut with_forms, mut computing, mut failures) =
        (0usize, 0usize, 0usize, 0usize, Vec::new());
    while let Some(input) = lines.next() {
        let expected = lines.next().and_then(|l| l.strip_prefix("O ")).unwrap();
        let got = if let Some(w) = input.strip_prefix("I W ") {
            words += 1;
            let word = dec(w);
            let lower = word.to_lowercase();
            let parts: Vec<String> = [
                ('n', Pos::Noun),
                ('v', Pos::Verb),
                ('a', Pos::Adjective),
                ('r', Pos::Adverb),
            ]
            .iter()
            .map(|(c, p)| {
                format!(
                    "{c}B={} C={} S={}",
                    hs(&wn.base_forms(&word, *p)),
                    i32::from(wn.contains(&lower, *p)),
                    ints(&wn.senses(&lower, *p))
                )
            })
            .collect();
            let pos = wn.parts_of_speech(&word);
            if parts.iter().any(|p| !p.contains("B=-")) {
                with_forms += 1;
            }
            format!(
                "{} ; P={}",
                parts.join(" ; "),
                if pos.is_empty() { "-".into() } else { pos }
            )
        } else if let Some(s) = input.strip_prefix("I Y ") {
            synsets += 1;
            let s: i32 = s.parse().unwrap();
            let c = wn.is_computing(s);
            computing += usize::from(c);
            format!(
                "{} {} {} {} {} {}",
                if wn.pos_of(s) == Pos::Verb { 'v' } else { 'n' },
                wn.lemmas(s)
                    .iter()
                    .map(|l| hex(l))
                    .collect::<Vec<_>>()
                    .join("|"),
                ints(&wn.hypernyms(s)),
                ints(&wn.derivations(s)),
                match wn.lexname(s).as_str() {
                    "" => "-".to_string(),
                    l => hex(l),
                },
                i32::from(c)
            )
        } else {
            panic!("unknown case {input}");
        };
        if got != expected {
            failures.push(format!("{input}\n  kotlin: {expected}\n  rust:   {got}"));
        }
    }
    assert!(
        failures.is_empty(),
        "{} differ\n{}",
        failures.len(),
        failures
            .iter()
            .take(5)
            .cloned()
            .collect::<Vec<_>>()
            .join("\n")
    );
    assert!(
        words > 3_500 && synsets == 2_500 && with_forms > 1_300 && computing > 300,
        "{words} {with_forms} {computing}"
    );
    println!("{words} words ({with_forms} with base forms), {synsets} synsets ({computing} computing), all identical");
}

#[test]
fn keyword_forms_are_the_noun_then_the_verb_base_forms_of_a_single_word() {
    let wn = load();
    let forms = keyword_forms("builds", Some(&wn as &dyn WordNetLexicon));
    let mut expected = wn.base_forms("builds", Pos::Noun);
    expected.extend(wn.base_forms("builds", Pos::Verb));
    assert_eq!(forms, expected);
    assert!(forms.contains(&"build".to_string()));
    assert!(keyword_forms("build system", Some(&wn as &dyn WordNetLexicon)).is_empty());
    assert!(keyword_forms("builds", None).is_empty());
}
