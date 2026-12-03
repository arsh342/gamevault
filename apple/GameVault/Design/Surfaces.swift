import SwiftUI

// Wells, chips, cards and the segmented slab picker (DESIGN_LANGUAGE.md §5).

// MARK: - Well

/// The recessed background of a well: surfaceSunken with an inner shadow at the top edge.
struct WellBackground: View {
    var radius: CGFloat = Tokens.Radius.l
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let shade = scheme == .dark ? Color.black.opacity(0.7) : Tokens.Elevation.card.color.opacity(0.28)
        RoundedRectangle(cornerRadius: radius, style: .continuous)
            .fill(Tokens.Palette.surfaceSunken
                .shadow(.inner(color: shade, radius: Tokens.Tactile.wellInset, x: 0, y: Tokens.Tactile.wellInset)))
    }
}

/// A recessed area for boards and pads. Not pressable.
struct Well<Content: View>: View {
    var radius: CGFloat = Tokens.Radius.l
    var padding: CGFloat = Tokens.Space.m
    @ViewBuilder var content: () -> Content

    var body: some View {
        content()
            .padding(padding)
            .background(WellBackground(radius: radius))
    }
}

// MARK: - Chip

/// A flat pill label in caption text, for modes, difficulty and badges.
struct Chip: View {
    enum Tone { case paper, brand, onAccent(String) }

    let text: String
    var systemImage: String?
    var tone: Tone = .paper

    private var colors: (fill: Color, text: Color) {
        switch tone {
        case .paper: (Tokens.Palette.surfaceSunken, Tokens.Palette.textSecondary)
        case .brand: (Tokens.Palette.brand, Tokens.Palette.onBrand)
        case .onAccent(let id): (Tokens.onAccent(for: id), Tokens.accent(for: id))
        }
    }

    var body: some View {
        HStack(spacing: Tokens.Space.xs) {
            if let systemImage {
                Image(systemName: systemImage)
                    .imageScale(.small)
                    .fontWeight(.bold)
                    .accessibilityHidden(true)
            }
            Text(text)
                .lineLimit(1)
        }
        .textRole(.caption)
        .foregroundStyle(colors.text)
        .padding(.horizontal, Tokens.Space.s + 2)
        .padding(.vertical, Tokens.Space.xs + 1)
        .background(Capsule(style: .continuous).fill(colors.fill))
        .fixedSize()
    }
}

// MARK: - Cards

extension View {
    /// A flat paper card: surface colour, hairline border and the warm card shadow.
    /// Use for content that isn't pressable (stats, result card).
    func paperCard(radius: CGFloat = Tokens.Radius.l, fill: Color = Tokens.Palette.surface,
                   elevation level: ElevationLevel = .card) -> some View {
        modifier(PaperCard(radius: radius, fill: fill, level: level))
    }
}

private struct PaperCard: ViewModifier {
    let radius: CGFloat
    let fill: Color
    let level: ElevationLevel
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        content
            .background {
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .fill(fill)
                    .elevation(level, scheme: scheme)
            }
            .overlay {
                RoundedRectangle(cornerRadius: radius, style: .continuous)
                    .strokeBorder(Tokens.Palette.border, lineWidth: 1)
            }
    }
}

// MARK: - Section label

/// A small sentence-case label above a group of controls.
struct FieldLabel: View {
    let text: LocalizedStringKey

    init(_ text: LocalizedStringKey) { self.text = text }

    var body: some View {
        Text(text)
            .textRole(.caption)
            .foregroundStyle(Tokens.Palette.textSecondary)
            .accessibilityAddTraits(.isHeader)
    }
}

// MARK: - Segmented slab picker

/// Segmented choices in a sunken pill track; the selected one is a mini slab.
/// Stacks vertically when the options don't fit (large text).
struct SlabPicker<Value: Hashable>: View {
    let title: LocalizedStringKey
    @Binding var selection: Value
    let options: [Value]
    let label: (Value) -> String
    var systemImage: ((Value) -> String?)? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.hapticsEnabled) private var haptics

    var body: some View {
        ViewThatFits(in: .horizontal) {
            track(axis: .horizontal)
            track(axis: .vertical)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text(title))
        .animation(.gvSpring.reduced(reduceMotion), value: selection)
        .gvHaptic(.selection, trigger: selection, enabled: haptics)
    }

    private func track(axis: Axis) -> some View {
        let layout = axis == .horizontal
            ? AnyLayout(HStackLayout(spacing: Tokens.Space.xs))
            : AnyLayout(VStackLayout(spacing: Tokens.Space.xs))
        return layout {
            ForEach(options, id: \.self) { option in
                Button {
                    selection = option
                } label: {
                    HStack(spacing: Tokens.Space.xs) {
                        if let icon = systemImage?(option) {
                            Image(systemName: icon).fontWeight(.semibold).accessibilityHidden(true)
                        }
                        Text(label(option)).fixedSize(horizontal: axis == .horizontal, vertical: false)
                    }
                }
                .buttonStyle(SegmentStyle(selected: option == selection))
                .accessibilityAddTraits(option == selection ? .isSelected : [])
            }
        }
        .padding(Tokens.Space.xs)
        .background(
            RoundedRectangle(cornerRadius: axis == .horizontal ? 28 : Tokens.Radius.l, style: .continuous)
                .fill(Tokens.Palette.surfaceSunken)
        )
    }
}

/// One segment: flat text when unselected, a mini slab when selected.
private struct SegmentStyle: ButtonStyle {
    let selected: Bool
    private let depth: CGFloat = 3

    func makeBody(configuration: Configuration) -> some View {
        let label = configuration.label
            .textRole(.callout)
            .fontWeight(.semibold)
            .foregroundStyle(selected ? Tokens.Palette.textPrimary : Tokens.Palette.textSecondary)
            .padding(.horizontal, Tokens.Space.m)
            .frame(maxWidth: .infinity, minHeight: 40)
            .contentShape(Capsule())
        if selected {
            label.slab(.secondary, shape: .pill, depth: depth, sink: configuration.isPressed ? depth : 0)
        } else {
            // Flat: same footprint as the slab (face + lip), sitting at the pressed position.
            label
                .offset(y: depth / 2)
                .padding(.bottom, depth)
                .opacity(configuration.isPressed ? 0.6 : 1)
        }
    }
}
