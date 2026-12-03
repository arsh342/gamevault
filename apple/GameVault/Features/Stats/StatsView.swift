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
                ContentUnavailableView {
                    Label("No games yet", systemImage: "chart.bar.xaxis")
                } description: {
                    Text("Finish a game and your results will show up here.")
                }
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: Tokens.Space.l) {
                        ForEach(rows, id: \.info.id) { row in
                            card(info: row.info, entries: row.entries)
                        }
                    }
                    .padding(Tokens.Space.l)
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
        rows = app.catalog.compactMap { info in
            let entries = app.stats(for: info.kind)
                .filter { $0.played > 0 }
                .sorted { StatsFormatter.order($0.bucket) < StatsFormatter.order($1.bucket) }
            return entries.isEmpty ? nil : (info, entries)
        }
        loaded = true
    }

    private func card(info: GameInfo, entries: [StatEntry]) -> some View {
        VStack(alignment: .leading, spacing: Tokens.Space.m) {
            HStack(spacing: Tokens.Space.m) {
                Image(systemName: info.symbol)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(.white)
                    .frame(width: 36, height: 36)
                    .background(RoundedRectangle(cornerRadius: Tokens.Radius.s, style: .continuous).fill(info.accent.gradient))
                    .accessibilityHidden(true)
                Text(info.name)
                    .textRole(.headline)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                Spacer()
                Text("\(entries.reduce(0) { $0 + Int($1.played) }) played")
                    .textRole(.caption)
                    .foregroundStyle(Tokens.Palette.textTertiary)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)

            ForEach(entries, id: \.bucket) { entry in
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(StatsFormatter.line(for: entry, seatLabels: info.seatLabels))
                        .textRole(.body)
                        .foregroundStyle(Tokens.Palette.textPrimary)
                    Text(StatsFormatter.detail(for: entry))
                        .textRole(.caption)
                        .foregroundStyle(Tokens.Palette.textSecondary)
                }
                .padding(.vertical, Tokens.Space.xs)
                .accessibilityElement(children: .combine)
                if entry.bucket != entries.last?.bucket {
                    Divider().overlay(Tokens.Palette.border)
                }
            }
        }
        .padding(Tokens.Space.l)
        .cardSurface()
    }
}
