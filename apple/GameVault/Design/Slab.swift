import SwiftUI

// The Tabletop signature (DESIGN_LANGUAGE.md §5): pressable things are raised
// slabs. A slab is a face shape sitting on a "lip" of the same shape `lipDepth`
// below it. Pressing moves the face down onto the lip: the slab "clicks".

// MARK: - Shape

/// The outline of a slab: pill, rounded rectangle or circle.
struct SlabShape: InsettableShape {
    enum Kind: Equatable { case pill, rounded(CGFloat), circle }

    var kind: Kind
    var insetAmount: CGFloat = 0

    static let pill = SlabShape(kind: .pill)
    static let circle = SlabShape(kind: .circle)
    static func rounded(_ radius: CGFloat) -> SlabShape { SlabShape(kind: .rounded(radius)) }

    func path(in rect: CGRect) -> Path {
        let r = rect.insetBy(dx: insetAmount, dy: insetAmount)
        switch kind {
        case .pill: return Capsule(style: .continuous).path(in: r)
        case .rounded(let radius):
            return RoundedRectangle(cornerRadius: max(0, radius - insetAmount), style: .continuous).path(in: r)
        case .circle: return Circle().path(in: r)
        }
    }

    func inset(by amount: CGFloat) -> SlabShape {
        var copy = self
        copy.insetAmount += amount
        return copy
    }
}

// MARK: - Colours

/// The colours of one slab: its face, the label on it, and its lip.
struct SlabColors {
    var face: Color
    var label: Color
    /// The lip colour in light mode. Nil means the face darkened by the
    /// `lipDarken` token. Dark mode always darkens the face (`lipDarkenDark`):
    /// a border-coloured lip would be lighter than a dark face.
    var lip: Color?
    /// Optional 1px outline on the face (used on paper-coloured slabs).
    var border: Color?

    /// Ink slab with onInk label.
    static var primary: SlabColors {
        SlabColors(face: Tokens.Palette.ink, label: Tokens.Palette.onInk)
    }

    /// surfaceRaised slab with a border-coloured lip.
    static var secondary: SlabColors {
        SlabColors(face: Tokens.Palette.surfaceRaised, label: Tokens.Palette.textPrimary,
                   lip: Tokens.Palette.border, border: Tokens.Palette.border)
    }

    /// A secondary slab with a danger label (destructive actions).
    static var danger: SlabColors {
        var c = secondary
        c.label = Tokens.Palette.danger
        return c
    }

    /// Game ink slab with the game's onAccent label.
    static func game(_ id: String) -> SlabColors {
        SlabColors(face: Tokens.accent(for: id), label: Tokens.onAccent(for: id))
    }

    /// Marigold slab (brand moments only).
    static var brand: SlabColors {
        SlabColors(face: Tokens.Palette.brand, label: Tokens.Palette.onBrand)
    }
}

// MARK: - Drawing

/// Draws the face of a slab: flat colour, optional border and the 1px top highlight.
struct SlabFace: View {
    let shape: SlabShape
    let colors: SlabColors

    var body: some View {
        ZStack {
            shape.fill(colors.face)
            // 1px highlight: a white tint showing only along the top edge.
            shape.fill(Color.white.opacity(Tokens.Tactile.highlightOpacity))
            shape.fill(colors.face).padding(.top, 1.25)
            if let border = colors.border {
                shape.strokeBorder(border, lineWidth: 1)
            }
        }
    }
}

/// Draws the lip under a slab face.
struct SlabLip: View {
    let shape: SlabShape
    let colors: SlabColors
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        ZStack {
            if let lip = colors.lip, scheme == .light {
                shape.fill(lip)
            } else {
                shape.fill(colors.face)
                shape.fill(Color.black.opacity(scheme.lipDarken))
            }
        }
    }
}

private struct SlabModifier: ViewModifier {
    let colors: SlabColors
    let shape: SlabShape
    let depth: CGFloat
    /// How far the face has sunk (0 = up, `depth` = fully pressed; negative lifts).
    let sink: CGFloat
    let flat: Bool
    let shadow: Bool
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        content
            .foregroundStyle(colors.label)
            .background { SlabFace(shape: shape, colors: colors) }
            .offset(y: flat ? depth : sink)
            .background {
                if !flat {
                    SlabLip(shape: shape, colors: colors)
                        .offset(y: depth)
                        .elevation(.card, scheme: shadow ? scheme : .dark)
                }
            }
            .padding(.bottom, depth)
    }
}

