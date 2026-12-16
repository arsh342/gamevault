import Foundation
import Observation

/// One turn-based game in progress. Holds the Rust `GameSession` and the
/// latest snapshot; the views render the snapshot and call `play`, `undo` and
/// `restart`. All rules (whose turn, legal moves, results, stats) come from
/// the core: this class only sequences calls, paces the AI and derives
/// feedback events from snapshot changes. Shared by every turn-based game.
@MainActor
@Observable
final class TurnGameModel: Identifiable, Hashable {
    let setup: GameSetup
    private(set) var snapshot: GameSnapshot
    /// The last sound/haptic event, for the view to play.
    private(set) var feedback: FeedbackEvent?

    /// Wins per seat since this screen opened (restarts keep counting).
    private(set) var sessionWins: [Int]
    /// The stat line for the result card, set when a game ends.
    private(set) var resultSummary: ResultSummary?

    /// Called once each time a game ends (the core has already recorded stats).
    @ObservationIgnored var onFinished: (() -> Void)?
    @ObservationIgnored private let store: VaultStore?
    /// This setup's stats bucket before the current game, to show deltas.
    @ObservationIgnored private var statsBefore: StatEntry?

    @ObservationIgnored private let session: GameSession
    @ObservationIgnored private var aiTask: Task<Void, Never>?
    @ObservationIgnored private var feedbackCount = 0
    /// Minimum time the AI appears to think, so its move doesn't land instantly.
    @ObservationIgnored private let aiMinimumDelay: Duration

    var info: GameInfo { setup.info }

    init(setup: GameSetup, playerName: String, store: VaultStore?,
         seed: UInt64 = UInt64.random(in: .min ... .max),
         aiMinimumDelay: Duration = .seconds(Tokens.Motion.aiThinkingMin)) throws {
        self.setup = setup
        self.aiMinimumDelay = aiMinimumDelay
        self.store = store
        session = try GameSession.withOptions(kind: setup.info.kind, seats: setup.seats(playerName: playerName),
                                              seed: seed, options: setup.boardOptions, store: store)
        let first = session.snapshot()
        snapshot = first
        sessionWins = Array(repeating: 0, count: max(first.seats.count, 2))
        statsBefore = nil
        statsBefore = currentStats()
    }

    nonisolated static func == (lhs: TurnGameModel, rhs: TurnGameModel) -> Bool { lhs === rhs }
    nonisolated func hash(into hasher: inout Hasher) { hasher.combine(ObjectIdentifier(self)) }

    // MARK: Derived state for the UI

    var isOver: Bool { snapshot.outcome != .ongoing }
    var isAIThinking: Bool { snapshot.aiToMove && !isOver }
    var canUndo: Bool { snapshot.canUndo }
    var isVsAI: Bool { setup.mode == .vsAi }

    /// True if a person on this device may place a mark now.
    var acceptsInput: Bool { !isOver && !snapshot.aiToMove }

    func isLegal(_ code: UInt32) -> Bool {
        acceptsInput && snapshot.legalMoves.contains(code)
    }

    func seatName(_ seat: Int) -> String {
        snapshot.seats.indices.contains(seat) ? snapshot.seats[seat].name : ""
    }

    func seatLabel(_ seat: Int) -> String {
        info.seatLabels.indices.contains(seat) ? info.seatLabels[seat] : "\(seat + 1)"
    }

    /// One line describing the state: whose turn, AI thinking, or the result.
    var statusText: String {
        switch snapshot.outcome {
        case .ongoing:
            if snapshot.aiToMove { return String(localized: "AI is thinking…") }
            if isVsAI { return String(localized: "Your turn") }
            let seat = Int(snapshot.toMove)
            return String(localized: "\(seatName(seat))'s turn (\(seatLabel(seat)))")
        case .draw:
            return String(localized: "It's a draw")
        case .won(let seat):
            if isVsAI {
                return snapshot.result == .won ? String(localized: "You win!") : String(localized: "AI wins")
            }
            return String(localized: "\(seatName(Int(seat))) wins!")
        case .lost(let seat):
            return isVsAI ? String(localized: "You lost") : String(localized: "\(seatName(Int(seat))) lost")
        }
    }

    /// The result card's headline: "You win!", "AI wins", "Draw" or "Ana wins".
    var resultTitle: String {
        switch snapshot.outcome {
        case .ongoing: return ""
        case .draw: return String(localized: "Draw")
        case .won(let seat):
            if isVsAI {
                return snapshot.result == .won ? String(localized: "You win!") : String(localized: "AI wins")
            }
            return String(localized: "\(seatName(Int(seat))) wins")
        case .lost(let seat):
            return isVsAI ? String(localized: "You lost") : String(localized: "\(seatName(Int(seat))) lost")
        }
    }

    /// The seat that won, if any.
    var winningSeat: Int? {
        if case let .won(seat) = snapshot.outcome { return Int(seat) }
        return nil
    }

    // MARK: Actions

    /// Starts the AI if it's its turn (call when the screen appears).
    func start() {
        scheduleAIIfNeeded()
    }

