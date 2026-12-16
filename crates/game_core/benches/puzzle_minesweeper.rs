//! Minesweeper board generation (mines are placed on the first reveal).
//! Run with `cargo bench -p game_core --bench puzzle_minesweeper`.

use criterion::{BenchmarkId, Criterion, criterion_group, criterion_main};
use game_core::games::minesweeper::{Minesweeper, MinesweeperConfig};
use std::hint::black_box;

fn first_reveal(c: &mut Criterion) {
    let mut group = c.benchmark_group("minesweeper_first_reveal");
    for (name, config) in [
        ("easy", MinesweeperConfig::easy()),
        ("medium", MinesweeperConfig::medium()),
        ("hard", MinesweeperConfig::hard()),
        ("easy_no_guess", MinesweeperConfig::easy().with_no_guess(true)),
        ("medium_no_guess", MinesweeperConfig::medium().with_no_guess(true)),
        ("hard_no_guess", MinesweeperConfig::hard().with_no_guess(true)),
    ] {
        let mut seed = 0u64;
        group.bench_with_input(BenchmarkId::from_parameter(name), &config, |b, &config| {
            b.iter(|| {
                seed += 1;
                let mut game = Minesweeper::new(config, seed);
                let size = config.size();
                game.reveal(size.rows / 2, size.cols / 2, 0).unwrap();
                black_box(game)
            })
        });
    }
    group.finish();
}

criterion_group!(benches, first_reveal);
criterion_main!(benches);
