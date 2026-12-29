//! The MiniLM sentence model the Association Linker runs, as the desktop app installs and reads it
//! (`DesktopMemoryModelInstaller`, `DesktopMemoryEmbeddingAdapter` in `DesktopMemoryLocalModels.kt`).
//!
//! This module holds what needs no runtime: the catalog entry (a GitHub release asset of the repository, never stored in it), where the
//! installed model lives (`~/.aive/models/memory/memory-layer-epoch8/associationlinker`, the same directory the Kotlin installer fills, so
//! one install serves both), how an install is recognised (the `.installed-sha256` marker holds the archive's SHA-256), and the pooling
//! of the model's output (mean over the attention mask, then L2). The ONNX Runtime session and the tokenizer are
//! `minilm_ort` (feature `minilm`).

use std::fs;
use std::path::{Path, PathBuf};

/// One release asset of the repository: what the Kotlin catalog (`MemoryEmbeddingModel`) names.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ReleaseAsset {
    pub release_tag: &'static str,
    pub asset_name: &'static str,
    pub sha256: &'static str,
}

impl ReleaseAsset {
    /// Where the archive is downloaded from.
    pub fn download_url(&self) -> String {
        format!(
            "https://github.com/HereLiesAz/aive/releases/download/{}/{}",
            self.release_tag, self.asset_name
        )
    }
}

/// The Association Linker's embedding model (`MemoryEmbeddingModel.artifact`).
pub const ASSOCIATION_LINKER: ReleaseAsset = ReleaseAsset {
    release_tag: "memory-layer-epoch8",
    asset_name: "haive-specialist_08_association_linker-onnx-epoch8.tar.gz",
    sha256: "8b348793dcee8201c4519cd846944b460c47aa85cadb5d434bb84bb088e11273",
};

/// The marker file an install writes: the archive's SHA-256 and a newline.
pub const INSTALLED_MARKER: &str = ".installed-sha256";

/// `~/.aive/models/memory`, or `None` without a home directory.
pub fn default_install_root() -> Option<PathBuf> {
    let home = std::env::var_os("HOME").or_else(|| std::env::var_os("USERPROFILE"))?;
    Some(PathBuf::from(home).join(".aive/models/memory"))
}

/// The directory the model is installed in under `install_root` (`directory(role)`: release tag, then the role in lower case).
pub fn model_directory(install_root: &Path) -> PathBuf {
    install_root
        .join(ASSOCIATION_LINKER.release_tag)
        .join("associationlinker")
}

/// The files of an installed model.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct InstalledModel {
    pub model_file: PathBuf,
    /// `tokenizer.json`.
    pub tokenizer_file: PathBuf,
}

fn files_under(root: &Path) -> Vec<PathBuf> {
    let mut out = Vec::new();
    let mut stack = vec![root.to_path_buf()];
    while let Some(dir) = stack.pop() {
        let Ok(entries) = fs::read_dir(&dir) else {
            continue;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if path.is_dir() {
                stack.push(path);
            } else if path.is_file() {
                out.push(path);
            }
        }
    }
    out.sort();
    out
}

/// `modelFile`: the file named `model.onnx`, else the first `.onnx` file.
pub fn model_file(root: &Path) -> Option<PathBuf> {
    let files = files_under(root);
    files
        .iter()
        .find(|f| f.file_name().is_some_and(|n| n == "model.onnx"))
        .or_else(|| {
            files.iter().find(|f| {
                f.extension()
                    .is_some_and(|e| e.eq_ignore_ascii_case("onnx"))
            })
        })
        .cloned()
}

/// The `tokenizer.json` somewhere under `root` (the archive may nest it).
pub fn tokenizer_file(root: &Path) -> Option<PathBuf> {
    files_under(root)
        .into_iter()
        .find(|f| f.file_name().is_some_and(|n| n == "tokenizer.json"))
}

/// `modelInstalled`: the marker holds the release's SHA-256 and the model and tokenizer are there.
pub fn installed(install_root: &Path) -> Option<InstalledModel> {
    let dir = model_directory(install_root);
    let marker = fs::read_to_string(dir.join(INSTALLED_MARKER)).ok()?;
    if marker.trim() != ASSOCIATION_LINKER.sha256 {
        return None;
    }
    Some(InstalledModel {
        model_file: model_file(&dir)?,
        tokenizer_file: tokenizer_file(&dir)?,
    })
}

/// `normalize`: the vector over its length (the sum of squares in a double, the length as a float); a zero vector stays.
pub fn normalize(vector: &[f32]) -> Vec<f32> {
    let norm = vector.iter().fold(0.0f64, |s, v| s + (v * v) as f64).sqrt() as f32;
    if norm == 0.0 {
        vector.to_vec()
    } else {
        vector.iter().map(|v| v / norm).collect()
    }
}

