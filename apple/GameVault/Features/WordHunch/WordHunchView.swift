import SwiftUI

/// Packs and unpacks the core's five-bit-per-letter WordHunch move format.
enum WordHunchMove {
    static func code(for word: String) -> UInt32? {
        let bytes = Array(word.uppercased().utf8)
        guard bytes.count == 5, bytes.allSatisfy({ (65...90).contains($0) }) else { return nil }
        return code(for: bytes.map { $0 - 64 })
    }

    static func code(for letters: [UInt8]) -> UInt32? {
        guard letters.count == 5, letters.allSatisfy({ (1...26).contains($0) }) else { return nil }
        return letters.reduce(UInt32(0)) { ($0 << 5) | UInt32($1) }
    }

    static func word(for code: UInt32) -> String? {
        guard code != 0 else { return nil }
        var remaining = code
        var letters: [UInt8] = []
        while remaining != 0 {
            guard letters.count < 7 else { return nil }
            let letter = UInt8(remaining & 0x1F)
            guard (1...26).contains(letter) else { return nil }
            letters.append(letter + 64)
            remaining >>= 5
        }
        return String(decoding: letters.reversed(), as: UTF8.self)
    }

    static func isValid(_ code: UInt32, length: Int, words: [String]) -> Bool {
        guard let word = word(for: code), word.count == length else { return false }
        return words.contains(word)
    }
}

/// The WordHunch screen: six submitted guesses and a local draft row.
struct WordHunchView: View {
    @Bindable var model: TurnGameModel
    var onChangeSetup: () -> Void = {}

    @Environment(\.hapticsEnabled) private var haptics
    @State private var draft: [UInt8] = []

    private struct BoardState {
        var letters: [UInt8] = []
        var states: [UInt8] = [] // 0=absent, 1=present, 2=correct
        var row: UInt8 = 0
        var wordLength: UInt8 = 5
        var words: [String] = []
    }

    private var state: BoardState {
        guard case let .wordHunch(letters, states, row, _, wordLength, words) = model.snapshot.board else {
            return BoardState()
        }
        return BoardState(letters: Array(letters), states: Array(states),
                          row: row, wordLength: wordLength, words: words)
    }

    private var wordLength: Int {
        state.wordLength > 0 ? Int(state.wordLength) : 5
    }

    private var isDraftValid: Bool {
        guard let code = WordHunchMove.code(for: draft) else { return false }
        return WordHunchMove.isValid(code, length: wordLength, words: state.words)
    }

    var body: some View {
        let state = state
        let row = Int(state.row)
        let length = wordLength
        TurnGameScreen(model: model, onChangeSetup: onChangeSetup) {
            WordHunchBoard(
                letters: state.letters,
                states: state.states,
                row: row,
                wordLength: length,
                draft: draft,
                isPlayable: model.acceptsInput && !model.isOver,
                validWords: state.words,
                onEnterLetter: { letter in
                    guard model.acceptsInput, draft.count < length else { return }
                    draft.append(letter)
                },
                onDelete: {
                    guard model.acceptsInput, !draft.isEmpty else { return }
                    draft.removeLast()
                },
                onSubmit: {
                    guard model.acceptsInput, draft.count == length, isDraftValid,
                          let move = WordHunchMove.code(for: draft) else { return }
                    model.play(move)
                    draft.removeAll()
                }
            )
        }
        .onChange(of: model.snapshot.moveCount) { _, _ in draft.removeAll() }
        .onChange(of: model.isOver) { _, isOver in if isOver { draft.removeAll() } }
        .onKeyPress(phases: .down) { press in
            guard model.acceptsInput else { return .ignored }
            switch press.key {
            case .delete:
                guard !draft.isEmpty else { return .ignored }
                draft.removeLast()
                return .handled
            case .return:
                guard draft.count == length, isDraftValid,
                      let move = WordHunchMove.code(for: draft) else { return .ignored }
                model.play(move)
                draft.removeAll()
                return .handled
            default:
                guard press.characters.count == 1,
                      let value = press.characters.uppercased().unicodeScalars.first?.value,
                      (65...90).contains(value), draft.count < length else { return .ignored }
                draft.append(UInt8(value - 64))
                return .handled
            }
        }
        .gvHaptic(.error, trigger: 0, enabled: haptics)
    }
}

