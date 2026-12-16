#if DEBUG
import SwiftUI

/// Debug-only launch arguments for screenshots and manual testing:
///   -gvSection games|stats|settings
///   -gvOpenGame vsai|local        opens a game (Tic Tac Toe unless -gvGame) with default setup
///   -gvGame tictactoe             which game -gvOpenGame / -gvSetup use
///   -gvDifficulty easy|medium|hard  difficulty for -gvOpenGame vsai
///   -gvSeat 1                     the seat you play vs the AI
///   -gvMoves 4,0,8               plays these move codes (local games; vs AI the AI replies)
///   -gvGame fourinarow|checkers|dotsboxes  opens a board game instead
///   -gvSize 5                     Dots & Boxes board size (3–6)
///   -gvAutoplay 12|end            after -gvMoves, plays this many seeded legal
///                                 moves for whoever is to move (end = to the finish)
///   -gvSeed 3                     seed for -gvAutoplay and -gvSeekJump
///   -gvSeekJump YES               Checkers: plays seeded moves until the side to
///                                 move has a multi-jump, then selects its first hop
///   -gvRecord YES                 records the debug game's result in stats
///   -gvSetup YES                  opens the game's setup sheet
///   -gvSeedStats 6                resets stats, then plays real games against the
///                                 AI (Easy, with a simple strategy) and two local
///                                 games, so Stats, the streak chip and Continue have data
///   -gvGallery YES                shows every cover at several sizes
enum DebugLaunch {
    private static var defaults: UserDefaults { .standard }

    static var section: AppSection? {
        defaults.string(forKey: "gvSection").flatMap(AppSection.init(rawValue:))
    }

    static var opensSetup: Bool { defaults.bool(forKey: "gvSetup") }
    static var showsGallery: Bool { defaults.bool(forKey: "gvGallery") }

    private static var gameId: String { defaults.string(forKey: "gvGame") ?? "tictactoe" }

    @MainActor
    static func setupGame(app: AppModel) -> GameInfo? {
        app.playableInfo(for: gameId) ?? app.playableInfo(for: "tictactoe")
    }

    @MainActor
    static func openGame(app: AppModel) -> TurnGameModel? {
        guard let mode = defaults.string(forKey: "gvOpenGame"),
              let info = setupGame(app: app) else { return nil }
        var setup = GameSetup(info: info, playerName: app.settings.playerName)
        setup.mode = mode == "local" ? .local : .vsAi
        if setup.mode == .local { setup.localNames = ["Ana", "Ben"] }
        if let d = defaults.string(forKey: "gvDifficulty"),
           let difficulty = info.difficulties.first(where: { $0.storageKey == d }) {
            setup.difficulty = difficulty
        }
        if defaults.object(forKey: "gvSeat") != nil { setup.humanSeat = defaults.integer(forKey: "gvSeat") }
        if defaults.object(forKey: "gvSize") != nil { setup.boardSize = defaults.integer(forKey: "gvSize") }
        guard let model = try? TurnGameModel(setup: setup, playerName: app.settings.playerName,
                                             store: defaults.bool(forKey: "gvRecord") ? app.store : nil) else { return nil }
        model.onFinished = { [weak app] in app?.gameFinished() }
        let moves = (defaults.string(forKey: "gvMoves") ?? "")
            .split(separator: ",").compactMap { UInt32($0.trimmingCharacters(in: .whitespaces)) }
        for move in moves { model.play(move) }
        autoplay(model)
        return model
    }

    /// A small seeded generator so debug positions are repeatable.
    private struct SeededPicker {
        var state: UInt64
        mutating func next(_ count: Int) -> Int {
            state = state &* 6364136223846793005 &+ 1442695040888963407
            return Int((state >> 33) % UInt64(max(1, count)))
        }
    }

    /// Plays `-gvAutoplay` moves, or seeks a Checkers multi-jump (`-gvSeekJump`).
    @MainActor
    private static func autoplay(_ model: TurnGameModel) {
        var picker = SeededPicker(state: UInt64(max(1, defaults.integer(forKey: "gvSeed"))))
        if defaults.bool(forKey: "gvSeekJump"), model.info.kind == .checkers {
            for _ in 0..<40000 {
                guard case let .checkers(_, _, moves, _, _) = model.snapshot.board else { break }
                if model.acceptsInput, branchingJump(moves) != nil { break }
                if model.isOver { model.restart(); continue }
                guard model.acceptsInput, !model.snapshot.legalMoves.isEmpty else { break }
                model.play(model.snapshot.legalMoves[picker.next(model.snapshot.legalMoves.count)])
            }
            return
        }
        guard let value = defaults.string(forKey: "gvAutoplay") else { return }
        var remaining = value == "end" ? Int.max : (Int(value) ?? 0)
        while remaining > 0, model.acceptsInput, !model.snapshot.legalMoves.isEmpty {
            model.play(model.snapshot.legalMoves[picker.next(model.snapshot.legalMoves.count)])
            remaining -= 1
        }
    }

