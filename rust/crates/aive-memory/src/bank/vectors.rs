//! The bank's vectors, stored once. Many memories say the same words, and a tag says those of its own record, so a vector is a row of its own
//! (`memory_vector_bytes`), found by a hash of its bytes, and a memory or a tag names it by number.

use super::codec::fold;
use super::model::Result;
use super::text::{hash_after, Name};
use rusqlite::{params, Connection};
use std::collections::BTreeSet;

/// The hash a vector is found by.
fn key_of(space: Name, bytes: &[u8]) -> i32 {
    fold(hash_after(hash_after(0, &space.to_le_bytes()), bytes))
}

/// The number of the vector `bytes` of `space`, which the bank holds from now on.
pub(super) fn put(conn: &Connection, space: Name, bytes: &[u8]) -> Result<i64> {
    let key = key_of(space, bytes);
    let mut alike = conn.prepare_cached(
        "SELECT v, space, bytes FROM memory_vector_key JOIN memory_vector_bytes USING (v) WHERE key = ?",
    )?;
    let mut rows = alike.query([key])?;
    while let Some(row) = rows.next()? {
        if row.get::<_, Name>(1)? == space && row.get_ref(2)?.as_blob()? == bytes {
            return Ok(row.get(0)?);
        }
    }
    let v = conn
        .prepare_cached("INSERT INTO memory_vector_bytes(space, bytes) VALUES (?, ?)")?
        .insert(params![space, bytes])?;
    conn.prepare_cached("INSERT INTO memory_vector_key(key, v) VALUES (?, ?)")?
        .execute(params![key, v])?;
    Ok(v)
}

/// Takes out those of `replaced` that nothing is at any more.
pub(super) fn drop_unnamed(conn: &Connection, mut replaced: BTreeSet<i64>) -> Result<()> {
    for table in ["memory_vector", "memory_tag"] {
        if replaced.is_empty() {
            return Ok(());
        }
        let mut stmt = conn.prepare(&format!("SELECT v FROM {table}"))?;
        let mut rows = stmt.query([])?;
        while let Some(row) = rows.next()? {
            replaced.remove(&row.get(0)?);
        }
    }
    for v in replaced {
        let (space, bytes): (Name, Vec<u8>) = conn.query_row(
            "SELECT space, bytes FROM memory_vector_bytes WHERE v = ?",
            [v],
            |r| Ok((r.get(0)?, r.get(1)?)),
        )?;
        conn.execute(
            "DELETE FROM memory_vector_key WHERE key = ? AND v = ?",
            params![key_of(space, &bytes), v],
        )?;
        conn.execute("DELETE FROM memory_vector_bytes WHERE v = ?", [v])?;
    }
    Ok(())
}