extension View {
    /// Puts the view on a slab: a face over a lip `depth` below it. The layout
    /// includes the lip, so pressing (`sink`) never moves anything around it.
    func slab(_ colors: SlabColors, shape: SlabShape = .rounded(Tokens.Radius.l),
              depth: CGFloat = Tokens.Tactile.lipDepth, sink: CGFloat = 0,
              flat: Bool = false, shadow: Bool = false) -> some View {
        modifier(SlabModifier(colors: colors, shape: shape, depth: depth, sink: sink, flat: flat, shadow: shadow))
    }
}

// MARK: - Button styles

/// A flat button style using the app palette. The legacy name is retained at
/// call sites; buttons no longer use raised slabs.
struct SlabButtonStyle: ButtonStyle {
    var colors: SlabColors
    var shape: SlabShape = .pill
    var depth: CGFloat = Tokens.Tactile.lipDepth
    var minHeight: CGFloat = 52
    var fullWidth = true
    var role: TypeRole = .headline
    var horizontalPadding: CGFloat = Tokens.Space.xl

    static var primary: SlabButtonStyle { SlabButtonStyle(colors: .primary) }
    static var secondary: SlabButtonStyle { SlabButtonStyle(colors: .secondary) }
    static func game(_ id: String) -> SlabButtonStyle { SlabButtonStyle(colors: .game(id)) }

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .labelStyle(SlabLabelStyle())
            .textRole(role)
            .lineLimit(2)
            .multilineTextAlignment(.center)
            .foregroundStyle(colors.label)
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, Tokens.Space.s)
            .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: minHeight)
            .background(colors.face, in: shape)
            .overlay {
                shape.strokeBorder(colors.border ?? .clear, lineWidth: colors.border == nil ? 0 : 1)
            }
            .opacity(configuration.isPressed ? 0.72 : 1)
            .opacity(isEnabled ? 1 : 0.45)
            .animation(.gvQuick, value: configuration.isPressed)
    }

    @Environment(\.isEnabled) private var isEnabled
}

/// A flat circular button around an SF Symbol.
struct IconSlabButtonStyle: ButtonStyle {
    var size: CGFloat = 44
    var colors: SlabColors = .secondary

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .labelStyle(.iconOnly)
            .font(.system(size: size * 0.4, weight: .semibold, design: .rounded))
            .foregroundStyle(colors.label)
            .frame(width: size, height: size)
            .background(colors.face, in: Circle())
            .overlay {
                Circle().strokeBorder(colors.border ?? .clear, lineWidth: colors.border == nil ? 0 : 1)
            }
            .opacity(configuration.isPressed ? 0.72 : 1)
            .opacity(isEnabled ? 1 : 0.45)
            .animation(.gvQuick, value: configuration.isPressed)
    }

    @Environment(\.isEnabled) private var isEnabled
}

/// Icon and title with the icon at semibold, spaced for slabs.
struct SlabLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: Tokens.Space.s) {
            configuration.icon.fontWeight(.semibold)
            configuration.title
        }
    }
}

/// Shared press behaviour: the face sinks by the lip depth on a spring, with a
/// light haptic; disabled slabs are flat at 40%; pointer hover lifts 1pt.
struct PressableSlab<Content: View>: View {
    let configuration: ButtonStyleConfiguration
    let colors: SlabColors
    let shape: SlabShape
    let depth: CGFloat
    @ViewBuilder let content: () -> Content

    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics
    @State private var hovering = false

    var body: some View {
        let pressed = configuration.isPressed && isEnabled
        content()
            .contentShape(shape)
            .slab(colors, shape: shape, depth: depth,
                  sink: pressed ? depth : (hovering && isEnabled ? -1 : 0),
                  flat: !isEnabled)
            .opacity(isEnabled ? 1 : 0.4)
            .animation(reduceMotion ? nil : .gvSpring, value: pressed)
            .animation(.gvQuick, value: hovering)
            .onHover { hovering = $0 }
            #if os(iOS)
            .sensoryFeedback(trigger: pressed) { _, new in new && haptics ? .impact(weight: .light) : nil }
            #endif
    }
}

// MARK: - Shake

/// A 2-step horizontal shake for illegal taps. Animate `trigger` by +1.
struct ShakeEffect: GeometryEffect {
    var trigger: CGFloat
    var amount: CGFloat = 6

    var animatableData: CGFloat {
        get { trigger }
        set { trigger = newValue }
    }

    func effectValue(size: CGSize) -> ProjectionTransform {
        // Two full swings per unit of trigger, fading out.
        let t = trigger - floor(trigger)
        let x = amount * sin(t * .pi * 4) * (1 - t)
        return ProjectionTransform(CGAffineTransform(translationX: x, y: 0))
    }
}