/// The WordHunch board: six rows sized to the selected answer length.
private struct WordHunchBoard: View {
    let letters: [UInt8]
    let states: [UInt8]
    let row: Int
    let wordLength: Int
    let draft: [UInt8]
    let isPlayable: Bool
    let validWords: [String]
    let onEnterLetter: (UInt8) -> Void
    let onDelete: () -> Void
    let onSubmit: () -> Void

    private var validCurrentWord: Bool {
        guard let code = WordHunchMove.code(for: draft) else { return false }
        return WordHunchMove.isValid(code, length: wordLength, words: validWords)
    }

    var body: some View {
        VStack(spacing: Tokens.Space.s) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Tokens.Space.s), count: wordLength),
                      spacing: Tokens.Space.s) {
                ForEach(0..<(6 * wordLength), id: \.self) { index in
                    let r = index / wordLength
                    let c = index % wordLength
                    let letterIndex = r * wordLength + c
                    let submittedLetter = letters.indices.contains(letterIndex) ? Int(letters[letterIndex]) : 0
                    let draftLetter = r == row && c < draft.count ? Int(draft[c]) : 0
                    let stateCode = states.indices.contains(letterIndex) ? Int(states[letterIndex]) : 0
                    TileView(
                        row: r,
                        col: c,
                        letter: (submittedLetter > 0 ? submittedLetter : draftLetter) > 0
                            ? String(UnicodeScalar(64 + (submittedLetter > 0 ? submittedLetter : draftLetter))!) : "",
                        state: tileState(from: stateCode),
                        isActive: r == row && c < draft.count && isPlayable,
                        onTap: {}
                    )
                }
            }
            .padding(Tokens.Space.m)

            // Keyboard (simplified - just show A-Z)
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Tokens.Space.xxs), count: 10),
                      spacing: Tokens.Space.xxs) {
                ForEach(0..<26, id: \.self) { i in
                    let letter = String(UnicodeScalar(65 + i)!)
                    Button(letter) { onEnterLetter(UInt8(i + 1)) }
                        .font(.title3.weight(.bold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                        .background(Tokens.Palette.surfaceRaised)
                        .cornerRadius(Tokens.Radius.s)
                        .disabled(!isPlayable || draft.count >= wordLength)
                }
            }
            .padding(.horizontal, Tokens.Space.m)

            HStack {
                Button("⌫", action: onDelete)
                    .disabled(!isPlayable || draft.isEmpty)
                    .font(.title3.weight(.bold))
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background(Tokens.Palette.surfaceSunken)
                    .cornerRadius(Tokens.Radius.s)

                Button("Enter", action: onSubmit)
                    .disabled(!isPlayable || !validCurrentWord)
                    .font(.title3.weight(.bold))
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .background(Tokens.Palette.brand)
                    .foregroundStyle(Tokens.Palette.onBrand)
                    .cornerRadius(Tokens.Radius.s)
            }
            .padding(.horizontal, Tokens.Space.m)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .aspectRatio(CGFloat(wordLength) / 6, contentMode: .fit)
    }

    private func tileState(from code: Int) -> TileState {
        switch code {
        case 0: return .absent
        case 1: return .present
        case 2: return .correct
        default: return .absent
        }
    }

    enum TileState {
        case absent, present, correct
    }
}

/// A single WordHunch letter tile.
private struct TileView: View {
    let row: Int
    let col: Int
    let letter: String
    let state: WordHunchBoard.TileState
    let isActive: Bool
    let onTap: () -> Void

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: Tokens.Radius.s)
                .fill(tileColor)
                .slab(.primary, shape: .rounded(Tokens.Radius.s))
                .overlay {
                    if isActive {
                        RoundedRectangle(cornerRadius: Tokens.Radius.s).strokeBorder(Tokens.Palette.brand, lineWidth: 2)
                    }
                }
            if !letter.isEmpty {
                Text(letter)
                    .font(.title2.weight(.bold))
                    .foregroundStyle(Color.white)
            }
        }
        .aspectRatio(1.0, contentMode: .fit)
        .contentShape(Rectangle())
        .onTapGesture { onTap() }
        .accessibilityLabel(Text("\(letter), row \(row + 1), column \(col + 1)"))
    }

    private var tileColor: Color {
        switch state {
        case .correct: return Color(red: 0.1, green: 0.7, blue: 0.3)
        case .present: return Color(red: 0.9, green: 0.7, blue: 0.1)
        case .absent: return Color(red: 0.4, green: 0.4, blue: 0.4)
        }
    }
}
