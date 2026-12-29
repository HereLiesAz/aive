//! The one ONNX Runtime environment of the process (ONNX Runtime allows one per process: "only one environment is allowed per process"),
//! which the MiniLM embedder's sessions are made in.

use std::sync::Mutex;

static ENVIRONMENT: Mutex<Option<ort::environment::Environment>> = Mutex::new(None);

pub(crate) fn shared_environment() -> Result<ort::environment::Environment, String> {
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
