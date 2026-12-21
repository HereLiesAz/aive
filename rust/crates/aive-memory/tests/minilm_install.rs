//! The MiniLM install and the real model (feature `minilm`).
//!
//! * The install path runs on a synthetic archive: the SHA-256 gate, the marker, nested layouts, and an entry that would land outside the
//!   directory.
//! * The numerical tests need the real weights (the release asset, `ASSOCIATION_LINKER.download_url()`, installed under
//!   `~/.aive/models/memory`) and an ONNX Runtime library (`ORT_DYLIB_PATH`, ONNX Runtime >= 1.31 for `ort` 2.0.0-rc.15). They SKIP, with
//!   the reason printed, when either is absent: the weights are not in the repository. They have been run against the published asset
//!   (SHA-256 verified) and ONNX Runtime 1.32.0; `fixtures/minilm_reference.json` holds vectors made by the model itself through the
//!   Python `onnxruntime` and `tokenizers` (`fixtures/generator/GenerateMiniLmReference.py`), the same tokenizer.json, no truncation, mean
//!   over the attention mask, L2: the contract of `DesktopEpoch8EmbeddingAdapter`.
#![cfg(feature = "minilm")]

use aive_memory::recall::embedder::BuiltInTextEmbedder;
use aive_memory::recall::minilm::{
    default_install_root, installed, model_directory, ASSOCIATION_LINKER, INSTALLED_MARKER,
};
use aive_memory::recall::minilm_ort::{install_from_archive, install_verified, model_embedder};
use aive_memory::recall::vectors::{dot, TextEmbedder};
use std::io::Write;
use std::path::Path;
use std::sync::Arc;

fn archive(dir: &Path, entries: &[(&str, &[u8])]) -> std::path::PathBuf {
    let path = dir.join("model.tar.gz");
    let encoder = flate2::write::GzEncoder::new(
        std::fs::File::create(&path).unwrap(),
        flate2::Compression::fast(),
    );
    let mut tar = tar::Builder::new(encoder);
    for (name, data) in entries {
        let mut header = tar::Header::new_gnu();
        header.set_size(data.len() as u64);
        header.set_mode(0o644);
        header.set_cksum();
        tar.append_data(&mut header, name, *data).unwrap();
    }
    tar.into_inner().unwrap().finish().unwrap().flush().unwrap();
    path
}

#[test]
fn an_archive_with_another_hash_is_refused_and_nothing_is_installed() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("models");
    let a = archive(
        dir.path(),
        &[("m/model.onnx", b"x"), ("m/tokenizer.json", b"{}")],
    );
    let refused = install_from_archive(&a, &root).unwrap_err();
    assert!(refused.contains(ASSOCIATION_LINKER.sha256), "{refused}");
    assert!(installed(&root).is_none() && !model_directory(&root).exists());
}

#[test]
fn a_verified_archive_installs_where_the_kotlin_installer_puts_it() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("models");
    let a = archive(
        dir.path(),
        &[
            ("nested/model.onnx", b"weights"),
            ("nested/tokenizer.json", b"{}"),
        ],
    );
    let at = install_verified(&a, &root).unwrap();
    assert_eq!(at, root.join("memory-layer-epoch8/associationlinker"));
    assert_eq!(
        std::fs::read_to_string(at.join(INSTALLED_MARKER)).unwrap(),
        format!("{}\n", ASSOCIATION_LINKER.sha256)
    );
    let found = installed(&root).expect("installed");
    assert!(found.model_file.ends_with("nested/model.onnx"));
    assert!(found.tokenizer_file.ends_with("nested/tokenizer.json"));
    // A marker for another release is not an install.
    std::fs::write(at.join(INSTALLED_MARKER), "00\n").unwrap();
    assert!(installed(&root).is_none());
}

#[test]
fn an_archive_without_a_tokenizer_or_a_model_is_refused() {
    let dir = tempfile::tempdir().unwrap();
    let root = dir.path().join("models");
    let a = archive(dir.path(), &[("model.onnx", b"x")]);
    assert!(install_verified(&a, &root)
        .unwrap_err()
        .contains("tokenizer.json"));
    let b = archive(dir.path(), &[("tokenizer.json", b"{}")]);
    assert!(install_verified(&b, &root)
        .unwrap_err()
        .contains("no ONNX model"));
    assert!(installed(&root).is_none());
}

#[test]
fn a_model_that_is_not_installed_answers_from_the_fallback() {
    let dir = tempfile::tempdir().unwrap();
    let embedder =
        model_embedder(Some(dir.path()), Arc::new(BuiltInTextEmbedder::new(384))).unwrap();
    let vectors = embedder.embed(&["the gradle build failed".to_string()]);
    assert_eq!(vectors[0].len(), 384);
    assert!(!embedder.using_model());
    assert!(
        embedder.space().starts_with("builtin-hash@"),
        "{}",
        embedder.space()
    );
}

