//! The generative specialists' engine (feature `specialists`): a Qwen2.5 causal language model as the epoch-8 release exports it
//! (an Optimum `text-generation-with-past` ONNX graph: `input_ids`, `attention_mask`, `position_ids`, a key/value cache as
//! `past_key_values.N.key|value` in and `present.N.key|value` out, float16 or float32 logits), run on ONNX Runtime with the Hugging
//! Face tokenizer, greedy decoding. It is `DesktopOrtCausalGenerator` (the Kotlin loop the desktop app runs) and
//! `DesktopEpoch8GenerativeAdapter`'s call to it, step for step: the prompt prefills in chunks of 32 tokens, each step takes the argmax of
//! the last position's logits, generation stops at `<|im_end|>` or `<|endoftext|>` or after 768 new tokens, and the text is the decoded
//! ids with special tokens skipped. A role's LoRA weights, when it runs on a shared base, are graph inputs the loop does not produce
//! ([`LoraInputs`], the notebook's `aive-lora-inputs` safetensors, widened to float32).
//!
//! ONNX Runtime is loaded from the machine when the first session is made (`ORT_DYLIB_PATH`, or `libonnxruntime` where the loader
//! looks), so building and testing need no runtime.

use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::Mutex;

use half::f16;
use ort::session::{Session, SessionInputValue};
use ort::value::{DynValue, Tensor, TensorElementType, ValueType};
use tokenizers::{EncodeOptions, Tokenizer};

use crate::consolidate::microagent::TextGenerator;
use crate::ort_env::shared_environment;

/// `DesktopEpoch8GenerativeAdapter.MAX_NEW_TOKENS`.
pub const MAX_NEW_TOKENS: usize = 768;
/// `DesktopOrtCausalGenerator.PREFILL_CHUNK_TOKENS`.
const PREFILL_CHUNK_TOKENS: usize = 32;
const STOP_TOKENS: [&str; 2] = ["<|im_end|>", "<|endoftext|>"];

/// Makes ONNX Runtime's one environment from `library` (the host's own copy), before the first session.
pub fn use_runtime_library(library: &Path) -> Result<(), String> {
    crate::ort_env::use_library(library)
}

/// A role's LoRA weights as ONNX tensors, keyed by the shared base graph's input names.
pub struct LoraInputs {
    /// Name, shape and the fp32 values of each tensor.
    tensors: Vec<(String, Vec<i64>, Vec<f32>)>,
    pub metadata: HashMap<String, String>,
}

impl std::fmt::Debug for LoraInputs {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("LoraInputs")
            .field("tensors", &self.tensors.len())
            .field("metadata", &self.metadata)
            .finish()
    }
}

/// The `aive-lora-inputs` safetensors format.
pub const LORA_FORMAT: &str = "aive-lora-inputs";
const MAX_HEADER_BYTES: u64 = 16 * 1024 * 1024;

/// IEEE 754 binary16 to binary32 (`DesktopLoraAdapter.halfToFloat`).
fn half_to_float(bits: u16) -> f32 {
    f16::from_bits(bits).to_f32()
}

impl LoraInputs {
    /// Reads an `aive-lora-inputs` safetensors file: fp16 or fp32 tensors, widened to fp32 (the graph's input type).
    pub fn load(file: &Path) -> Result<Self, String> {
        let name = file
            .file_name()
            .map_or_else(String::new, |n| n.to_string_lossy().into_owned());
        let bytes = fs::read(file).map_err(|e| format!("{name}: {e}"))?;
        Self::parse(&name, &bytes)
    }

