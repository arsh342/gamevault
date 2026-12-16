//! Versioned real-time game interfaces.

use crate::catalog::{Difficulty, GameKind};
use game_core::games::anagram_rush::{AnagramInput, AnagramRush};
use game_core::games::breakout::{Breakout, BreakoutDir, BreakoutInput};
use game_core::games::doodle_jump::{DoodleJump, DoodleJumpDir, DoodleJumpInput};
use game_core::games::flappy::{Flappy, FlappyInput, FlappyPhase as CoreFlappyPhase};
use game_core::games::reaction_sprint::{
    ReactionInput, ReactionPhase as CoreReactionPhase, ReactionSprint,
};
use game_core::games::snake::{Dir as CoreSnakeDir, Snake, SnakeInput};
use game_core::games::stacker::{Stacker, StackerInput};
use game_core::games::stackfall::{InputEvent, MoveDir, Stackfall};
use game_core::games::whack_a_mole::{WhackAMole, WhackDir, WhackInput};
use game_core::rng::derive_seed;
use std::sync::{Arc, Mutex, MutexGuard};

mod stackfall;

pub use stackfall::*;

/// Maximum simulated time per advance call. Longer gaps (process suspension
/// without an explicit pause) are dropped by shifting the time origin, so a
/// single `advance_to` can never fast-forward minutes of simulation.
const MAX_ADVANCE_MICROS: u64 = 1_000_000;

// ---------------------------------------------------------------------------
// Generalized wave-5 arcade session (spec §C1/C6). `StackfallSession` above
// is deliberately untouched: Apple binds to it. `ArcadeSession` carries the
// same plumbing (origin shifting, `MAX_ADVANCE_MICROS` clamp, monotonicity
// checks, pause-by-origin-shift, revision, `derive_seed` restart, once-only
// stats recording in the `local` bucket) over a per-kind sim enum.
// ---------------------------------------------------------------------------

pub const ARCADE_INPUT_CONTRACT_VERSION: u16 = 1;

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ArcadeDir {
    Up,
    Down,
    Left,
    Right,
}

