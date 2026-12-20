//! Generates the Kotlin bindings from the built library (`--library` mode).
//! Needs `--features bindgen`; see `docs/NATIVE-LIBRARIES.md`.
fn main() {
    uniffi::uniffi_bindgen_main()
}
