//! Dots & Boxes AI move time. PLAN.md §8 budgets: Easy < 50 ms, Medium ≤ 300 ms, Hard ≤ 1 s.
//!
//! Hard is slowest when it first manages to search the game exactly (a dozen
//! or more safe lines left), so positions are taken at several stages of a
//! seeded Medium-vs-Medium game.

use criterion::{Criterion, criterion_group, criterion_main};
use game_core::Rules;
use game_core::games::dots_boxes::DotsBoxes;
use game_core::rng::seeded;
use game_core::session::{AiPlayer, Difficulty};
use std::hint::black_box;

fn after(rows: u8, cols: u8, plies: usize) -> DotsBoxes {
    let mut g = DotsBoxes::new(rows, cols).unwrap();
    let mut rng = seeded(21);
    for _ in 0..plies {
        let l = g.choose_move(Difficulty::Medium, &mut rng);
        g.apply(l);
    }
    assert!(!g.outcome().is_over());
    g
}

fn bench(c: &mut Criterion) {
    let mut group = c.benchmark_group("dots_boxes");
    group.sample_size(10);
    let positions = [
        ("4x4/opening", DotsBoxes::default()),
        ("4x4/ply10", after(4, 4, 10)),
        ("4x4/ply12", after(4, 4, 12)),
        ("4x4/ply14", after(4, 4, 14)),
        ("4x4/ply18", after(4, 4, 18)),
        ("6x6/ply30", after(6, 6, 30)),
        ("6x6/ply32", after(6, 6, 32)),
        ("6x6/ply36", after(6, 6, 36)),
        ("6x6/ply40", after(6, 6, 40)),
        ("6x6/ply50", after(6, 6, 50)),
    ];
    for (name, pos) in positions {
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
