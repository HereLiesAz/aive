//! Zero-dependency deterministic PRNG (SplitMix64).

/// SplitMix64. Never use `thread_rng` inside the core.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DetRng(u64);

impl DetRng {
    /// Creates a generator from a seed.
    pub const fn new(seed: u64) -> Self {
        Self(seed)
    }

    /// Next 64 random bits.
    pub fn next_u64(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    /// A float in `[0, 1)` with 24 bits of precision (exact in `f32`).
    pub fn unit_f32(&mut self) -> f32 {
        ((self.next_u64() >> 40) as u32) as f32 / ((1u32 << 24) as f32)
    }

    /// The internal state, for checkpointing.
    pub const fn state(&self) -> u64 {
        self.0
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn known_splitmix64_vector() {
        // Reference outputs for seed 0 (SplitMix64 test vectors).
        let mut r = DetRng::new(0);
        assert_eq!(r.next_u64(), 0xE220_A839_7B1D_CDAF);
        assert_eq!(r.next_u64(), 0x6E78_9E6A_A1B9_65F4);
    }

    #[test]
    fn same_seed_same_stream_and_unit_range() {
        let mut a = DetRng::new(424_242);
        let mut b = DetRng::new(424_242);
        for _ in 0..1000 {
            let x = a.unit_f32();
            assert_eq!(x.to_bits(), b.unit_f32().to_bits());
            assert!((0.0..1.0).contains(&x));
        }
    }
}
