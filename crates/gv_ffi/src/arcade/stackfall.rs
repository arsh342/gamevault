use super::*;

pub const STACKFALL_INPUT_CONTRACT_VERSION: u16 = 1;

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum StackfallControl {
    Left,
    Right,
    Down,
    Rotate,
    HardDrop,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct StackfallCell {
    pub x: i8,
    pub y: i8,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct StackfallPiece {
    pub kind: u8,
    pub rotation: u8,
    pub x: i8,
    pub y: i8,
    pub cells: Vec<StackfallCell>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct StackfallSnapshot {
    pub contract_version: u16,
    pub revision: u64,
    /// 20 rows × 11 columns, row 0 at the bottom; 0 means empty.
    pub cells: Vec<u8>,
    pub width: u8,
    pub height: u8,
    pub current: Option<StackfallPiece>,
    pub next: Option<StackfallPiece>,
    pub score: u32,
    pub lines: u32,
    pub level: u8,
    pub game_over: bool,
    pub cascade: u8,
    /// Simulated time since construction or the most recent restart.
    pub time_micros: u64,
}

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum StackfallError {
    #[error("input timestamp is older than the last simulation timestamp")]
    TimeWentBackwards,
    #[error("input arrived after its timestamp was already simulated")]
    InputTooLate,
    #[error("the game is over; restart before sending more input")]
    GameOver,
    #[error("the game is paused")]
    Paused,
}

struct Inner {
    game: Stackfall,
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
    last_snapshot: Option<StackfallSnapshot>,
}

/// Stackfall's timestamped input session. Timestamps are monotonic microseconds
/// from the platform's monotonic clock; each restart establishes a new origin.
#[derive(uniffi::Object)]
pub struct StackfallSession {
    seed: u64,
    inner: Mutex<Inner>,
}

impl StackfallSession {
    fn lock(&self) -> MutexGuard<'_, Inner> {
        self.inner.lock().unwrap_or_else(|error| error.into_inner())
    }

    /// Shifts the time origin so at most `MAX_ADVANCE_MICROS` of simulation is
    /// pending at `now_micros`; any excess (suspension without pause) is dropped.
    fn drop_excess_time(inner: &mut Inner, now_micros: u64) {
        let target = now_micros.saturating_sub(inner.origin_micros);
        let pending = target.saturating_sub(inner.game.time_micros());
        if pending > MAX_ADVANCE_MICROS {
            inner.origin_micros = inner.origin_micros.saturating_add(pending - MAX_ADVANCE_MICROS);
        }
    }

    fn record_if_over(inner: &mut Inner) {
        if inner.recorded || !inner.game.game_over() {
            return;
        }
        if let Some(store) = &inner.store {
            let score = inner.game.score() as i64;
            match store.inner.update_stat("stackfall", "local", |line| {
                line.played = line.played.saturating_add(1);
                line.lost = line.lost.saturating_add(1);
                line.offer_score(score);
            }) {
                Ok(_) => inner.recorded = true,
                Err(e) => eprintln!("gamevault: could not save stackfall score: {e}"),
            }
        } else {
            inner.recorded = true;
        }
    }

    fn snapshot_of(inner: &Inner) -> StackfallSnapshot {
        let frame = inner.game.snapshot();
        StackfallSnapshot {
            contract_version: STACKFALL_INPUT_CONTRACT_VERSION,
            revision: inner.revision,
            cells: frame.board,
            width: 11,
            height: 20,
            current: frame.current.map(piece_view),
            next: frame.next.map(piece_view),
            score: frame.score,
            lines: frame.lines,
            level: frame.level,
            game_over: frame.game_over,
            cascade: frame.cascade,
            time_micros: inner.game.time_micros(),
        }
    }

    /// Whether two snapshots show the same observable frame: board, pieces,
    /// score/lines/level and flags. `revision` (the value being gated) and
    /// `time_micros` are deliberately excluded — no caller reads
    /// `timeMicros`, and gravity progress is visible in the piece position.
    fn same_playfield(a: &StackfallSnapshot, b: &StackfallSnapshot) -> bool {
        a.cells == b.cells
            && a.width == b.width
            && a.height == b.height
            && a.current == b.current
            && a.next == b.next
            && a.score == b.score
            && a.lines == b.lines
            && a.level == b.level
            && a.game_over == b.game_over
            && a.cascade == b.cascade
    }

    /// Builds a fresh snapshot at the current revision and remembers it as
    /// the last committed frame, so the next `advance_to` compares against
    /// exactly what the caller last saw.
    fn publish_fresh(inner: &mut Inner) -> StackfallSnapshot {
        let snap = Self::snapshot_of(inner);
        inner.last_snapshot = Some(snap.clone());
        snap
    }

    /// The last committed frame, building (and remembering) it on first use.
    fn committed(inner: &mut Inner) -> StackfallSnapshot {
        match &inner.last_snapshot {
            Some(snap) => snap.clone(),
            None => Self::publish_fresh(inner),
        }
    }
}

fn piece_view(piece: game_core::games::stackfall::PieceView) -> StackfallPiece {
    StackfallPiece {
        kind: piece.kind,
        rotation: piece.rotation,
        x: piece.x,
        y: piece.y,
        cells: piece.cells.into_iter().map(|cell| StackfallCell { x: cell.x, y: cell.y }).collect(),
    }
}

#[uniffi::export]
impl StackfallSession {
    #[uniffi::constructor]
    pub fn new(seed: u64, monotonic_now_micros: u64) -> Arc<Self> {
        Arc::new(Self {
            seed,
            inner: Mutex::new(Inner {
                game: Stackfall::new(seed),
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
        })
    }

    /// Attaches a stats store so finished games record their best score.
    /// Call once after construction; games are then recorded under
    /// `stackfall` / `local` when they end.
    pub fn set_store(&self, store: Arc<crate::store::VaultStore>) {
        self.lock().store = Some(store);
    }

    /// Returns the last committed frame. Call `advance_to` at the display
    /// cadence to advance gravity and consume queued input.
    pub fn snapshot(&self) -> StackfallSnapshot {
        Self::committed(&mut self.lock())
    }

    /// Queues a key press or release at an absolute monotonic timestamp.
    /// Press/release events must be submitted in order and before their time
    /// has already been advanced into the simulation.
    pub fn input(
        &self,
        control: StackfallControl,
        pressed: bool,
        at_micros: u64,
    ) -> Result<StackfallSnapshot, StackfallError> {
        let mut inner = self.lock();
        if inner.game.game_over() {
            return Err(StackfallError::GameOver);
        }
        if inner.paused_at_micros.is_some() {
            return Err(StackfallError::Paused);
        }
        if at_micros < inner.last_now_micros
            || inner.last_event_micros.is_some_and(|last| at_micros < last)
        {
            return Err(StackfallError::InputTooLate);
        }
        let relative_micros = at_micros.saturating_sub(inner.origin_micros);
        let dir = match control {
            StackfallControl::Left => MoveDir::Left,
            StackfallControl::Right => MoveDir::Right,
            StackfallControl::Down => MoveDir::Down,
            StackfallControl::Rotate => MoveDir::RotateCW,
            StackfallControl::HardDrop => MoveDir::HardDrop,
        };
        let event = if pressed {
            InputEvent::KeyDown { dir, micros: relative_micros }
        } else {
            InputEvent::KeyUp { dir, micros: relative_micros }
        };
        inner.game.input(event);
        inner.last_event_micros = Some(at_micros);
        inner.revision = inner.revision.saturating_add(1);
        Ok(Self::publish_fresh(&mut inner))
    }

    /// Advances to an absolute monotonic timestamp and returns the committed
    /// frame. This makes frame chunking independent of the rules simulation.
    ///
    /// When the advanced simulation shows the same observable frame as the
    /// last committed snapshot (board, pieces, score and flags — e.g.
    /// between gravity falls), the revision is not bumped and the last
    /// committed snapshot is returned verbatim, so display-cadence tickers
    /// stop churning while the piece is mid-fall. Any observable change
    /// publishes a fresh frame as before.
    pub fn advance_to(&self, now_micros: u64) -> Result<StackfallSnapshot, StackfallError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(StackfallError::TimeWentBackwards);
        }
        if inner.paused_at_micros.is_some() {
            inner.last_now_micros = now_micros;
            return Ok(Self::committed(&mut inner));
        }
        Self::drop_excess_time(&mut inner, now_micros);
        let target_micros = now_micros.saturating_sub(inner.origin_micros);
        let elapsed = target_micros.saturating_sub(inner.game.time_micros());
        inner.game.advance(elapsed);
        Self::record_if_over(&mut inner);
        inner.last_now_micros = now_micros;
        let mut candidate = Self::snapshot_of(&inner);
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

    /// Advances through the supplied time, then pauses gravity and input.
    pub fn pause(&self, now_micros: u64) -> Result<StackfallSnapshot, StackfallError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(StackfallError::TimeWentBackwards);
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
            return Ok(Self::publish_fresh(&mut inner));
        }
        inner.last_now_micros = now_micros;
        Ok(Self::committed(&mut inner))
    }

    /// Resumes without applying background time to the simulation.
    pub fn resume(&self, now_micros: u64) -> Result<StackfallSnapshot, StackfallError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(StackfallError::TimeWentBackwards);
        }
        if let Some(paused_at) = inner.paused_at_micros.take() {
            inner.origin_micros = inner.origin_micros.saturating_add(now_micros - paused_at);
            inner.revision = inner.revision.saturating_add(1);
            inner.last_now_micros = now_micros;
            return Ok(Self::publish_fresh(&mut inner));
        }
        inner.last_now_micros = now_micros;
        Ok(Self::committed(&mut inner))
    }

    /// Restarts with a deterministic new piece stream and a fresh time origin.
    pub fn restart(&self, now_micros: u64) -> Result<StackfallSnapshot, StackfallError> {
        let mut inner = self.lock();
        if now_micros < inner.last_now_micros {
            return Err(StackfallError::TimeWentBackwards);
        }
        inner.restart_count = inner.restart_count.saturating_add(1);
        inner.game = Stackfall::new(derive_seed(self.seed, inner.restart_count));
        inner.origin_micros = now_micros;
        inner.last_now_micros = now_micros;
        inner.last_event_micros = None;
        inner.paused_at_micros = None;
        inner.recorded = false;
        inner.revision = inner.revision.saturating_add(1);
        Ok(Self::publish_fresh(&mut inner))
    }
}
