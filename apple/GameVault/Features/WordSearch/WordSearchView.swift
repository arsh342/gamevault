import SwiftUI

/// Word Search backed by the Rust PuzzleSession.
struct WordSearchView: View {
    @Bindable var model: PuzzleGameModel
    var onChangeSetup: () -> Void = {}

    @Environment(\.hapticsEnabled) private var haptics
    @State private var dragStart: Int?
    @State private var dragEnd: Int?

    private var state: WordSearchBoardState {
        guard case let .wordSearch(rows, cols, letters, theme, words) = model.snapshot.view else {
            return .empty
        }
        return WordSearchBoardState(rows: Int(rows), cols: Int(cols), letters: letters,
                                    theme: theme, words: words)
    }

    var body: some View {
        let board = state
        PuzzleGameScreen(model: model, onChangeSetup: onChangeSetup) {
            VStack(spacing: Tokens.Space.m) {
                Text(board.theme.capitalized)
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(Tokens.Palette.textPrimary)

                FlowLayout(spacing: Tokens.Space.xs) {
                    ForEach(board.words.indices, id: \.self) { index in
                        let word = board.words[index]
                        Text(word.word)
                            .font(.callout.weight(.medium))
                            .strikethrough(word.found != nil)
                            .foregroundStyle(word.found == nil ? Tokens.Palette.textPrimary : Tokens.Palette.textTertiary)
                            .padding(.horizontal, Tokens.Space.s)
                            .padding(.vertical, Tokens.Space.xxs)
                            .background(word.found == nil ? Tokens.Palette.surfaceRaised : Tokens.Palette.surfaceSunken,
                                        in: RoundedRectangle(cornerRadius: Tokens.Radius.m))
                            .accessibilityLabel(Text("\(word.word)\(word.found == nil ? ", not found" : ", found")"))
                    }
                }

                GeometryReader { geometry in
                    let gap = Tokens.Space.xxs
                    let side = min(geometry.size.width, geometry.size.height)
                    let rows = max(board.rows, 1)
                    let cols = max(board.cols, 1)
                    let cellSide = max(1, min(
                        (geometry.size.width - gap * CGFloat(cols - 1)) / CGFloat(cols),
                        (side - gap * CGFloat(max(rows, cols) - 1)) / CGFloat(max(rows, cols))
                    ))
                    let gridWidth = cellSide * CGFloat(cols) + gap * CGFloat(cols - 1)
                    let gridHeight = cellSide * CGFloat(rows) + gap * CGFloat(rows - 1)
                    let gridOrigin = CGPoint(
                        x: max((geometry.size.width - gridWidth) / 2, 0),
                        y: max((geometry.size.height - gridHeight) / 2, 0)
                    )
                    LazyVGrid(columns: Array(repeating: GridItem(.fixed(cellSide), spacing: gap), count: max(board.cols, 1)),
                              spacing: gap) {
                        ForEach(0..<(board.rows * board.cols), id: \.self) { index in
                            let row = index / max(board.cols, 1)
                            let col = index % max(board.cols, 1)
                            let letter = board.letters.indices.contains(index) ? board.letters[index] : "?"
                            let found = board.isFound(row: row, col: col)
                            let selected = board.isSelected(index: index, start: dragStart, end: dragEnd)
                            Text(letter)
                                .font(.system(size: min(cellSide * 0.52, 24), weight: .bold, design: .rounded))
                                .foregroundStyle(found || selected ? Tokens.Palette.onBrand : Tokens.Palette.textPrimary)
                                .frame(width: cellSide, height: cellSide)
                                .background(found || selected ? Tokens.Palette.brand : Tokens.Palette.surfaceRaised,
                                            in: RoundedRectangle(cornerRadius: Tokens.Radius.s))
                                .accessibilityLabel(Text("Row \(row + 1), column \(col + 1), \(letter)"))
                        }
                    }
                    .frame(width: gridWidth, height: gridHeight, alignment: .topLeading)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .overlay {
                        Color.clear
                            .contentShape(Rectangle())
                            .gesture(DragGesture(minimumDistance: 0)
                                .onChanged { value in
                                    guard model.acceptsInput, board.rows > 0, board.cols > 0 else { return }
                                    if dragStart == nil {
                                        dragStart = index(at: value.startLocation, gridWidth: gridWidth, gridHeight: gridHeight,
                                                          origin: gridOrigin, cellSide: cellSide, gap: gap,
                                                          rows: board.rows, cols: board.cols)
                                    }
                                    dragEnd = index(at: value.location, gridWidth: gridWidth, gridHeight: gridHeight,
                                                    origin: gridOrigin, cellSide: cellSide, gap: gap,
                                                    rows: board.rows, cols: board.cols)
                                }
                                .onEnded { value in
                                    defer { dragStart = nil; dragEnd = nil }
                                    guard model.acceptsInput, board.rows > 0, board.cols > 0,
                                          let start = dragStart else { return }
                                    let end = index(at: value.location, gridWidth: gridWidth, gridHeight: gridHeight,
                                                    origin: gridOrigin, cellSide: cellSide, gap: gap,
                                                    rows: board.rows, cols: board.cols)
                                    guard let selection = WordSearchSelection(start: start, end: end, cols: board.cols),
                                          selection.isStraight else { return }
                                    model.act(.wordSelect(startRow: UInt8(selection.startRow), startCol: UInt8(selection.startCol),
                                                          endRow: UInt8(selection.endRow), endCol: UInt8(selection.endCol)))
                                })
                    }
                    .accessibilityLabel(Text("Letter grid, drag across a straight line of letters to select a word"))
                }
                .aspectRatio(1, contentMode: .fit)
            }
        }
        .gvHaptic(.selection, trigger: model.feedback?.id, enabled: haptics)
    }

