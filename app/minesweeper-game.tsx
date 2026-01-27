import React, { useEffect, useMemo, useRef } from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  Dimensions,
  ScrollView,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import { useMinesweeperStore, Cell } from '../store/minesweeperStore';
import Animated, { FadeIn, FadeInUp } from 'react-native-reanimated';
import { ArrowLeft, RotateCcw, Flag, Bomb, Clock } from 'lucide-react-native';
import { LinearGradient } from 'expo-linear-gradient';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const { width: SCREEN_WIDTH } = Dimensions.get('window');

const NUMBER_COLORS: Record<number, string> = {
  1: '#3B82F6',
  2: '#22C55E',
  3: '#EF4444',
  4: '#7C3AED',
  5: '#DC2626',
  6: '#06B6D4',
  7: '#000000',
  8: '#6B7280',
};

interface CellComponentProps {
  cell: Cell;
  row: number;
  col: number;
  cellSize: number;
  onPress: () => void;
  onLongPress: () => void;
  colors: any;
  gameOver: boolean;
}

const CellComponent = ({
  cell,
  row,
  col,
  cellSize,
  onPress,
  onLongPress,
  colors,
  gameOver,
}: CellComponentProps) => {
  const getCellContent = () => {
    if (cell.state === 'flagged') {
      return <Flag size={cellSize * 0.5} color="#EF4444" fill="#EF4444" />;
    }

    if (cell.state === 'hidden') {
      return null;
    }

    if (cell.isMine) {
      return <Bomb size={cellSize * 0.5} color="#000" />;
    }

    if (cell.adjacentMines > 0) {
      return (
        <Text
          style={[
            styles.cellNumber,
            {
              fontSize: cellSize * 0.5,
              color: NUMBER_COLORS[cell.adjacentMines] || '#000',
            },
          ]}
        >
          {cell.adjacentMines}
        </Text>
      );
    }

    return null;
  };

  const getCellBackground = () => {
    if (cell.state === 'revealed') {
      if (cell.isMine) {
        return '#EF4444';
      }
      return colors.background;
    }
    return colors.card;
  };

  return (
    <TouchableOpacity
      onPress={onPress}
      onLongPress={onLongPress}
      delayLongPress={200}
      activeOpacity={0.7}
      disabled={cell.state === 'revealed'}
      style={[
        styles.cell,
        {
          width: cellSize,
          height: cellSize,
          backgroundColor: getCellBackground(),
          borderColor: cell.state === 'revealed' ? colors.border : colors.text,
          borderWidth: cell.state === 'revealed' ? 1 : 2,
        },
      ]}
    >
      {getCellContent()}
    </TouchableOpacity>
  );
};

