import React, { useMemo, useEffect } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  useWindowDimensions,
  ScrollView,
} from 'react-native';
import { useRouter } from 'expo-router';
import {
  useChessStore,
  PieceType,
  PlayerColor,
  Piece,
} from '../store/chessStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInLeft,
  FadeInRight,
} from 'react-native-reanimated';
import { RotateCcw, ArrowLeft } from 'lucide-react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

const PIECE_SYMBOLS: Record<PieceType, { white: string; black: string }> = {
  king: { white: '♔', black: '♚' },
  queen: { white: '♕', black: '♛' },
  rook: { white: '♖', black: '♜' },
  bishop: { white: '♗', black: '♝' },
  knight: { white: '♘', black: '♞' },
  pawn: { white: '♙', black: '♟' },
};

const BOARD_COLORS = {
  light: '#F0D9B5',
  dark: '#B58863',
  selected: '#829769',
  validMove: 'rgba(130, 151, 105, 0.5)',
  lastMove: 'rgba(255, 255, 0, 0.3)',
  check: 'rgba(255, 0, 0, 0.4)',
};

export default function ChessGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { width } = useWindowDimensions();

  const {
    board,
    currentPlayer,
    selectedPiece,
    validMoves,
    capturedPieces,
    isCheck,
    isCheckmate,
    isStalemate,
    winner,
    playerNames,
    scores,
    lastMove,
    selectPiece,
    resetGame,
    initialize,
  } = useChessStore();

  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  useEffect(() => {
    initialize();
  }, []);

  const borderWidth = 2;
  const boardSize = Math.min(width - 40, 400);
  const cellSize = (boardSize - borderWidth * 2) / 8;

  const isValidMoveCell = (row: number, col: number): boolean => {
    return validMoves.some((m) => m.row === row && m.col === col);
  };

  const isLastMoveCell = (row: number, col: number): boolean => {
    if (!lastMove) return false;
    return (
      (lastMove.fromRow === row && lastMove.fromCol === col) ||
      (lastMove.toRow === row && lastMove.toCol === col)
    );
  };

  const isKingInCheck = (row: number, col: number): boolean => {
    if (!isCheck) return false;
    const piece = board[row][col];
    return piece?.type === 'king' && piece.color === currentPlayer;
  };

  const renderPiece = (piece: Piece | null) => {
    if (!piece) return null;
    const symbol = PIECE_SYMBOLS[piece.type][piece.color];
    return (
      <Text style={[styles.pieceText, { fontSize: cellSize * 0.7 }]}>
        {symbol}
      </Text>
    );
  };

  const renderCell = (row: number, col: number) => {
    const isDark = (row + col) % 2 === 1;
    const piece = board[row][col];
    const isSelected = selectedPiece?.row === row && selectedPiece?.col === col;
    const isValidMove = isValidMoveCell(row, col);
    const isLastMove = isLastMoveCell(row, col);
    const isKingCheck = isKingInCheck(row, col);

    let backgroundColor = isDark ? BOARD_COLORS.dark : BOARD_COLORS.light;
    if (isSelected) backgroundColor = BOARD_COLORS.selected;
    else if (isKingCheck) backgroundColor = BOARD_COLORS.check;
    else if (isLastMove) backgroundColor = isDark ? '#CDA74E' : '#F7EC82';

    return (
      <TouchableOpacity
        key={`${row}-${col}`}
        onPress={() => selectPiece(row, col)}
        activeOpacity={0.7}
        style={[
          styles.cell,
          {
            width: cellSize,
            height: cellSize,
            backgroundColor,
          },
        ]}
      >
        {isValidMove && (
          <View
            style={[
              styles.validMoveIndicator,
              piece ? styles.captureIndicator : null,
              {
                width: piece ? cellSize - 4 : cellSize * 0.3,
                height: piece ? cellSize - 4 : cellSize * 0.3,
                borderRadius: piece ? (cellSize - 4) / 2 : cellSize * 0.15,
              },
            ]}
          />
        )}
        {renderPiece(piece)}
        {/* Coordinate labels */}
        {col === 0 && (
          <Text
            style={[
              styles.coordLabel,
              styles.rowLabel,
              { color: isDark ? BOARD_COLORS.light : BOARD_COLORS.dark },
            ]}
          >
            {8 - row}
          </Text>
        )}
        {row === 7 && (
          <Text
            style={[
              styles.coordLabel,
              styles.colLabel,
              { color: isDark ? BOARD_COLORS.light : BOARD_COLORS.dark },
            ]}
          >
            {String.fromCharCode(97 + col)}
          </Text>
        )}
      </TouchableOpacity>
    );
  };

  const renderBoard = () => {
    const rows = [];
    for (let row = 0; row < 8; row++) {
      const cells = [];
      for (let col = 0; col < 8; col++) {
        cells.push(renderCell(row, col));
      }
      rows.push(
        <View key={row} style={styles.row}>
          {cells}
        </View>,
      );
    }
    return rows;
  };

  const renderCapturedPieces = (color: PlayerColor) => {
    const pieces = capturedPieces[color === 'white' ? 'black' : 'white'];
    return (
      <View style={styles.capturedRow}>
        {pieces.map((piece, index) => (
          <Text key={index} style={styles.capturedPiece}>
            {PIECE_SYMBOLS[piece.type][piece.color]}
          </Text>
        ))}
      </View>
    );
  };

  const gameStatus = isCheckmate
    ? `Checkmate! ${playerNames[winner!]} wins!`
    : isStalemate
      ? "Stalemate! It's a draw!"
      : isCheck
        ? `${playerNames[currentPlayer]} is in check!`
        : `${playerNames[currentPlayer]}'s turn`;

  return (
    <Animated.View
      entering={FadeIn}
      style={[
        styles.container,
        {
          backgroundColor: colors.background,
          paddingTop: insets.top + 8,
          paddingBottom: insets.bottom + 8,
        },
      ]}
    >
      <View style={styles.header}>
        <AnimatedTouchableOpacity
          entering={FadeInLeft.delay(200)}
          onPress={() => router.back()}
          style={[
            styles.headerButton,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <ArrowLeft size={22} color={colors.text} />
        </AnimatedTouchableOpacity>

        <Animated.Text
          entering={FadeInUp.delay(200)}
          style={[styles.title, { color: colors.text }]}
        >
          Chess
        </Animated.Text>

        <AnimatedTouchableOpacity
          entering={FadeInRight.delay(200)}
          onPress={resetGame}
          style={[
            styles.headerButton,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <RotateCcw size={22} color={colors.text} />
        </AnimatedTouchableOpacity>
      </View>

      <ScrollView contentContainerStyle={styles.gameContent}>
        {/* Black player info */}
        <Animated.View entering={FadeInUp.delay(300)} style={styles.playerRow}>
          <View
            style={[
              styles.playerCard,
              {
                backgroundColor:
                  currentPlayer === 'black' ? '#1F2937' : colors.card,
                borderColor: '#1F2937',
              },
            ]}
          >
            <View style={[styles.piecePreview, { backgroundColor: '#1F2937' }]}>
              <Text style={styles.previewPiece}>♚</Text>
            </View>
            <Text
              style={[
                styles.playerName,
                { color: currentPlayer === 'black' ? '#fff' : colors.text },
              ]}
              numberOfLines={1}
            >
              {playerNames.black}
            </Text>
            <Text
              style={[
                styles.scoreText,
                { color: currentPlayer === 'black' ? '#fff' : colors.text },
              ]}
            >
              {scores.black}
            </Text>
          </View>
          {renderCapturedPieces('black')}
        </Animated.View>

        {/* Status */}
        <Animated.View
          entering={FadeInUp.delay(400)}
          style={styles.statusContainer}
        >
          <Text
            style={[
              styles.statusText,
              { color: isCheck ? '#EF4444' : colors.text },
            ]}
          >
            {gameStatus}
          </Text>
        </Animated.View>

        {/* Board */}
        <Animated.View
          entering={FadeInUp.delay(500)}
          style={[
            styles.board,
            {
              width: boardSize,
              height: boardSize,
              borderColor: colors.border,
            },
          ]}
        >
          {renderBoard()}
        </Animated.View>

        {/* White player info */}
        <Animated.View entering={FadeInUp.delay(600)} style={styles.playerRow}>
          {renderCapturedPieces('white')}
          <View
            style={[
              styles.playerCard,
              {
                backgroundColor:
                  currentPlayer === 'white' ? '#F5F5F5' : colors.card,
                borderColor: '#1F2937',
              },
            ]}
          >
            <View
              style={[
                styles.piecePreview,
                {
                  backgroundColor: '#F5F5F5',
                  borderWidth: 1,
                  borderColor: '#1F2937',
                },
              ]}
            >
              <Text style={styles.previewPiece}>♔</Text>
            </View>
            <Text
              style={[
                styles.playerName,
                { color: currentPlayer === 'white' ? '#1F2937' : colors.text },
              ]}
              numberOfLines={1}
            >
              {playerNames.white}
            </Text>
            <Text
              style={[
                styles.scoreText,
                { color: currentPlayer === 'white' ? '#1F2937' : colors.text },
              ]}
            >
              {scores.white}
            </Text>
          </View>
        </Animated.View>
      </ScrollView>

      {(isCheckmate || isStalemate) && (
        <Animated.View
          entering={FadeIn.delay(300)}
          style={styles.winnerOverlay}
        >
          <View
            style={[
              styles.winnerCard,
              { backgroundColor: colors.card, borderColor: '#10B981' },
            ]}
          >
            <Text style={[styles.winnerTitle, { color: '#10B981' }]}>
              {isCheckmate ? '♔ Checkmate!' : '🤝 Stalemate'}
            </Text>
            <Text style={[styles.winnerName, { color: colors.text }]}>
              {isCheckmate ? `${playerNames[winner!]} wins!` : "It's a draw!"}
            </Text>
            <TouchableOpacity
              onPress={resetGame}
              style={[styles.playAgainButton, { backgroundColor: '#10B981' }]}
            >
              <Text style={styles.playAgainText}>Play Again</Text>
            </TouchableOpacity>
          </View>
        </Animated.View>
      )}
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    alignItems: 'center' as const,
    paddingHorizontal: 16,
  },
  header: {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    justifyContent: 'space-between' as const,
    width: '100%',
    marginBottom: 8,
  },
  headerButton: {
    padding: 10,
    borderRadius: 24,
    borderWidth: 2,
  },
  title: {
    fontSize: 22,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  gameContent: {
    alignItems: 'center' as const,
    paddingVertical: 8,
  },
  playerRow: {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    gap: 12,
    marginVertical: 8,
  },
  playerCard: {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 24,
    borderWidth: 2,
    gap: 8,
  },
  piecePreview: {
    width: 28,
    height: 28,
    borderRadius: 14,
    justifyContent: 'center' as const,
    alignItems: 'center' as const,
  },
  previewPiece: {
    fontSize: 18,
  },
  playerName: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
    maxWidth: 80,
  },
  scoreText: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  capturedRow: {
    flexDirection: 'row' as const,
    flexWrap: 'wrap' as const,
    maxWidth: 100,
  },
  capturedPiece: {
    fontSize: 16,
  },
  statusContainer: {
    marginVertical: 8,
  },
  statusText: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  board: {
    borderRadius: 4,
    borderWidth: 2,
    overflow: 'hidden',
  },
  row: {
    flexDirection: 'row' as const,
  },
  cell: {
    justifyContent: 'center' as const,
    alignItems: 'center' as const,
  },
  pieceText: {
    textAlign: 'center' as const,
  },
  validMoveIndicator: {
    position: 'absolute' as const,
    backgroundColor: BOARD_COLORS.validMove,
  },
  captureIndicator: {
    backgroundColor: 'transparent',
    borderWidth: 3,
    borderColor: BOARD_COLORS.validMove,
  },
  coordLabel: {
    position: 'absolute' as const,
    fontSize: 10,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  rowLabel: {
    top: 2,
    left: 2,
  },
  colLabel: {
    bottom: 2,
    right: 2,
  },
  winnerOverlay: {
    ...StyleSheet.absoluteFillObject,
    justifyContent: 'center' as const,
    alignItems: 'center' as const,
    backgroundColor: 'rgba(0,0,0,0.6)',
  },
  winnerCard: {
    padding: 32,
    borderRadius: 24,
    borderWidth: 4,
    alignItems: 'center' as const,
    marginHorizontal: 32,
  },
  winnerTitle: {
    fontSize: 28,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 8,
  },
  winnerName: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Regular',
    marginBottom: 24,
  },
  playAgainButton: {
    paddingHorizontal: 32,
    paddingVertical: 14,
    borderRadius: 25,
  },
  playAgainText: {
    color: '#fff',
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
});
