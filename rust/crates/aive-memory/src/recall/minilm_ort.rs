//! The ONNX Runtime half of the MiniLM embedder (feature `minilm`): the tokenizer and the session, and the install from a verified archive.
//!
//! ONNX Runtime is loaded from the machine when the first session is made (`ort`'s `load-dynamic`: set `ORT_DYLIB_PATH`, or have
//! `libonnxruntime` where the loader looks), so building and testing need no runtime; a machine without one fails the first embed, and
//! [`ModelTextEmbedder`] answers from its fallback and tries again later, exactly as it does for a model that is not installed.

use super::minilm::{
    default_install_root, installed, model_directory, pool_embeddings, ASSOCIATION_LINKER,
    INSTALLED_MARKER,
};
use super::model_embedder::{EmbedModel, ModelTextEmbedder};
use super::vectors::TextEmbedder;
use ort::session::Session;
use ort::value::Tensor;
use sha2::{Digest, Sha256};
use std::fs;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use tokenizers::{EncodeOptions, Tokenizer};

/// The model id the Association Linker's embeddings are filed under (`model:<id>`).
pub const MODEL_ID: &str = "memory-layer-epoch8/association-embedding";

/// ONNX Runtime allows one environment per process ("only one environment is allowed per process"), so every [`MiniLm`] shares this one.
fn shared_environment() -> Result<ort::environment::Environment, String> {
    static ENVIRONMENT: Mutex<Option<ort::environment::Environment>> = Mutex::new(None);
    let mut slot = ENVIRONMENT.lock().unwrap_or_else(|p| p.into_inner());
    if slot.is_none() {
        *slot = Some(
            ort::environment::init()
                .with_name("aive-memory")
                .build()
                .map_err(|e| e.to_string())?,
        );
    }
    Ok(slot.as_ref().expect("just made").clone())
}

struct Loaded {
    // Kept alive for as long as the session runs.
    _environment: ort::environment::Environment,
    session: Session,
    tokenizer: Tokenizer,
}

/// The installed MiniLM, loaded on first use.
pub struct MiniLm {
    install_root: PathBuf,
    loaded: Mutex<Option<Loaded>>,
}

impl std::fmt::Debug for MiniLm {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("MiniLm")
            .field("install_root", &self.install_root)
            .finish()
    }
}

impl MiniLm {
    pub fn new(install_root: &Path) -> Self {
        Self {
            install_root: install_root.to_path_buf(),
            loaded: Mutex::new(None),
        }
    }

    fn load(&self) -> Result<Loaded, String> {
        let model = installed(&self.install_root).ok_or_else(|| {
            "The local model for the association embedding is not installed".to_string()
        })?;
        let tokenizer = tokenizers::from_file(&model.tokenizer_file).map_err(|e| e.to_string())?;
        let environment = shared_environment()?;
        let session = Session::builder(&environment)
            .and_then(|mut b| b.commit_from_file(&model.model_file))
            .map_err(|e| e.to_string())?;
        Ok(Loaded {
            _environment: environment,
            session,
            tokenizer,
        })
    }

    /// Mean-pooled, L2-normalized sentence embeddings (`DesktopEpoch8EmbeddingAdapter.embed`).
    pub fn embed(&self, texts: &[String]) -> Result<Vec<Vec<f32>>, String> {
        let mut guard = self.loaded.lock().unwrap_or_else(|p| p.into_inner());
        if guard.is_none() {
            *guard = Some(self.load()?);
        }
        let loaded = guard.as_mut().expect("just loaded");
        let mut encodings = Vec::with_capacity(texts.len());
        for text in texts {
            // The tokenizer's own defaults: special tokens added, truncation and padding as `tokenizer.json` says.
            let mut one = loaded
                .tokenizer
                .encode(text.as_str(), &EncodeOptions::default())
                .wait()
                .map_err(|e| e.to_string())?;
            encodings.push(one.remove(0));
        }
        let max_length = encodings.iter().map(|e| e.ids().len()).max().unwrap_or(0);
        if max_length == 0 {
            return Err("Embedding tokenizer returned no tokens".to_string());
        }
        let batch = encodings.len();
        let mut input_ids = vec![0i64; batch * max_length];
        let mut attention_mask = vec![0i64; batch * max_length];
        for (row, encoding) in encodings.iter().enumerate() {
            for (column, token) in encoding.ids().iter().enumerate() {
                input_ids[row * max_length + column] = *token as i64;
                attention_mask[row * max_length + column] = 1;
            }
        }
        let shape = [batch as i64, max_length as i64];
        let names: Vec<String> = loaded
            .session
            .inputs()
            .iter()
            .map(|i| i.name().to_string())
            .collect();
        let mut inputs: Vec<(String, Tensor<i64>)> = Vec::new();
        for name in names {
            let values = match name.as_str() {
                "input_ids" => input_ids.clone(),
                "attention_mask" => attention_mask.clone(),
                "token_type_ids" => vec![0i64; batch * max_length],
                other => return Err(format!("Unsupported memory embedding model input {other}")),
            };
            inputs.push((
                name,
                Tensor::from_array((shape, values)).map_err(|e| e.to_string())?,
            ));
        }
        let outputs = loaded.session.run(inputs).map_err(|e| e.to_string())?;
        let value = ["sentence_embedding", "last_hidden_state"]
            .iter()
            .find_map(|n| outputs.get(*n).map(|v| v.view()))
            .or_else(|| outputs.values().next())
            .ok_or_else(|| "Embedding model produced no tensor output".to_string())?;
        let (out_shape, data) = value
            .try_extract_tensor::<f32>()
            .map_err(|e| e.to_string())?;
        pool_embeddings(data, out_shape, &attention_mask, batch, max_length)
    }
}

