//! Deterministic randomness.
//!
//! Every random choice (AI tie-breaks, dice, shuffles, puzzle generation) uses
//! `GameRng`, a ChaCha8 generator. Unlike `StdRng`/`SmallRng`, its output is
//! fixed across platforms and crate versions, so the server and the apps can
//! replay the same seed and get the same game.

use rand::SeedableRng;
use rand_chacha::ChaCha8Rng;

pub type GameRng = ChaCha8Rng;

pub fn seeded(seed: u64) -> GameRng {
    ChaCha8Rng::seed_from_u64(seed)
}

/// Mixes a base seed with a stream id, so independent uses of one seed
/// (e.g. the AI and the dice) don't share a sequence.
pub fn derive_seed(seed: u64, stream: u64) -> u64 {
    // SplitMix64 finaliser: cheap and well distributed.
    let mut z = seed ^ stream.wrapping_mul(0x9E37_79B9_7F4A_7C15);
    z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
    z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
    z ^ (z >> 31)
}
