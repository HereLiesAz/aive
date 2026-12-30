//! The queen (`aive_queen`) as the app calls her. One export for all of her, so porting a rule changes neither the
//! bindings nor the ABI.

use crate::FfiError;

/// Runs the queen's operation `op` on `json` and returns its JSON.
#[uniffi::export]
pub fn queen_call(op: String, json: String) -> Result<String, FfiError> {
    aive_queen::call(&op, &json).map_err(|reason| FfiError::Queen { reason })
}
