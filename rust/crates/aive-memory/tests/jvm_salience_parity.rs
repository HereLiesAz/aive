//! The size curve, the sentence splitter, `Double.toString` and the salience measures against frozen answers of the Kotlin ones.

use aive_memory::consolidate::rewrite::{kt_double_to_string, memory_size_budget};
use aive_memory::consolidate::salience::{
    collapse_repeated_lines, idf, is_tool_noise, jaccard, line_template, looks_strongly_technical,
    score, shingles, terms,
};
use aive_memory::consolidate::sentences::memory_sentences;

fn dec(h: &str) -> String {
    let hex = h.strip_prefix('h').expect("a hex string starts with h");
    let bytes: Vec<u8> = (0..hex.len() / 2)
        .map(|i| u8::from_str_radix(&hex[2 * i..2 * i + 2], 16).unwrap())
        .collect();
    String::from_utf8(bytes).unwrap()
}

fn list(s: &str) -> Vec<String> {
    if s == "-" {
        Vec::new()
    } else {
        s.split(',').map(dec).collect()
    }
}

fn f(bits: &str) -> f32 {
    f32::from_bits(bits.parse::<i32>().unwrap() as u32)
}

#[test]
fn the_size_curve_and_the_salience_measures_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_salience_fixture.txt");
    let (mut saliences, mut collapses) = (0, 0);
    let (mut sentences, mut doubles, mut curves) = (0, 0, 0);
    for line in fixture.lines() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "SEN" => {
                assert_eq!(
                    memory_sentences(&dec(w[1])),
                    list(w[2]),
                    "sentences of {:?}",
                    dec(w[1])
                );
                sentences += 1;
            }
            "DBL" => {
                let value = f64::from_bits(w[1].parse::<i64>().unwrap() as u64);
                assert_eq!(
                    kt_double_to_string(value),
                    w[2],
                    "Double.toString of {value:e}"
                );
                doubles += 1;
            }
            "CUR" => {
                let pass = f64::from_bits(w[2].parse::<i64>().unwrap() as u64);
                assert_eq!(
                    memory_size_budget(w[1].parse().unwrap(), pass),
                    w[3].parse::<i32>().unwrap(),
                    "budget of {} at {pass}",
                    w[1]
                );
                curves += 1;
            }
            "SAL" => {
                let text = dec(w[1]);
                let kind = (w[2] != "N").then_some(w[2]);
                let prompt = list(w[3]);
                let (dup, position): (usize, f32) = (w[4].parse().unwrap(), f(w[5]));
                let got = score(
                    &text,
                    kind,
                    &prompt,
                    &idf(std::slice::from_ref(&text)),
                    dup,
                    position,
                );
                assert_eq!(
                    got.score.to_bits(),
                    f(w[6]).to_bits(),
                    "score of {text:?} with prompt {prompt:?}"
                );
                assert_eq!(
                    looks_strongly_technical(&text),
                    w[7] == "1",
                    "technical {text:?}"
                );
                saliences += 1;
            }
            "COL" => {
                let text = dec(w[1]);
                let (collapsed, dropped) = collapse_repeated_lines(&text);
                assert_eq!(
                    (collapsed, dropped),
                    (dec(w[2]), w[3].parse::<usize>().unwrap()),
                    "collapse of {text:?}"
                );
                assert_eq!(is_tool_noise(&text), w[4] == "1", "tool noise {text:?}");
                let templates: Vec<String> = aive_memory::consolidate::salience::kt_lines(&text)
                    .iter()
                    .map(|l| line_template(l))
                    .collect();
                assert_eq!(templates, list(w[5]), "templates of {text:?}");
                collapses += 1;
            }
            "SHG" => {
                let (a, b) = (dec(w[1]), dec(w[2]));
                let mine = shingles(&a);
                let mut sorted: Vec<String> = mine.iter().cloned().collect();
                sorted.sort();
                let mut want = list(w[3]);
                want.sort();
                assert_eq!(sorted, want, "shingles of {a:?}");
                assert_eq!(
                    jaccard(&mine, &shingles(&b)).to_bits(),
                    w[4].parse::<i64>().unwrap() as u64,
                    "jaccard"
                );
                assert_eq!(terms(&a), list(w[5]), "terms of {a:?}");
            }
            other => panic!("unknown fixture line {other}"),
        }
    }
    assert!(
        sentences >= 100 && saliences >= 100 && collapses >= 100 && doubles >= 150 && curves >= 300,
        "{sentences} {saliences} {collapses} {doubles} {curves}"
    );
}
