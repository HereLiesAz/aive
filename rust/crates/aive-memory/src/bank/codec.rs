//! The byte-level encodings of a bank: vector blobs, and the hashes of text that ids, file names and saved vectors carry. Both hashes are
//! 64-bit FNV-1a over UTF-8, as the text table's own key is ([`super::text`]). Kotlin works out the same two (`StableHash.kt`).

use super::model::{MemoryError, Result};
use super::text::text_key;

/// FNV-1a over the UTF-8 of `text`, as lowercase hex: the end of an id made from what it says, and of a bank's file name.
pub fn stable_hash(text: &str) -> String {
    format!("{:x}", text_key(text))
}

/// The hash a bank finds a text by, and that a saved vector keeps of the text it was made from (`memory_vector.text_hash`): [`stable_hash`]'s 64
/// bits folded into 32.
pub fn text_hash(text: &str) -> i32 {
    fold(text_key(text))
}

/// 64 bits of hash in 32.
pub(super) fn fold(key: i64) -> i32 {
    (key ^ (key >> 32)) as i32
}

/// Kotlin `Int.toString(16)`: signed, lowercase.
pub fn int_to_hex(value: i32) -> String {
    if value < 0 {
        format!("-{:x}", (value as i64).unsigned_abs())
    } else {
        format!("{value:x}")
    }
}

/// Java `Float.toString` (what Kotlin's `Float.toString()` prints; JDK 19 and later print the shortest digits that identify the value):
/// plain decimal from `1e-3` up to `1e7` with at least one fractional digit, otherwise `d.dddE±n`.
pub fn java_f32_string(value: f32) -> String {
    if value.is_nan() {
        return "NaN".into();
    }
    if value.is_infinite() {
        return if value > 0.0 { "Infinity" } else { "-Infinity" }.into();
    }
    if value == 0.0 {
        return if value.is_sign_negative() {
            "-0.0"
        } else {
            "0.0"
        }
        .into();
    }
    let sign = if value < 0.0 { "-" } else { "" };
    // Rust's `{:e}` gives the shortest round-trip digits as `d.ddde±n`.
    let sci = format!("{:e}", value.abs());
    let (mantissa, exponent) = sci.split_once('e').expect("exponent");
    let exponent: i32 = exponent.parse().expect("exponent digits");
    let digits: String = mantissa.chars().filter(|c| *c != '.').collect();
    let abs = value.abs();
    if (1e-3..1e7).contains(&abs) {
        let point = exponent + 1;
        let body = if point <= 0 {
            format!("0.{}{}", "0".repeat((-point) as usize), digits)
        } else if point as usize >= digits.len() {
            format!("{}{}.0", digits, "0".repeat(point as usize - digits.len()))
        } else {
            format!(
                "{}.{}",
                &digits[..point as usize],
                &digits[point as usize..]
            )
        };
        format!("{sign}{body}")
    } else {
        let frac = if digits.len() > 1 { &digits[1..] } else { "0" };
        format!("{sign}{}.{frac}E{exponent}", &digits[..1])
    }
}

/// `VectorCodec.Format` tag bytes.
const TAG_FLOAT32: u8 = 1;
const TAG_INT8: u8 = 3;

/// `VectorCodec.encode(vector)` in the float32 format: the tag byte 1, then little-endian components.
pub fn encode_vector(vector: &[f32]) -> Vec<u8> {
    let mut out = Vec::with_capacity(1 + vector.len() * 4);
    out.push(TAG_FLOAT32);
    for v in vector {
        out.extend_from_slice(&v.to_bits().to_le_bytes());
    }
    out
}

/// `VectorCodec.encode(vector, Int8)`: the tag byte 3, a little-endian float scale, then one signed
/// byte per dimension of the *normalized* vector (the scalar quantization `QuantizedVectorIndex` uses).
pub fn encode_vector_int8(vector: &[f32]) -> Vec<u8> {
    let unit = normalized(vector);
    let mut largest = 0f32;
    for v in &unit {
        largest = largest.max(v.abs());
    }
    let (step, codes): (f32, Vec<u8>) = if largest == 0.0 {
        (0.0, vec![0; unit.len()])
    } else {
        let step = largest / 127.0;
        (
            step,
            unit.iter()
                .map(|v| kotlin_round(v / step) as i8 as u8)
                .collect(),
        )
    };
    let mut out = Vec::with_capacity(5 + codes.len());
    out.push(TAG_INT8);
    out.extend_from_slice(&step.to_bits().to_le_bytes());
    out.extend_from_slice(&codes);
    out
}

/// Kotlin's `Float.roundToInt()`: round half up (toward positive infinity).
fn kotlin_round(v: f32) -> i32 {
    (v + 0.5).floor() as i32
}

/// `VectorCodec.decode`. An unreadable blob is an error; the store treats that as a cache miss.
pub fn decode_vector(bytes: &[u8]) -> Result<Vec<f32>> {
    let bad = |m: &str| MemoryError::Corrupt(m.to_string());
    match bytes.first() {
        None => Err(bad("Empty vector blob")),
        Some(&TAG_FLOAT32) => {
            if !(bytes.len() - 1).is_multiple_of(4) {
                return Err(bad("Truncated float32 vector blob"));
            }
            let (chunks, _) = bytes[1..].as_chunks::<4>();
            Ok(chunks
                .iter()
                .map(|c| f32::from_bits(u32::from_le_bytes(*c)))
                .collect())
        }
        Some(&TAG_INT8) => {
            if bytes.len() < 5 {
                return Err(bad("Truncated int8 vector blob"));
            }
            let step = f32::from_bits(u32::from_le_bytes([bytes[1], bytes[2], bytes[3], bytes[4]]));
            Ok(bytes[5..]
                .iter()
                .map(|b| (*b as i8) as f32 * step)
                .collect())
        }
        Some(other) => Err(MemoryError::Corrupt(format!(
            "Unknown vector blob format {other}"
        ))),
    }
}

