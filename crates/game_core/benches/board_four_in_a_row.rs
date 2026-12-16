//! Four in a Row AI move time. PLAN.md §8 budgets: Easy < 50 ms, Medium ≤ 300 ms, Hard ≤ 1 s.

use criterion::{Criterion, criterion_group, criterion_main};
use game_core::Rules;
use game_core::games::four_in_a_row::FourInARow;
use game_core::rng::seeded;
use game_core::session::{AiPlayer, Difficulty};
use std::hint::black_box;

fn positions() -> [(&'static str, FourInARow); 3] {
    [
        ("opening", FourInARow::new()),
        ("early", FourInARow::from_moves(&[3, 3, 2, 4, 4]).unwrap()),
        ("middlegame", FourInARow::from_moves(&[3, 2, 3, 3, 4, 4, 2, 5, 5, 1, 1, 4]).unwrap()),
    ]
}

fn bench(c: &mut Criterion) {
    let mut group = c.benchmark_group("four_in_a_row");
    group.sample_size(10);
    for (name, pos) in positions() {
        assert!(!pos.outcome().is_over());
        for d in [Difficulty::Easy, Difficulty::Medium, Difficulty::Hard] {
            group.bench_function(format!("{}/{name}", d.id()), |b| {
                let mut rng = seeded(1);
                b.iter(|| black_box(pos.choose_move(d, &mut rng)))
            });
        }
    }
    group.finish();
}

criterion_group!(benches, bench);
criterion_main!(benches);
