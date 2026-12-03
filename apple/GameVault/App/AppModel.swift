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

    private static let log = Logger(subsystem: "com.boltexpo.tictactoe", category: "app")

    init(store: VaultStore?, catalog: [GameInfo] = gameCatalog()) {
        self.store = store
        self.catalog = catalog
        self.settings = store?.settings() ?? AppSettings(theme: .system, sound: true, haptics: true, playerName: "You")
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

    /// Called when a game finishes, after the core has recorded the result.
    func gameFinished() {
        statsRevision += 1
    }

    func resetAllStats() throws {
        try store?.resetAllStats()
        statsRevision += 1
    }

    // MARK: Feedback

    /// Plays the sound for a game event if Sound is on. Haptics are played by
    /// the view (`sensoryFeedback`) so they follow the Haptics setting there.
    func play(_ event: FeedbackEvent.Kind) {
        guard settings.sound else { return }
        sounds.play(event.sound)
    }
}