export default function MinesweeperGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const {
    grid,
    rows,
    cols,
    minesRemaining,
    isPlaying,
    gameOver,
    won,
    timer,
    flagMode,
    startGame,
    revealCell,
    toggleFlag,
    toggleFlagMode,
    tick,
    resetGame,
  } = useMinesweeperStore();

  const timerRef = useRef<ReturnType<typeof setInterval> | null>(null);

  // Start game on mount
  useEffect(() => {
    startGame();
  }, []);

  // Timer
  useEffect(() => {
    if (isPlaying && !gameOver) {
      timerRef.current = setInterval(tick, 1000);
    }

    return () => {
      if (timerRef.current) {
        clearInterval(timerRef.current);
      }
    };
  }, [isPlaying, gameOver]);

  // Calculate cell size - make board full width with padding
  const boardPadding = 28;
  const boardWidth = SCREEN_WIDTH - boardPadding * 2;
  const cellSize = Math.floor(boardWidth / cols);

  const formatTime = (seconds: number): string => {
    const mins = Math.floor(seconds / 60);
    const secs = seconds % 60;
    return `${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}`;
  };

  return (
    <View style={[styles.container, { backgroundColor: colors.background }]}>
      {/* Header */}
      <View style={[styles.header, { paddingTop: insets.top + 10 }]}>
        <TouchableOpacity
          onPress={() => router.back()}
          style={[styles.headerButton, { backgroundColor: colors.card }]}
        >
          <ArrowLeft size={24} color={colors.text} />
        </TouchableOpacity>

        <Text style={[styles.headerTitle, { color: colors.text }]}>
          Minesweeper
        </Text>

        <TouchableOpacity
          onPress={resetGame}
          style={[styles.headerButton, { backgroundColor: colors.card }]}
        >
          <RotateCcw size={24} color={colors.text} />
        </TouchableOpacity>
      </View>

      {/* Status Bar */}
      <View style={styles.statusBar}>
        <View style={[styles.statusItem, { backgroundColor: colors.card }]}>
          <Bomb size={20} color="#EF4444" />
          <Text style={[styles.statusText, { color: colors.text }]}>
            {minesRemaining}
          </Text>
        </View>

        <TouchableOpacity
          onPress={toggleFlagMode}
          style={[
            styles.flagButton,
            {
              backgroundColor: flagMode ? '#EF4444' : colors.card,
            },
          ]}
        >
          <Flag size={20} color={flagMode ? '#fff' : colors.text} />
          <Text
            style={[
              styles.flagText,
              { color: flagMode ? '#fff' : colors.text },
            ]}
          >
            {flagMode ? 'Flag ON' : 'Flag OFF'}
          </Text>
        </TouchableOpacity>

        <View style={[styles.statusItem, { backgroundColor: colors.card }]}>
          <Clock size={20} color="#3B82F6" />
          <Text style={[styles.statusText, { color: colors.text }]}>
            {formatTime(timer)}
          </Text>
        </View>
      </View>

      {/* Game Board */}
      <ScrollView
        contentContainerStyle={styles.boardScrollContainer}
        showsVerticalScrollIndicator={false}
      >
        <View
          style={[
            styles.boardContainer,
            {
              backgroundColor: colors.border,
              width: cols * cellSize + 4,
              alignSelf: 'center',
            },
          ]}
        >
          {grid.map((row, rowIndex) => (
            <View key={rowIndex} style={styles.row}>
              {row.map((cell, colIndex) => (
                <CellComponent
                  key={`${rowIndex}-${colIndex}`}
                  cell={cell}
                  row={rowIndex}
                  col={colIndex}
                  cellSize={cellSize}
                  onPress={() => revealCell(rowIndex, colIndex)}
                  onLongPress={() => toggleFlag(rowIndex, colIndex)}
                  colors={colors}
                  gameOver={gameOver}
                />
              ))}
            </View>
          ))}
        </View>
      </ScrollView>

      {/* Game Over Overlay */}
      {gameOver && (
        <Animated.View
          entering={FadeIn.delay(500)}
          style={[styles.overlay, { backgroundColor: 'rgba(0,0,0,0.8)' }]}
        >
          <View
            style={[styles.overlayContent, { backgroundColor: colors.card }]}
          >
            <Text
              style={[
                styles.overlayTitle,
                { color: won ? '#22C55E' : '#EF4444' },
              ]}
            >
              {won ? 'You Won!' : 'Game Over'}
            </Text>

            <Text style={[styles.overlayMessage, { color: colors.text }]}>
              {won ? `Completed in ${formatTime(timer)}` : 'You hit a mine!'}
            </Text>

            <View style={styles.overlayButtons}>
              <TouchableOpacity onPress={resetGame} activeOpacity={0.9}>
                <LinearGradient
                  colors={['#6B7280', '#4B5563']}
                  style={styles.overlayButton}
                >
                  <RotateCcw size={20} color="#fff" />
                  <Text style={styles.overlayButtonText}>Play Again</Text>
                </LinearGradient>
              </TouchableOpacity>

              <TouchableOpacity
                onPress={() => router.back()}
                style={[
                  styles.overlayButtonSecondary,
                  { borderColor: colors.border },
                ]}
              >
                <Text
                  style={[
                    styles.overlayButtonTextSecondary,
                    { color: colors.text },
                  ]}
                >
                  Exit
                </Text>
              </TouchableOpacity>
            </View>
          </View>
        </Animated.View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 20,
    paddingBottom: 10,
  },
  headerButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  headerTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 24,
  },
  statusBar: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    paddingHorizontal: 20,
    paddingVertical: 12,
    gap: 12,
  },
  statusItem: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
    paddingVertical: 10,
    borderRadius: 12,
    gap: 8,
  },
  statusText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
  },
  flagButton: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
    paddingVertical: 10,
    borderRadius: 12,
    gap: 8,
  },
  flagText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 14,
  },
  boardScrollContainer: {
    flexGrow: 1,
    justifyContent: 'center',
    alignItems: 'center',
    paddingVertical: 20,
  },
  boardContainer: {
    padding: 2,
    borderRadius: 8,
  },
  row: {
    flexDirection: 'row',
  },
  cell: {
    justifyContent: 'center',
    alignItems: 'center',
    borderRadius: 4,
  },
  cellNumber: {
    fontFamily: 'SpaceGrotesk-Bold',
  },
  overlay: {
    ...StyleSheet.absoluteFillObject,
    justifyContent: 'center',
    alignItems: 'center',
    padding: 20,
  },
  overlayContent: {
    width: '100%',
    maxWidth: 340,
    padding: 24,
    borderRadius: 24,
    alignItems: 'center',
  },
  overlayTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 28,
    marginBottom: 8,
  },
  overlayMessage: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 18,
    marginBottom: 24,
    textAlign: 'center',
  },
  overlayButtons: {
    width: '100%',
    gap: 12,
  },
  overlayButton: {
    flexDirection: 'row',
    height: 52,
    borderRadius: 26,
    justifyContent: 'center',
    alignItems: 'center',
    gap: 8,
  },
  overlayButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
    color: '#fff',
  },
  overlayButtonSecondary: {
    height: 52,
    borderRadius: 26,
    borderWidth: 2,
    justifyContent: 'center',
    alignItems: 'center',
  },
  overlayButtonTextSecondary: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
  },
});