    fn parse(name: &str, bytes: &[u8]) -> Result<Self, String> {
        let header_length = bytes
            .get(..8)
            .map(|b| u64::from_le_bytes(b.try_into().expect("eight bytes")))
            .ok_or_else(|| format!("{name}: invalid safetensors header"))?;
        if !(2..=MAX_HEADER_BYTES).contains(&header_length)
            || 8 + header_length > bytes.len() as u64
        {
            return Err(format!("{name}: invalid safetensors header"));
        }
        let data_start = 8 + header_length as usize;
        let header: serde_json::Value = serde_json::from_slice(&bytes[8..data_start])
            .map_err(|e| format!("{name}: invalid safetensors header: {e}"))?;
        let header = header
            .as_object()
            .ok_or_else(|| format!("{name}: invalid safetensors header"))?;
        let metadata: HashMap<String, String> = header
            .get("__metadata__")
            .and_then(|m| m.as_object())
            .map(|m| {
                m.iter()
                    .filter_map(|(k, v)| v.as_str().map(|s| (k.clone(), s.to_string())))
                    .collect()
            })
            .unwrap_or_default();
        if metadata.get("format").map(String::as_str) != Some(LORA_FORMAT) {
            return Err(format!("{name} is not an {LORA_FORMAT} adapter"));
        }
        let mut tensors = Vec::new();
        for (tensor, entry) in header {
            if tensor == "__metadata__" {
                continue;
            }
            let dtype = entry["dtype"].as_str().unwrap_or_default();
            let shape: Vec<i64> = entry["shape"]
                .as_array()
                .ok_or_else(|| format!("{name}: no shape for {tensor}"))?
                .iter()
                .map(|d| {
                    d.as_i64()
                        .ok_or_else(|| format!("{name}: bad shape for {tensor}"))
                })
                .collect::<Result<_, _>>()?;
            let offsets = entry["data_offsets"]
                .as_array()
                .filter(|o| o.len() == 2)
                .ok_or_else(|| format!("{name}: bad offsets for {tensor}"))?;
            let (begin, end) = (
                offsets[0].as_u64().unwrap_or(u64::MAX) as usize,
                offsets[1].as_u64().unwrap_or(0) as usize,
            );
            let count: usize = shape.iter().map(|&d| d as usize).product();
            let width = match dtype {
                "F16" => 2,
                "F32" => 4,
                other => return Err(format!("{name}: unsupported dtype {other} for {tensor}")),
            };
            if end < begin || end - begin != count * width || data_start + end > bytes.len() {
                return Err(format!("{name}: bad offsets for {tensor}"));
            }
            let raw = &bytes[data_start + begin..data_start + end];
            let values: Vec<f32> = if width == 2 {
                raw.as_chunks::<2>()
                    .0
                    .iter()
                    .map(|c| half_to_float(u16::from_le_bytes(*c)))
                    .collect()
            } else {
                raw.as_chunks::<4>()
                    .0
                    .iter()
                    .map(|c| f32::from_le_bytes(*c))
                    .collect()
            };
            tensors.push((tensor.clone(), shape, values));
        }
        Ok(Self { tensors, metadata })
    }
}

struct Loaded {
    _environment: ort::environment::Environment,
    session: Session,
    /// The adapter's tensors, made once and fed at every step.
    lora: Vec<(String, DynValue)>,
    tokenizer: Tokenizer,
    stop_ids: Vec<u32>,
    kv_heads: i64,
    head_dim: i64,
}

/// An installed Qwen2.5 export (a directory holding `model.onnx`, `tokenizer.json` and `config.json`), loaded on first use.
pub struct QwenGenerator {
    directory: PathBuf,
    max_new_tokens: usize,
    lora: Option<LoraInputs>,
    loaded: Mutex<Option<Loaded>>,
}

impl std::fmt::Debug for QwenGenerator {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("QwenGenerator")
            .field("directory", &self.directory)
            .field("lora", &self.lora)
            .finish()
    }
}

fn find_file(root: &Path, name: &str) -> Option<PathBuf> {
    let mut stack = vec![root.to_path_buf()];
    while let Some(dir) = stack.pop() {
        let mut entries: Vec<_> = fs::read_dir(&dir).ok()?.flatten().collect();
        entries.sort_by_key(|e| e.file_name());
        for entry in entries {
            let path = entry.path();
            if path.is_dir() {
                stack.push(path);
            } else if entry.file_name() == name {
                return Some(path);
            }
        }
    }
    None
}

impl QwenGenerator {
    /// The export under `directory`, on its own (a merged model).
    pub fn new(directory: &Path) -> Self {
        Self {
            directory: directory.to_path_buf(),
            max_new_tokens: MAX_NEW_TOKENS,
            lora: None,
            loaded: Mutex::new(None),
        }
    }

    /// The shared base under `directory` with a role's LoRA weights as extra graph inputs.
    pub fn with_lora(mut self, lora: LoraInputs) -> Self {
        self.lora = Some(lora);
        self
    }

    /// Stops after `n` new tokens instead of [`MAX_NEW_TOKENS`].
    pub fn with_max_new_tokens(mut self, n: usize) -> Self {
        self.max_new_tokens = n;
        self
    }