/// The cosine of `unit`, of length one, and a saved vector, read as it lies. None when they are of different sizes or it cannot be read.
pub fn cosine(unit: &[f32], bytes: &[u8]) -> Option<f32> {
    let (sum, size) = if bytes.first() == Some(&TAG_INT8) {
        // What one step is worth is no matter to a cosine.
        let codes = bytes.get(5..).filter(|c| c.len() == unit.len())?;
        let mut size = 0i32;
        let mut sum = 0f32;
        for (x, code) in unit.iter().zip(codes) {
            let code = *code as i8;
            sum += x * f32::from(code);
            size += i32::from(code) * i32::from(code);
        }
        (sum, size as f32)
    } else {
        let vector = decode_vector(bytes)
            .ok()
            .filter(|v| v.len() == unit.len())?;
        let sum = unit.iter().zip(&vector).map(|(x, y)| x * y).sum();
        (sum, vector.iter().map(|y| y * y).sum())
    };
    Some(if size > 0.0 { sum / size.sqrt() } else { 0.0 })
}

/// A unit-length copy of `vector`; a zero vector stays zero (`normalized`). The sum is a double, as in Kotlin.
pub fn normalized(vector: &[f32]) -> Vec<f32> {
    let mut sum = 0.0f64;
    for v in vector {
        sum += (*v * *v) as f64;
    }
    if sum == 0.0 {
        return vector.to_vec();
    }
    let scale = (1.0 / sum.sqrt()) as f32;
    vector.iter().map(|v| v * scale).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// FNV-1a worked out from its definition, one byte at a time.
    fn fnv(bytes: &[u8]) -> u64 {
        bytes.iter().fold(0xcbf2_9ce4_8422_2325, |hash, byte| {
            (hash ^ u64::from(*byte)).wrapping_mul(0x0100_0000_01b3)
        })
    }

    #[test]
    fn hashes_are_fnv_over_the_bytes_of_the_text() {
        // The published test vectors of FNV-1a/64.
        assert_eq!(stable_hash(""), "cbf29ce484222325");
        assert_eq!(stable_hash("a"), "af63dc4c8601ec8c");
        assert_eq!(stable_hash("foobar"), "85944171f73967e8");
        for text in ["", "hello", "é", "héllo \u{1F600} wörld", "日本語"] {
            let hash = fnv(text.as_bytes());
            assert_eq!(stable_hash(text), format!("{hash:x}"), "{text}");
            let folded = (hash >> 32) as u32 ^ hash as u32;
            assert_eq!(text_hash(text) as u32, folded, "{text}");
        }
        // The same values are pinned in Kotlin (`StableHashTest`).
        assert_eq!(stable_hash("héllo \u{1F600} wörld"), "45b59458607fcae5");
        assert_eq!(text_hash("héllo \u{1F600} wörld"), 634019517);
        assert_eq!(text_hash(""), 1339080641);
        assert_eq!(text_hash("hello"), 614098253);
    }

    #[test]
    fn signed_hex_keeps_its_sign() {
        assert_eq!(int_to_hex(99_162_322), "5e918d2");
        assert_eq!(int_to_hex(-255), "-ff");
    }

    #[test]
    fn java_float_strings() {
        for (v, s) in [
            (1.0f32, "1.0"),
            (0.5, "0.5"),
            (0.001, "0.001"),
            (0.000_1, "1.0E-4"),
            (1.0e7, "1.0E7"),
            (9_999_999.0, "9999999.0"),
            (123_456.7, "123456.7"),
            (0.88, "0.88"),
            (-2.5, "-2.5"),
            (0.0, "0.0"),
            (3.4028235e38, "3.4028235E38"),
            (1.0e-10, "1.0E-10"),
        ] {
            assert_eq!(java_f32_string(v), s, "{v}");
        }
    }

    #[test]
    fn float32_blob_round_trips_little_endian() {
        let v = [1.0f32, -0.5, 0.25];
        let bytes = encode_vector(&v);
        assert_eq!(bytes[0], 1);
        assert_eq!(&bytes[1..5], &1.0f32.to_le_bytes());
        assert_eq!(decode_vector(&bytes).unwrap(), v);
        assert!(decode_vector(&[]).is_err());
        assert!(decode_vector(&[2, 0, 0, 0, 0]).is_err());
        assert!(decode_vector(&[1, 0, 0]).is_err());
    }

    #[test]
    fn int8_blob_decodes_to_an_approximation() {
        let v = [3.0f32, 4.0];
        let bytes = encode_vector_int8(&v);
        assert_eq!(bytes[0], 3);
        let back = decode_vector(&bytes).unwrap();
        assert!((back[0] - 0.6).abs() < 0.01 && (back[1] - 0.8).abs() < 0.01);
    }
}
