import SwiftUI

/// Turns the core's stats buckets into plain sentences.
enum StatsFormatter {
    /// The bucket's title and counts, e.g. "Vs AI · Hard: 3 won, 1 lost, 2 drawn"
    /// or "Two players: X won 4, O won 2, 1 draw".
    static func line(for entry: StatEntry, seatLabels: [String]) -> String {
        let parts = entry.bucket.split(separator: ":", maxSplits: 1).map(String.init)
        switch parts.first {
        case "ai":
            let level = parts.count > 1 ? difficultyTitle(parts[1]) : ""
            return String(localized: "Vs AI · \(level): \(entry.won) won, \(entry.lost) lost, \(entry.drawn) drawn")
        case "local":
            let first = seatLabels.first ?? "1"
            let second = seatLabels.count > 1 ? seatLabels[1] : "2"
            return String(localized: "Two players: \(first) won \(entry.won), \(second) won \(entry.lost), \(draws(entry.drawn))")
        default:
            return String(localized: "\(entry.bucket.capitalized): \(entry.played) played")
        }
    }

    /// Played count and streak, e.g. "6 games · best streak 2".
    static func detail(for entry: StatEntry) -> String {
        let games = entry.played == 1 ? String(localized: "1 game") : String(localized: "\(entry.played) games")
        guard entry.bucket.hasPrefix("ai"), entry.bestStreak > 0 else { return games }
        return String(localized: "\(games) · best streak \(entry.bestStreak)")
    }

    /// Sort key so Easy, Medium, Hard, then two-player appear in that order.
    static func order(_ bucket: String) -> Int {
        switch bucket {
        case "ai:easy": 0
        case "ai:medium": 1
        case "ai:hard": 2
        case "local": 3
        default: 4
        }
    }

    private static func draws(_ n: UInt32) -> String {
        n == 1 ? String(localized: "1 draw") : String(localized: "\(n) draws")
    }

    private static func difficultyTitle(_ id: String) -> String {
        switch id {
        case "easy": Difficulty.easy.title
        case "medium": Difficulty.medium.title
        case "hard": Difficulty.hard.title
        default: id.capitalized
        }
    }
}

/// Personal stats for every game, read from the store.
struct StatsView: View {
    @Environment(AppModel.self) private var app
    @State private var rows: [(info: GameInfo, entries: [StatEntry])] = []
    @State private var loaded = false

    var body: some View {
        Group {
            if loaded && rows.isEmpty {
                StatsEmptyState()
            } else {
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: Tokens.Space.l) {
                        ForEach(rows, id: \.info.id) { row in
                            StatsCard(info: row.info, entries: row.entries)
                        }
                    }
                    .padding(.horizontal, Tokens.Space.l)
                    .padding(.vertical, Tokens.Space.m)
                    .frame(maxWidth: 720)
                    .frame(maxWidth: .infinity)
                }
            }
        }
        .background(Tokens.Palette.background.ignoresSafeArea())
        .navigationTitle("Stats")
        .onAppear(perform: reload)
        .onChange(of: app.statsRevision) { reload() }
    }

    private func reload() {
        let all = app.allStats()
        rows = app.catalog.compactMap { info in
            let entries = (all.first { $0.gameId == info.id }?.entries ?? [])
                .filter { $0.played > 0 }
                .sorted { StatsFormatter.order($0.bucket) < StatsFormatter.order($1.bucket) }
            return entries.isEmpty ? nil : (info, entries)
        }
        loaded = true
    }
}

/// One game's stats: cover thumbnail, a big win rate, a W/D/L bar and plain lines.
private struct StatsCard: View {
    let info: GameInfo
    let entries: [StatEntry]

    @ScaledMetric(relativeTo: .headline) private var thumb: CGFloat = 52

