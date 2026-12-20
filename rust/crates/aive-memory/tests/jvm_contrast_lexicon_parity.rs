//! The WordNet contrast lexicon (`MemoryContrastLexicon`) and the contrast detector that reads it, against the real Kotlin jar driven from Java
//! (`scripts/gen-jvm-memory-contrast-lexicon-fixture.java`), both reading the repository's own WordNet resource: 1,500 synonym pairs, 2,500 word-list pairs
//! (`sameWords`, `siblings`), 3,000 pairs of statements through `between` and `contrasts` and 600 triples through `anyContrast`, each with WordNet loaded.
//! Then break-tests: the same pairs without the lexicon must differ somewhere (the lexicon changes answers), and a sibling needs a common hypernym.

use aive_memory::consolidate::contrast::{any_contrast, between, contrasts, ContrastLexicon};
use aive_memory::consolidate::wordnet::{PackedWordNet, WordNetContrast};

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

fn list(h: &str) -> Vec<String> {
    if h == "-" {
        Vec::new()
    } else {
        h.split(',').map(dec).collect()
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

fn fields(c: &aive_memory::consolidate::contrast::Contrast) -> Vec<String> {
    vec![
        c.frame_key.clone(),
        c.frame_text.clone(),
        c.subject.clone(),
        c.left_filler.clone(),
        c.right_filler.clone(),
        c.left_filler_text.clone(),
        c.right_filler_text.clone(),
    ]
}

#[test]
fn the_contrast_lexicon_matches_the_kotlin_jar() {
    let wn = load();
    let lex = WordNetContrast::new(&wn);
    let fixture = include_str!("data/jvm_memory_contrast_lexicon_fixture.txt");
    let (mut y, mut s, mut b, mut a, mut sibling_hits, mut found) = (0, 0, 0, 0, 0, 0);
    let (mut lexicon_changed_between, mut lexicon_changed_siblings) = (0, 0);
    for line in fixture.lines() {
        let w: Vec<&str> = line.split(' ').collect();
        match w[0] {
            "Y" => {
                let (x, z) = (dec(w[1]), dec(w[2]));
                assert_eq!(lex.synonyms(&x, &z), w[4] == "1", "synonyms({x:?}, {z:?})");
                y += 1;
            }
            "S" => {
                let (l, r) = (list(w[1]), list(w[2]));
                assert_eq!(
                    lex.same_words(&l, &r),
                    w[4] == "1",
                    "sameWords({l:?}, {r:?})"
                );
                assert_eq!(lex.siblings(&l, &r), w[5] == "1", "siblings({l:?}, {r:?})");
                if w[5] == "1" {
                    sibling_hits += 1;
                }
                s += 1;
            }
            "B" => {
                let (l, r) = (dec(w[1]), dec(w[2]));
                let got = between(&l, &r, Some(&lex));
                if w[4] == "N" {
                    assert!(got.is_none(), "between({l:?}, {r:?}) is none");
                } else {
                    let want: Vec<String> = w[4..11].iter().map(|f| dec(f)).collect();
                    assert_eq!(
                        fields(&got.expect("a contrast")),
                        want,
                        "between({l:?}, {r:?})"
                    );
                    found += 1;
                }
                assert_eq!(
                    contrasts(&l, &r, Some(&lex)),
                    w[w.len() - 1] == "1",
                    "contrasts({l:?}, {r:?})"
                );
                // The break-test: the lexicon is not decoration; without it some answers differ.
                if between(&l, &r, None).map(|c| fields(&c))
                    != between(&l, &r, Some(&lex)).map(|c| fields(&c))
                {
                    lexicon_changed_between += 1;
                }
                b += 1;
            }
            "A" => {
                let texts = [dec(w[1]), dec(w[2]), dec(w[3])];
                let refs: Vec<&str> = texts.iter().map(String::as_str).collect();
                assert_eq!(
                    any_contrast(&refs, Some(&lex)),
                    w[5] == "1",
                    "anyContrast({texts:?})"
                );
                a += 1;
            }
            other => panic!("unknown fixture line {other}"),
        }
        if w[0] == "S" {
            let (l, r) = (list(w[1]), list(w[2]));
            if lex.siblings(&l, &r) && !lex.same_words(&l, &r) {
                lexicon_changed_siblings += 1;
            }
        }
    }
    assert_eq!((y, s, b, a), (1500, 2500, 3000, 600));
    assert!(
        sibling_hits > 400 && found > 900,
        "the fixture holds both answers"
    );
    assert!(
        lexicon_changed_between > 100,
        "WordNet changed {lexicon_changed_between} of the contrasts"
    );
    assert!(lexicon_changed_siblings > 400);
}

#[test]
fn a_word_is_its_own_synonym_and_sibling_pairs_need_distinct_concepts() {
    let wn = load();
    let lex = WordNetContrast::new(&wn);
    assert!(lex.synonyms("database", "database"));
    assert!(!lex.synonyms("database", "banana"));
    assert!(!lex.siblings(&["dog".to_string()], &["dog".to_string()]));
    assert!(!lex.same_words(&["dog".to_string()], &[]));
    assert!(lex.same_words(&[], &[]));
}
