import Foundation
import Observation
import OSLog

/// App-wide state: the saved-data store, the settings and the game catalog.
/// Created once at launch and shared through the SwiftUI environment.
@MainActor
@Observable
final class AppModel {
    /// Saved settings and stats. Nil only if no folder could be opened at all.
    let store: VaultStore?
    /// Games to show on Home, in display order (from the Rust core).
    let catalog: [GameInfo]
    /// Low-latency game sounds, preloaded the first time a game opens.
    let sounds = SoundPlayer()

    /// The current settings. Changes are saved straight away.
    var settings: AppSettings {
        didSet {
            guard settings != oldValue else { return }
            save()
        }
    }

    /// Bumped whenever stats change, so the Stats screen reloads.
    private(set) var statsRevision = 0

    /// The last game started, for Home's Continue row. Kept in UserDefaults:
    /// it is app UI state, not part of the core's saved data.
    private(set) var lastPlayed: LastPlayed?

    /// The longest current win streak against the AI across all games.
    private(set) var currentStreak = 0

    @ObservationIgnored private let defaults: UserDefaults

    private static let log = Logger(subsystem: "com.boltexpo.tictactoe", category: "app")

    init(store: VaultStore?, catalog: [GameInfo] = gameCatalog(), defaults: UserDefaults = .standard) {
        self.store = store
        self.catalog = catalog
        self.defaults = defaults
        self.settings = store?.settings() ?? AppSettings(theme: .system, sound: true, haptics: true, playerName: "You")
        self.lastPlayed = LastPlayed.load(from: defaults)
        refreshStreak()
    }

    /// Shelf entries for Home: all twelve games, playable when the catalog has them.
    var shelfEntries: [ShelfEntry] { ShelfEntry.entries(catalog: catalog) }

    func info(for id: String) -> GameInfo? { catalog.first { $0.id == id } }

    /// The catalog entry for a game the app can actually play.
    func playableInfo(for id: String) -> GameInfo? {
        ShelfEntry.implementedIds.contains(id) ? info(for: id) : nil
    }

    // MARK: Starting games

    /// Creates a game from a setup, remembers it for Continue and wires up stats.
    func startGame(_ setup: GameSetup) throws -> TurnGameModel {
        let model = try TurnGameModel(setup: setup, playerName: settings.playerName, store: store)
        model.onFinished = { [weak self] in self?.gameFinished() }
        remember(setup)
        return model
    }

    func startPuzzle(_ setup: GameSetup) throws -> PuzzleGameModel {
        let model = try PuzzleGameModel(setup: setup, store: store)
        model.onFinished = { [weak self] in self?.gameFinished() }
        remember(setup)
        return model
    }

    func startStackfall(_ setup: GameSetup) -> StackfallGameModel {
        let model = StackfallGameModel(setup: setup)
        remember(setup)
        return model
    }

    func remember(_ setup: GameSetup) {
        let last = LastPlayed(setup: setup)
        lastPlayed = last
        last.save(to: defaults)
    }

    /// The setup for the Continue row's "Play again", if that game is playable.
    func lastSetup() -> GameSetup? {
        guard let last = lastPlayed, let info = playableInfo(for: last.gameId) else { return nil }
        return last.setup(info: info, playerName: settings.playerName)
    }

    /// Opens the store in Application Support/GameVault. This is the only
    /// blocking work at launch (one small file). There is no legacy import on
    /// Apple: the old iOS app was never published.
    static func launch() -> AppModel {
        AppModel(store: openStore())
    }

    private static func openStore() -> VaultStore? {
        let fm = FileManager.default
        var candidates: [URL] = []
        if let support = try? fm.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true) {
            candidates.append(support.appendingPathComponent("GameVault", isDirectory: true))
        }
        // Last resort so the app still works (without keeping stats across launches).
        candidates.append(fm.temporaryDirectory.appendingPathComponent("GameVault", isDirectory: true))
        for dir in candidates {
            do {
                try fm.createDirectory(at: dir, withIntermediateDirectories: true)
                return try VaultStore.open(dir: dir.path)
            } catch {
                log.error("Could not open store at \(dir.path, privacy: .public): \(error.localizedDescription, privacy: .public)")
            }
        }
        return nil
    }

    private func save() {
        do {
            try store?.setSettings(settings: settings)
        } catch {
            Self.log.error("Could not save settings: \(error.localizedDescription, privacy: .public)")
        }
    }

    // MARK: Stats

    func stats(for kind: GameKind) -> [StatEntry] {
        store?.stats(game: kind) ?? []
    }

    /// Every game's stats buckets, in catalog order.
    func allStats() -> [GameStats] {
        store?.allStats() ?? []
    }

    /// Called when a game finishes, after the core has recorded the result.
    func gameFinished() {
        statsRevision += 1
        refreshStreak()
    }

    func resetAllStats() throws {
        try store?.resetAllStats()
        statsRevision += 1
        refreshStreak()
    }

    private func refreshStreak() {
        currentStreak = allStats()
            .flatMap(\.entries)
            .filter { $0.bucket.hasPrefix("ai") }
            .map { Int($0.currentStreak) }
            .max() ?? 0
    }

    // MARK: Feedback

    /// Plays the sound for a game event if Sound is on. Haptics are played by
    /// the view (`sensoryFeedback`) so they follow the Haptics setting there.
    func play(_ event: FeedbackEvent.Kind) {
        guard settings.sound else { return }
        sounds.play(event.sound)
    }
}