/// One player action, stamped by the session layer with the caller's
/// monotonic timestamp. Valid variants per game (anything else is
/// [`ArcadeError::InvalidAction`]):
/// - `Press`: Reaction Sprint tap, Whack selected tap,
///   Stacker place, Flappy flap, Breakout launch.
/// - `Direction`: Snake turn, Whack cursor move.
/// - `Pointer`: Breakout paddle target, Doodle Jump
///   steer target (`y` ignored in the last two). Coordinates are
///   permille of the board rect, `0..=1000`.
/// - `TapCell`: Whack-a-Mole cell `0..8` (row-major); Anagram Rush tile
///   `0..7`.
/// - `Key`: Breakout held paddle key, Doodle Jump held steer key
///   (`pressed == false` is key-up); Left/Right only.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ArcadeAction {
    Press,
    Direction { dir: ArcadeDir },
    Pointer { x_permille: u16, y_permille: u16 },
    TapCell { cell: u8 },
    Key { dir: ArcadeDir, pressed: bool },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ReactionPhase {
    Waiting,
    Go,
    Result,
    Done,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum FlappyPhase {
    Ready,
    Playing,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ArcadeLayer {
    /// Left edge, permille of the field width.
    pub x: u16,
    /// Width, permille of the field width.
    pub w: u16,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ArcadePlatform {
    /// Left edge, permille across the screen.
    pub x: u16,
    /// Absolute world height, permille upward (same axis as `camera_y`).
    pub y: u32,
    /// Width, permille across the screen.
    pub w: u16,
    /// 0 = normal, 1 = broken.
    pub kind: u8,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ArcadePipe {
    /// Left edge, permille, clamped to `0..=1000`.
    pub x: u16,
    /// Centre of the gap, permille from the top.
    pub gap_center: u16,
    /// Height of the gap, permille.
    pub gap_height: u16,
    /// Whether the bird has passed this pipe.
    pub scored: bool,
}

/// Per-kind board state. Field units are documented per game in
/// `tasks/wave5-arcade-specs.md` §1–§7 and mirror each sim's `snapshot()`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ArcadeView {
    ReactionSprint {
        phase: ReactionPhase,
        /// Current round, 1-based.
        round: u8,
        /// Always 5.
        total_rounds: u8,
        /// Most recent hit; `null` before any hit and after a miss.
        last_reaction_ms: Option<u32>,
        /// Best hit so far this run.
        best_reaction_ms: Option<u32>,
        /// False starts plus timeouts.
        false_starts: u8,
        /// Per finished round; `-1` = false start or timeout.
        results_ms: Vec<i32>,
        /// Mean of hits (0 if none).
        average_ms: u32,
    },
    WhackAMole {
        /// 9 entries: 0 empty, 1 mole, 2 golden.
        cells: Vec<u8>,
        /// Per-cell remaining-life permille (0 if empty).
        ttl_permille: Vec<u16>,
        /// Keyboard cursor `0..8`.
        selected_cell: u8,
        hits: u16,
        target_hits: u16,
        empty_taps: u16,
        escapes: u16,
        streak: u8,
        time_left_ms: u32,
        /// `-1` none, else `0..8`.
        last_tap_cell: i8,
        /// 0 none, 1 hit, 2 golden, 3 empty.
        last_tap_result: u8,
    },
    Snake {
        width: u8,
        height: u8,
        /// Packed cell indices `y*width+x`, head-first. `u16` because a
        /// Hard board (19x19) has indices up to 360.
        body: Vec<u16>,
        /// Packed food cell `y*width+x`.
        food: u16,
        dir: ArcadeDir,
        length: u16,
    },
    Stacker {
        /// Placed blocks, bottom-up.
        layers: Vec<ArcadeLayer>,
        /// Moving block left edge, permille.
        moving_x: u16,
        /// Moving block width, permille.
        moving_w: u16,
        /// `-1`/`+1`.
        moving_dir: i8,
        /// 1-based layer being aimed at.
        next_layer: u8,
        target_layers: u8,
        perfect_streak: u8,
        /// 0 none, 1 placed, 2 perfect, 3 toppled.
        last_result: u8,
    },
    Flappy {
        phase: FlappyPhase,
        /// Bird centre y, permille from the top.
        bird_y: u16,
        /// Velocity, permille/s (UI tilt).
        bird_vy: i32,
        pipes: Vec<ArcadePipe>,
        /// Current scroll speed, permille/s.
        speed: u16,
    },
    Breakout {
        /// Ball centre, whole units (converted from milli-units).
        ball_x: u16,
        ball_y: u16,
        ball_stuck: bool,
        /// Paddle centre x, whole units.
        paddle_x: u16,
        /// Paddle width, whole units.
        paddle_w: u16,
        brick_cols: u8,
        brick_rows: u8,
        /// Alive 0/1, row-major.
        bricks: Vec<u8>,
        lives: u8,
        level: u8,
        target_level: u8,
        /// Current ball speed, units/s.
        speed: u16,
    },
    AnagramRush {
        /// Current tile letters in tile order, lowercase.
        tiles: String,
        /// Letters currently in the entry tray, in tap order.
        entry: String,
        /// Tile indices in entry order.
        entry_tiles: Vec<u8>,
        /// Letters this round.
        word_length: u8,
        /// Words solved.
        solved: u8,
        /// Win threshold by difficulty.
        target_solved: u8,
        /// Consecutive solves.
        streak: u8,
        /// Failed submits.
        wrong_submits: u16,
        /// Skips used.
        skipped: u16,
        /// Countdown remaining.
        time_left_ms: u32,
        /// `""` while playing; the final word once over.
        answer: String,
    },
    DoodleJump {
        /// Player centre x, permille `0..1000` (wraps).
        player_x: u16,
        /// Player centre y, permille from the screen top (`0..=1000`).
        player_y: u16,
        /// Vertical velocity, permille/s (positive = rising).
        vy: i32,
        /// Absolute world height (permille) of the screen bottom edge.
        camera_y: u32,
        /// Platforms in the sim, bottom-up; `y` is absolute world
        /// permille, so screen position derives from it and `camera_y`.
        platforms: Vec<ArcadePlatform>,
        /// Highest feet position reached, permille above the start
        /// (the score).
        height: u32,
    },
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ArcadeSnapshot {
    pub contract_version: u16,
    pub revision: u64,
    pub kind: GameKind,
    pub score: u32,
    pub game_over: bool,
    pub won: bool,
    /// Simulated time since construction or the most recent restart.
    pub time_micros: u64,
    pub view: ArcadeView,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum ArcadeError {
    #[error("input timestamp is older than the last simulation timestamp")]
    TimeWentBackwards,
    #[error("input arrived after its timestamp was already simulated")]
    InputTooLate,
    #[error("the game is over; restart before sending more input")]
    GameOver,
    #[error("the game is paused")]
    Paused,
    #[error("that action does not apply to this game")]
    InvalidAction,
    #[error("invalid game setup: {reason}")]
    InvalidSetup { reason: String },
}

/// The wave-5 sims plus Anagram Rush behind one session type (house
/// style: a plain enum with explicit match arms, not a trait object —
/// cf. `AnySession`).
enum AnyArcade {
    ReactionSprint(ReactionSprint),
    WhackAMole(WhackAMole),
    Snake(Snake),
    Stacker(Stacker),
    Flappy(Flappy),
    Breakout(Breakout),
    AnagramRush(AnagramRush),
    DoodleJump(DoodleJump),
}

impl AnyArcade {
    fn new(
        kind: GameKind,
        seed: u64,
        difficulty: game_core::Difficulty,
    ) -> Result<Self, ArcadeError> {
        Ok(match kind {
            GameKind::ReactionSprint => {
                Self::ReactionSprint(ReactionSprint::with_difficulty(seed, difficulty))
            }
            GameKind::WhackAMole => Self::WhackAMole(WhackAMole::with_difficulty(seed, difficulty)),
            GameKind::Snake => Self::Snake(Snake::with_difficulty(seed, difficulty)),
            GameKind::Stacker => Self::Stacker(Stacker::with_difficulty(seed, difficulty)),
            GameKind::Flappy => Self::Flappy(Flappy::with_difficulty(seed, difficulty)),
            GameKind::Breakout => Self::Breakout(Breakout::with_difficulty(seed, difficulty)),
            GameKind::AnagramRush => {
                Self::AnagramRush(AnagramRush::with_difficulty(seed, difficulty))
            }
            GameKind::DoodleJump => Self::DoodleJump(DoodleJump::with_difficulty(seed, difficulty)),
            GameKind::Stackfall => {
                return Err(ArcadeError::InvalidSetup {
                    reason: "Stackfall uses StackfallSession".to_string(),
                });
            }
            other => {
                return Err(ArcadeError::InvalidSetup {
                    reason: format!("{other:?} is not an arcade game"),
                });
            }
        })
    }

    fn advance(&mut self, dt_micros: u64) {
        match self {
            Self::ReactionSprint(game) => game.advance(dt_micros),
            Self::WhackAMole(game) => game.advance(dt_micros),
            Self::Snake(game) => game.advance(dt_micros),
            Self::Stacker(game) => game.advance(dt_micros),
            Self::Flappy(game) => game.advance(dt_micros),
            Self::Breakout(game) => game.advance(dt_micros),
            Self::AnagramRush(game) => game.advance(dt_micros),
            Self::DoodleJump(game) => game.advance(dt_micros),
        }
    }

    /// Map one action onto the sim's timestamped input; actions that do
    /// not apply to this kind are rejected with `InvalidAction`.
    fn input(&mut self, action: ArcadeAction, micros: u64) -> Result<(), ArcadeError> {
        match self {
            Self::ReactionSprint(game) => match action {
                ArcadeAction::Press => {
                    game.input(ReactionInput::Press { micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
            Self::WhackAMole(game) => match action {
                ArcadeAction::TapCell { cell } if cell <= 8 => {
                    game.input(WhackInput::TapCell { cell, micros });
                    Ok(())
                }
                ArcadeAction::Press => {
                    game.input(WhackInput::TapSelected { micros });
                    Ok(())
                }
                ArcadeAction::Direction { dir } => {
                    game.input(WhackInput::MoveSelected { dir: whack_dir(dir), micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
            Self::Snake(game) => match action {
                ArcadeAction::Direction { dir } => {
                    game.input(SnakeInput::Turn { dir: snake_dir(dir), micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
            Self::Stacker(game) => match action {
                ArcadeAction::Press => {
                    game.input(StackerInput::Place { micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
            Self::Flappy(game) => match action {
                ArcadeAction::Press => {
                    game.input(FlappyInput::Flap { micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
            Self::Breakout(game) => match action {
                ArcadeAction::Press => {
                    game.input(BreakoutInput::Launch { micros });
                    Ok(())
                }
                ArcadeAction::Pointer { x_permille, .. } => {
                    game.input(BreakoutInput::Pointer { x_permille, micros });
                    Ok(())
                }
                ArcadeAction::Key { dir: ArcadeDir::Left, pressed } => {
                    game.input(BreakoutInput::Key { dir: BreakoutDir::Left, pressed, micros });
                    Ok(())
                }
                ArcadeAction::Key { dir: ArcadeDir::Right, pressed } => {
                    game.input(BreakoutInput::Key { dir: BreakoutDir::Right, pressed, micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
            Self::AnagramRush(game) => match action {
                ArcadeAction::TapCell { cell } if cell <= 7 => {
                    game.input(AnagramInput::TapTile { index: cell, micros });
                    Ok(())
                }
                ArcadeAction::Press => {
                    game.input(AnagramInput::Submit { micros });
                    Ok(())
                }
                ArcadeAction::Direction { dir: ArcadeDir::Up } => {
                    game.input(AnagramInput::ClearEntry { micros });
                    Ok(())
                }
                ArcadeAction::Direction { dir: ArcadeDir::Down } => {
                    game.input(AnagramInput::Skip { micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
            Self::DoodleJump(game) => match action {
                ArcadeAction::Pointer { x_permille, .. } => {
                    game.input(DoodleJumpInput::Pointer { x_permille, micros });
                    Ok(())
                }
                ArcadeAction::Key { dir: ArcadeDir::Left, pressed } => {
                    game.input(DoodleJumpInput::Key { dir: DoodleJumpDir::Left, pressed, micros });
                    Ok(())
                }
                ArcadeAction::Key { dir: ArcadeDir::Right, pressed } => {
                    game.input(DoodleJumpInput::Key { dir: DoodleJumpDir::Right, pressed, micros });
                    Ok(())
                }
                _ => Err(ArcadeError::InvalidAction),
            },
        }
    }

    fn game_over(&self) -> bool {
        match self {
            Self::ReactionSprint(game) => game.game_over(),
            Self::WhackAMole(game) => game.game_over(),
            Self::Snake(game) => game.game_over(),
            Self::Stacker(game) => game.game_over(),
            Self::Flappy(game) => game.game_over(),
            Self::Breakout(game) => game.game_over(),
            Self::AnagramRush(game) => game.game_over(),
            Self::DoodleJump(game) => game.game_over(),
        }
    }

    fn won(&self) -> bool {
        match self {
            Self::ReactionSprint(game) => game.won(),
            Self::WhackAMole(game) => game.won(),
            Self::Snake(game) => game.won(),
            Self::Stacker(game) => game.won(),
            Self::Flappy(game) => game.won(),
            Self::Breakout(game) => game.won(),
            Self::AnagramRush(game) => game.won(),
            Self::DoodleJump(game) => game.won(),
        }
    }

    fn score(&self) -> u32 {
        match self {
            Self::ReactionSprint(game) => game.score(),
            Self::WhackAMole(game) => game.score(),
            Self::Snake(game) => game.score(),
            Self::Stacker(game) => game.score(),
            Self::Flappy(game) => game.score(),
            Self::Breakout(game) => game.score(),
            Self::AnagramRush(game) => game.score(),
            Self::DoodleJump(game) => game.score(),
        }
    }

    fn time_micros(&self) -> u64 {
        match self {
            Self::ReactionSprint(game) => game.time_micros(),
            Self::WhackAMole(game) => game.time_micros(),
            Self::Snake(game) => game.time_micros(),
            Self::Stacker(game) => game.time_micros(),
            Self::Flappy(game) => game.time_micros(),
            Self::Breakout(game) => game.time_micros(),
            Self::AnagramRush(game) => game.time_micros(),
            Self::DoodleJump(game) => game.time_micros(),
        }
    }

    /// Reaction Sprint also records its headline metric as a time (§C3).
    fn best_time_ms(&self) -> Option<u64> {
        match self {
            Self::ReactionSprint(game) => game.best_time_ms(),
            _ => None,
        }
    }

    fn view(&self) -> ArcadeView {
        match self {
            Self::ReactionSprint(game) => {
                let frame = game.snapshot();
                ArcadeView::ReactionSprint {
                    phase: match frame.phase {
                        CoreReactionPhase::Waiting => ReactionPhase::Waiting,
                        CoreReactionPhase::Go => ReactionPhase::Go,
                        CoreReactionPhase::Result => ReactionPhase::Result,
                        CoreReactionPhase::Done => ReactionPhase::Done,
                    },
                    round: frame.round,
                    total_rounds: frame.total_rounds,
                    last_reaction_ms: frame.last_reaction_ms,
                    best_reaction_ms: frame.best_reaction_ms,
                    false_starts: frame.false_starts,
                    results_ms: frame.results_ms,
                    average_ms: frame.average_ms,
                }
            }
            Self::WhackAMole(game) => {
                let frame = game.snapshot();
                ArcadeView::WhackAMole {
                    cells: frame.cells,
                    ttl_permille: frame.ttl_permille,
                    selected_cell: frame.selected_cell,
                    hits: frame.hits,
                    target_hits: frame.target_hits,
                    empty_taps: frame.empty_taps,
                    escapes: frame.escapes,
                    streak: frame.streak,
                    time_left_ms: frame.time_left_ms,
                    last_tap_cell: frame.last_tap_cell,
                    last_tap_result: frame.last_tap_result,
                }
            }
            Self::Snake(game) => {
                let frame = game.snapshot();
                ArcadeView::Snake {
                    width: frame.width,
                    height: frame.height,
                    body: frame.body,
                    food: frame.food,
                    dir: arcade_dir(frame.dir),
                    length: frame.length,
                }
            }
            Self::Stacker(game) => {
                let frame = game.snapshot();
                ArcadeView::Stacker {
                    layers: frame
                        .layers
                        .into_iter()
                        .map(|layer| ArcadeLayer { x: layer.x, w: layer.w })
                        .collect(),
                    moving_x: frame.moving_x,
                    moving_w: frame.moving_w,
                    moving_dir: frame.moving_dir,
                    next_layer: frame.next_layer,
                    target_layers: frame.target_layers,
                    perfect_streak: frame.perfect_streak,
                    last_result: frame.last_result,
                }
            }
            Self::Flappy(game) => {
                let frame = game.snapshot();
                ArcadeView::Flappy {
                    phase: match frame.phase {
                        CoreFlappyPhase::Ready => FlappyPhase::Ready,
                        CoreFlappyPhase::Playing => FlappyPhase::Playing,
                    },
                    bird_y: frame.bird_y,
                    bird_vy: frame.bird_vy,
                    pipes: frame
                        .pipes
                        .into_iter()
                        .map(|pipe| ArcadePipe {
                            x: pipe.x,
                            gap_center: pipe.gap_center,
                            gap_height: pipe.gap_height,
                            scored: pipe.scored,
                        })
                        .collect(),
                    speed: frame.speed,
                }
            }
            Self::Breakout(game) => {
                let frame = game.snapshot();
                ArcadeView::Breakout {
                    ball_x: milli_to_units(frame.ball_x),
                    ball_y: milli_to_units(frame.ball_y),
                    ball_stuck: frame.ball_stuck,
                    paddle_x: milli_to_units(frame.paddle_x),
                    paddle_w: milli_to_units(frame.paddle_w),
                    brick_cols: frame.brick_cols,
                    brick_rows: frame.brick_rows,
                    bricks: frame.bricks,
                    lives: frame.lives,
                    level: frame.level,
                    target_level: frame.target_level,
                    speed: frame.speed,
                }
            }
            Self::AnagramRush(game) => {
                let frame = game.snapshot();
                // The core snapshot already masks `answer` until the run
                // is over, so it maps straight through.
                ArcadeView::AnagramRush {
                    tiles: String::from_utf8_lossy(&frame.tiles).into_owned(),
                    entry: String::from_utf8_lossy(&frame.entry).into_owned(),
                    entry_tiles: frame.entry_tiles,
                    word_length: frame.word_length,
                    solved: frame.solved,
                    target_solved: frame.target_solved,
                    streak: frame.streak,
                    wrong_submits: frame.wrong_submits,
                    skipped: frame.skipped,
                    time_left_ms: frame.time_left_ms,
                    answer: String::from_utf8_lossy(&frame.answer).into_owned(),
                }
            }
            Self::DoodleJump(game) => {
                let frame = game.snapshot();
                ArcadeView::DoodleJump {
                    player_x: frame.player_x,
                    player_y: frame.player_y,
                    vy: frame.vy,
                    camera_y: frame.camera_y,
                    platforms: frame
                        .platforms
                        .into_iter()
                        .map(|platform| ArcadePlatform {
                            x: platform.x,
                            y: platform.y,
                            w: platform.w,
                            kind: platform.kind,
                        })
                        .collect(),
                    height: frame.height,
                }
            }
        }
    }
}

fn whack_dir(dir: ArcadeDir) -> WhackDir {
    match dir {
        ArcadeDir::Up => WhackDir::Up,
        ArcadeDir::Down => WhackDir::Down,
        ArcadeDir::Left => WhackDir::Left,
        ArcadeDir::Right => WhackDir::Right,
    }
}

fn snake_dir(dir: ArcadeDir) -> CoreSnakeDir {
    match dir {
        ArcadeDir::Up => CoreSnakeDir::Up,
        ArcadeDir::Down => CoreSnakeDir::Down,
        ArcadeDir::Left => CoreSnakeDir::Left,
        ArcadeDir::Right => CoreSnakeDir::Right,
    }
}

fn arcade_dir(dir: CoreSnakeDir) -> ArcadeDir {
    match dir {
        CoreSnakeDir::Up => ArcadeDir::Up,
        CoreSnakeDir::Down => ArcadeDir::Down,
        CoreSnakeDir::Left => ArcadeDir::Left,
        CoreSnakeDir::Right => ArcadeDir::Right,
    }
}

/// Breakout positions are milli-units (×1000); the FFI view is whole units.
fn milli_to_units(milli: i32) -> u16 {
    (milli / 1000).clamp(0, u16::MAX as i32) as u16
}

struct ArcadeInner {
    kind: GameKind,
    game: AnyArcade,
    revision: u64,
    restart_count: u64,
    origin_micros: u64,
    last_now_micros: u64,
    last_event_micros: Option<u64>,
    paused_at_micros: Option<u64>,
    store: Option<Arc<crate::store::VaultStore>>,
    recorded: bool,
    /// The last snapshot handed to a caller. `advance_to` compares the
    /// freshly advanced observable state against it and, when nothing a
    /// caller can see has changed, returns it verbatim instead of bumping
    /// `revision` (see `same_playfield`).
    last_snapshot: Option<ArcadeSnapshot>,
}

/// Shared session for the wave-5 real-time arcade games plus Anagram
/// Rush. Timestamps
/// are monotonic microseconds from the platform's monotonic clock; each
/// restart establishes a new origin. Plumbing mirrors `StackfallSession`.
#[derive(uniffi::Object)]
pub struct ArcadeSession {
    seed: u64,
    kind: GameKind,
    difficulty: Difficulty,
    inner: Mutex<ArcadeInner>,
}

impl ArcadeSession {
    fn lock(&self) -> MutexGuard<'_, ArcadeInner> {
        self.inner.lock().unwrap_or_else(|error| error.into_inner())
    }

    /// Shifts the time origin so at most `MAX_ADVANCE_MICROS` of simulation is
    /// pending at `now_micros`; any excess (suspension without pause) is dropped.
    fn drop_excess_time(inner: &mut ArcadeInner, now_micros: u64) {
        let target = now_micros.saturating_sub(inner.origin_micros);
        let pending = target.saturating_sub(inner.game.time_micros());
        if pending > MAX_ADVANCE_MICROS {
            inner.origin_micros = inner.origin_micros.saturating_add(pending - MAX_ADVANCE_MICROS);
        }
    }

    /// Records a finished run once, in the `local` bucket (difficulty does
    /// not split buckets — the Stackfall precedent, spec §C3). Reaction
    /// Sprint additionally offers its best time.
    fn record_if_over(inner: &mut ArcadeInner) {
        if inner.recorded || !inner.game.game_over() {
            return;
        }
        if let Some(store) = &inner.store {
            let score = inner.game.score() as i64;
            let won = inner.game.won();
            let best_time_ms = inner.game.best_time_ms();
            match store.inner.update_stat(inner.kind.id(), "local", |line| {
                line.played = line.played.saturating_add(1);
                if won {
                    line.won = line.won.saturating_add(1);
                } else {
                    line.lost = line.lost.saturating_add(1);
                }
                line.offer_score(score);
                if let Some(ms) = best_time_ms {
                    line.offer_time(ms);
                }
            }) {
                Ok(_) => inner.recorded = true,
                Err(e) => eprintln!("gamevault: could not save arcade score: {e}"),
            }
        } else {
            inner.recorded = true;
        }
    }

    fn snapshot_of(&self, inner: &ArcadeInner) -> ArcadeSnapshot {
        ArcadeSnapshot {
            contract_version: ARCADE_INPUT_CONTRACT_VERSION,
            revision: inner.revision,
            kind: self.kind,
            score: inner.game.score(),
            game_over: inner.game.game_over(),
            won: inner.game.won(),
            time_micros: inner.game.time_micros(),
            view: inner.game.view(),
        }
    }

    /// Whether two snapshots show the same observable frame: root score and
    /// flags plus every view field. `revision` (the value being gated) and
    /// `time_micros` are deliberately excluded — no arcade caller reads
    /// `timeMicros` (Android's Breakout VM made the same call in its
    /// `samePlayfield` guard), and timer-driven UI values such as countdowns
    /// and mole TTLs live inside `view`, so they still count as changes.
    fn same_playfield(a: &ArcadeSnapshot, b: &ArcadeSnapshot) -> bool {
        a.score == b.score && a.game_over == b.game_over && a.won == b.won && a.view == b.view
    }

    /// Builds a fresh snapshot at the current revision and remembers it as
    /// the last committed frame, so the next `advance_to` compares against
    /// exactly what the caller last saw.
    fn publish_fresh(&self, inner: &mut ArcadeInner) -> ArcadeSnapshot {
        let snap = self.snapshot_of(inner);
        inner.last_snapshot = Some(snap.clone());
        snap
    }

    /// The last committed frame, building (and remembering) it on first use.
    fn committed(&self, inner: &mut ArcadeInner) -> ArcadeSnapshot {
        match &inner.last_snapshot {
            Some(snap) => snap.clone(),
            None => self.publish_fresh(inner),
        }
    }
}

#[uniffi::export]
impl ArcadeSession {
    #[uniffi::constructor]
    pub fn new(
        kind: GameKind,
        seed: u64,
        monotonic_now_micros: u64,
        difficulty: Difficulty,
    ) -> Result<Arc<Self>, ArcadeError> {
        let game = AnyArcade::new(kind, seed, difficulty.into())?;
        Ok(Arc::new(Self {
            seed,
            kind,
            difficulty,
            inner: Mutex::new(ArcadeInner {
                kind,
                game,
                revision: 0,
                restart_count: 0,
                origin_micros: monotonic_now_micros,
                last_now_micros: monotonic_now_micros,
                last_event_micros: None,
                paused_at_micros: None,
                store: None,
                recorded: false,
                last_snapshot: None,
            }),
        }))
    }

    /// Attaches a stats store so finished games record their result.
    /// Call once after construction.
    pub fn set_store(&self, store: Arc<crate::store::VaultStore>) {
        self.lock().store = Some(store);
    }

    /// Returns the last committed frame. Call `advance_to` at the display
    /// cadence to advance the simulation and consume queued input.
    pub fn snapshot(&self) -> ArcadeSnapshot {
        self.committed(&mut self.lock())
    }

    /// Queues an action at an absolute monotonic timestamp. Actions must
    /// be submitted in order and before their time has already been
    /// advanced into the simulation.
    pub fn input(
        &self,
        action: ArcadeAction,
        at_micros: u64,
    ) -> Result<ArcadeSnapshot, ArcadeError> {
        let mut inner = self.lock();
        if inner.game.game_over() {
            return Err(ArcadeError::GameOver);
        }
        if inner.paused_at_micros.is_some() {
            return Err(ArcadeError::Paused);
        }
        if at_micros < inner.last_now_micros
            || inner.last_event_micros.is_some_and(|last| at_micros < last)
        {
            return Err(ArcadeError::InputTooLate);
        }
        let relative_micros = at_micros.saturating_sub(inner.origin_micros);
        inner.game.input(action, relative_micros)?;
        inner.last_event_micros = Some(at_micros);
        inner.revision = inner.revision.saturating_add(1);
        Ok(self.publish_fresh(&mut inner))
    }

    /// Advances to an absolute monotonic timestamp and returns the committed
    /// frame. This makes frame chunking independent of the simulation.
    ///
    /// When the advanced simulation shows the same observable frame as the
    /// last committed snapshot (score, flags and every view field — e.g. a
    /// ball resting on the paddle, Flappy's Ready hover, Snake between
    /// steps), the revision is not bumped and the last committed snapshot
    /// is returned verbatim, so display-cadence tickers stop churning at
    /// 60 fps while idle. Any observable change — including timer-driven
    /// view fields such as countdowns — publishes a fresh frame as before.
    pub fn advance_to(&self, now_micros: u64) -> Result<ArcadeSnapshot, ArcadeError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(ArcadeError::TimeWentBackwards);
        }
        if inner.paused_at_micros.is_some() {
            inner.last_now_micros = now_micros;
            return Ok(self.committed(&mut inner));
        }
        Self::drop_excess_time(&mut inner, now_micros);
        let target_micros = now_micros.saturating_sub(inner.origin_micros);
        let elapsed = target_micros.saturating_sub(inner.game.time_micros());
        inner.game.advance(elapsed);
        Self::record_if_over(&mut inner);
        inner.last_now_micros = now_micros;
        let mut candidate = self.snapshot_of(&inner);
        if let Some(last) = &inner.last_snapshot {
            if Self::same_playfield(last, &candidate) {
                return Ok(last.clone());
            }
        }
        inner.revision = inner.revision.saturating_add(1);
        candidate.revision = inner.revision;
        inner.last_snapshot = Some(candidate.clone());
        Ok(candidate)
    }

    /// Advances through the supplied time, then pauses simulation and input.
    pub fn pause(&self, now_micros: u64) -> Result<ArcadeSnapshot, ArcadeError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(ArcadeError::TimeWentBackwards);
        }
        if inner.paused_at_micros.is_none() {
            Self::drop_excess_time(&mut inner, now_micros);
            let target = now_micros.saturating_sub(inner.origin_micros);
            let elapsed = target.saturating_sub(inner.game.time_micros());
            inner.game.advance(elapsed);
            Self::record_if_over(&mut inner);
            inner.paused_at_micros = Some(now_micros);
            inner.revision = inner.revision.saturating_add(1);
            inner.last_now_micros = now_micros;
            return Ok(self.publish_fresh(&mut inner));
        }
        inner.last_now_micros = now_micros;
        Ok(self.committed(&mut inner))
    }

    /// Resumes without applying background time to the simulation.
    pub fn resume(&self, now_micros: u64) -> Result<ArcadeSnapshot, ArcadeError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(ArcadeError::TimeWentBackwards);
        }
        if let Some(paused_at) = inner.paused_at_micros.take() {
            inner.origin_micros = inner.origin_micros.saturating_add(now_micros - paused_at);
            inner.revision = inner.revision.saturating_add(1);
            inner.last_now_micros = now_micros;
            return Ok(self.publish_fresh(&mut inner));
        }
        inner.last_now_micros = now_micros;
        Ok(self.committed(&mut inner))
    }

    /// Restarts with a freshly derived seed stream, the same difficulty,
    /// and a fresh time origin.
    pub fn restart(&self, now_micros: u64) -> Result<ArcadeSnapshot, ArcadeError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(ArcadeError::TimeWentBackwards);
        }
        inner.restart_count = inner.restart_count.saturating_add(1);
        inner.game = AnyArcade::new(
            self.kind,
            derive_seed(self.seed, inner.restart_count),
            self.difficulty.into(),
        )?;
        inner.origin_micros = now_micros;
        inner.last_now_micros = now_micros;
        inner.last_event_micros = None;
        inner.paused_at_micros = None;
        inner.recorded = false;
        inner.revision = inner.revision.saturating_add(1);
        Ok(self.publish_fresh(&mut inner))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn huge_gap_is_clamped_to_one_second_of_simulation() {
        let s = StackfallSession::new(1, 0);
        let snap = s.advance_to(600_000_000).expect("advance");
        assert!(snap.time_micros <= MAX_ADVANCE_MICROS, "simulated {}µs", snap.time_micros);
        // A 16 ms tick right after falls no piece (level-1 fall speed is
        // 1 s), so the last committed snapshot returns verbatim: the frame
        // is unchanged, only the simulated clock moved.
        let snap2 = s.advance_to(600_016_000).expect("advance");
        assert_eq!(snap2, snap);
        // Normal frames keep flowing afterwards from the shifted origin:
        // the next gravity fall publishes a fresh revision and time.
        let mut now = 600_016_000u64;
        let mut later = snap2.clone();
        for _ in 0..200 {
            now += 16_000;
            later = s.advance_to(now).expect("advance");
            if later.revision != snap.revision {
                break;
            }
        }
        assert!(later.revision > snap.revision, "a fall must publish a fresh frame");
        assert!(later.time_micros > snap.time_micros);
        assert_ne!(later.current, snap.current);
    }

    #[test]
    fn unchanged_ticks_keep_revision_until_piece_falls() {
        let s = StackfallSession::new(1, 0);
        let initial = s.snapshot();
        assert_eq!(initial.revision, 0);
        for step in 1..=3u64 {
            assert_eq!(
                s.advance_to(step * 16_000).expect("advance"),
                initial,
                "tick {step} falls no piece yet"
            );
        }
        let mut now = 48_000u64;
        let mut fallen = initial.clone();
        for _ in 0..200 {
            now += 16_000;
            fallen = s.advance_to(now).expect("advance");
            if fallen.revision != initial.revision {
                break;
            }
        }
        assert_eq!(fallen.revision, initial.revision + 1);
        assert_ne!(fallen.current, initial.current);
    }
}

#[cfg(test)]
mod store_tests {
    use super::*;
    use crate::catalog::GameKind;

    fn temp_dir() -> String {
        use std::sync::atomic::{AtomicU64, Ordering};
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let dir = std::env::temp_dir().join(format!(
            "gv-arcade-test-{}-{}-{}",
            std::process::id(),
            std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos(),
            NEXT.fetch_add(1, Ordering::Relaxed)
        ));
        dir.to_string_lossy().into_owned()
    }

    #[test]
    fn game_over_records_best_score_once() {
        let dir = temp_dir();
        let store = crate::store::VaultStore::open(dir.clone()).unwrap();
        let s = StackfallSession::new(7, 0);
        s.set_store(store.clone());
        // Hard-drop pieces until the stack tops out (bounded attempts).
        let mut now = 0u64;
        let mut over = false;
        for _ in 0..200 {
            now += 16_000;
            if s.input(StackfallControl::HardDrop, true, now).is_err() {
                break;
            }
            let snap = s.advance_to(now + 600_000).expect("advance");
            now += 600_000;
            if snap.game_over {
                over = true;
                break;
            }
        }
        assert!(over, "stack must top out under repeated hard drops");
        let stats = store.stats(GameKind::Stackfall);
        let line = stats.iter().find(|e| e.bucket == "local").expect("stackfall recorded");
        assert_eq!(line.played, 1);
        assert!(line.best_score.unwrap_or(0) > 0, "best score recorded");
        std::fs::remove_dir_all(dir).ok();
    }
}

#[cfg(test)]
mod arcade_session_tests {
    use super::*;
    use crate::catalog::GameKind;

    fn session(kind: GameKind) -> Arc<ArcadeSession> {
        ArcadeSession::new(kind, 7, 0, Difficulty::Medium).expect("wave-5 kind")
    }

    #[test]
    fn huge_gap_is_clamped_to_one_second_of_simulation() {
        let s = session(GameKind::Snake);
        let snap = s.advance_to(600_000_000).expect("advance");
        assert!(snap.time_micros <= MAX_ADVANCE_MICROS, "simulated {}µs", snap.time_micros);
        // 16 ms later no step is due (Medium step interval is 140 ms), so
        // the committed frame returns verbatim from the shifted origin.
        let snap2 = s.advance_to(600_016_000).expect("advance");
        assert_eq!(snap2, snap);
        // The next step publishes a fresh revision with the clock caught up.
        let mut now = 600_016_000u64;
        let mut later = snap2.clone();
        for _ in 0..100 {
            now += 16_000;
            later = s.advance_to(now).expect("advance");
            if later.revision != snap.revision {
                break;
            }
        }
        assert!(later.revision > snap.revision, "a step must publish a fresh frame");
        assert!(later.time_micros > snap.time_micros);
        assert_ne!(later.view, snap.view);
    }

    #[test]
    fn constructor_rejects_stackfall_and_turn_based_kinds() {
        assert!(matches!(
            ArcadeSession::new(GameKind::Stackfall, 1, 0, Difficulty::Medium),
            Err(ArcadeError::InvalidSetup { .. })
        ));
        assert!(matches!(
            ArcadeSession::new(GameKind::Chess, 1, 0, Difficulty::Medium),
            Err(ArcadeError::InvalidSetup { .. })
        ));
    }

    #[test]
    fn snapshot_view_matches_kind() {
        for (kind, expect_snake) in [
            (GameKind::ReactionSprint, false),
            (GameKind::WhackAMole, false),
            (GameKind::Snake, true),
            (GameKind::Stacker, false),
            (GameKind::Flappy, false),
            (GameKind::Breakout, false),
        ] {
            let snap = session(kind).snapshot();
            assert_eq!(snap.kind, kind);
            assert_eq!(snap.contract_version, ARCADE_INPUT_CONTRACT_VERSION);
            assert_eq!(matches!(snap.view, ArcadeView::Snake { .. }), expect_snake, "{kind:?}");
            assert!(!snap.game_over);
        }
    }

    #[test]
    fn invalid_action_for_kind_is_rejected() {
        let snake = session(GameKind::Snake);
        assert!(matches!(snake.input(ArcadeAction::Press, 0), Err(ArcadeError::InvalidAction)));
        let breakout = session(GameKind::Breakout);
        assert!(matches!(
            breakout.input(ArcadeAction::Key { dir: ArcadeDir::Up, pressed: true }, 0),
            Err(ArcadeError::InvalidAction)
        ));
        let whack = session(GameKind::WhackAMole);
        assert!(matches!(
            whack.input(ArcadeAction::TapCell { cell: 9 }, 0),
            Err(ArcadeError::InvalidAction)
        ));
    }

    #[test]
    fn pause_resume_and_restart_cycle() {
        let s = session(GameKind::Flappy);
        s.advance_to(16_000).expect("advance");
        let paused = s.pause(32_000).expect("pause");
        assert!(matches!(s.input(ArcadeAction::Press, 48_000), Err(ArcadeError::Paused)));
        // While paused, `advance_to` returns the committed frame unchanged.
        assert_eq!(s.advance_to(48_000).expect("advance while paused"), paused);
        let resumed = s.resume(1_000_000).expect("resume");
        // Background time is not applied: the Ready hover is unchanged, so
        // the tick after resume returns the resume frame verbatim.
        let idle = s.advance_to(1_016_000).expect("advance after resume");
        assert_eq!(idle, resumed);
        // A flap starts play; the next advance publishes fresh state whose
        // clock reflects only post-resume simulation time.
        s.input(ArcadeAction::Press, 1_016_000).expect("flap");
        let after = s.advance_to(1_032_000).expect("advance after flap");
        assert!(after.time_micros > paused.time_micros);
        assert!(after.time_micros < 200_000, "background time leaked: {}µs", after.time_micros);
        let fresh = s.restart(2_000_000).expect("restart");
        assert_eq!(fresh.time_micros, 0);
        assert!(!fresh.game_over);
    }

    #[test]
    fn game_over_records_once_in_local_bucket() {
        use std::sync::atomic::{AtomicU64, Ordering};
        static NEXT: AtomicU64 = AtomicU64::new(0);
        let dir = std::env::temp_dir().join(format!(
            "gv-arcade-session-test-{}-{}-{}",
            std::process::id(),
            std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_nanos(),
            NEXT.fetch_add(1, Ordering::Relaxed)
        ));
        let dir = dir.to_string_lossy().into_owned();
        let store = crate::store::VaultStore::open(dir.clone()).unwrap();
        let s = session(GameKind::Flappy);
        s.set_store(store.clone());
        // One flap, then let the bird fall to its death (bounded).
        s.input(ArcadeAction::Press, 0).expect("flap");
        let mut now = 0u64;
        let mut over = false;
        for _ in 0..500 {
            now += 16_000;
            let snap = s.advance_to(now).expect("advance");
            if snap.game_over {
                over = true;
                break;
            }
        }
        assert!(over, "unflapped bird must hit the ground");
        // Extra advances must not double-record.
        s.advance_to(now + 16_000).expect("advance past death");
        let stats = store.stats(GameKind::Flappy);
        let line = stats.iter().find(|e| e.bucket == "local").expect("flappy recorded");
        assert_eq!(line.played, 1);
        assert_eq!(line.lost, 1);
        assert_eq!(line.won, 0);
        std::fs::remove_dir_all(dir).ok();
    }

    #[test]
    fn idle_ready_flappy_keeps_revision_until_first_flap() {
        let s = session(GameKind::Flappy);
        let initial = s.snapshot();
        assert_eq!(initial.revision, 0);
        // Ready hover: no gravity, no pipes, so ticks publish nothing.
        for now in [16_000, 32_000, 48_000, 1_000_000] {
            assert_eq!(s.advance_to(now).expect("advance"), initial, "tick at {now}µs");
        }
        s.input(ArcadeAction::Press, 1_000_000).expect("flap");
        let playing = s.advance_to(1_016_000).expect("advance");
        assert!(playing.revision > initial.revision);
        assert!(
            matches!(playing.view, ArcadeView::Flappy { phase: FlappyPhase::Playing, .. }),
            "first flap must start play"
        );
    }

    #[test]
    fn stuck_breakout_ball_keeps_revision_until_paddle_moves() {
        let s = session(GameKind::Breakout);
        let initial = s.snapshot();
        // Ball riding a stationary paddle: nothing observable changes.
        for step in 1..=5u64 {
            assert_eq!(s.advance_to(step * 16_000).expect("advance"), initial);
        }
        // Input always bumps (the pointer is queued, not yet applied).
        let queued = s
            .input(ArcadeAction::Pointer { x_permille: 800, y_permille: 0 }, 80_000)
            .expect("pointer");
        assert_eq!(queued.revision, initial.revision + 1);
        // The next advance chases the pointer: paddle (and stuck ball) move.
        let moved = s.advance_to(96_000).expect("advance");
        assert_eq!(moved.revision, queued.revision + 1);
        match moved.view {
            ArcadeView::Breakout { paddle_x, ball_stuck, .. } => {
                assert!(paddle_x > 400, "paddle must chase the pointer, got {paddle_x}");
                assert!(ball_stuck);
            }
            other => panic!("expected Breakout view, got {other:?}"),
        }
    }

    #[test]
    fn snake_between_steps_keeps_revision_step_bumps_once() {
        let s = session(GameKind::Snake);
        let initial = s.snapshot();
        // Medium first step is due at 200 ms: earlier ticks publish nothing.
        for step in 1..=12u64 {
            assert_eq!(
                s.advance_to(step * 16_000).expect("advance"),
                initial,
                "tick {step} is before the first step"
            );
        }
        let stepped = s.advance_to(208_000).expect("advance");
        assert_eq!(stepped.revision, initial.revision + 1);
        assert_ne!(stepped.view, initial.view);
        // Idle ticks after the step keep the new revision until the next
        // step (due at 400 ms).
        for now in [224_000, 240_000] {
            assert_eq!(s.advance_to(now).expect("advance"), stepped);
        }
    }

    #[test]
    fn reaction_waiting_for_go_keeps_revision_until_phase_flips() {
        let s = session(GameKind::ReactionSprint);
        let initial = s.snapshot();
        // Medium go delay is at least 1000 ms: Waiting publishes nothing.
        for step in 1..=10u64 {
            assert_eq!(s.advance_to(step * 16_000).expect("advance"), initial);
        }
        let mut now = 160_000u64;
        let mut go = initial.clone();
        for _ in 0..400 {
            now += 16_000;
            go = s.advance_to(now).expect("advance");
            if matches!(go.view, ArcadeView::ReactionSprint { phase: ReactionPhase::Go, .. }) {
                break;
            }
            assert_eq!(go, initial, "still Waiting at {now}µs");
        }
        assert!(
            matches!(go.view, ArcadeView::ReactionSprint { phase: ReactionPhase::Go, .. }),
            "the stimulus must eventually turn Go"
        );
        assert_eq!(go.revision, initial.revision + 1);
    }

    #[test]
    fn whack_countdown_ticks_still_bump_every_frame() {
        // `time_left_ms` (and mole TTLs) are observable view fields, so a
        // ticking countdown must keep bumping despite the idle skip.
        let s = session(GameKind::WhackAMole);
        let mut prev = s.snapshot();
        let mut prev_left = match &prev.view {
            ArcadeView::WhackAMole { time_left_ms, .. } => *time_left_ms,
            other => panic!("expected WhackAMole view, got {other:?}"),
        };
        for step in 1..=3u64 {
            let snap = s.advance_to(step * 16_000).expect("advance");
            assert!(snap.revision > prev.revision, "tick {step} must publish");
            let left = match &snap.view {
                ArcadeView::WhackAMole { time_left_ms, .. } => *time_left_ms,
                other => panic!("expected WhackAMole view, got {other:?}"),
            };
            assert!(left < prev_left, "countdown must decrease: {left} !< {prev_left}");
            prev_left = left;
            prev = snap;
        }
    }

    #[test]
    fn anagram_countdown_ticks_still_bump_every_frame() {
        let s = session(GameKind::AnagramRush);
        let mut prev = s.snapshot();
        let mut prev_left = match &prev.view {
            ArcadeView::AnagramRush { time_left_ms, .. } => *time_left_ms,
            other => panic!("expected AnagramRush view, got {other:?}"),
        };
        for step in 1..=3u64 {
            let snap = s.advance_to(step * 16_000).expect("advance");
            assert!(snap.revision > prev.revision, "tick {step} must publish");
            let left = match &snap.view {
                ArcadeView::AnagramRush { time_left_ms, .. } => *time_left_ms,
                other => panic!("expected AnagramRush view, got {other:?}"),
            };
            assert!(left < prev_left, "countdown must decrease: {left} !< {prev_left}");
            prev_left = left;
            prev = snap;
        }
    }

    #[test]
    fn game_over_edge_publishes_then_freezes_revision() {
        let s = session(GameKind::Flappy);
        s.input(ArcadeAction::Press, 0).expect("flap");
        let mut prev = s.snapshot();
        assert!(!prev.game_over);
        let mut now = 0u64;
        let mut death = None;
        for _ in 0..500 {
            now += 16_000;
            let snap = s.advance_to(now).expect("advance");
            if snap.game_over {
                death = Some((snap, prev));
                break;
            }
            prev = snap;
        }
        let (death_snap, prev) = death.expect("unflapped bird must hit the ground");
        // The false->true edge is an observable change: exactly one bump.
        assert!(!prev.game_over);
        assert_eq!(death_snap.revision, prev.revision + 1);
        // Afterwards the sim is frozen: further ticks return the death
        // frame verbatim (callers' gameOver edge detection sees it once).
        for extra in 1..=3u64 {
            assert_eq!(s.advance_to(now + extra * 16_000).expect("advance"), death_snap);
        }
    }
}
