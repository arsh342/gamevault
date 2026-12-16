import SwiftUI

// Floating custom chrome (the in-game top bar buttons and the action dock)
// uses Liquid Glass on iOS/macOS 26+ and a regular material before that.
// Never use these on boards, cards or pieces (DESIGN_LANGUAGE.md §9).

extension View {
    /// Glass (or material) behind floating chrome, in the given shape.
    @ViewBuilder
    func floatingChrome<S: Shape>(in shape: S, interactive: Bool = false) -> some View {
        if #available(iOS 26, macOS 26, *) {
            glassEffect(interactive ? .regular.interactive() : .regular, in: shape)
        } else {
            background(.regularMaterial, in: shape)
                .overlay(shape.stroke(Tokens.Palette.border.opacity(0.6), lineWidth: 0.5))
        }
    }
}

/// A circular glass button for the in-game top bar.
struct ChromeIconButtonStyle: ButtonStyle {
    var size: CGFloat = 44

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .labelStyle(.iconOnly)
            .font(.system(size: 17, weight: .semibold, design: .rounded))
            .foregroundStyle(Tokens.Palette.textPrimary)
            .frame(width: size, height: size)
            .background(Tokens.Palette.surface, in: Circle())
            .overlay(Circle().strokeBorder(Tokens.Palette.border, lineWidth: 1))
            .contentShape(Circle())
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

/// The same look for a `Menu` label.
struct ChromeIcon: View {
    let systemImage: String
    var size: CGFloat = 44

    var body: some View {
        Image(systemName: systemImage)
            .font(.system(size: 17, weight: .semibold, design: .rounded))
            .foregroundStyle(Tokens.Palette.textPrimary)
            .frame(width: size, height: size)
            .background(Tokens.Palette.surface, in: Circle())
            .overlay(Circle().strokeBorder(Tokens.Palette.border, lineWidth: 1))
            .contentShape(Circle())
    }
}
