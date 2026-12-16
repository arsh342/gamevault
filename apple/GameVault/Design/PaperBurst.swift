import SwiftUI

/// A short burst of paper-cut shapes for wins: 26 pieces in the given colours,
/// under a second. With Reduce Motion the shapes appear in place and fade.
struct PaperBurst: View {
    let colors: [Color]
    /// Where the burst starts, relative to the view.
    var origin: UnitPoint = UnitPoint(x: 0.5, y: 0.45)

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme
    @State private var start = Date()
    @State private var finished = false

    private static let duration: Double = 0.95
    private static let particles: [Particle] = {
        var rng = SplitMix(seed: 0x6A_6D_65)
        return (0..<26).map { i in
            let angle = Double.pi * (1.1 + 0.8 * rng.unit())   // upwards fan
            let speed = 340 + 380 * rng.unit()
            return Particle(
                velocity: CGVector(dx: cos(angle) * speed, dy: sin(angle) * speed),
                spin: (rng.unit() - 0.5) * 14,
                size: 7 + 7 * rng.unit(),
                kind: i % 3,
                colorIndex: i % 3)
        }
    }()

    var body: some View {
        ZStack {
            if !finished { burst }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .task {
            start = Date()
            try? await Task.sleep(for: .seconds(Self.duration))
            finished = true
        }
    }

    private var burst: some View {
        TimelineView(.animation) { timeline in
            let t = timeline.date.timeIntervalSince(start)
            Canvas { context, size in
                guard t < Self.duration, !colors.isEmpty else { return }
                let o = CGPoint(x: size.width * origin.x, y: size.height * origin.y)
                let fade = 1 - max(0, (t - Self.duration * 0.55) / (Self.duration * 0.45))
                for p in Self.particles {
                    let time = reduceMotion ? 0.32 : t
                    let gravity = 1100.0
                    let pos = CGPoint(x: o.x + p.velocity.dx * time,
                                      y: o.y + p.velocity.dy * time + 0.5 * gravity * time * time)
                    var ctx = context
                    ctx.opacity = reduceMotion ? max(0, 1 - t / Self.duration) : fade
                    ctx.translateBy(x: pos.x, y: pos.y)
                    ctx.rotate(by: .radians(p.spin * time))
                    let color = colors[p.colorIndex % colors.count]
                    let path = p.path
                    ctx.fill(path.offsetBy(dx: 0, dy: 1.8), with: .color(color.mixedWithBlack(scheme.lipDarken, in: context.environment)))
                    ctx.fill(path, with: .color(color))
                }
            }
        }
    }

    private struct Particle {
        let velocity: CGVector
        let spin: Double
        let size: CGFloat
        let kind: Int
        let colorIndex: Int

        var path: Path {
            let s = size
            switch kind {
            case 0:
                return Path(roundedRect: CGRect(x: -s * 0.35, y: -s * 0.6, width: s * 0.7, height: s * 1.2), cornerRadius: s * 0.15)
            case 1:
                return Path(ellipseIn: CGRect(x: -s / 2, y: -s / 2, width: s, height: s))
            default:
                var p = Path()
                p.move(to: CGPoint(x: 0, y: -s * 0.6))
                p.addLine(to: CGPoint(x: s * 0.55, y: s * 0.4))
                p.addLine(to: CGPoint(x: -s * 0.55, y: s * 0.4))
                p.closeSubpath()
                return p
            }
        }
    }
}

/// A tiny deterministic generator so the burst looks the same every time.
private struct SplitMix {
    var state: UInt64
    init(seed: UInt64) { state = seed }

    mutating func next() -> UInt64 {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return z ^ (z >> 31)
    }

    mutating func unit() -> Double { Double(next() >> 11) / Double(1 << 53) }
}
