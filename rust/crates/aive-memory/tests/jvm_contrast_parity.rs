//! The contrast tokenizer and `between` against frozen answers of the Kotlin ones. The fixture's `BTW` lines go on past the slots with
//! the terms of the removed bridge step; they are not read.

use aive_memory::consolidate::contrast::{between, tokens};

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

fn slots(words: &mut std::slice::Iter<&str>, count: usize) -> Vec<(Vec<String>, Vec<String>)> {
    (0..count)
        .map(|_| {
            let l = list(words.next().unwrap());
            let r = list(words.next().unwrap());
            (l, r)
        })
        .collect()
}

#[test]
fn the_tokens_and_the_contrasts_match_the_kotlin_transcription() {
    let fixture = include_str!("data/jvm_memory_contrast_fixture.txt");
    let (mut toks, mut pairs, mut contrasted) = (0, 0, 0);
    for line in fixture.lines() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "TOK" => {
                let text = dec(w[1]);
                let got = tokens(&text);
                assert_eq!(
                    got.len(),
                    w[2].parse::<usize>().unwrap(),
                    "token count of {text:?}"
                );
                for (token, field) in got.iter().zip(&w[3..]) {
                    let p: Vec<&str> = field.split(',').collect();
                    assert_eq!(
                        (token.raw.as_str(), token.norm.as_str()),
                        (dec(p[0]).as_str(), dec(p[1]).as_str()),
                        "tokens of {text:?}"
                    );
                    let flags: Vec<bool> = p[2].chars().map(|c| c == '1').collect();
                    assert_eq!(
                        vec![token.content, token.filler, token.negation],
                        flags,
                        "flags of {:?} in {text:?}",
                        token.raw
                    );
                }
                toks += 1;
            }
            "BTW" => {
                let (a, b) = (dec(w[1]), dec(w[2]));
                let got = between(&a, &b, None);
                let mut rest = w[3..].iter();
                let present = *rest.next().unwrap() == "1";
                assert_eq!(got.is_some(), present, "contrast of {a:?} and {b:?}");
                if let Some(c) = got {
                    contrasted += 1;
                    let mut next = || dec(rest.next().unwrap());
                    assert_eq!(
                        (
                            c.frame_key.clone(),
                            c.frame_text.clone(),
                            c.subject.clone(),
                            c.left_filler.clone(),
                            c.right_filler.clone()
                        ),
                        (next(), next(), next(), next(), next()),
                        "{a:?} / {b:?}"
                    );
                    assert_eq!(
                        (c.left_filler_text.clone(), c.right_filler_text.clone()),
                        (next(), next())
                    );
                    let n: usize = rest.next().unwrap().parse().unwrap();
                    assert_eq!(c.slots.len(), n);
                    for (slot, (l, r)) in c.slots.iter().zip(slots(&mut rest, n)) {
                        assert_eq!((&slot.left, &slot.right), (&l, &r));
                    }
                }
                pairs += 1;
            }
            other => panic!("unknown fixture line {other}"),
        }
    }
    // The whole fixture: Kotlin found a contrast in 95 of the 700 pairs.
    assert_eq!((toks, pairs, contrasted), (250, 700, 95));
}
