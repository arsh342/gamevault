import SwiftUI

struct StackfallView: View {
    @Bindable var model: StackfallGameModel
    var onBack: () -> Void
    var onChangeSetup: () -> Void

    private var snapshot: StackfallSnapshot { model.snapshot }

    var body: some View {
        VStack(spacing: Tokens.Space.m) {
            GameTopBar(title: model.setup.info.name, caption: "Score \(snapshot.score) · Level \(snapshot.level)", onBack: onBack) {
                Button("Restart", systemImage: "arrow.counterclockwise", action: model.restart)
            }
            HStack(spacing: Tokens.Space.m) {
                stat("\(snapshot.lines)", label: "Lines")
                stat("\(snapshot.level)", label: "Level")
                stat(snapshot.next.map { pieceName($0.kind) } ?? "—", label: "Next")
            }
            StackfallBoard(snapshot: snapshot)
                .frame(maxWidth: 420)
                .frame(maxHeight: .infinity)
            controls
                .padding(.bottom, Tokens.Space.l)
        }
        .padding(.horizontal, Tokens.Space.l)
        .padding(.top, Tokens.Space.m)
        .background(Tokens.Palette.background.ignoresSafeArea())
        .overlay {
            if snapshot.gameOver {
                Color.black.opacity(0.38).ignoresSafeArea()
                    .overlay {
                        ResultCard(
                            gameId: model.setup.info.id,
                            title: "Game over",
                            summary: nil,
                            onPlayAgain: model.restart,
                            onChangeSetup: onChangeSetup,
                            onBack: onBack
                        )
                        .padding(Tokens.Space.l)
                        .frame(maxWidth: 560)
                    }
                    .transition(.opacity)
            }
        }
        .animation(.gvQuick, value: snapshot.gameOver)
        .onAppear { model.resume() }
        .onDisappear { model.pause() }
    }

    private var controls: some View {
        HStack(spacing: Tokens.Space.s) {
            holdButton("Left", symbol: "arrow.left", control: .left)
            holdButton("Down", symbol: "arrow.down", control: .down)
            holdButton("Right", symbol: "arrow.right", control: .right)
            Button { model.input(.rotate, pressed: true) } label: {
                Label("Rotate", systemImage: "rotate.right").labelStyle(.iconOnly)
                    .frame(maxWidth: .infinity).frame(height: 54)
            }
            .buttonStyle(SlabButtonStyle.secondary)
            .disabled(snapshot.gameOver)
            Button { model.input(.hardDrop, pressed: true) } label: {
                Label("Drop", systemImage: "arrow.down.to.line.compact")
                    .frame(maxWidth: .infinity).frame(height: 54)
            }
            .buttonStyle(SlabButtonStyle.game(model.setup.info.id))
            .disabled(snapshot.gameOver)
        }
        .accessibilityElement(children: .contain)
    }

    private func holdButton(_ title: String, symbol: String, control: StackfallControl) -> some View {
        StackfallHoldButton(title: title, symbol: symbol, enabled: !snapshot.gameOver) { pressed in
            model.input(control, pressed: pressed)
        }
    }

    private func stat(_ value: String, label: String) -> some View {
        VStack(spacing: Tokens.Space.xxs) {
            Text(value).textRole(.headline).foregroundStyle(Tokens.Palette.textPrimary)
            Text(label).textRole(.caption).foregroundStyle(Tokens.Palette.textTertiary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, Tokens.Space.s)
        .background(Tokens.Palette.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.m))
    }
}

private struct StackfallHoldButton: View {
    let title: String
    let symbol: String
    let enabled: Bool
    let onInput: (Bool) -> Void
    @State private var pressed = false

    var body: some View {
        Label(title, systemImage: symbol)
            .labelStyle(.iconOnly)
            .frame(maxWidth: .infinity)
            .frame(height: 54)
            .background(Tokens.Palette.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.m))
            .foregroundStyle(Tokens.Palette.textPrimary)
            .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.m))
            .onLongPressGesture(minimumDuration: 0, maximumDistance: 40, pressing: { isPressed in
                guard enabled, pressed != isPressed else { return }
                pressed = isPressed
                onInput(isPressed)
            }, perform: {})
            .disabled(!enabled)
            .accessibilityLabel(Text(title))
            .accessibilityHint(Text("Hold to repeat"))
    }
}

private struct StackfallBoard: View {
    let snapshot: StackfallSnapshot

    private let colors: [Color] = [
        .clear,
        Color(red: 0.20, green: 0.70, blue: 0.88),
        Color(red: 0.95, green: 0.70, blue: 0.22),
        Color(red: 0.30, green: 0.48, blue: 0.88),
        Color(red: 0.90, green: 0.36, blue: 0.31),
        Color(red: 0.30, green: 0.70, blue: 0.47),
        Color(red: 0.66, green: 0.45, blue: 0.82),
        Color(red: 0.88, green: 0.54, blue: 0.27),
        Color(red: 0.54, green: 0.62, blue: 0.68),
        Color(red: 0.78, green: 0.40, blue: 0.68),
    ]

    var body: some View {
        let width = Int(snapshot.width)
        let height = Int(snapshot.height)
        VStack(spacing: 2) {
            ForEach((0..<height).reversed(), id: \.self) { row in
                HStack(spacing: 2) {
                    ForEach(0..<width, id: \.self) { col in
                        let index = row * width + col
                        let locked = index < snapshot.cells.count ? Int(snapshot.cells[index]) : 0
                        let active = snapshot.current?.cells.contains { Int($0.x) == col && Int($0.y) == row } == true
                        let value = active ? Int(snapshot.current?.kind ?? 0) + 1 : locked
                        RoundedRectangle(cornerRadius: 3)
                            .fill(value < colors.count ? colors[value] : .clear)
                            .overlay(RoundedRectangle(cornerRadius: 3).strokeBorder(Tokens.Palette.border.opacity(0.42), lineWidth: 0.5))
                            .aspectRatio(1, contentMode: .fit)
                    }
                }
                .frame(maxHeight: .infinity)
            }
        }
        .padding(Tokens.Space.s)
        .background(Tokens.Palette.surfaceSunken, in: RoundedRectangle(cornerRadius: Tokens.Radius.l))
        .overlay(RoundedRectangle(cornerRadius: Tokens.Radius.l).strokeBorder(Tokens.Palette.border, lineWidth: 1))
        .aspectRatio(CGFloat(width) / CGFloat(height), contentMode: .fit)
        .accessibilityLabel(Text("Stackfall well, \(snapshot.lines) lines cleared"))
    }
}

private func pieceName(_ kind: UInt8) -> String {
    ["I", "O", "J", "L", "S", "Z", "T", "Bar", "Corner", "Cross"].indices.contains(Int(kind))
        ? ["I", "O", "J", "L", "S", "Z", "T", "Bar", "Corner", "Cross"][Int(kind)]
        : "Piece"
}
