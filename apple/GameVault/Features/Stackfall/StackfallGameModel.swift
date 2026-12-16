import Foundation
import Observation

@MainActor
@Observable
final class StackfallGameModel: Identifiable, Hashable {
    let setup: GameSetup
    private let session: StackfallSession
    private(set) var snapshot: StackfallSnapshot
    private var ticker: Task<Void, Never>?
    private var paused = false

    nonisolated static func == (lhs: StackfallGameModel, rhs: StackfallGameModel) -> Bool { lhs === rhs }

    nonisolated func hash(into hasher: inout Hasher) { hasher.combine(ObjectIdentifier(self)) }

    init(setup: GameSetup) {
        self.setup = setup
        let now = Self.nowMicros()
        self.session = StackfallSession(seed: UInt64.random(in: .min ... .max), monotonicNowMicros: now)
        self.snapshot = session.snapshot()
        startTicker()
    }

    func input(_ control: StackfallControl, pressed: Bool) {
        guard !snapshot.gameOver, !paused else { return }
        do {
            snapshot = try session.input(control: control, pressed: pressed, atMicros: Self.nowMicros())
        } catch {
            snapshot = session.snapshot()
        }
    }

    func restart() {
        do {
            snapshot = try session.restart(nowMicros: Self.nowMicros())
        } catch {
            snapshot = session.snapshot()
        }
        if !paused { startTicker() }
    }

    func pause() {
        guard !paused else { return }
        paused = true
        for control in [StackfallControl.left, .right, .down] {
            _ = try? session.input(control: control, pressed: false, atMicros: Self.nowMicros())
        }
        snapshot = (try? session.pause(nowMicros: Self.nowMicros())) ?? session.snapshot()
    }

    func resume() {
        guard paused else { return }
        paused = false
        snapshot = (try? session.resume(nowMicros: Self.nowMicros())) ?? session.snapshot()
        if !snapshot.gameOver { startTicker() }
    }

    private func startTicker() {
        guard ticker == nil else { return }
        ticker = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(16))
                guard let self, !self.paused, !self.snapshot.gameOver else { break }
                self.snapshot = (try? self.session.advanceTo(nowMicros: Self.nowMicros())) ?? self.session.snapshot()
            }
            self?.ticker = nil
        }
    }

    private static func nowMicros() -> UInt64 {
        DispatchTime.now().uptimeNanoseconds / 1_000
    }
}
