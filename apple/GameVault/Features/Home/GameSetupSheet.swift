import SwiftUI

/// Mode, side, difficulty and names for a new game, then Start.
struct GameSetupSheet: View {
    let info: GameInfo
    let onStart: (GameSetup) -> Void

    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var setup: GameSetup

    init(info: GameInfo, onStart: @escaping (GameSetup) -> Void) {
        self.info = info
        self.onStart = onStart
        _setup = State(initialValue: GameSetup(info: info, playerName: ""))
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Tokens.Space.xl) {
                    hero

                    if info.modes.count > 1 {
                        section("Mode") {
                            Picker("Mode", selection: $setup.mode) {
                                ForEach(info.modes, id: \.self) { mode in
                                    Label(mode.title, systemImage: mode.systemImage).tag(mode)
                                }
                            }
                            .pickerStyle(.segmented)
                            .labelsHidden()
                        }
                    }

                    if setup.mode == .vsAi {
                        section("You play") {
                            Picker("You play", selection: $setup.humanSeat) {
                                ForEach(info.seatLabels.indices, id: \.self) { seat in
                                    Text(sideTitle(seat)).tag(seat)
                                }
                            }
                            .pickerStyle(.segmented)
                            .labelsHidden()
                        }
                        if !info.difficulties.isEmpty {
                            section("Difficulty") {
                                Picker("Difficulty", selection: $setup.difficulty) {
                                    ForEach(info.difficulties, id: \.self) { d in
                                        Text(d.title).tag(d)
                                    }
                                }
                                .pickerStyle(.segmented)
                                .labelsHidden()
                            }
                        }
                    } else {
                        section("Players") {
                            VStack(spacing: Tokens.Space.s) {
                                ForEach(setup.localNames.indices, id: \.self) { seat in
                                    nameField(seat)
                                }
                            }
                        }
                    }
                }
                .padding(Tokens.Space.xl)
                .animation(.gvStandard, value: setup.mode)
            }
            .background(Tokens.Palette.background.ignoresSafeArea())
            .safeAreaInset(edge: .bottom) {
                Button {
                    onStart(setup)
                } label: {
                    Label("Start", systemImage: "play.fill")
                }
                .buttonStyle(PrimaryButtonStyle(tint: info.accent))
                .keyboardShortcut(.defaultAction)
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.vertical, Tokens.Space.l)
                .background(.bar)
            }
            .navigationTitle(info.name)
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
        .onAppear {
            // Seat 0's default local name is the player's own name.
            if setup.localNames.first == String(localized: "Player 1") {
                let me = app.settings.playerName.trimmingCharacters(in: .whitespaces)
                if !me.isEmpty, me != "You" { setup.localNames[0] = me }
            }
        }
        #if os(iOS)
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        #else
        .frame(minWidth: 420, idealWidth: 460, minHeight: 440)
        #endif
    }

    private func sideTitle(_ seat: Int) -> String {
        let label = info.seatLabels[seat]
        return seat == 0 ? String(localized: "\(label) · first") : String(localized: "\(label) · second")
    }

    private var hero: some View {
        HStack(spacing: Tokens.Space.l) {
            Image(systemName: info.symbol)
                .font(.system(size: 26, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 56, height: 56)
                .background(
                    RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                        .fill(info.accent.gradient)
                )
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(info.name)
                    .textRole(.title)
                    .foregroundStyle(Tokens.Palette.textPrimary)
                Text(info.tagline)
                    .textRole(.callout)
                    .foregroundStyle(Tokens.Palette.textSecondary)
            }
        }
    }

    private func section<Content: View>(_ title: LocalizedStringKey, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: Tokens.Space.s) {
            Text(title)
                .textRole(.caption)
                .textCase(.uppercase)
                .foregroundStyle(Tokens.Palette.textSecondary)
                .accessibilityAddTraits(.isHeader)
            content()
        }
    }

    private func nameField(_ seat: Int) -> some View {
        HStack(spacing: Tokens.Space.m) {
            Text(info.seatLabels.indices.contains(seat) ? info.seatLabels[seat] : "\(seat + 1)")
                .textRole(.headline)
                .foregroundStyle(Tokens.seat[seat % Tokens.seat.count])
                .frame(width: 28)
                .accessibilityHidden(true)
            TextField(String(localized: "Player \(seat + 1) name"), text: $setup.localNames[seat])
                .textFieldStyle(.plain)
                .textRole(.body)
                #if os(iOS)
                .textInputAutocapitalization(.words)
                #endif
                .autocorrectionDisabled()
                .submitLabel(.done)
        }
        .padding(.horizontal, Tokens.Space.m)
        .frame(minHeight: 48)
        .cardSurface(radius: Tokens.Radius.m)
    }
}
