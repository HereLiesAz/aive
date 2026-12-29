//! The part-of-speech tagger the tag clerks read with: a greedy averaged perceptron (Penn Treebank tags) trained by
//! `tools/memory_lexicon/train_pos_tagger.py` on Universal Dependencies English-EWT with WordNet part-of-speech features, loaded from
//! `shared/src/commonMain/composeResources/files/aive-pos-tagger-v1.txt.gz`.
//!
//! [`features`] must build exactly the strings the training script's `features()` builds; `tools/memory_lexicon/pos_tagger_golden.tsv` pins
//! the two together. Code tokens arrive masked as [`CODE_TOKEN`], which the model was trained to read as names.

use std::collections::HashMap;
use std::io::Read;
use std::sync::Arc;

use super::language::{PosTagger, WordNet, CODE_TOKEN};

const START: [&str; 2] = ["-START-", "-START2-"];
const END: [&str; 2] = ["-END-", "-END2-"];
const SECTIONS: [&str; 4] = ["#license", "#tags", "#tagdict", "#weights"];

/// The loaded tagger.
pub struct PerceptronTagger<W> {
    tags: Vec<String>,
    tag_dictionary: HashMap<String, u16>,
    /// The FNV-1a hash of a feature: where its cells start, and how many there are.
    weights: HashMap<u64, (u32, u16)>,
    /// A tag's index and its weight.
    cells: Vec<(u16, i32)>,
    word_net: Arc<W>,
}

impl<W> std::fmt::Debug for PerceptronTagger<W> {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("PerceptronTagger")
            .field("tags", &self.tags.len())
            .field("features", &self.weights.len())
            .finish_non_exhaustive()
    }
}

fn fnv64(text: &str) -> u64 {
    text.bytes().fold(0xcbf2_9ce4_8422_2325, |h, b| {
        (h ^ u64::from(b)).wrapping_mul(0x0000_0100_0000_01b3)
    })
}

fn suffix(word: &str) -> &str {
    word.char_indices()
        .rev()
        .nth(2)
        .map_or(word, |(at, _)| &word[at..])
}

fn normalize(word: &str) -> String {
    if word == CODE_TOKEN {
        word.to_string()
    } else if word.contains('-') && !word.starts_with('-') {
        "!HYPHEN".to_string()
    } else if word.chars().count() == 4 && word.chars().all(|c| c.is_ascii_digit()) {
        "!YEAR".to_string()
    } else if word.starts_with(|c: char| c.is_ascii_digit()) {
        "!DIGITS".to_string()
    } else {
        word.to_lowercase()
    }
}

impl<W: WordNet> PerceptronTagger<W> {
    /// Reads the gzip'd resource.
    pub fn from_gz(gz: &[u8], word_net: Arc<W>) -> Result<Self, String> {
        let mut text = String::new();
        flate2::read::GzDecoder::new(gz)
            .read_to_string(&mut text)
            .map_err(|e| e.to_string())?;
        Self::parse(&text, word_net)
    }

    /// Reads the resource's text.
    pub fn parse(text: &str, word_net: Arc<W>) -> Result<Self, String> {
        let mut tags: Vec<String> = Vec::new();
        let mut dictionary: Vec<(String, String)> = Vec::new();
        let mut weights = HashMap::new();
        let mut cells: Vec<(u16, i32)> = Vec::new();
        let mut section = "";
        for line in text.lines().filter(|l| !l.is_empty()) {
            if line.starts_with("#aive") || SECTIONS.contains(&line) {
                section = line;
                continue;
            }
            let pair = || {
                line.rsplit_once('\t')
                    .ok_or_else(|| format!("no tab in {line:?}"))
            };
            match section {
                "#tags" => tags.push(line.to_string()),
                "#tagdict" => {
                    let (word, tag) = pair()?;
                    dictionary.push((word.to_string(), tag.to_string()));
                }
                "#weights" => {
                    let (feature, packed) = pair()?;
                    let from = cells.len();
                    for cell in packed.split(' ') {
                        let parsed = cell.split_once(':').and_then(|(tag, weight)| {
                            Some((tag.parse().ok()?, weight.parse().ok()?))
                        });
                        cells.push(parsed.ok_or_else(|| format!("not a weight: {cell:?}"))?);
                    }
                    weights.insert(fnv64(feature), (from as u32, (cells.len() - from) as u16));
                }
                _ => {}
            }
        }
        if tags.is_empty() || weights.is_empty() {
            return Err("the tagger resource is empty".to_string());
        }
        if cells.iter().any(|(tag, _)| usize::from(*tag) >= tags.len()) {
            return Err("a weight names a tag that is not listed".to_string());
        }
        let tag_dictionary = dictionary
            .into_iter()
            .map(|(word, tag)| {
                let at = tags.iter().position(|t| *t == tag);
                at.map(|at| (word, at as u16))
                    .ok_or_else(|| format!("no tag {tag:?}"))
            })
            .collect::<Result<_, _>>()?;
        cells.shrink_to_fit();
        weights.shrink_to_fit();
        Ok(Self {
            tags,
            tag_dictionary,
            weights,
            cells,
            word_net,
        })
    }

