//! What an import makes of an id (Kotlin `MemoryAdditiveImport.kt`).
//!
//! A record that comes in altered is added under `imp-<mark>:<id>`, where `<mark>` is the content mark of the record as it came. So
//! the id says which record this is a version of and which version. A device that syncs gets its own record back under such an id
//! from a device that holds another version under the same id; knowing where the id came from lets it be matched and discarded.

/// The parts of an id an import made.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct ImportedId<'a> {
    /// The content mark of the record as it came in: FNV-1a in base 36.
    pub mark: &'a str,
    /// The id it had where it came from, which may itself be one an import made.
    pub base: &'a str,
}

/// The mark and first id of `id`; `None` when no import made it.
pub fn imported_id(id: &str) -> Option<ImportedId<'_>> {
    let (mark, base) = id.strip_prefix("imp-")?.split_once(':')?;
    let is_mark = !mark.is_empty()
        && mark
            .bytes()
            .all(|byte| byte.is_ascii_digit() || byte.is_ascii_lowercase());
    (is_mark && !base.is_empty()).then_some(ImportedId { mark, base })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_import_id_names_its_mark_and_the_id_it_had() {
        assert_eq!(
            imported_id("imp-1a2b:node-7"),
            Some(ImportedId {
                mark: "1a2b",
                base: "node-7"
            })
        );
        // Imported twice over: one layer at a time, and the rest keeps its colons.
        assert_eq!(
            imported_id("imp-9:imp-8:node:7"),
            Some(ImportedId {
                mark: "9",
                base: "imp-8:node:7"
            })
        );
    }

    #[test]
    fn any_other_id_is_no_import() {
        for id in [
            "node-7",
            "imp-",
            "imp-:a",
            "imp-1a",
            "imp-1a:",
            "imp-A B:x",
            "simp-1:x",
        ] {
            assert_eq!(imported_id(id), None, "{id}");
        }
    }
}
