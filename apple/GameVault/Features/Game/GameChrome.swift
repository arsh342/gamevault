import SwiftUI

// The parts every game screen shares (DESIGN_LANGUAGE.md §7, "Game screen
// anatomy"): top bar, status line, action dock, result card and How to play.

/// Back button, game name with mode under it, and a "…" menu.
struct GameTopBar<MenuItems: View>: View {
    let title: String
    let caption: String
    let onBack: () -> Void
    @ViewBuilder let menu: () -> MenuItems

    var body: some View {
        ZStack {
            VStack(spacing: 0) {
                Text(title)
                    .textRole(.headline)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                Text(caption)
                    .textRole(.caption)
                    .foregroundStyle(Tokens.Palette.textSecondary)
            }
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .padding(.horizontal, 56)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)

            HStack {
                Button(action: onBack) {
                    Label("Back", systemImage: "chevron.left")
                }
                .buttonStyle(ChromeIconButtonStyle())
                .keyboardShortcut("[", modifiers: .command)

                Spacer()

                Menu(content: menu) {
                    ChromeIcon(systemImage: "ellipsis")
                }
                .menuStyle(.button)
                .buttonStyle(.plain)
                .menuIndicator(.hidden)
                .fixedSize()
                .accessibilityLabel(Text("More"))
            }
        }
    }
}

/// One line of status in a fixed-height slot, so the layout never jumps.
struct StatusLine: View {
    let text: String
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack {
            // Reserves one line at the current text size.
            Text(verbatim: "Ag").hidden()
            Text(text)
                .id(text)
                .transition(.opacity.combined(with: .offset(y: reduceMotion ? 0 : 4)))
        }
        .textRole(.headline)
        .foregroundStyle(Tokens.Palette.textSecondary)
        .lineLimit(1)
        .minimumScaleFactor(0.7)
        .frame(maxWidth: .infinity)
        .animation(.gvQuick, value: text)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(text))
        .accessibilityAddTraits(.updatesFrequently)
    }
}

/// Secondary slab buttons on a floating glass dock, at the bottom.
struct ActionDock<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        HStack(spacing: Tokens.Space.m) {
            content()
        }
        .padding(Tokens.Space.s)
        .floatingChrome(in: RoundedRectangle(cornerRadius: Tokens.Radius.xl, style: .continuous))
    }
}

/// Shown after a game ends: cover, headline, a stat line with delta, and
/// Play again / Change setup.
struct ResultCard: View {
    let gameId: String
    let title: String
    let summary: ResultSummary?
    let onPlayAgain: () -> Void
    let onChangeSetup: () -> Void
    let onBack: () -> Void

    @ScaledMetric(relativeTo: .largeTitle) private var thumb: CGFloat = 64

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.l) {
            HStack(alignment: .center, spacing: Tokens.Space.l) {
                GameCover(id: gameId)
                    .frame(width: thumb, height: thumb)
                    .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
                VStack(alignment: .leading, spacing: Tokens.Space.xs) {
                    Text(title)
                        .textRole(.display)
                        .foregroundStyle(Tokens.Palette.textPrimary)
                        .lineLimit(2)
                        .minimumScaleFactor(0.7)
                    if let summary {
                        FlowLayout(spacing: Tokens.Space.s) {
                            Text(summary.line)
                                .textRole(.callout)
                                .foregroundStyle(Tokens.Palette.textSecondary)
                                .contentTransition(.numericText())
                            if let badge = summary.badge {
                                Chip(text: badge, systemImage: "star.fill", tone: .brand)
                            }
                        }
                    }
                }
                Spacer(minLength: 0)
            }
            .accessibilityElement(children: .combine)

            ViewThatFits(in: .horizontal) {
                HStack(spacing: Tokens.Space.m) { buttons }
                VStack(spacing: Tokens.Space.m) { buttons }
            }

            Button(action: onBack) {
                Label("Back to games", systemImage: "arrow.left")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(SlabButtonStyle.secondary)
        }
        .padding(Tokens.Space.xl)
        .paperCard(radius: Tokens.Radius.xl, fill: Tokens.Palette.surface, elevation: .raised)
    }

    @ViewBuilder private var buttons: some View {
        Button(action: onPlayAgain) {
            Label("Play again", systemImage: "arrow.counterclockwise")
        }
        .buttonStyle(SlabButtonStyle.game(gameId))
        .keyboardShortcut(.defaultAction)

        Button(action: onChangeSetup) {
            Label("Change setup", systemImage: "slider.horizontal.3")
        }
        .buttonStyle(SlabButtonStyle.secondary)
    }
}

/// Short rules for a game, under its cover.
struct HowToPlaySheet: View {
    let gameId: String
    let name: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            GameCover(id: gameId)
                .frame(height: 120)
                .overlay(alignment: .topTrailing) {
                    Button { dismiss() } label: { Label("Close", systemImage: "xmark") }
                        .buttonStyle(IconSlabButtonStyle())
                        .keyboardShortcut(.cancelAction)
                        .padding(Tokens.Space.l)
                }
            ScrollView {
                VStack(alignment: .leading, spacing: Tokens.Space.l) {
                    Text("How to play \(name)")
                        .textRole(.title)
                        .foregroundStyle(Tokens.Palette.textPrimary)
                    ForEach(Array(HowToPlay.rules(for: gameId).enumerated()), id: \.offset) { index, rule in
                        HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.m) {
                            Text(index + 1, format: .number)
                                .textRole(.headline)
                                .foregroundStyle(Tokens.Palette.onBrand)
                                .frame(width: 28, height: 28)
                                .background(Circle().fill(Tokens.Palette.brand))
                                .accessibilityHidden(true)
                            Text(rule)
                                .textRole(.body)
                                .foregroundStyle(Tokens.Palette.textPrimary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .padding(Tokens.Space.xl)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .background(Tokens.Palette.background.ignoresSafeArea())
        #if os(iOS)
        .presentationDetents([.medium, .large])
        .presentationBackground(Tokens.Palette.background)
        #else
        .frame(minWidth: 420, minHeight: 420)
        #endif
    }
}

/// Lays out children in rows, wrapping as needed.
struct FlowLayout: Layout {
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        var x: CGFloat = 0, y: CGFloat = 0, rowHeight: CGFloat = 0, maxX: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0, x + size.width > width {
                x = 0; y += rowHeight + spacing; rowHeight = 0
            }
            x += size.width + spacing
            maxX = max(maxX, x - spacing)
            rowHeight = max(rowHeight, size.height)
        }
        return CGSize(width: min(maxX, width), height: y + rowHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX, y = bounds.minY, rowHeight: CGFloat = 0
        for view in subviews {
            let size = view.sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
            if x > bounds.minX, x + size.width > bounds.maxX {
                x = bounds.minX; y += rowHeight + spacing; rowHeight = 0
            }
            view.place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
            x += size.width + spacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}
