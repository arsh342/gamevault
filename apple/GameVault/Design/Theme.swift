import SwiftUI

// Small helpers that turn the generated design tokens (Shared/Generated/Tokens.swift)
// into SwiftUI fonts, styles and animations. Views use these instead of raw values.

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
        case .numeric: .title3
        }
    }

    /// Headings use the rounded design; running text stays default.
    var design: Font.Design {
        switch self {
        case .display, .title, .headline, .numeric: .rounded
        case .body, .callout, .caption: .default
        }
    }
}

private struct TokenFont: ViewModifier {
    let role: TypeRole
    @ScaledMetric private var size: CGFloat

    init(role: TypeRole) {
        self.role = role
        _size = ScaledMetric(wrappedValue: role.style.size, relativeTo: role.dynamicStyle)
    }

    func body(content: Content) -> some View {
        let style = role.style
        let scale = size / style.size
        // Token line heights are absolute; SwiftUI adds the extra as line spacing.
        let spacing = max(0, (style.lineHeight - style.size * 1.2) * scale)
        content
            .font(.system(size: size, weight: style.weight, design: role.design))
            .monospacedDigit(style.monospacedDigits)
            .lineSpacing(spacing)
    }
}

private extension View {
    @ViewBuilder func monospacedDigit(_ on: Bool) -> some View {
        if on { self.monospacedDigit() } else { self }
    }
}

extension View {
    /// Applies a type-scale role from the design tokens.
    func textRole(_ role: TypeRole) -> some View {
        modifier(TokenFont(role: role))
    }

    /// A raised card: surface colour, large radius, hairline border.
    func cardSurface(radius: CGFloat = Tokens.Radius.l) -> some View {
        background(
            RoundedRectangle(cornerRadius: radius, style: .continuous)
                .fill(Tokens.Palette.surface)
        )
        .overlay(
            RoundedRectangle(cornerRadius: radius, style: .continuous)
                .strokeBorder(Tokens.Palette.border, lineWidth: 1)
        )
    }
}

extension Animation {
    /// The standard spring from the motion tokens.
    static var gvSpring: Animation {
        .spring(response: Tokens.Motion.springResponse, dampingFraction: Tokens.Motion.springDamping)
    }

    static var gvQuick: Animation { .easeOut(duration: Tokens.Motion.quick) }
    static var gvStandard: Animation { .easeInOut(duration: Tokens.Motion.standard) }
    static var gvEmphasized: Animation { .easeInOut(duration: Tokens.Motion.emphasized) }
}

/// Filled button in the game's (or brand) accent colour.
struct PrimaryButtonStyle: ButtonStyle {
    var tint: Color = Tokens.Palette.brand
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .textRole(.headline)
            .foregroundStyle(Tokens.Palette.onBrand)
            .frame(maxWidth: .infinity, minHeight: 50)
            .padding(.horizontal, Tokens.Space.l)
            .background(
                RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                    .fill(tint.opacity(isEnabled ? 1 : 0.4))
            )
            .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.97 : 1)
            .opacity(configuration.isPressed ? 0.9 : 1)
            .animation(.easeOut(duration: Tokens.Motion.tap), value: configuration.isPressed)
    }
}

/// Quiet button on a raised surface with a hairline border.
struct SecondaryButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .textRole(.callout)
            .foregroundStyle(isEnabled ? Tokens.Palette.textPrimary : Tokens.Palette.textTertiary)
            .frame(maxWidth: .infinity, minHeight: 44)
            .padding(.horizontal, Tokens.Space.m)
            .background(
                RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                    .fill(Tokens.Palette.surfaceRaised)
            )
            .overlay(
                RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                    .strokeBorder(Tokens.Palette.border, lineWidth: 1)
            )
            .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.97 : 1)
            .opacity(configuration.isPressed ? 0.85 : 1)
            .animation(.easeOut(duration: Tokens.Motion.tap), value: configuration.isPressed)
    }
}

extension Tokens {
    /// Accent for a game id, falling back to the brand colour.
    static func accent(for gameId: String) -> Color {
        gameAccent[gameId] ?? Palette.brand
    }
}
