//! `KotlinRandom` against what `kotlin-stdlib` 2.4.21 printed for `Random(seed).nextFloat()` (as `f32` bits), four draws each.

use aive_core::kotlin_random::{spatial_seed, KotlinRandom};

#[test]
fn the_first_floats_match_the_kotlin_standard_library() {
    let golden: [(i32, [u32; 4]); 5] = [
        (0, [1057797314, 1051196764, 1062817431, 1059671659]),
        (1, [1041175720, 1059369221, 1063293768, 1059108403]),
        (-1, [1064258669, 1060994104, 1057061416, 1051046064]),
        (123456789, [1059488668, 1043293860, 1051493344, 1046405456]),
        (i32::MIN, [1063522068, 1064166548, 1056667794, 1055317508]),
    ];
    for (seed, bits) in golden {
        let mut r = KotlinRandom::new(seed);
        for (i, want) in bits.iter().enumerate() {
            assert_eq!(r.next_float().to_bits(), *want, "seed {seed}, draw {i}");
        }
    }
}

#[test]
fn spatial_seed_is_fnv_1a_over_utf16_units() {
    // 0x811c9dc5 for the empty key; "a" is (0x811c9dc5 ^ 0x61) * 0x01000193.
    assert_eq!(spatial_seed(""), 0x811c_9dc5_u32 as i32);
    assert_eq!(
        spatial_seed("a"),
        ((0x811c_9dc5_u32 ^ 0x61).wrapping_mul(0x0100_0193)) as i32
    );
    // A character outside the BMP is two UTF-16 units, as in Kotlin.
    assert_ne!(spatial_seed("\u{1F600}"), spatial_seed("\u{FF5E}"));
}
