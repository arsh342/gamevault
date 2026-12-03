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

    /// Called once each time a game ends (the core has already recorded stats).
    @ObservationIgnored var onFinished: (() -> Void)?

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
        session = try GameSession(kind: setup.info.kind, seats: setup.seats(playerName: playerName), seed: seed, store: store)
        snapshot = session.snapshot()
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
        }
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
            onFinished?()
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