    fn features(
        &self,
        i: usize,
        word: &str,
        context: &[String],
        prev: &str,
        prev2: &str,
    ) -> [String; 17] {
        let at = i + START.len();
        let wn = if word == CODE_TOKEN {
            "code".to_string()
        } else {
            self.word_net.parts_of_speech(word)
        };
        let next = context[at + 1].as_str();
        let next_wn = if END.contains(&next) || next == CODE_TOKEN {
            "-".to_string()
        } else {
            self.word_net.parts_of_speech(next)
        };
        let first: String = word.chars().take(1).collect();
        [
            format!("i wn {wn}"),
            format!("i wn+i-1 tag {wn} {prev}"),
            format!("i+1 wn {next_wn}"),
            "bias".to_string(),
            format!("i suffix {}", suffix(word)),
            format!("i pref1 {first}"),
            format!("i-1 tag {prev}"),
            format!("i-2 tag {prev2}"),
            format!("i tag+i-2 tag {prev} {prev2}"),
            format!("i word {}", context[at]),
            format!("i-1 tag+i word {prev} {}", context[at]),
            format!("i-1 word {}", context[at - 1]),
            format!("i-1 suffix {}", suffix(&context[at - 1])),
            format!("i-2 word {}", context[at - 2]),
            format!("i+1 word {next}"),
            format!("i+1 suffix {}", suffix(next)),
            format!("i+2 word {}", context[at + 2]),
        ]
    }
}

impl<W: WordNet> PosTagger for PerceptronTagger<W> {
    fn tag(&self, words: &[String]) -> Vec<String> {
        let context: Vec<String> = START
            .iter()
            .map(ToString::to_string)
            .chain(words.iter().map(|w| normalize(w)))
            .chain(END.iter().map(ToString::to_string))
            .collect();
        let (mut prev, mut prev2) = (START[0], START[1]);
        let mut scores = vec![0i64; self.tags.len()];
        let mut out = Vec::with_capacity(words.len());
        for (i, word) in words.iter().enumerate() {
            let guess = match self.tag_dictionary.get(word) {
                Some(&tag) => usize::from(tag),
                None => {
                    scores.fill(0);
                    for feature in self.features(i, word, &context, prev, prev2) {
                        if let Some(&(from, count)) = self.weights.get(&fnv64(&feature)) {
                            let from = from as usize;
                            for &(tag, weight) in &self.cells[from..from + usize::from(count)] {
                                scores[usize::from(tag)] += i64::from(weight);
                            }
                        }
                    }
                    // Highest score; ties go to the earliest tag, as in training.
                    (1..scores.len())
                        .fold(0, |best, t| if scores[t] > scores[best] { t } else { best })
                }
            };
            prev2 = prev;
            prev = &self.tags[guess];
            out.push(prev.to_string());
        }
        out
    }
}

#[cfg(test)]
mod tests {
    use super::super::analyzer::tests::resources;
    use super::*;

    #[test]
    fn it_tags_as_the_training_script_does() {
        let (_, tagger) = resources();
        let root = concat!(env!("CARGO_MANIFEST_DIR"), "/../../..");
        let golden =
            std::fs::read_to_string(format!("{root}/tools/memory_lexicon/pos_tagger_golden.tsv"))
                .expect("the golden is readable");
        let mut sentences = 0;
        for line in golden
            .lines()
            .filter(|l| !l.is_empty() && !l.starts_with('#'))
        {
            let (words, tags) = line.split_once('\t').expect("words, then tags");
            let words: Vec<String> = words.split(' ').map(String::from).collect();
            assert_eq!(tagger.tag(&words).join(" "), tags, "{words:?}");
            sentences += 1;
        }
        assert!(sentences > 0);
    }
}
