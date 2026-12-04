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

    private var tagline: String { ShelfGame.named(info.id)?.tagline ?? info.tagline }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                header
                VStack(alignment: .leading, spacing: Tokens.Space.xl) {
                    VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                        Text(info.name)
                            .textRole(.title)
                            .foregroundStyle(Tokens.Palette.textPrimary)
                            .accessibilityAddTraits(.isHeader)
                        Text(tagline)
                            .textRole(.callout)
                            .foregroundStyle(Tokens.Palette.textSecondary)
                    }

                    if info.modes.count > 1 {
                        group("Mode") {
                            SlabPicker(title: "Mode", selection: $setup.mode, options: info.modes,
                                       label: { $0 == .local ? ModeChip.twoPlayers.title : $0.title },
                                       systemImage: { $0.systemImage })
                        }
                    }

                    if setup.mode == .vsAi {
                        group("You play") { sidePicker }
                        if !info.difficulties.isEmpty {
                            group("Difficulty") {
                                SlabPicker(title: "Difficulty", selection: $setup.difficulty,
                                           options: info.difficulties, label: { $0.title })
                            }
                        }
                    } else {
                        group("Players") {
                            VStack(spacing: Tokens.Space.s) {
                                ForEach(setup.localNames.indices, id: \.self) { seat in
                                    nameField(seat)
                                }
                            }
                        }
                    }

                    if setup.hasBoardSize {
                        group("Board size") {
                            SlabPicker(title: "Board size", selection: $setup.boardSize,
                                       options: GameSetup.boardSizes, label: { "\($0)×\($0)" })
                        }
                    }
                }
                .padding(Tokens.Space.xl)
                .animation(.gvStandard, value: setup.mode)
            }
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Tokens.Palette.background.ignoresSafeArea())
        .safeAreaInset(edge: .bottom, spacing: 0) {
            Button {
                onStart(setup)
            } label: {
                Label("Start", systemImage: "play.fill")
            }
            .buttonStyle(SlabButtonStyle.game(info.id))
            .keyboardShortcut(.defaultAction)
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.top, Tokens.Space.m)
            .padding(.bottom, Tokens.Space.m)
            .background {
                Tokens.Palette.background
                    .overlay(alignment: .top) { Rectangle().fill(Tokens.Palette.border).frame(height: 1) }
                    .ignoresSafeArea()
            }
        }
        .onAppear {
            // Seat 0's default local name is the player's own name.
            if setup.localNames.first == String(localized: "Player 1") {
                let me = app.settings.playerName.trimmingCharacters(in: .whitespaces)
                if !me.isEmpty, me != "You" { setup.localNames[0] = me }
            }
        }
        .environment(\.hapticsEnabled, app.settings.haptics)
        #if os(iOS)
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .presentationBackground(Tokens.Palette.background)
        .presentationCornerRadius(Tokens.Radius.xl)
        #else
        .frame(minWidth: 440, idealWidth: 480, minHeight: 560, idealHeight: 620)
        #endif
    }

    // MARK: Parts

    /// The cover strip in game ink, with a close button.
    private var header: some View {
        GameCover(id: info.id)
            .frame(height: 150)
            .frame(maxWidth: .infinity)
            .clipped()
            .overlay(alignment: .topTrailing) {
                Button { dismiss() } label: { Label("Cancel", systemImage: "xmark") }
                    .buttonStyle(IconSlabButtonStyle())
                    .keyboardShortcut(.cancelAction)
                    .padding(Tokens.Space.l)
            }
    }

    private func group<Content: View>(_ title: LocalizedStringKey, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: Tokens.Space.s) {
            FieldLabel(title)
            content()
        }
    }

    /// The pieces themselves: tap the one you want to play.
    private var sidePicker: some View {
        HStack(spacing: Tokens.Space.m) {
            ForEach(info.seatLabels.indices, id: \.self) { seat in
                Button {
                    setup.humanSeat = seat
                } label: {
                    SideOption(seat: seat, label: info.seatLabels[seat],
                               caption: seat == 0 ? String(localized: "Goes first") : String(localized: "Goes second"),
                               selected: setup.humanSeat == seat)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("\(info.seatLabels[seat]), \(seat == 0 ? String(localized: "goes first") : String(localized: "goes second"))"))
                .accessibilityAddTraits(setup.humanSeat == seat ? .isSelected : [])
            }
        }
        .animation(.gvSpring, value: setup.humanSeat)
        .gvHaptic(.selection, trigger: setup.humanSeat, enabled: app.settings.haptics)
    }

    private func nameField(_ seat: Int) -> some View {
        HStack(spacing: Tokens.Space.m) {
            SeatToken(seat: seat, label: info.seatLabels.indices.contains(seat) ? info.seatLabels[seat] : "\(seat + 1)")
                .frame(width: 26, height: 26)
            TextField(String(localized: "Player \(seat + 1) name"), text: $setup.localNames[seat])
                .textFieldStyle(.plain)
                .textRole(.body)
                .foregroundStyle(Tokens.Palette.textPrimary)
                #if os(iOS)
                .textInputAutocapitalization(.words)
                #endif
                .autocorrectionDisabled()
                .submitLabel(.done)
        }
        .padding(.horizontal, Tokens.Space.m)
        .frame(minHeight: 52)
        .background(WellBackground(radius: Tokens.Radius.m))
    }
}

/// One side in the picker: the real piece in a socket. The chosen one sits
/// raised on a slab with a marigold ring.
private struct SideOption: View {
    let seat: Int
    let label: String
    let caption: String
    let selected: Bool

    @ScaledMetric(relativeTo: .title) private var pieceSize: CGFloat = 40

    var body: some View {
        VStack(spacing: Tokens.Space.s) {
            SeatToken(seat: seat, label: label)
                .frame(width: pieceSize, height: pieceSize)
                .offset(y: selected ? -2 : 0)
            Text(caption)
                .textRole(.callout)
                .fontWeight(.semibold)
                .foregroundStyle(selected ? Tokens.Palette.textPrimary : Tokens.Palette.textSecondary)
        }
        .padding(.vertical, Tokens.Space.m)
        .frame(maxWidth: .infinity)
        .modifier(SocketStyle(selected: selected))
        .contentShape(Rectangle())
    }
}

private struct SocketStyle: ViewModifier {
    let selected: Bool
    private let depth = Tokens.Tactile.lipDepth

    func body(content: Content) -> some View {
        if selected {
            content
                .slab(.secondary, shape: .rounded(Tokens.Radius.l), depth: depth)
                .overlay {
                    RoundedRectangle(cornerRadius: Tokens.Radius.l, style: .continuous)
                        .strokeBorder(Tokens.Palette.brand, lineWidth: 2.5)
                        .padding(.bottom, depth)
                }
        } else {
            content
                .background(WellBackground(radius: Tokens.Radius.l))
                .opacity(0.85)
                .offset(y: depth / 2)
                .padding(.bottom, depth)
        }
    }
}
