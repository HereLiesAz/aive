//! Canonical FNV-1a hashing. Floats hash by `to_bits()` with `-0.0` folded to
//! `+0.0`, so a refactor that changes numeric output changes the hash.

/// FNV-1a 64-bit offset basis; start every hash chain from this.
pub const FNV_OFFSET: u64 = 0xCBF2_9CE4_8422_2325;
const FNV_PRIME: u64 = 0x0100_0000_01B3;

fn mix(mut hash: u64, bytes: &[u8]) -> u64 {
    for &b in bytes {
        hash ^= u64::from(b);
        hash = hash.wrapping_mul(FNV_PRIME);
    }
    hash
}

/// Hashes floats canonically (`-0.0` becomes `+0.0`; NaN payloads are kept).
pub fn hash_f32_slice(mut hash: u64, values: &[f32]) -> u64 {
    for &v in values {
        let canonical = if v == 0.0 { 0.0_f32 } else { v };
        hash = mix(hash, &canonical.to_bits().to_le_bytes());
    }
    hash
}

/// Hashes `u64`s (little-endian).
pub fn hash_u64_slice(mut hash: u64, values: &[u64]) -> u64 {
    for &v in values {
        hash = mix(hash, &v.to_le_bytes());
    }
    hash
}

/// Hashes `u32`s (little-endian).
pub fn hash_u32_slice(mut hash: u64, values: &[u32]) -> u64 {
    for &v in values {
        hash = mix(hash, &v.to_le_bytes());
    }
    hash
}

/// Hashes raw bytes.
pub fn hash_u8_slice(hash: u64, values: &[u8]) -> u64 {
    mix(hash, values)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn negative_zero_hashes_like_positive_zero() {
        assert_eq!(
            hash_f32_slice(FNV_OFFSET, &[-0.0]),
            hash_f32_slice(FNV_OFFSET, &[0.0])
        );
    }

    #[test]
    fn distinct_values_and_order_matter() {
        let a = hash_f32_slice(FNV_OFFSET, &[1.0, 2.0]);
        assert_ne!(a, hash_f32_slice(FNV_OFFSET, &[2.0, 1.0]));
        assert_ne!(a, hash_f32_slice(FNV_OFFSET, &[1.0, 2.5]));
    }

    #[test]
    fn fnv1a_known_vector() {
        // FNV-1a 64 of "a" is af63dc4c8601ec8c.
        assert_eq!(hash_u8_slice(FNV_OFFSET, b"a"), 0xAF63_DC4C_8601_EC8C);
    }
}
