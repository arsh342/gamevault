import React, { useMemo, useEffect } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  useWindowDimensions,
} from 'react-native';
import { useRouter } from 'expo-router';
import {
  useCheckersStore,
  PlayerColor,
  Piece,
  Move,
} from '../store/checkersStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInLeft,
  FadeInRight,
  useAnimatedStyle,
  withTiming,
  withSequence,
  useSharedValue,
} from 'react-native-reanimated';
import { RotateCcw, ArrowLeft, Crown } from 'lucide-react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

const PLAYER_COLORS = {
  red: '#EF4444',
  black: '#1F2937',
};

const BOARD_COLORS = {
  light: '#F3E5AB',
  dark: '#8B4513',
};

export default function CheckersGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { width } = useWindowDimensions();

  const {
    board,
    currentPlayer,
    selectedPiece,
    validMoves,
    winner,
    scores,
    playerNames,
    selectPiece,
    resetGame,
    initialize,
  } = useCheckersStore();

  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  useEffect(() => {
    initialize();
  }, []);

  const borderWidth = 1;
  const boardSize = Math.min(width - 40, 440);
  const cellSize = (boardSize - borderWidth * 2) / 8;

  const isValidMoveCell = (row: number, col: number): boolean => {
    return validMoves.some((m) => m.toRow === row && m.toCol === col);
  };

  const isCaptureMove = (row: number, col: number): boolean => {
    const move = validMoves.find((m) => m.toRow === row && m.toCol === col);
    return move?.captures !== undefined && move.captures.length > 0;
  };

  const renderCell = (row: number, col: number) => {
    const isDark = (row + col) % 2 === 1;
    const piece = board[row][col];
    const isSelected = selectedPiece?.row === row && selectedPiece?.col === col;
    const isValidMove = isValidMoveCell(row, col);
    const isCapture = isCaptureMove(row, col);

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
            backgroundColor: isDark ? BOARD_COLORS.dark : BOARD_COLORS.light,
          },
        ]}
      >
        {isValidMove && (
          <View
            style={[
              styles.validMoveIndicator,
              {
                backgroundColor: isCapture
                  ? 'rgba(239, 68, 68, 0.5)'
                  : 'rgba(34, 197, 94, 0.5)',
                width: cellSize * 0.4,
                height: cellSize * 0.4,
                borderRadius: cellSize * 0.2,
              },
            ]}
          />
        )}
        {piece && (
          <View
            style={[
              styles.piece,
              {
                width: cellSize * 0.8,
                height: cellSize * 0.8,
                borderRadius: cellSize * 0.4,
                backgroundColor: PLAYER_COLORS[piece.color],
                borderWidth: isSelected ? 4 : 3,
                borderColor: isSelected ? '#FFD700' : 'rgba(255,255,255,0.3)',
                shadowColor: isSelected ? '#FFD700' : '#000',
                shadowOpacity: isSelected ? 0.8 : 0.3,
                shadowRadius: isSelected ? 8 : 4,
                elevation: isSelected ? 8 : 4,
              },
            ]}
          >
            {piece.type === 'king' && (
              <Crown size={cellSize * 0.4} color="#FFD700" fill="#FFD700" />
            )}
          </View>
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
          Checkers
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

      <View style={styles.gameContent}>
        <Animated.View entering={FadeInUp.delay(300)} style={styles.scoreRow}>
          <View
            style={[
              styles.playerCard,
              {
                backgroundColor:
                  currentPlayer === 'red' ? PLAYER_COLORS.red : colors.card,
                borderColor: PLAYER_COLORS.red,
              },
            ]}
          >
            <View
              style={[
                styles.piecePreview,
                { backgroundColor: PLAYER_COLORS.red },
              ]}
            />
            <Text
              style={[
                styles.playerName,
                { color: currentPlayer === 'red' ? '#fff' : colors.text },
              ]}
              numberOfLines={1}
            >
              {playerNames.red}
            </Text>
            <Text
              style={[
                styles.scoreText,
                { color: currentPlayer === 'red' ? '#fff' : colors.text },
              ]}
            >
              {scores.red}
            </Text>
          </View>

          <Text style={[styles.vsText, { color: colors.text }]}>VS</Text>

          <View
            style={[
              styles.playerCard,
              {
                backgroundColor:
                  currentPlayer === 'black' ? PLAYER_COLORS.black : colors.card,
                borderColor: PLAYER_COLORS.black,
              },
            ]}
          >
            <View
              style={[
                styles.piecePreview,
                { backgroundColor: PLAYER_COLORS.black },
              ]}
            />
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
        </Animated.View>

        <Animated.View
          entering={FadeInUp.delay(400)}
          style={styles.statusContainer}
        >
          <View
            style={[
              styles.turnDot,
              { backgroundColor: PLAYER_COLORS[currentPlayer] },
            ]}
          />
          <Text style={[styles.statusText, { color: colors.text }]}>
            {winner
              ? `${playerNames[winner]} wins!`
              : `${playerNames[currentPlayer]}'s turn`}
          </Text>
        </Animated.View>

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
      </View>

      {winner && (
        <Animated.View
          entering={FadeIn.delay(300)}
          style={styles.winnerOverlay}
        >
          <View
            style={[
              styles.winnerCard,
              {
                backgroundColor: colors.card,
                borderColor: PLAYER_COLORS[winner],
              },
            ]}
          >
            <Text
              style={[styles.winnerTitle, { color: PLAYER_COLORS[winner] }]}
            >
              Victory!
            </Text>
            <Text style={[styles.winnerName, { color: colors.text }]}>
              {playerNames[winner]} wins!
            </Text>
            <TouchableOpacity
              onPress={resetGame}
              style={[
                styles.playAgainButton,
                { backgroundColor: PLAYER_COLORS[winner] },
              ]}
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
    alignItems: 'center',
    paddingHorizontal: 16,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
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
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center', // Center vertically
    width: '100%', // Ensure it takes full width for centering
  },
  scoreRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
    marginBottom: 12,
  },
  playerCard: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 24,
    borderWidth: 2,
    gap: 8,
    minWidth: 100,
  },
  piecePreview: {
    width: 20,
    height: 20,
    borderRadius: 10,
  },
  playerName: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
    maxWidth: 60,
  },
  scoreText: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  vsText: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  statusContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    marginBottom: 12,
  },
  turnDot: {
    width: 12,
    height: 12,
    borderRadius: 6,
    marginRight: 8,
  },
  statusText: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  board: {
    borderRadius: 8,
    borderWidth: 1,
    overflow: 'hidden',
  },
  row: {
    flexDirection: 'row',
  },
  cell: {
    justifyContent: 'center',
    alignItems: 'center',
  },
  piece: {
    justifyContent: 'center',
    alignItems: 'center',
    shadowOffset: { width: 0, height: 2 },
  },
  validMoveIndicator: {
    position: 'absolute',
  },
  winnerOverlay: {
    ...StyleSheet.absoluteFillObject,
    justifyContent: 'center',
    alignItems: 'center',
    backgroundColor: 'rgba(0,0,0,0.6)',
  },
  winnerCard: {
    padding: 32,
    borderRadius: 24,
    borderWidth: 4,
    alignItems: 'center',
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