    /// With `-gvSeekJump`, the first two squares of a multi-jump to preselect.
    static func checkersSelection(moves: [CheckersMoveView]) -> [UInt8]? {
        guard defaults.bool(forKey: "gvSeekJump") else { return nil }
        return branchingJump(moves)
    }

    /// The first hop of a multi-jump that still has more than one way to go
    /// on, so selecting it shows a half-built path.
    private static func branchingJump(_ moves: [CheckersMoveView]) -> [UInt8]? {
        for move in moves where move.path.count >= 3 {
            let prefix = Array(Array(move.path).prefix(2))
            if moves.filter({ Array($0.path).starts(with: prefix) }).count >= 2 { return prefix }
        }
        return nil
    }

    /// Runs before the UI applies the other arguments.
    @MainActor
    static func prepare(app: AppModel) async {
        let count = defaults.integer(forKey: "gvSeedStats")
        guard count > 0, let info = app.info(for: "tictactoe") else { return }
        try? app.resetAllStats()
        // Two local games: X wins, then a draw.
        for moves: [UInt32] in [[0, 3, 1, 4, 2], [0, 4, 8, 1, 7, 6, 2, 5, 3]] {
            var setup = GameSetup(info: info, playerName: app.settings.playerName)
            setup.mode = .local
            setup.localNames = ["Ana", "Ben"]
            await play(setup, app: app, scripted: moves)
        }
        // One game against Hard (usually a draw), then Easy games for a streak.
        for i in 0...count {
            var setup = GameSetup(info: info, playerName: app.settings.playerName)
            setup.mode = .vsAi
            setup.difficulty = i == 0 ? .hard : .easy
            await play(setup, app: app, scripted: nil, seed: UInt64(i + 11))
        }
    }

    @MainActor
    private static func play(_ setup: GameSetup, app: AppModel, scripted: [UInt32]?, seed: UInt64 = 1) async {
        guard let model = try? TurnGameModel(setup: setup, playerName: app.settings.playerName, store: app.store,
                                             seed: seed, aiMinimumDelay: .zero) else { return }
        model.onFinished = { [weak app] in app?.gameFinished() }
        app.remember(setup)
        var script = scripted ?? []
        while !model.isOver {
            if model.snapshot.aiToMove {
                model.start()
                await model.waitForAI()
            } else if !script.isEmpty {
                model.play(script.removeFirst())
            } else if let move = bestMove(model) {
                model.play(move)
            } else {
                break
            }
        }
    }

    /// Win, block, centre, corner, anything: enough to beat Easy most of the time.
    @MainActor
    private static func bestMove(_ model: TurnGameModel) -> UInt32? {
        guard case let .ticTacToe(cells, _) = model.snapshot.board else { return model.snapshot.legalMoves.first }
        let legal = model.snapshot.legalMoves
        let me: Mark = model.snapshot.toMove == 0 ? .x : .o
        let them: Mark = me == .x ? .o : .x
        let lines = [[0, 1, 2], [3, 4, 5], [6, 7, 8], [0, 3, 6], [1, 4, 7], [2, 5, 8], [0, 4, 8], [2, 4, 6]]
        func completing(_ mark: Mark) -> UInt32? {
            for line in lines {
                let marks = line.map { cells[$0] }
                if marks.filter({ $0 == mark }).count == 2, let empty = line.first(where: { cells[$0] == .empty }) {
                    return UInt32(empty)
                }
            }
            return nil
        }
        for candidate in [completing(me), completing(them), 4, 0, 2, 6, 8].compactMap({ $0 }) where legal.contains(candidate) {
            return candidate
        }
        return legal.first
    }
}

/// Every cover at card, thumbnail and tiny sizes, for checking the art.
struct CoverGallery: View {
    private let ids = ShelfGame.all.map(\.id)

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
                    ForEach(ids, id: \.self) { id in
                        GameCover(id: id)
                            .aspectRatio(1.12, contentMode: .fit)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                }
                HStack(spacing: 6) {
                    ForEach(ids.prefix(6), id: \.self) { id in
                        GameCover(id: id).frame(width: 56, height: 56)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                }
                HStack(spacing: 6) {
                    ForEach(ids.suffix(6), id: \.self) { id in
                        GameCover(id: id).frame(width: 56, height: 56)
                            .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                }
                GameCover(id: defaults.string(forKey: "gvGame") ?? "tictactoe")
                    .frame(height: 300)
                    .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            }
            .padding(12)
            .padding(.top, 50)
        }
        .background(Tokens.Palette.background)
    }

    private var defaults: UserDefaults { .standard }
}
#endif
