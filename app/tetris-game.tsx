import React, { useEffect, useMemo, useRef, useCallback } from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  Dimensions,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import Animated, { FadeIn } from 'react-native-reanimated';
import { LinearGradient } from 'expo-linear-gradient';
import {
  ArrowLeft,
  Pause,
  Play,
  RotateCcw,
  ChevronLeft,
  ChevronRight,
  ChevronDown,
  ChevronsDown,
} from 'lucide-react-native';
import {
  useTetrisStore,
  TETROMINO_COLORS,
  TetrominoType,
} from '../store/tetrisStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';

const { width: SCREEN_WIDTH } = Dimensions.get('window');
const BOARD_WIDTH = 10;
const BOARD_HEIGHT = 20;
const CELL_SIZE = Math.min((SCREEN_WIDTH - 120) / BOARD_WIDTH, 28);
const GAME_WIDTH = CELL_SIZE * BOARD_WIDTH;
const GAME_HEIGHT = CELL_SIZE * BOARD_HEIGHT;

export default function TetrisGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const {
    board,
    currentPiece,
    nextPiece,
    score,
    highScore,
    level,
    lines,
    isPlaying,
    isPaused,
    gameOver,
    dropSpeed,
    movePiece,
    rotatePiece,
    hardDrop,
    tick,
    pauseGame,
    resumeGame,
    resetGame,
  } = useTetrisStore();

  const gameLoopRef = useRef<ReturnType<typeof setInterval> | null>(null);

  useEffect(() => {
    if (isPlaying && !isPaused && !gameOver) {
      gameLoopRef.current = setInterval(() => {
        tick();
      }, dropSpeed);
    }

    return () => {
      if (gameLoopRef.current) {
        clearInterval(gameLoopRef.current);
      }
    };
  }, [isPlaying, isPaused, gameOver, dropSpeed]);

  const renderCell = (cell: TetrominoType | null, row: number, col: number) => {
    // Check if current piece occupies this cell
    let isCurrentPiece = false;
    let pieceType: TetrominoType | null = null;

    if (currentPiece && !gameOver) {
      const { position, shape, type } = currentPiece;
      for (let y = 0; y < shape.length; y++) {
        for (let x = 0; x < shape[y].length; x++) {
          if (shape[y][x] && position.y + y === row && position.x + x === col) {
            isCurrentPiece = true;
            pieceType = type;
          }
        }
      }
    }

    const displayCell = isCurrentPiece ? pieceType : cell;

    return (
      <View
        key={`${row}-${col}`}
        style={[
          styles.cell,
          {
            backgroundColor: displayCell
              ? TETROMINO_COLORS[displayCell]
              : colors.background,
            borderColor: displayCell
              ? 'rgba(255,255,255,0.3)'
              : colors.border + '30',
          },
        ]}
      />
    );
  };

  const renderNextPiece = () => {
    const shapes: Record<TetrominoType, number[][]> = {
      I: [[1, 1, 1, 1]],
      O: [
        [1, 1],
        [1, 1],
      ],
      T: [
        [0, 1, 0],
        [1, 1, 1],
      ],
      S: [
        [0, 1, 1],
        [1, 1, 0],
      ],
      Z: [
        [1, 1, 0],
        [0, 1, 1],
      ],
      J: [
        [1, 0, 0],
        [1, 1, 1],
      ],
      L: [
        [0, 0, 1],
        [1, 1, 1],
      ],
    };

    const shape = shapes[nextPiece];
    const color = TETROMINO_COLORS[nextPiece];

    return (
      <View style={styles.nextPieceGrid}>
        {shape.map((row, y) => (
          <View key={y} style={styles.nextPieceRow}>
            {row.map((cell, x) => (
              <View
                key={x}
                style={[
                  styles.nextPieceCell,
                  {
                    backgroundColor: cell ? color : 'transparent',
                    borderColor: cell ? 'rgba(255,255,255,0.3)' : 'transparent',
                  },
                ]}
              />
            ))}
          </View>
        ))}
      </View>
    );
  };

  if (gameOver) {
    return (
      <View style={[styles.container, { backgroundColor: colors.background }]}>
        <Animated.View
          entering={FadeIn}
          style={[styles.gameOverContainer, { paddingTop: insets.top + 40 }]}
        >
          <Text style={[styles.gameOverTitle, { color: '#EF4444' }]}>
            Game Over
          </Text>

          <View
            style={[styles.finalScoreCard, { backgroundColor: colors.card }]}
          >
            <View style={styles.finalScoreRow}>
              <Text
                style={[styles.finalScoreLabel, { color: colors.text + '70' }]}
              >
                Score
              </Text>
              <Text style={[styles.finalScoreValue, { color: colors.text }]}>
                {score.toLocaleString()}
              </Text>
            </View>
            <View style={styles.finalScoreRow}>
              <Text
                style={[styles.finalScoreLabel, { color: colors.text + '70' }]}
              >
                Level
              </Text>
              <Text style={[styles.finalScoreValue, { color: colors.text }]}>
                {level}
              </Text>
            </View>
            <View style={styles.finalScoreRow}>
              <Text
                style={[styles.finalScoreLabel, { color: colors.text + '70' }]}
              >
                Lines
              </Text>
              <Text style={[styles.finalScoreValue, { color: colors.text }]}>
                {lines}
              </Text>
            </View>
          </View>

          {score >= highScore && score > 0 && (
            <Text style={styles.newHighScore}>New High Score!</Text>
          )}

          <TouchableOpacity style={styles.playAgainButton} onPress={resetGame}>
            <LinearGradient
              colors={['#8B5CF6', '#7C3AED']}
              style={styles.playAgainGradient}
            >
              <RotateCcw size={20} color="#fff" />
              <Text style={styles.playAgainText}>Play Again</Text>
            </LinearGradient>
          </TouchableOpacity>

          <TouchableOpacity
            style={[styles.backMenuButton, { borderColor: colors.border }]}
            onPress={() => router.back()}
          >
            <Text style={[styles.backMenuText, { color: colors.text }]}>
              Back to Menu
            </Text>
          </TouchableOpacity>
        </Animated.View>
      </View>
    );
  }

  return (
    <View style={[styles.container, { backgroundColor: colors.background }]}>
      {/* Header */}
      <View style={[styles.header, { paddingTop: insets.top + 10 }]}>
        <TouchableOpacity
          style={[styles.backButton, { backgroundColor: colors.card }]}
          onPress={() => router.back()}
        >
          <ArrowLeft size={24} color={colors.text} />
        </TouchableOpacity>

        <Text style={[styles.title, { color: colors.text }]}>Tetris</Text>

        <TouchableOpacity
          style={[styles.pauseButton, { backgroundColor: colors.card }]}
          onPress={isPaused ? resumeGame : pauseGame}
        >
          {isPaused ? (
            <Play size={24} color={colors.text} />
          ) : (
            <Pause size={24} color={colors.text} />
          )}
        </TouchableOpacity>
      </View>

      <View style={styles.gameArea}>
        {/* Side Panel - Left */}
        <View style={styles.sidePanel}>
          <View style={[styles.statCard, { backgroundColor: colors.card }]}>
            <Text style={[styles.statLabel, { color: colors.text + '70' }]}>
              Score
            </Text>
            <Text style={[styles.statValue, { color: colors.text }]}>
              {score.toLocaleString()}
            </Text>
          </View>
          <View style={[styles.statCard, { backgroundColor: colors.card }]}>
            <Text style={[styles.statLabel, { color: colors.text + '70' }]}>
              Level
            </Text>
            <Text style={[styles.statValue, { color: colors.text }]}>
              {level}
            </Text>
          </View>
          <View style={[styles.statCard, { backgroundColor: colors.card }]}>
            <Text style={[styles.statLabel, { color: colors.text + '70' }]}>
              Lines
            </Text>
            <Text style={[styles.statValue, { color: colors.text }]}>
              {lines}
            </Text>
          </View>
        </View>

        {/* Game Board */}
        <View
          style={[
            styles.board,
            {
              width: GAME_WIDTH,
              height: GAME_HEIGHT,
              backgroundColor: colors.background,
              borderColor: colors.border,
            },
          ]}
        >
          {board.map((row, y) => (
            <View key={y} style={styles.row}>
              {row.map((cell, x) => renderCell(cell, y, x))}
            </View>
          ))}

          {/* Pause Overlay */}
          {isPaused && (
            <View style={styles.pauseOverlay}>
              <Text style={styles.pauseText}>PAUSED</Text>
            </View>
          )}
        </View>

        {/* Side Panel - Right */}
        <View style={styles.sidePanel}>
          <View style={[styles.nextCard, { backgroundColor: colors.card }]}>
            <Text style={[styles.nextLabel, { color: colors.text + '70' }]}>
              Next
            </Text>
            {renderNextPiece()}
          </View>
        </View>
      </View>

      {/* Controls */}
      <View style={styles.controls}>
        <View style={styles.controlRow}>
          <TouchableOpacity
            style={[styles.controlButton, { backgroundColor: colors.card }]}
            onPress={() => movePiece('left')}
          >
            <ChevronLeft size={32} color={colors.text} />
          </TouchableOpacity>

          <TouchableOpacity
            style={[styles.controlButton, { backgroundColor: colors.card }]}
            onPress={() => movePiece('down')}
          >
            <ChevronDown size={32} color={colors.text} />
          </TouchableOpacity>

          <TouchableOpacity
            style={[styles.controlButton, { backgroundColor: colors.card }]}
            onPress={() => movePiece('right')}
          >
            <ChevronRight size={32} color={colors.text} />
          </TouchableOpacity>
        </View>

        <View style={styles.controlRow}>
          <TouchableOpacity
            style={[
              styles.controlButton,
              styles.wideButton,
              { backgroundColor: colors.accent },
            ]}
            onPress={rotatePiece}
          >
            <RotateCcw size={28} color="#fff" />
            <Text style={styles.rotateText}>Rotate</Text>
          </TouchableOpacity>

          <TouchableOpacity
            style={[
              styles.controlButton,
              styles.wideButton,
              { backgroundColor: colors.secondary },
            ]}
            onPress={hardDrop}
          >
            <ChevronsDown size={28} color="#fff" />
            <Text style={styles.dropText}>Drop</Text>
          </TouchableOpacity>
        </View>
      </View>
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
    paddingHorizontal: 16,
    paddingBottom: 12,
  },
  backButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  title: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  pauseButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  gameArea: {
    flexDirection: 'row',
    justifyContent: 'center',
    alignItems: 'flex-start',
    paddingHorizontal: 8,
    gap: 8,
  },
  sidePanel: {
    width: 70,
    gap: 8,
  },
  statCard: {
    padding: 8,
    borderRadius: 10,
    alignItems: 'center',
  },
  statLabel: {
    fontSize: 10,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  statValue: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  nextCard: {
    padding: 8,
    borderRadius: 10,
    alignItems: 'center',
  },
  nextLabel: {
    fontSize: 10,
    fontFamily: 'SpaceGrotesk-Regular',
    marginBottom: 6,
  },
  nextPieceGrid: {
    alignItems: 'center',
  },
  nextPieceRow: {
    flexDirection: 'row',
  },
  nextPieceCell: {
    width: 12,
    height: 12,
    borderRadius: 2,
    borderWidth: 1,
    margin: 0.5,
  },
  board: {
    borderWidth: 2,
    borderRadius: 4,
    overflow: 'hidden',
  },
  row: {
    flexDirection: 'row',
  },
  cell: {
    width: CELL_SIZE,
    height: CELL_SIZE,
    borderWidth: 0.5,
  },
  pauseOverlay: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: 'rgba(0,0,0,0.7)',
    justifyContent: 'center',
    alignItems: 'center',
  },
  pauseText: {
    fontSize: 32,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
  },
  controls: {
    flex: 1,
    justifyContent: 'center',
    paddingHorizontal: 20,
    gap: 12,
  },
  controlRow: {
    flexDirection: 'row',
    justifyContent: 'center',
    gap: 12,
  },
  controlButton: {
    width: 64,
    height: 64,
    borderRadius: 16,
    justifyContent: 'center',
    alignItems: 'center',
  },
  wideButton: {
    width: 120,
    flexDirection: 'row',
    gap: 6,
  },
  rotateText: {
    color: '#fff',
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  dropText: {
    color: '#fff',
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  gameOverContainer: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: 20,
  },
  gameOverTitle: {
    fontSize: 36,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 24,
  },
  finalScoreCard: {
    padding: 20,
    borderRadius: 16,
    minWidth: 200,
    marginBottom: 16,
  },
  finalScoreRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginVertical: 4,
  },
  finalScoreLabel: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  finalScoreValue: {
    fontSize: 20,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  newHighScore: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#F59E0B',
    marginBottom: 24,
  },
  playAgainButton: {
    borderRadius: 16,
    overflow: 'hidden',
    marginBottom: 16,
  },
  playAgainGradient: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 8,
    paddingVertical: 16,
    paddingHorizontal: 32,
  },
  playAgainText: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
  },
  backMenuButton: {
    paddingVertical: 12,
    paddingHorizontal: 24,
    borderRadius: 12,
    borderWidth: 2,
  },
  backMenuText: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Medium',
  },
});