    private func index(at point: CGPoint, gridWidth: CGFloat, gridHeight: CGFloat, origin: CGPoint, cellSide: CGFloat,
                       gap: CGFloat, rows: Int, cols: Int) -> Int {
        let localX = min(max(point.x - origin.x, 0), gridWidth.nextDown)
        let localY = min(max(point.y - origin.y, 0), gridHeight.nextDown)
        let col = min(max(Int(localX / (cellSide + gap)), 0), cols - 1)
        let row = min(max(Int(localY / (cellSide + gap)), 0), rows - 1)
        return row * cols + col
    }
}

struct WordSearchBoardState {
    let rows: Int
    let cols: Int
    let letters: [String]
    let theme: String
    let words: [WordView]

    static let empty = WordSearchBoardState(rows: 0, cols: 0, letters: [], theme: "", words: [])

    func isFound(row: Int, col: Int) -> Bool {
        words.contains { word in
            guard let span = word.found else { return false }
            let startRow = Int(span.startRow)
            let startCol = Int(span.startCol)
            let rowStep = startRow.direction(to: Int(span.endRow))
            let colStep = startCol.direction(to: Int(span.endCol))
            let length = max(abs(Int(span.endRow) - startRow), abs(Int(span.endCol) - startCol))
            return (0...length).contains { step in
                startRow + rowStep * step == row && startCol + colStep * step == col
            }
        }
    }

    func isSelected(index: Int, start: Int?, end: Int?) -> Bool {
        guard cols > 0, let start, let end,
              let selection = WordSearchSelection(start: start, end: end, cols: cols), selection.isStraight else { return false }
        let rowStep = selection.startRow.direction(to: selection.endRow)
        let colStep = selection.startCol.direction(to: selection.endCol)
        let length = max(abs(selection.endRow - selection.startRow), abs(selection.endCol - selection.startCol))
        return (0...length).contains { step in
            (selection.startRow + rowStep * step) * cols + selection.startCol + colStep * step == index
        }
    }
}

struct WordSearchSelection {
    let startRow: Int
    let startCol: Int
    let endRow: Int
    let endCol: Int

    init?(start: Int, end: Int, cols: Int) {
        guard cols > 0 else { return nil }
        startRow = start / cols
        startCol = start % cols
        endRow = end / cols
        endCol = end % cols
    }

    var isStraight: Bool {
        let rowDistance = endRow - startRow
        let colDistance = endCol - startCol
        return rowDistance == 0 || colDistance == 0 || abs(rowDistance) == abs(colDistance)
    }
}

private extension Int {
    func direction(to other: Int) -> Int {
        self < other ? 1 : self > other ? -1 : 0
    }
}
