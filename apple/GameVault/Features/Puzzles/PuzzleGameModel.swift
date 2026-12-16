import Foundation
import Observation
import GameVaultCore

/// Owns one Rust-backed puzzle session. The core remains authoritative for
/// puzzle state; this model only manages lifecycle, timing and presentation.
@MainActor
@Observable
final class PuzzleGameModel: Identifiable, Hashable {
    let setup: GameSetup
    private(set) var snapshot: PuzzleSnapshot
    private(set) var feedback: FeedbackEvent?
    private(set) var resultSummary: ResultSummary?

    @ObservationIgnored var onFinished: (() -> Void)?
    @ObservationIgnored private let session: PuzzleSession
    @ObservationIgnored private let clock: () -> UInt64
    @ObservationIgnored private let nextSeed: () -> UInt64
    @ObservationIgnored private var ticker: Task<Void, Never>?
    @ObservationIgnored private var mismatchTask: Task<Void, Never>?
    @ObservationIgnored private var feedbackCount = 0

    var info: GameInfo { setup.info }
    var isOver: Bool { snapshot.status == .won || snapshot.status == .lost }
    var isPaused: Bool { snapshot.status == .paused }
    var elapsedSeconds: Int { Int(snapshot.elapsedMs / 1_000) }
    var resultTitle: String {
        switch snapshot.status {
        case .won: String(localized: "Puzzle complete!")
        case .lost: String(localized: "Game over")
        case .ready, .playing, .paused: ""
        }
    }
    var acceptsInput: Bool { !isOver && !isPaused }
    var isMinesweeper: Bool { info.id == "minesweeper" }
    private var hasPendingMemoryMismatch: Bool {
        guard setup.info.id == "memory",
              case let .memory(_, _, _, _, _, _, pending) = snapshot.view else { return false }
        return pending
    }
    var timerText: String { String(localized: "\(elapsedSeconds)s") }

    init(setup: GameSetup, store: VaultStore?, seed: UInt64 = UInt64.random(in: .min ... .max),
         clock: @escaping () -> UInt64 = { DispatchTime.now().uptimeNanoseconds / 1_000_000 }) throws {
        self.setup = setup
        self.clock = clock
        self.nextSeed = { UInt64.random(in: .min ... .max) }
        let puzzleMode: PuzzleMode = setup.info.id == "memory" ? setup.puzzleMode : .solo
        let options = setup.puzzleOptions
        let session = try PuzzleSession.withOptions(
            kind: setup.info.kind,
            level: setup.puzzleDifficulty,
            mode: puzzleMode,
            seed: seed,
            options: options,
            store: store
        )
        self.session = session
        self.snapshot = session.snapshot(nowMs: clock())
    }

    nonisolated static func == (lhs: PuzzleGameModel, rhs: PuzzleGameModel) -> Bool { lhs === rhs }
    nonisolated func hash(into hasher: inout Hasher) { hasher.combine(ObjectIdentifier(self)) }

    func start() {
        guard ticker == nil, !isOver, !isPaused else { return }
        apply(session.start(nowMs: clock()))
        startTicker()
        if hasPendingMemoryMismatch { scheduleMismatchResolution() }
    }

    func stop() {
        ticker?.cancel()
        ticker = nil
        mismatchTask?.cancel()
        mismatchTask = nil
    }

    func pause() {
        guard !isOver, !isPaused else { return }
        stop()
        apply(session.pause(nowMs: clock()))
    }

    func resume() {
        guard isPaused else { return }
        apply(session.resume(nowMs: clock()))
        startTicker()
        if hasPendingMemoryMismatch { scheduleMismatchResolution() }
    }

    func restart() {
        stop()
        do {
            apply(try session.restart(seed: nextSeed(), nowMs: clock()))
            // Rust restart leaves the puzzle in .ready; start it and restart the ticker.
            apply(session.start(nowMs: clock()))
            startTicker()
        } catch {
            refresh()
        }
    }

    func act(_ action: PuzzleAction) {
        guard acceptsInput else { return }
        do {
            let next = try session.act(action: action, nowMs: clock())
            apply(next)
            if case .memoryMismatch = next.outcome {
                scheduleMismatchResolution()
            }
        } catch {
            refresh()
        }
    }

    func refresh() {
        apply(session.snapshot(nowMs: clock()))
    }

    private func startTicker() {
        guard ticker == nil, !isOver else { return }
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1))
                guard let self, !Task.isCancelled else { return }
                self.refresh()
            }
        }
    }

    private func scheduleMismatchResolution() {
        guard hasPendingMemoryMismatch else { return }
        mismatchTask?.cancel()
        mismatchTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(800))
            guard let self, !Task.isCancelled else { return }
            do { self.apply(try self.session.resolveMismatch(nowMs: self.clock())) }
            catch { self.refresh() }
            self.mismatchTask = nil
        }
    }

    private func apply(_ next: PuzzleSnapshot) {
        guard next.revision >= snapshot.revision else { return }
        let old = snapshot
        snapshot = next
        if old.status != .won && old.status != .lost && isOver {
            feedbackCount += 1
            feedback = FeedbackEvent(id: feedbackCount, kind: next.status == .won ? .victory : .defeat)
            let record = session.lastRecord()
            let isNewBest = record?.newBestTime == true || record?.newFewestMoves == true
            resultSummary = ResultSummary(
                line: resultLine(record: record, snapshot: next),
                badge: isNewBest ? String(localized: "New best") : nil
            )
            onFinished?()
        } else if !isOver {
            resultSummary = nil
            if next.moves > old.moves {
                feedbackCount += 1
                feedback = FeedbackEvent(id: feedbackCount, kind: .move)
            }
        }
    }

    private func resultLine(record: RecordUpdate?, snapshot: PuzzleSnapshot) -> String {
        let time = snapshot.elapsedMs / 1_000
        let moves = snapshot.moves
        let base = String(localized: "Time · \(time)s · Moves · \(moves)")
        guard let record else { return base }
        if record.newBestTime { return "\(base) · \(String(localized: "New best time"))" }
        if record.newFewestMoves { return "\(base) · \(String(localized: "Fewest moves"))" }
        return base
    }
}


private extension GameSetup {
    var puzzleOptions: PuzzleOptions {
        PuzzleOptions(noGuess: noGuessMinesweeper, questionMarks: minesweeperQuestionMarks, wordTheme: wordSearchTheme)
    }
}