    private var aiEntries: [StatEntry] { entries.filter { $0.bucket.hasPrefix("ai") } }
    private var played: Int { entries.reduce(0) { $0 + Int($1.played) } }
    private var ai: (won: Int, drawn: Int, lost: Int) {
        aiEntries.reduce((0, 0, 0)) { ($0.0 + Int($1.won), $0.1 + Int($1.drawn), $0.2 + Int($1.lost)) }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.l) {
            HStack(alignment: .center, spacing: Tokens.Space.m) {
                GameCover(id: info.id)
                    .frame(width: thumb, height: thumb)
                    .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.s + 2, style: .continuous))
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(info.name)
                        .textRole(.headline)
                        .foregroundStyle(Tokens.Palette.textPrimary)
                    Text(played == 1 ? String(localized: "1 game played") : String(localized: "\(played) games played"))
                        .textRole(.callout)
                        .foregroundStyle(Tokens.Palette.textSecondary)
                }
                Spacer(minLength: Tokens.Space.s)
                headlineNumber
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)

            if !aiEntries.isEmpty {
                SplitBar(won: ai.won, drawn: ai.drawn, lost: ai.lost)
            }

            VStack(alignment: .leading, spacing: Tokens.Space.s) {
                ForEach(entries, id: \.bucket) { entry in
                    Text(StatsFormatter.line(for: entry, seatLabels: info.seatLabels))
                        .textRole(.callout)
                        .foregroundStyle(Tokens.Palette.textPrimary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .padding(Tokens.Space.l)
        .paperCard()
    }

    /// Win rate against the AI, or the number of games for two-player only.
    @ViewBuilder private var headlineNumber: some View {
        let total = ai.won + ai.drawn + ai.lost
        VStack(alignment: .trailing, spacing: 0) {
            if total > 0 {
                let rate = Int((Double(ai.won) / Double(total) * 100).rounded())
                Text("\(rate)%")
                    .textRole(.numeric)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                    .contentTransition(.numericText(value: Double(rate)))
                Text("won vs AI")
                    .textRole(.callout)
                    .foregroundStyle(Tokens.Palette.textSecondary)
            } else {
                Text(played, format: .number)
                    .textRole(.numeric)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                Text("games")
                    .textRole(.callout)
                    .foregroundStyle(Tokens.Palette.textSecondary)
            }
        }
    }
}

/// Won / drawn / lost as one split bar, in success, textTertiary and danger.
struct SplitBar: View {
    let won: Int
    let drawn: Int
    let lost: Int

    var body: some View {
        let total = max(1, won + drawn + lost)
        GeometryReader { proxy in
            let gap: CGFloat = 3
            let parts = [(won, Tokens.Palette.success), (drawn, Tokens.Palette.textTertiary), (lost, Tokens.Palette.danger)]
                .filter { $0.0 > 0 }
            let usable = proxy.size.width - gap * CGFloat(max(0, parts.count - 1))
            HStack(spacing: gap) {
                ForEach(parts.indices, id: \.self) { i in
                    Capsule()
                        .fill(parts[i].1)
                        .frame(width: max(8, usable * CGFloat(parts[i].0) / CGFloat(total)))
                }
            }
        }
        .frame(height: 10)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("Vs AI: \(won) won, \(drawn) drawn, \(lost) lost"))
    }
}

/// No stats yet: a little shelf of covers and a line of text.
private struct StatsEmptyState: View {
    var body: some View {
        VStack(spacing: Tokens.Space.xl) {
            ShelfIllustration()
                .frame(width: 220, height: 120)
            VStack(spacing: Tokens.Space.xs) {
                Text("No stats yet")
                    .textRole(.title)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                Text("Play a game to see stats here.")
                    .textRole(.body)
                    .foregroundStyle(Tokens.Palette.textSecondary)
            }
            .multilineTextAlignment(.center)
        }
        .padding(Tokens.Space.xl)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .combine)
    }
}

/// Three game boxes standing on a shelf plank.
struct ShelfIllustration: View {
    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .bottom, spacing: 10) {
                GameCover(id: "fourinarow", dimmed: true)
                    .frame(width: 58, height: 72)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                    .rotationEffect(.degrees(-6), anchor: .bottomTrailing)
                GameCover(id: "tictactoe")
                    .frame(width: 66, height: 86)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                GameCover(id: "sudoku", dimmed: true)
                    .frame(width: 58, height: 66)
                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            }
            .padding(.bottom, -2)
            Color.clear
                .frame(height: 10)
                .slab(SlabColors(face: Tokens.Palette.surfaceRaised, label: .clear, lip: Tokens.Palette.border,
                                 border: Tokens.Palette.border),
                      shape: .rounded(5), depth: Tokens.Tactile.lipDepth)
        }
        .accessibilityHidden(true)
    }
}
