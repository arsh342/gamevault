import SwiftUI

/// A player's plaque: seat token, name and score. The active seat gets a
/// marigold underline bar and a gentle 1.03 scale; a thinking AI shows three
/// bouncing dots (DESIGN_LANGUAGE.md §5).
struct Plaque: View {
    let seat: Int
    let seatLabel: String
    let name: String
    let score: Int
    var isActive = false
    var isThinking = false
    var isWinner = false
    /// What the score counts, for VoiceOver (default "N wins").
    var scoreDescription: String?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme
    @ScaledMetric(relativeTo: .headline) private var tokenSize: CGFloat = 30

    var body: some View {
        HStack(spacing: Tokens.Space.m) {
            SeatToken(seat: seat, label: seatLabel)
                .frame(width: tokenSize, height: tokenSize)
            Text(name)
                .textRole(.headline)
                .foregroundStyle(Tokens.Palette.textPrimary)
                .lineLimit(1)
                .truncationMode(.tail)
                .layoutPriority(1)
            Spacer(minLength: 0)
            if isThinking {
                ThinkingDots()
                    .transition(.opacity)
            } else if isWinner {
                Image(systemName: "crown.fill")
                    .font(.system(size: tokenSize * 0.55, weight: .semibold))
                    .foregroundStyle(Tokens.Palette.brand)
                    .transition(.scale.combined(with: .opacity))
            }
            Text(score, format: .number)
                .textRole(.numeric)
                .foregroundStyle(Tokens.Palette.textPrimary)
                .contentTransition(.numericText(value: Double(score)))
        }
        .padding(.horizontal, Tokens.Space.m)
        .padding(.vertical, Tokens.Space.m)
        .frame(maxWidth: .infinity)
        .background {
            RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                .fill(Tokens.Palette.surfaceRaised)
                .elevation(.card, scheme: scheme)
        }
        .overlay {
            RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                .strokeBorder(Tokens.Palette.border, lineWidth: 1)
        }
        .overlay(alignment: .bottom) {
            Capsule()
                .fill(Tokens.Palette.brand)
                .frame(height: 3)
                .padding(.horizontal, Tokens.Space.l)
                .offset(y: 1)
                .opacity(isActive || isWinner ? 1 : 0)
                .scaleEffect(x: isActive || isWinner ? 1 : 0.3)
        }
        .scaleEffect(isActive && !reduceMotion ? 1.03 : 1)
        .animation(.gvSpring.reduced(reduceMotion), value: isActive)
        .animation(.gvSpring.reduced(reduceMotion), value: isWinner)
        .animation(.gvQuick, value: isThinking)
        .animation(.gvSpring.reduced(reduceMotion), value: score)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("\(seatLabel): \(name)"))
        .accessibilityValue(accessibilityValue)
    }

    private var accessibilityValue: Text {
        let wins = scoreDescription.map { Text($0) } ?? Text("\(score) wins")
        if isWinner { return Text("Winner, ") + wins }
        if isThinking { return Text("Thinking, ") + wins }
        if isActive { return Text("To move, ") + wins }
        return wins
    }
}

/// Three dots bouncing in turn. With Reduce Motion they pulse instead.
struct ThinkingDots: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .caption) private var dot: CGFloat = 6

    var body: some View {
        TimelineView(.animation) { context in
            let t = context.date.timeIntervalSinceReferenceDate
            HStack(spacing: dot * 0.6) {
                ForEach(0..<3, id: \.self) { i in
                    let phase = sin((t * 2 * .pi / 0.9) - Double(i) * 0.9)
                    let lift = max(0, phase)
                    Circle()
                        .fill(Tokens.Palette.textSecondary)
                        .frame(width: dot, height: dot)
                        .offset(y: reduceMotion ? 0 : -lift * dot * 0.8)
                        .opacity(reduceMotion ? 0.45 + 0.55 * lift : 1)
                }
            }
            .frame(height: dot * 2)
        }
        .accessibilityHidden(true)
    }
}
