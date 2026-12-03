#if DEBUG
import Foundation

/// Debug-only launch arguments for screenshots and manual testing:
///   -gvSection games|stats|settings
///   -gvOpenGame vsai|local        opens Tic Tac Toe with default setup
///   -gvMoves 4,0,8               plays these cells (local games; vs AI the AI replies)
///   -gvRecord YES                 records the debug game's result in stats
///   -gvSetup YES                  opens the first game's setup sheet
enum DebugLaunch {
    private static var defaults: UserDefaults { .standard }

    static var section: AppSection? {
        defaults.string(forKey: "gvSection").flatMap(AppSection.init(rawValue:))
    }

    static var opensSetup: Bool { defaults.bool(forKey: "gvSetup") }

    @MainActor
    static func openGame(app: AppModel) -> TurnGameModel? {
        guard let mode = defaults.string(forKey: "gvOpenGame"),
              let info = app.catalog.first else { return nil }
        var setup = GameSetup(info: info, playerName: app.settings.playerName)
        setup.mode = mode == "local" ? .local : .vsAi
        if setup.mode == .local { setup.localNames = ["Ana", "Ben"] }
        guard let model = try? TurnGameModel(setup: setup, playerName: app.settings.playerName, store: defaults.bool(forKey: "gvRecord") ? app.store : nil) else { return nil }
        let moves = (defaults.string(forKey: "gvMoves") ?? "")
            .split(separator: ",").compactMap { UInt32($0.trimmingCharacters(in: .whitespaces)) }
        model.onFinished = { [weak app] in app?.gameFinished() }
        for move in moves { model.play(move) }
        return model
    }
}
#endif
