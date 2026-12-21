//! Kotlin's `kotlin.random.Random(seed: Int)`: the `XorWowRandom` the standard library builds from one integer seed,
//! which the world's seeded shapes (`spatialHyphaPoints`, the creatures) draw from. Only what they use is here:
//! `next_float` (`Random.nextFloat`, 24 bits).
//!
//! Checked against the Kotlin standard library itself: `tests/kotlin_random.rs` holds the first floats of five seeds,
//! printed by `kotlin-stdlib` (`scripts/gen-jvm-trig-fixture.java` documents how the JVM numbers are made).

/// `XorWowRandom`'s state.
#[derive(Clone, Debug)]
pub struct KotlinRandom {
    x: i32,
    y: i32,
    z: i32,
    w: i32,
    v: i32,
    addend: i32,
}

impl KotlinRandom {
    /// `Random(seed)`: `XorWowRandom(seed, seed shr 31)`.
    pub fn new(seed: i32) -> Self {
        let seed2 = seed >> 31;
        let mut r = Self {
            x: seed,
            y: seed2,
            z: 0,
            w: 0,
            v: !seed,
            addend: (seed << 10) ^ ((seed2 as u32) >> 4) as i32,
        };
        // Kotlin stirs the state with 64 draws before the first one is used.
        for _ in 0..64 {
            r.next_int();
        }
        r
    }

    /// `nextInt()`.
    pub fn next_int(&mut self) -> i32 {
        let mut t = self.x;
        t ^= ((t as u32) >> 2) as i32;
        self.x = self.y;
        self.y = self.z;
        self.z = self.w;
        let v0 = self.v;
        self.w = v0;
        t = (t ^ (t << 1)) ^ v0 ^ (v0 << 4);
        self.v = t;
        self.addend = self.addend.wrapping_add(362_437);
        t.wrapping_add(self.addend)
    }

    /// `nextBits(bits)`: the top `bits` bits of the next int (one draw whatever `bits` is, as in Kotlin).
    fn next_bits(&mut self, bits: u32) -> i32 {
        let r = self.next_int() as u32;
        if bits == 0 {
            0
        } else {
            (r >> (32 - bits)) as i32
        }
    }

    /// `nextBoolean()`.
    pub fn next_boolean(&mut self) -> bool {
        self.next_bits(1) != 0
    }

    /// `nextInt(from, until)` for `from < until` and a range that fits an `i32`.
    pub fn next_int_range(&mut self, from: i32, until: i32) -> i32 {
        assert!(from < until && until.checked_sub(from).is_some(), "a range");
        let n = until - from;
        let rnd = if n.isolate_lowest_one() == n {
            self.next_bits(31 - n.leading_zeros())
        } else {
            loop {
                let bits = ((self.next_int() as u32) >> 1) as i32;
                let v = bits % n;
                if bits.wrapping_sub(v).wrapping_add(n - 1) >= 0 {
                    break v;
                }
            }
        };
        from + rnd
    }

    /// `nextInt(until)`.
    pub fn next_int_below(&mut self, until: i32) -> i32 {
        self.next_int_range(0, until)
    }

    /// `nextFloat()`: the top 24 bits over 2^24.
    pub fn next_float(&mut self) -> f32 {
        let bits = (self.next_int() as u32) >> 8;
        bits as f32 / (1u32 << 24) as f32
    }
}

/// `spatialSeed`: FNV-1a over the UTF-16 code units of `key`, as a wrapping `i32`.
pub fn spatial_seed(key: &str) -> i32 {
    let mut hash = 0x811c_9dc5_u32 as i32;
    for unit in key.encode_utf16() {
        hash = (hash ^ i32::from(unit)).wrapping_mul(0x0100_0193);
    }
    hash
}