    /// Loads the model now if it is not loaded (a long-lived engine loads once, here, so a model that cannot load is found at install or
    /// start and not at the first summary).
    pub fn load_now(&self) -> Result<(), String> {
        let mut guard = self.loaded.lock().unwrap_or_else(|p| p.into_inner());
        if guard.is_none() {
            *guard = Some(self.load()?);
        }
        Ok(())
    }

    fn load(&self) -> Result<Loaded, String> {
        let model = find_file(&self.directory, "model.onnx")
            .ok_or_else(|| format!("{} holds no model.onnx", self.directory.display()))?;
        let tokenizer_file = find_file(&self.directory, "tokenizer.json")
            .ok_or_else(|| format!("{} holds no tokenizer.json", self.directory.display()))?;
        let config_file = find_file(&self.directory, "config.json")
            .ok_or_else(|| "Installed model has no config.json".to_string())?;
        let config: serde_json::Value =
            serde_json::from_slice(&fs::read(&config_file).map_err(|e| e.to_string())?)
                .map_err(|e| format!("Invalid model config.json: {e}"))?;
        let int = |key: &str| {
            config[key]
                .as_i64()
                .ok_or_else(|| format!("Model config is missing {key}"))
        };
        let (hidden, heads) = (int("hidden_size")?, int("num_attention_heads")?);
        if heads == 0 || hidden % heads != 0 {
            return Err("Invalid attention geometry in model config".to_string());
        }
        let kv_heads = int("num_key_value_heads")?;
        let tokenizer = tokenizers::from_file(&tokenizer_file).map_err(|e| e.to_string())?;
        let stop_ids = STOP_TOKENS
            .iter()
            .filter_map(|t| {
                let ids = tokenizer
                    .encode(*t, &EncodeOptions::default())
                    .wait()
                    .ok()?
                    .remove(0);
                (ids.ids().len() == 1).then(|| ids.ids()[0])
            })
            .collect();
        let lora = self
            .lora
            .iter()
            .flat_map(|l| &l.tensors)
            .map(|(name, shape, values)| {
                Tensor::from_array((shape.clone(), values.clone()))
                    .map(|t| (name.clone(), t.into_dyn()))
                    .map_err(|e| e.to_string())
            })
            .collect::<Result<Vec<_>, _>>()?;
        let environment = shared_environment()?;
        let session = Session::builder(&environment)
            .and_then(|mut b| b.commit_from_file(&model))
            .map_err(|e| e.to_string())?;
        Ok(Loaded {
            _environment: environment,
            session,
            lora,
            tokenizer,
            stop_ids,
            kv_heads,
            head_dim: hidden / heads,
        })
    }

    fn run_generation(&self, loaded: &mut Loaded, prompt: &str) -> Result<String, String> {
        let mut encoded = loaded
            .tokenizer
            .encode(prompt, &EncodeOptions::default())
            .wait()
            .map_err(|e| e.to_string())?;
        let prompt_ids: Vec<i64> = encoded.remove(0).ids().iter().map(|&i| i as i64).collect();
        if prompt_ids.is_empty() {
            return Err("Tokenizer returned no prompt tokens".to_string());
        }
        let mut cache: Option<HashMap<String, DynValue>> = None;
        let mut total_length = 0usize;
        let mut next_token = 0i64;
        let mut chunk_start = 0;
        while chunk_start < prompt_ids.len() {
            let chunk_end = (chunk_start + PREFILL_CHUNK_TOKENS).min(prompt_ids.len());
            let chunk = &prompt_ids[chunk_start..chunk_end];
            total_length += chunk.len();
            let (token, present) = self.step(
                loaded,
                chunk,
                total_length,
                cache.take(),
                chunk_end == prompt_ids.len(),
            )?;
            cache = Some(present);
            next_token = token;
            chunk_start = chunk_end;
        }
        let mut generated: Vec<u32> = Vec::new();
        for _ in 0..self.max_new_tokens {
            if loaded.stop_ids.contains(&(next_token as u32)) {
                break;
            }
            generated.push(next_token as u32);
            total_length += 1;
            let (token, present) =
                self.step(loaded, &[next_token], total_length, cache.take(), true)?;
            cache = Some(present);
            next_token = token;
        }
        loaded
            .tokenizer
            .decode(&generated, &tokenizers::DecodeOptions::default())
            .map_err(|e| e.to_string())
    }

