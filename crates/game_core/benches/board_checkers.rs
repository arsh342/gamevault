//! Checkers AI move time. PLAN.md §8 budgets: Easy < 50 ms, Medium ≤ 300 ms, Hard ≤ 1 s.

use criterion::{Criterion, criterion_group, criterion_main};
use game_core::Rules;
use game_core::games::checkers::Checkers;
use game_core::rng::seeded;
use game_core::session::{AiPlayer, Difficulty};
use std::hint::black_box;

/// The opening, and the position after `plies` random-ish (seeded Easy) moves.
fn positions() -> Vec<(&'static str, Checkers)> {
    let mut out = vec![("opening", Checkers::new())];
    for (name, plies) in [("middlegame", 16), ("endgame", 40)] {
        let mut g = Checkers::new();
        let mut rng = seeded(11);
        for _ in 0..plies {
            if g.outcome().is_over() {
                break;
            }
            let mv = g.choose_move(Difficulty::Medium, &mut rng);
            g.apply(mv);
        }
        assert!(!g.outcome().is_over());
        out.push((name, g));
    }
    out
}

fn bench(c: &mut Criterion) {
    let mut group = c.benchmark_group("checkers");
    group.sample_size(10);
    for (name, pos) in positions() {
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