/// A [`ModelTextEmbedder`] over the installed MiniLM (under `install_root`, or `~/.aive/models/memory`), with `fallback` behind it
/// and the Kotlin retry (five minutes).
pub fn model_embedder(
    install_root: Option<&Path>,
    fallback: Arc<dyn TextEmbedder>,
) -> Result<ModelTextEmbedder, String> {
    let root = match install_root {
        Some(r) => r.to_path_buf(),
        None => default_install_root().ok_or("No home directory for the model install")?,
    };
    let model = Arc::new(MiniLm::new(&root));
    let embed: EmbedModel = Box::new(move |texts| model.embed(texts));
    Ok(ModelTextEmbedder::new(MODEL_ID, embed, fallback))
}

fn sha256_hex(path: &Path) -> Result<String, String> {
    let mut file = fs::File::open(path).map_err(|e| e.to_string())?;
    let mut hasher = Sha256::new();
    let mut buffer = vec![0u8; 1 << 16];
    loop {
        let n = file.read(&mut buffer).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        hasher.update(&buffer[..n]);
    }
    Ok(hasher
        .finalize()
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect())
}

/// Installs the release archive at `archive` (downloaded from [`super::minilm::ReleaseAsset::download_url`] by whatever fetches it) under
/// `install_root`: refuses an archive whose SHA-256 is not the catalog's, extracts it refusing any entry that lands outside the
/// directory, checks it holds a model and a tokenizer, and writes the marker, like the Kotlin installer.
pub fn install_from_archive(archive: &Path, install_root: &Path) -> Result<PathBuf, String> {
    let got = sha256_hex(archive)?;
    if got != ASSOCIATION_LINKER.sha256 {
        return Err(format!(
            "{} has SHA-256 {got}, not {}",
            archive.display(),
            ASSOCIATION_LINKER.sha256
        ));
    }
    install_verified(archive, install_root)
}

/// The extraction half of the install, after the archive's SHA-256 has been checked.
pub fn install_verified(archive: &Path, install_root: &Path) -> Result<PathBuf, String> {
    let destination = model_directory(install_root);
    let staging = install_root.join(".staging").join("associationlinker");
    let _ = fs::remove_dir_all(&staging);
    fs::create_dir_all(&staging).map_err(|e| e.to_string())?;
    let file = fs::File::open(archive).map_err(|e| e.to_string())?;
    let mut tarball = tar::Archive::new(flate2::read::GzDecoder::new(file));
    // `unpack_in` returns false for an entry that would land outside the directory.
    for entry in tarball.entries().map_err(|e| e.to_string())? {
        let mut entry = entry.map_err(|e| e.to_string())?;
        if !entry.unpack_in(&staging).map_err(|e| e.to_string())? {
            return Err("Unsafe archive entry".to_string());
        }
    }
    if super::minilm::model_file(&staging).is_none() {
        return Err(format!(
            "{} has no ONNX model",
            ASSOCIATION_LINKER.asset_name
        ));
    }
    if super::minilm::tokenizer_file(&staging).is_none() {
        return Err(format!(
            "{} has no tokenizer.json",
            ASSOCIATION_LINKER.asset_name
        ));
    }
    fs::write(
        staging.join(INSTALLED_MARKER),
        format!("{}\n", ASSOCIATION_LINKER.sha256),
    )
    .map_err(|e| e.to_string())?;
    let _ = fs::remove_dir_all(&destination);
    if let Some(parent) = destination.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    fs::rename(&staging, &destination).map_err(|e| e.to_string())?;
    Ok(destination)
}