    /// One graph run: `tokens` at the end of `total_length` positions, on `previous`'s `present.*` as `past_key_values.*`. Returns the
    /// argmax of the last position's logits (when `want_token`) and the new `present.*` values.
    fn step(
        &self,
        loaded: &mut Loaded,
        tokens: &[i64],
        total_length: usize,
        previous: Option<HashMap<String, DynValue>>,
        want_token: bool,
    ) -> Result<(i64, HashMap<String, DynValue>), String> {
        let start = (total_length - tokens.len()) as i64;
        let mut previous = previous;
        let had_previous = previous.is_some();
        let mut inputs: Vec<(String, SessionInputValue<'_>)> = Vec::new();
        let names: Vec<(String, ValueType)> = loaded
            .session
            .inputs()
            .iter()
            .map(|i| (i.name().to_string(), i.dtype().clone()))
            .collect();
        for (name, dtype) in names {
            if let Some((_, supplied)) = loaded.lora.iter().find(|(n, _)| *n == name) {
                inputs.push((name, SessionInputValue::from(supplied)));
                continue;
            }
            let tensor: SessionInputValue<'_> = match name.as_str() {
                "input_ids" => Tensor::from_array(([1, tokens.len() as i64], tokens.to_vec()))
                    .map_err(|e| e.to_string())?
                    .into(),
                "attention_mask" => {
                    Tensor::from_array(([1, total_length as i64], vec![1i64; total_length]))
                        .map_err(|e| e.to_string())?
                        .into()
                }
                "position_ids" => Tensor::from_array((
                    [1, tokens.len() as i64],
                    (0..tokens.len() as i64)
                        .map(|i| start + i)
                        .collect::<Vec<_>>(),
                ))
                .map_err(|e| e.to_string())?
                .into(),
                "cache_position" => Tensor::from_array((
                    [tokens.len() as i64],
                    (0..tokens.len() as i64)
                        .map(|i| start + i)
                        .collect::<Vec<_>>(),
                ))
                .map_err(|e| e.to_string())?
                .into(),
                "use_cache_branch" => Tensor::from_array(([1], vec![had_previous]))
                    .map_err(|e| e.to_string())?
                    .into(),
                n if n.starts_with("past_key_values.") => match previous
                    .as_mut()
                    .and_then(|p| p.remove(&n.replacen("past_key_values.", "present.", 1)))
                {
                    Some(value) => value.into(),
                    None if had_previous => {
                        return Err(format!("Model output required by {n} is missing"))
                    }
                    None => {
                        let shape = [1, loaded.kv_heads, 0, loaded.head_dim];
                        match dtype {
                            ValueType::Tensor {
                                ty: TensorElementType::Float16,
                                ..
                            } => Tensor::<f16>::from_array((shape, Vec::<f16>::new()))
                                .map_err(|e| e.to_string())?
                                .into(),
                            ValueType::Tensor {
                                ty: TensorElementType::Float32,
                                ..
                            } => Tensor::<f32>::from_array((shape, Vec::<f32>::new()))
                                .map_err(|e| e.to_string())?
                                .into(),
                            _ => return Err(format!("Unsupported past-key-value type for {n}")),
                        }
                    }
                },
                other => return Err(format!("Unsupported model input {other}")),
            };
            inputs.push((name, tensor));
        }
        let mut outputs = loaded.session.run(inputs).map_err(|e| e.to_string())?;
        let token = if want_token {
            let logits = outputs
                .get("logits")
                .ok_or_else(|| "Model output logits is missing".to_string())?;
            argmax_last(logits)?
        } else {
            0
        };
        let present_names: Vec<String> = outputs
            .keys()
            .filter(|k| k.starts_with("present."))
            .map(|k| k.to_string())
            .collect();
        let mut present = HashMap::new();
        for key in present_names {
            if let Some(value) = outputs.remove(&key) {
                present.insert(key, value);
            }
        }
        Ok((token, present))
    }
}

