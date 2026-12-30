//! Writes the bank that `tests/rust_fixture.rs` and the Kotlin `RustBankFixtureTest` open, in the current schema:
//! `cargo run --locked -p aive-memory --example write_rust_fixture -- <file that does not exist yet>`.

use aive_memory::bank::store::SqlMemoryStore;
use std::path::Path;

#[path = "../tests/fixtures/generator/rust_bank.rs"]
mod rust_bank;

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let path = std::env::args()
        .nth(1)
        .ok_or("name the file to write the bank to")?;
    let path = Path::new(&path);
    if path.exists() {
        return Err(format!("{} is there already", path.display()).into());
    }
    let store = SqlMemoryStore::open(path, false)?;
    rust_bank::build(&store);
    Ok(())
}
