//! Sudoku generation must stay under 50 ms per puzzle in release (PLAN.md §8).
//! Run with `cargo bench -p game_core --bench puzzle_sudoku`.

use criterion::{BenchmarkId, Criterion, criterion_group, criterion_main};
use game_core::games::sudoku::{Sudoku, SudokuConfig};
use game_core::puzzle::PuzzleDifficulty;
use std::hint::black_box;

fn generate(c: &mut Criterion) {
    let mut group = c.benchmark_group("sudoku_generate");
    for difficulty in [
        PuzzleDifficulty::Easy,
        PuzzleDifficulty::Medium,
        PuzzleDifficulty::Hard,
        PuzzleDifficulty::Expert,
    ] {
        let config = SudokuConfig::new(difficulty).unwrap();
        // A new seed every iteration, so the mean covers easy and unlucky seeds.
        let mut seed = 0u64;
        group.bench_with_input(
            BenchmarkId::from_parameter(difficulty.id()),
            &config,
            |b, &config| {
                b.iter(|| {
                    seed += 1;
                    black_box(Sudoku::new(config, seed))
                })
            },
        );
    }
    group.finish();
}

criterion_group!(benches, generate);
criterion_main!(benches);