/// The most tokens the model reads at once (its `max_position_embeddings`); it fails on more.
pub const MOST_TOKENS: usize = 512;

/// A text's token ids (its special tokens first and last) as rows the model can read: the text whole, or, when it is longer than
/// [`MOST_TOKENS`], consecutive pieces that together are the text, each between the text's own first and last token.
pub fn rows_of(tokens: &[u32]) -> Vec<Vec<u32>> {
    if tokens.len() <= MOST_TOKENS {
        return vec![tokens.to_vec()];
    }
    let last = tokens.len() - 1;
    tokens[1..last]
        .chunks(MOST_TOKENS - 2)
        .map(|piece| {
            let mut row = Vec::with_capacity(piece.len() + 2);
            row.push(tokens[0]);
            row.extend_from_slice(piece);
            row.push(tokens[last]);
            row
        })
        .collect()
}

/// One vector for each text from one for each of its rows, each weighing as many tokens as it holds.
pub fn join_rows(texts: &[Vec<Vec<u32>>], vectors: &[Vec<f32>]) -> Vec<Vec<f32>> {
    let mut of_rows = vectors.iter();
    texts
        .iter()
        .map(|rows| {
            let mut sum: Vec<f32> = Vec::new();
            for (row, vector) in rows.iter().zip(of_rows.by_ref()) {
                sum.resize(vector.len(), 0.0);
                for (slot, value) in sum.iter_mut().zip(vector) {
                    *slot += value * row.len() as f32;
                }
            }
            normalize(&sum)
        })
        .collect()
}

/// `extractEmbeddings`: a `[batch, dimension]` output is each row normalized; a `[batch, sequence, dimension]` output is each row's tokens
/// under the attention mask averaged, then normalized.
pub fn pool_embeddings(
    values: &[f32],
    shape: &[i64],
    attention_mask: &[i64],
    batch: usize,
    sequence_length: usize,
) -> Result<Vec<Vec<f32>>, String> {
    if shape.is_empty() || shape[0] != batch as i64 {
        return Err(format!("Unexpected embedding batch {shape:?}"));
    }
    match shape.len() {
        2 => {
            let dimension = shape[1] as usize;
            Ok((0..batch)
                .map(|row| normalize(&values[row * dimension..(row + 1) * dimension]))
                .collect())
        }
        3 => {
            if shape[1] != sequence_length as i64 {
                return Err(format!("Unexpected embedding sequence {shape:?}"));
            }
            let dimension = shape[2] as usize;
            (0..batch)
                .map(|row| {
                    let mut pooled = vec![0.0f32; dimension];
                    let mut tokens = 0usize;
                    for token in 0..sequence_length {
                        if attention_mask[row * sequence_length + token] == 0 {
                            continue;
                        }
                        tokens += 1;
                        let offset = (row * sequence_length + token) * dimension;
                        for (index, slot) in pooled.iter_mut().enumerate() {
                            *slot += values[offset + index];
                        }
                    }
                    if tokens == 0 {
                        return Err("A row has no token under the attention mask".to_string());
                    }
                    let mean: Vec<f32> = pooled.iter().map(|v| v / tokens as f32).collect();
                    Ok(normalize(&mean))
                })
                .collect()
        }
        _ => Err(format!("Unexpected embedding output shape {shape:?}")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_text_longer_than_the_model_reads_at_once_is_read_whole() {
        let tokens: Vec<u32> = std::iter::once(101)
            .chain(1000..2098)
            .chain(std::iter::once(102))
            .collect();
        let rows = rows_of(&tokens);
        assert_eq!(
            rows.iter().map(Vec::len).collect::<Vec<_>>(),
            [512, 512, 80]
        );
        assert!(rows
            .iter()
            .all(|r| r[0] == 101 && *r.last().unwrap() == 102));
        let read: Vec<u32> = rows
            .iter()
            .flat_map(|r| r[1..r.len() - 1].to_vec())
            .collect();
        assert_eq!(read, tokens[1..tokens.len() - 1]);
        assert_eq!(rows_of(&tokens[..512]), [tokens[..512].to_vec()]);
    }

    #[test]
    fn a_long_texts_vector_is_its_rows_each_weighing_its_tokens() {
        let texts = [vec![vec![1; 3], vec![1; 4]], vec![vec![1; 5]]];
        let vectors = [vec![1.0, 0.0], vec![0.0, 1.0], vec![0.0, 1.0]];
        let joined = join_rows(&texts, &vectors);
        assert!((joined[0][0] - 0.6).abs() < 1e-6 && (joined[0][1] - 0.8).abs() < 1e-6);
        assert_eq!(joined[1], [0.0, 1.0]);
    }
}