#[test]
fn the_real_model_embeds_by_meaning() {
    let Some(root) = default_install_root() else {
        eprintln!("SKIPPED: no home directory");
        return;
    };
    if installed(&root).is_none() {
        eprintln!(
            "SKIPPED: MiniLM is not installed under {} (download {} and verify its SHA-256, or install it from the app)",
            root.display(),
            ASSOCIATION_LINKER.download_url()
        );
        return;
    }
    if std::env::var_os("ORT_DYLIB_PATH").is_none() {
        eprintln!("SKIPPED: ORT_DYLIB_PATH names no ONNX Runtime library");
        return;
    }
    let embedder = model_embedder(Some(&root), Arc::new(BuiltInTextEmbedder::new(384))).unwrap();
    let texts: Vec<String> = [
        "The build failed because the gradle cache was stale.",
        "A stale gradle cache broke the build.",
        "Tea and weather are unrelated words.",
    ]
    .iter()
    .map(|s| s.to_string())
    .collect();
    let v = embedder.embed(&texts);
    assert!(embedder.using_model(), "the model did not answer");
    assert_eq!(v[0].len(), embedder.dimension());
    let unit = dot(&v[0], &v[0]);
    assert!((unit - 1.0).abs() < 1e-4, "{unit}");
    assert!(
        dot(&v[0], &v[1]) > dot(&v[0], &v[2]),
        "meaning orders the pairs"
    );
}

#[test]
fn the_real_model_matches_the_reference_vectors() {
    let Some(root) = default_install_root() else {
        eprintln!("SKIPPED: no home directory");
        return;
    };
    if installed(&root).is_none() || std::env::var_os("ORT_DYLIB_PATH").is_none() {
        eprintln!("SKIPPED: MiniLM is not installed or ORT_DYLIB_PATH is unset");
        return;
    }
    let fixture: serde_json::Value =
        serde_json::from_str(include_str!("fixtures/minilm_reference.json")).unwrap();
    let texts: Vec<String> = fixture["texts"]
        .as_array()
        .unwrap()
        .iter()
        .map(|t| t.as_str().unwrap().to_string())
        .collect();
    let embedder = model_embedder(Some(&root), Arc::new(BuiltInTextEmbedder::new(384))).unwrap();
    // The whole batch (padded to the longest text, as the fixture was made) and each text alone must agree with the reference.
    let batch = embedder.embed(&texts);
    assert!(embedder.using_model(), "the model did not answer");
    for (i, expected) in fixture["vectors"].as_array().unwrap().iter().enumerate() {
        let expected: Vec<f32> = expected
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v.as_f64().unwrap() as f32)
            .collect();
        let alone = embedder.embed(&texts[i..=i]);
        for got in [&batch[i], &alone[0]] {
            assert_eq!(got.len(), expected.len());
            let cosine = dot(got, &expected);
            assert!(cosine > 0.9999, "text {i}: cosine {cosine}");
            let worst = got
                .iter()
                .zip(&expected)
                .map(|(a, b)| (a - b).abs())
                .fold(0.0f32, f32::max);
            assert!(worst < 2e-3, "text {i}: max component difference {worst}");
        }
    }
}
#[test]
fn two_models_in_one_process_share_the_runtime() {
    let Some(root) = default_install_root() else {
        return;
    };
    if installed(&root).is_none() || std::env::var_os("ORT_DYLIB_PATH").is_none() {
        eprintln!("SKIPPED: MiniLM is not installed or ORT_DYLIB_PATH is unset");
        return;
    }
    for _ in 0..2 {
        let model = aive_memory::recall::minilm_ort::MiniLm::new(&root);
        assert_eq!(model.embed(&["hi".to_string()]).unwrap()[0].len(), 384);
    }
}

#[test]
fn the_real_model_drives_the_summary_chains_centroid_engine() {
    use aive_memory::consolidate::summary_chain::{
        SummarizerChain, SummaryRequest, ENGINE_CENTROID,
    };
    use aive_memory::recall::minilm_ort::MiniLm;
    let Some(root) = default_install_root() else {
        return;
    };
    if installed(&root).is_none() || std::env::var_os("ORT_DYLIB_PATH").is_none() {
        eprintln!("SKIPPED: MiniLM is not installed or ORT_DYLIB_PATH is unset");
        return;
    }
    let model = Arc::new(MiniLm::new(&root));
    let chain = SummarizerChain::new().with_embedder(Box::new(move |texts| model.embed(texts)));
    // Three paragraphs about one build failure and one about tea. Only two fit, so the engine must choose; the centroid sits among the
    // build paragraphs, and with equal salience they outrank the stray one.
    let paragraphs: Vec<String> = [
        "The gradle build failed on the CI runner because the cache was stale.",
        "Tea and weather are unrelated words that sit nowhere near the build.",
        "A stale gradle cache broke the CI build, so the build was rerun.",
        "After the stale cache was cleared the gradle build on CI passed.",
    ]
    .iter()
    .map(|s| s.to_string())
    .collect();
    let limit = paragraphs[0].len() + paragraphs[2].len() + 1;
    let request = SummaryRequest::new(paragraphs.clone(), limit, vec![0.5; 4], " ");
    let summary = chain.summarize(&request);
    assert_eq!(summary.engine, ENGINE_CENTROID, "{summary:?}");
    assert!(!summary.text.contains("Tea"), "{}", summary.text);
    let metrics = chain.metrics();
    assert_eq!(
        (metrics.embedding_calls, metrics.embedding_failures),
        (1, 0)
    );
}
