//! `ModelTextEmbedder` (`memory/ModelTextEmbedder.kt`): an installed sentence model (MiniLM) as a recall [`TextEmbedder`], with a
//! fallback embedder (the built-in space) behind it.
//!
//! The model's width is only known after its first answer, and the model can be missing or fail (not installed yet, removed, runtime
//! unavailable). The current space is reported through `id`, `version` and `dimension`: a failure switches to the fallback, and the model
//! is tried again after `retry_after`, so one installed mid-session is picked up. Callers compare the space before and after an embed
//! call and rebuild what they cached whenever it changes, so vectors from the two spaces never meet.
//!
//! The model itself is a closure (`embed_model`): [`super::minilm`] builds the ONNX Runtime one; tests script their own.

use super::vectors::TextEmbedder;
use crate::bank::codec::normalized;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

/// A monotonic clock, as `kotlin.time.TimeSource`: the time since some fixed origin.
pub trait Clock: Send + Sync {
    fn elapsed(&self) -> Duration;
}

/// The real clock (`TimeSource.Monotonic`).
#[derive(Debug)]
pub struct MonotonicClock(Instant);

impl MonotonicClock {
    pub fn new() -> Self {
        MonotonicClock(Instant::now())
    }
}

impl Default for MonotonicClock {
    fn default() -> Self {
        Self::new()
    }
}

impl Clock for MonotonicClock {
    fn elapsed(&self) -> Duration {
        self.0.elapsed()
    }
}

/// How long a failed model rests before it is tried again (`retryAfter`: five minutes).
pub const RETRY_AFTER: Duration = Duration::from_secs(300);

/// The model: embeds non-blank texts, or says why it cannot.
pub type EmbedModel = Box<dyn Fn(&[String]) -> Result<Vec<Vec<f32>>, String> + Send + Sync>;

#[derive(Debug, Default)]
struct State {
    model_dimension: Option<usize>,
    failed_at: Option<Duration>,
}

pub struct ModelTextEmbedder {
    model_id: String,
    embed_model: EmbedModel,
    fallback: Arc<dyn TextEmbedder>,
    retry_after: Duration,
    clock: Arc<dyn Clock>,
    state: Mutex<State>,
}

impl std::fmt::Debug for ModelTextEmbedder {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("ModelTextEmbedder")
            .field("model_id", &self.model_id)
            .field("state", &self.state)
            .finish()
    }
}

/// `id@version/dimension` taken apart (the fallback only reports its space).
fn split_space(space: &str) -> (String, i32) {
    let (head, _) = space.rsplit_once('/').unwrap_or((space, ""));
    let (id, version) = head.rsplit_once('@').unwrap_or((head, "0"));
    (id.to_string(), version.parse().unwrap_or(0))
}

impl ModelTextEmbedder {
    pub fn new(model_id: &str, embed_model: EmbedModel, fallback: Arc<dyn TextEmbedder>) -> Self {
        Self::with_clock(
            model_id,
            embed_model,
            fallback,
            RETRY_AFTER,
            Arc::new(MonotonicClock::new()),
        )
    }

    pub fn with_clock(
        model_id: &str,
        embed_model: EmbedModel,
        fallback: Arc<dyn TextEmbedder>,
        retry_after: Duration,
        clock: Arc<dyn Clock>,
    ) -> Self {
        Self {
            model_id: model_id.to_string(),
            embed_model,
            fallback,
            retry_after,
            clock,
            state: Mutex::new(State::default()),
        }
    }

    fn state(&self) -> std::sync::MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|p| p.into_inner())
    }

    /// The vector space's id: the fallback's while the model is failed, else `model:<modelId>`.
    pub fn id(&self) -> String {
        if self.state().failed_at.is_some() {
            split_space(&self.fallback.space()).0
        } else {
            format!("model:{}", self.model_id)
        }
    }

    pub fn version(&self) -> i32 {
        if self.state().failed_at.is_some() {
            split_space(&self.fallback.space()).1
        } else {
            1
        }
    }

    /// Whether the model (rather than the fallback) answers. Unknown before the first call.
    pub fn using_model(&self) -> bool {
        let s = self.state();
        s.failed_at.is_none() && s.model_dimension.is_some()
    }

    fn ask_model(&self, texts: &[String]) -> Result<Vec<Vec<f32>>, String> {
        // The runtime rejects blank input; a blank text embeds to the zero vector.
        let non_blank: Vec<usize> = (0..texts.len())
            .filter(|&i| !crate::consolidate::kt::is_blank(&texts[i]))
            .collect();
        let answered = if non_blank.is_empty() {
            Vec::new()
        } else {
            let asked: Vec<String> = non_blank.iter().map(|&i| texts[i].clone()).collect();
            (self.embed_model)(&asked)?
        };
        if answered.len() != non_blank.len() {
            return Err(format!(
                "{} returned {} embeddings for {} inputs",
                self.model_id,
                answered.len(),
                non_blank.len()
            ));
        }
        let mut state = self.state();
        let width = answered.first().map(Vec::len).or(state.model_dimension);
        if !answered.iter().all(|v| Some(v.len()) == width) {
            return Err(format!(
                "{} returned embeddings of differing widths",
                self.model_id
            ));
        }
        if width.is_some() && state.model_dimension.is_none() {
            state.model_dimension = width;
        }
        if width.is_some() && width != state.model_dimension {
            return Err(format!(
                "{} changed width from {:?} to {:?}",
                self.model_id, state.model_dimension, width
            ));
        }
        let zero = state
            .model_dimension
            .unwrap_or_else(|| self.fallback.dimension());
        drop(state);
        let mut out: Vec<Vec<f32>> = vec![vec![0.0; zero]; texts.len()];
        for (&i, vector) in non_blank.iter().zip(answered.iter()) {
            out[i] = normalized(vector);
        }
        Ok(out)
    }
}

impl TextEmbedder for ModelTextEmbedder {
    fn space(&self) -> String {
        format!("{}@{}/{}", self.id(), self.version(), self.dimension())
    }

    fn dimension(&self) -> usize {
        let s = self.state();
        if s.failed_at.is_some() {
            self.fallback.dimension()
        } else {
            s.model_dimension
                .unwrap_or_else(|| self.fallback.dimension())
        }
    }

    fn embed(&self, texts: &[String]) -> Vec<Vec<f32>> {
        if texts.is_empty() {
            return Vec::new();
        }
        {
            let mut s = self.state();
            if s.failed_at
                .is_some_and(|at| self.clock.elapsed().saturating_sub(at) >= self.retry_after)
            {
                s.failed_at = None;
            }
        }
        if self.state().failed_at.is_none() {
            match self.ask_model(texts) {
                Ok(vectors) => {
                    let s = self.state();
                    if s.model_dimension.is_some() {
                        return vectors;
                    }
                    // Only blank texts so far: no width to report yet, so answer in the fallback space shape.
                    return texts
                        .iter()
                        .map(|_| vec![0.0; self.fallback.dimension()])
                        .collect();
                }
                Err(_) => {
                    self.state().failed_at = Some(self.clock.elapsed());
                }
            }
        }
        self.fallback.embed(texts)
    }
}
