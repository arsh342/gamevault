import AVFoundation

/// Something the player should hear and feel, produced from snapshot changes.
struct FeedbackEvent: Equatable, Sendable {
    enum Kind: Equatable, Sendable {
        case move, victory, defeat, draw

        var sound: SoundPlayer.Sound {
            switch self {
            case .move: .move
            case .victory: .victory
            case .defeat: .defeat
            case .draw: .draw
            }
        }
    }

    /// Increases with every event so equal kinds in a row still trigger.
    let id: Int
    let kind: Kind
}

/// Short game sounds, decoded and prepared ahead of time so they start
/// without delay. Uses the ambient audio category: it mixes with other audio
/// and respects the silent switch.
@MainActor
final class SoundPlayer {
    enum Sound: String, CaseIterable {
        case move, victory, defeat, draw
    }

    private var players: [Sound: AVAudioPlayer] = [:]
    private var loaded = false

    /// Loads and prepares every sound once. Cheap to call again.
    func preload() {
        guard !loaded else { return }
        loaded = true
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setCategory(.ambient, options: [.mixWithOthers])
        #endif
        for sound in Sound.allCases {
            guard let url = Bundle.main.url(forResource: sound.rawValue, withExtension: "mp3"),
                  let player = try? AVAudioPlayer(contentsOf: url) else { continue }
            player.prepareToPlay()
            players[sound] = player
        }
    }

    func play(_ sound: Sound) {
        if !loaded { preload() }
        guard let player = players[sound] else { return }
        if player.isPlaying { player.stop() }
        player.currentTime = 0
        player.play()
    }
}
