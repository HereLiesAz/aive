//! The one ONNX Runtime environment of the process, shared by the MiniLM embedder and the generative specialists (ONNX Runtime allows
//! one environment per process: "only one environment is allowed per process").

use std::sync::Mutex;

pub(crate) fn shared_environment() -> Result<ort::environment::Environment, String> {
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
