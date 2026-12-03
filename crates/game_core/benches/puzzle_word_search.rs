//! Word Search and Memory Match generation.
//! Run with `cargo bench -p game_core --bench puzzle_word_search`.

use criterion::{BenchmarkId, Criterion, criterion_group, criterion_main};
use game_core::games::memory::{Memory, MemoryConfig, MemoryMode};
use game_core::games::word_search::{WordSearch, WordSearchConfig};
use game_core::puzzle::PuzzleDifficulty;
use std::hint::black_box;

const LEVELS: [PuzzleDifficulty; 3] =
    [PuzzleDifficulty::Easy, PuzzleDifficulty::Medium, PuzzleDifficulty::Hard];

fn word_search(c: &mut Criterion) {
    let mut group = c.benchmark_group("word_search_generate");
    for difficulty in LEVELS {
        let config = WordSearchConfig::new(difficulty, None).unwrap();
        let mut seed = 0u64;
        group.bench_with_input(
            BenchmarkId::from_parameter(difficulty.id()),
            &config,
            |b, &config| {
                b.iter(|| {
                    seed += 1;
                    black_box(WordSearch::new(config, seed))
                })
            },
        );
    }
    group.finish();
}

fn memory(c: &mut Criterion) {
    let config = MemoryConfig::new(PuzzleDifficulty::Hard, MemoryMode::Solo).unwrap();
    let mut seed = 0u64;
    c.bench_function("memory_deal/hard", |b| {
        b.iter(|| {
            seed += 1;
            black_box(Memory::new(config, seed))
        })
    });
}

criterion_group!(benches, word_search, memory);
criterion_main!(benches);