/// The argmax over the last position's logits (`argmaxLastLogit`): the first of equal maxima, as Kotlin's strict `>` keeps it.
fn argmax_last(logits: &DynValue) -> Result<i64, String> {
    let (shape, vocab) = match logits.dtype() {
        ValueType::Tensor { shape, .. } => (shape.clone(), shape.last().copied().unwrap_or(0)),
        _ => return Err("Logits output is not a tensor".to_string()),
    };
    if shape.len() != 3 || vocab <= 0 {
        return Err(format!("Unexpected logits shape {shape:?}"));
    }
    let vocab = vocab as usize;
    let mut best = (0usize, f32::NEG_INFINITY);
    let mut scan = |values: &mut dyn Iterator<Item = f32>| {
        for (i, v) in values.enumerate() {
            if v > best.1 {
                best = (i, v);
            }
        }
    };
    match logits.dtype() {
        ValueType::Tensor {
            ty: TensorElementType::Float16,
            ..
        } => {
            let (_, data) = logits
                .try_extract_tensor::<f16>()
                .map_err(|e| e.to_string())?;
            scan(&mut data[data.len() - vocab..].iter().map(|v| v.to_f32()));
        }
        ValueType::Tensor {
            ty: TensorElementType::Float32,
            ..
        } => {
            let (_, data) = logits
                .try_extract_tensor::<f32>()
                .map_err(|e| e.to_string())?;
            scan(&mut data[data.len() - vocab..].iter().copied());
        }
        _ => return Err("Logits cannot be represented as floats".to_string()),
    }
    Ok(best.0 as i64)
}

impl TextGenerator for QwenGenerator {
    fn generate(&self, chat_prompt: &str) -> Result<String, String> {
        let mut guard = self.loaded.lock().unwrap_or_else(|p| p.into_inner());
        if guard.is_none() {
            *guard = Some(self.load()?);
        }
        self.run_generation(guard.as_mut().expect("just loaded"), chat_prompt)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn safetensors(metadata: &str, tensors: &[(&str, &str, &[i64], Vec<u8>)]) -> Vec<u8> {
        let mut header = format!("{{\"__metadata__\":{{{metadata}}}");
        let mut data = Vec::new();
        for (name, dtype, shape, bytes) in tensors {
            header.push_str(&format!(
                ",\"{name}\":{{\"dtype\":\"{dtype}\",\"shape\":{shape:?},\"data_offsets\":[{},{}]}}",
                data.len(),
                data.len() + bytes.len()
            ));
            data.extend_from_slice(bytes);
        }
        header.push('}');
        let mut out = (header.len() as u64).to_le_bytes().to_vec();
        out.extend_from_slice(header.as_bytes());
        out.extend_from_slice(&data);
        out
    }

    #[test]
    fn a_lora_file_is_read_and_widened() {
        let half: Vec<u8> = [1.0f32, -2.5, 0.0, 65504.0]
            .iter()
            .flat_map(|v| f16::from_f32(*v).to_bits().to_le_bytes())
            .collect();
        let wide: Vec<u8> = [0.25f32, 3.0]
            .iter()
            .flat_map(|v| v.to_le_bytes())
            .collect();
        let file = safetensors(
            "\"format\":\"aive-lora-inputs\",\"base\":\"epoch8:shared-base\"",
            &[("a", "F16", &[2, 2], half), ("b", "F32", &[2], wide)],
        );
        let lora = LoraInputs::parse("x.safetensors", &file).expect("a valid file");
        assert_eq!(lora.tensors.len(), 2);
        assert_eq!(lora.metadata["base"], "epoch8:shared-base");
        let (_, shape, data) = lora.tensors.iter().find(|(n, _, _)| n == "a").unwrap();
        assert_eq!(shape, &[2, 2]);
        assert_eq!(data, &[1.0, -2.5, 0.0, 65504.0]);
    }

    #[test]
    fn a_lora_file_of_another_format_or_with_bad_offsets_is_refused() {
        let other = safetensors("\"format\":\"peft\"", &[("a", "F32", &[1], vec![0; 4])]);
        assert!(LoraInputs::parse("x", &other)
            .unwrap_err()
            .contains("is not an aive-lora-inputs adapter"));
        let short = safetensors(
            "\"format\":\"aive-lora-inputs\"",
            &[("a", "F32", &[2], vec![0; 4])],
        );
        assert!(LoraInputs::parse("x", &short)
            .unwrap_err()
            .contains("bad offsets"));
        let bf16 = safetensors(
            "\"format\":\"aive-lora-inputs\"",
            &[("a", "BF16", &[1], vec![0; 2])],
        );
        assert!(LoraInputs::parse("x", &bf16)
            .unwrap_err()
            .contains("unsupported dtype"));
        assert!(LoraInputs::parse("x", &[1, 2, 3]).is_err());
    }

    #[test]
    fn half_precision_widens_as_kotlin_does() {
        // Subnormal, infinity, signed zero.
        assert_eq!(half_to_float(0x0001), 5.960_464_5e-8);
        assert!(half_to_float(0x7C00).is_infinite());
        assert_eq!(half_to_float(0x8000).to_bits(), (-0.0f32).to_bits());
    }
}
