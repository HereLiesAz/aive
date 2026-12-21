//! The one ONNX Runtime environment of the process, shared by the MiniLM embedder and the generative specialists (ONNX Runtime allows
//! one environment per process: "only one environment is allowed per process").

#[cfg(feature = "specialists")]
use std::path::Path;
use std::path::PathBuf;
use std::sync::Mutex;

static ENVIRONMENT: Mutex<Option<ort::environment::Environment>> = Mutex::new(None);
static LIBRARY: Mutex<Option<PathBuf>> = Mutex::new(None);

/// Names the ONNX Runtime library the environment is made from (a host that bundles it, as the apps do, rather than
/// `ORT_DYLIB_PATH` or the loader's search). Only the first environment of the process takes it, so this must come before the first
/// session; it fails when the library cannot be loaded, before anything panics.
#[cfg(feature = "specialists")]
pub(crate) fn use_library(library: &Path) -> Result<(), String> {
    *LIBRARY.lock().unwrap_or_else(|p| p.into_inner()) = Some(library.to_path_buf());
    shared_environment().map(|_| ())
}

pub(crate) fn shared_environment() -> Result<ort::environment::Environment, String> {
    let mut slot = ENVIRONMENT.lock().unwrap_or_else(|p| p.into_inner());
    if slot.is_none() {
        let library = LIBRARY.lock().unwrap_or_else(|p| p.into_inner()).clone();
        let builder = match library {
            Some(path) => ort::environment::init_from(&path)
                .map_err(|e| format!("{}: {e}", path.display()))?,
            None => ort::environment::init(),
        };
        *slot = Some(
            builder
                .with_name("aive-memory")
                .build()
                .map_err(|e| e.to_string())?,
        );
    }
    Ok(slot.as_ref().expect("just made").clone())
}
