//! The hashes of text that banks of schema 4 and before hold, and procedure banks of version 0: over UTF-16 units, as Kotlin made them. Nothing
//! writes them any more. A bank being brought up is read with them ([`super::store`], [`crate::habits::store`]), to tell what a hash was made from.

/// What [`super::codec::text_hash`] was: Java's `String.hashCode`, `31 * h + unit` over the UTF-16 units, wrapping at 32 bits.
pub fn text_hash(text: &str) -> i32 {
    text.encode_utf16().fold(0i32, |hash, unit| {
        hash.wrapping_mul(31).wrapping_add(i32::from(unit))
    })
}

/// How a receipt's key ended in [`text_hash`].
pub fn text_hash_hex(text: &str) -> String {
    format!("{:x}", text_hash(text))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Expected values computed by the JVM (`String.hashCode`).
    #[test]
    fn the_hash_is_the_one_the_jvm_made() {
        assert_eq!(text_hash(""), 0);
        assert_eq!(text_hash("a"), 97);
        assert_eq!(text_hash("hello"), 99_162_322);
        assert_eq!(text_hash("The quick brown fox"), -1_739_336_029);
        assert_eq!(text_hash("héllo \u{1F600} wörld"), -22_170_944);
        assert_eq!(text_hash_hex(""), "0");
        assert_eq!(text_hash_hex("The quick brown fox"), "9853d6a3");
    }
}