    /// Stops any AI work (call when the screen goes away).
    func stop() {
        aiTask?.cancel()
        aiTask = nil
    }

    /// A tap on the board: plays the move if it's legal now. Returns false for
    /// an illegal tap (occupied cell, not your turn) so the view can shake.
    @discardableResult
    func tap(_ code: UInt32) -> Bool {
        guard !isOver else { return true }
        guard isLegal(code) else { return false }
        play(code)
        return true
    }

    /// Plays a move for the person whose turn it is. Ignored if not allowed.
    func play(_ code: UInt32) {
        guard isLegal(code) else { return }
        do {
            apply(try session.play(moveCode: code))
        } catch {
            // The core refused (e.g. a stale tap); show its current state.
            apply(session.snapshot())
        }
    }

    /// Rolls the Ludo die for the current human seat.
    func rollLudo() {
        guard !isOver, !snapshot.aiToMove, setup.info.kind == .ludo else { return }
        do {
            apply(try session.rollLudo())
        } catch {
            apply(session.snapshot())
        }
    }

    func undo() {
        guard canUndo else { return }
        stop()
        if let snap = try? session.undo() {
            apply(snap)
        }
    }

    func restart() {
        stop()
        apply(session.restart())
    }

    /// Waits for pending AI work. For tests.
    func waitForAI() async {
        while let task = aiTask {
            await task.value
            if aiTask == task { aiTask = nil }
        }
    }

    // MARK: Internals

    private func apply(_ new: GameSnapshot) {
        let old = snapshot
        guard new.revision >= old.revision else { return }
        snapshot = new
        if let kind = Self.feedbackKind(from: old, to: new) {
            feedbackCount += 1
            feedback = FeedbackEvent(id: feedbackCount, kind: kind)
        }
        if old.result == nil, new.result != nil {
            if case let .won(seat) = new.outcome, sessionWins.indices.contains(Int(seat)) {
                sessionWins[Int(seat)] += 1
            }
            resultSummary = summarize(result: new.result)
            onFinished?()
        } else if new.result == nil {
            resultSummary = nil
        }
        scheduleAIIfNeeded()
    }

    /// Which sound/haptic a change deserves: the result when a game ends,
    /// otherwise a move sound when a mark was placed. Undo and restart are silent.
    static func feedbackKind(from old: GameSnapshot, to new: GameSnapshot) -> FeedbackEvent.Kind? {
        if old.result == nil, let result = new.result {
            switch result {
            case .won: return .victory
            case .lost: return .defeat
            case .draw: return .draw
            }
        }
        if new.moveCount > old.moveCount { return .move }
        return nil
    }

    // MARK: Result summary

    private var bucket: String {
        isVsAI ? "ai:\(setup.difficulty.storageKey)" : "local"
    }

    private func currentStats() -> StatEntry? {
        store?.stats(game: info.kind).first { $0.bucket == bucket }
    }

    /// One stat line with a delta for the result card, e.g. "Streak 3 → 4".
    private func summarize(result: PlayerResult?) -> ResultSummary {
        let before = statsBefore
        let after = currentStats()
        statsBefore = after
        guard isVsAI else {
            let parts = sessionWins.indices.map { "\(seatName($0)) \(sessionWins[$0])" }
            return ResultSummary(line: String(localized: "This session: \(parts.joined(separator: " · "))"), badge: nil)
        }
        guard let after else {
            return ResultSummary(line: String(localized: "You \(sessionWins[setup.humanSeat]) · AI \(sessionWins[1 - setup.humanSeat])"), badge: nil)
        }
        let record = session.lastRecord()
        let was = Int(record?.streakBefore ?? before?.currentStreak ?? 0)
        let now = Int(record?.streakAfter ?? after.currentStreak)
        let newBest = result == .won && after.bestStreak > (before?.bestStreak ?? 0) && after.bestStreak >= 2
        if was > 0 || now > 0 {
            return ResultSummary(line: String(localized: "Streak \(was) → \(now)"),
                                 badge: newBest ? String(localized: "New best") : nil)
        }
        return ResultSummary(line: String(localized: "Vs \(setup.difficulty.title) AI: \(after.won) won, \(after.lost) lost"), badge: nil)
    }

    private func scheduleAIIfNeeded() {
        guard aiTask == nil, snapshot.aiToMove, !isOver else { return }
        let session = self.session
        let delay = aiMinimumDelay
        aiTask = Task { [weak self] in
            // Think and wait at the same time: the move shows after
            // max(thinking time, minimum delay).
            async let move = session.playAi()
            try? await Task.sleep(for: delay)
            let result: GameSnapshot?
            do { result = try await move } catch { result = nil } // Superseded by undo/restart: ignore.
            guard let self, !Task.isCancelled else { return }
            self.aiTask = nil
            if let result { self.apply(result) }
        }
    }
}

/// The result card's stat line and optional marigold badge.
struct ResultSummary: Equatable {
    let line: String
    let badge: String?
}
