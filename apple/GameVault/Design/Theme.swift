import SwiftUI

// Turns the generated design tokens (Shared/Generated/Tokens.swift) into SwiftUI
// fonts, colours and animations. Views use these helpers, never raw values.
// See docs/design/DESIGN_LANGUAGE.md ("Tabletop").

// MARK: - Typography

/// A text role from the type scale. Sizes scale with Dynamic Type.
enum TypeRole {
    case display, title, headline, body, callout, caption, numeric

    var style: Tokens.TextStyle {
        switch self {
        case .display: Tokens.Typography.display
        case .title: Tokens.Typography.title
        case .headline: Tokens.Typography.headline
        case .body: Tokens.Typography.body
        case .callout: Tokens.Typography.callout
        case .caption: Tokens.Typography.caption
        case .numeric: Tokens.Typography.numeric
        }
    }

    /// The Dynamic Type style this role scales with.
    var dynamicStyle: Font.TextStyle {
        switch self {
        case .display: .largeTitle
        case .title: .title
        case .headline: .headline
        case .body: .body
        case .callout: .callout
        case .caption: .caption
        case .numeric: .title2
        }
    }

    /// Tight tracking on display and title (about -1% and -0.5%), normal elsewhere.
    var trackingRatio: CGFloat {
        switch self {
        case .display: -0.01
        case .title: -0.005
        default: 0
        }
    }
}

private struct TokenFont: ViewModifier {
    let role: TypeRole
    var scaled = true
    @ScaledMetric private var size: CGFloat

    init(role: TypeRole, scaled: Bool) {
        self.role = role
        self.scaled = scaled
        _size = ScaledMetric(wrappedValue: role.style.size, relativeTo: role.dynamicStyle)
    }

    func body(content: Content) -> some View {
        let style = role.style
        let pointSize = scaled ? size : style.size
        let scale = pointSize / style.size
        // Token line heights are absolute; SwiftUI adds the extra as line spacing.
        let spacing = max(0, (style.lineHeight - style.size * 1.2) * scale)
        content
            .font(Font.system(size: pointSize, weight: style.weight, design: style.rounded ? .rounded : .default)
                .monospacedDigit(style.monospacedDigits))
            .tracking(pointSize * role.trackingRatio)
            .lineSpacing(spacing)
    }
}

private extension Font {
    func monospacedDigit(_ on: Bool) -> Font { on ? monospacedDigit() : self }
}

extension View {
    /// Applies a type-scale role from the design tokens. It scales with Dynamic Type
    /// unless `scaled` is false (used inside fixed-geometry art such as covers).
    func textRole(_ role: TypeRole, scaled: Bool = true) -> some View {
        modifier(TokenFont(role: role, scaled: scaled))
    }
}

// MARK: - Colour helpers

extension Tokens {
    /// Accent (print ink) for a game id, falling back to the brand colour.
    static func accent(for gameId: String) -> Color {
        gameAccent[gameId] ?? Palette.brand
    }

    /// Text and icon colour on a game's accent.
    static func onAccent(for gameId: String) -> Color {
        gameOnAccent[gameId] ?? Palette.onBrand
    }

    /// Seat colour by index (wraps around).
    static func seatColor(_ seat: Int) -> Color {
        let n = Tokens.seat.count
        return n == 0 ? Palette.brand : Tokens.seat[((seat % n) + n) % n]
    }

}

extension ColorScheme {
    /// How much black is mixed into a face colour to make its lip.
    var lipDarken: Double {
        self == .dark ? Tokens.Tactile.lipDarkenDark : Tokens.Tactile.lipDarken
    }
}

extension View {
    /// The warm card shadow in light mode; dark mode relies on borders instead.
    func elevation(_ level: ElevationLevel = .card, scheme: ColorScheme) -> some View {
        let e = level == .card ? Tokens.Elevation.card : Tokens.Elevation.raised
        return shadow(color: scheme == .dark ? .clear : e.color.opacity(e.opacity),
                      radius: e.blur / 2, x: 0, y: e.y)
    }
}

enum ElevationLevel { case card, raised }

// MARK: - Motion

enum Motion {
    /// Reduce Motion replaces movement with a 150ms fade.
    static let reducedFade = 0.15
}

extension Animation {
    /// The standard press/UI spring from the motion tokens.
    static var gvSpring: Animation {
        .spring(response: Tokens.Motion.springResponse, dampingFraction: Tokens.Motion.springDamping)
    }

    /// The bouncier spring for placing pieces (a small overshoot).
    static var gvPiece: Animation {
        .spring(response: Tokens.Motion.pieceSpringResponse, dampingFraction: Tokens.Motion.pieceSpringDamping)
    }

    static var gvTap: Animation { .easeOut(duration: Tokens.Motion.tap) }
    static var gvQuick: Animation { .easeOut(duration: Tokens.Motion.quick) }
    static var gvStandard: Animation { .easeInOut(duration: Tokens.Motion.standard) }
    static var gvEmphasized: Animation { .easeInOut(duration: Tokens.Motion.emphasized) }
    static var gvReducedFade: Animation { .easeInOut(duration: Motion.reducedFade) }

    /// `self`, or the Reduce Motion fade.
    func reduced(_ reduceMotion: Bool) -> Animation { reduceMotion ? .gvReducedFade : self }
}

// MARK: - Haptics setting in the environment

private struct HapticsEnabledKey: EnvironmentKey {
    static let defaultValue = true
}

extension EnvironmentValues {
    /// Mirrors the Haptics setting so design components can follow it.
    var hapticsEnabled: Bool {
        get { self[HapticsEnabledKey.self] }
        set { self[HapticsEnabledKey.self] = newValue }
    }
}

extension View {
    /// A haptic that only plays when the Haptics setting is on (iOS only).
    @ViewBuilder
    func gvHaptic<T: Equatable>(_ feedback: SensoryFeedback, trigger: T, enabled: Bool) -> some View {
        #if os(iOS)
        sensoryFeedback(trigger: trigger) { _, _ in enabled ? feedback : nil }
        #else
        self
        #endif
    }
}
