import React, { useEffect, useMemo, useRef } from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  Dimensions,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import Animated, { FadeIn, FadeInUp } from 'react-native-reanimated';
import { LinearGradient } from 'expo-linear-gradient';
import {
  ArrowLeft,
  Pause,
  Play,
  Lightbulb,
  Eraser,
  PenLine,
  RotateCcw,
} from 'lucide-react-native';
import { useSudokuStore } from '../store/sudokuStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';

const { width: SCREEN_WIDTH } = Dimensions.get('window');
const BOARD_BORDER = 3;
const BOARD_SIZE = Math.min(SCREEN_WIDTH - 48, 360);
const CELL_SIZE = (BOARD_SIZE - BOARD_BORDER * 2) / 9;

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

export default function SudokuGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const {
    userGrid,
    initialGrid,
    solution,
    selectedCell,
    mistakes,
    maxMistakes,
    timer,
    isRunning,
    isComplete,
    gameOver,
    notes,
    notesMode,
    selectCell,
    enterNumber,
    clearCell,
    toggleNotesMode,
    useHint,
    tick,
    pauseGame,
    resumeGame,
    resetGame,
  } = useSudokuStore();

  const timerRef = useRef<ReturnType<typeof setInterval> | null>(null);

  useEffect(() => {
    timerRef.current = setInterval(() => {
      tick();
    }, 1000);

    return () => {
      if (timerRef.current) {
        clearInterval(timerRef.current);
      }
    };
  }, []);

  const formatTime = (seconds: number) => {
    const mins = Math.floor(seconds / 60);
    const secs = seconds % 60;
    return `${mins}:${secs.toString().padStart(2, '0')}`;
  };

  const renderCell = (row: number, col: number) => {
    const value = userGrid[row]?.[col];
    const isInitial = initialGrid[row]?.[col] !== null;
    const isSelected = selectedCell?.row === row && selectedCell?.col === col;
    const isRelated =
      selectedCell &&
      (selectedCell.row === row ||
        selectedCell.col === col ||
        (Math.floor(selectedCell.row / 3) === Math.floor(row / 3) &&
          Math.floor(selectedCell.col / 3) === Math.floor(col / 3)));
    const isWrong = value !== null && solution[row]?.[col] !== value;
    const cellNotes = notes[row]?.[col] || [];

    const borderStyles = {
      borderRightWidth: (col + 1) % 3 === 0 && col < 8 ? 2 : 1,
      borderBottomWidth: (row + 1) % 3 === 0 && row < 8 ? 2 : 1,
    };

    return (
      <TouchableOpacity
        key={`${row}-${col}`}
        style={[
          styles.cell,
          borderStyles,
          { borderColor: colors.border },
          isSelected && { backgroundColor: colors.accent + '40' },
          isRelated && !isSelected && { backgroundColor: colors.card },
        ]}
        onPress={() => selectCell(row, col)}
        disabled={isInitial}
      >
        {value !== null ? (
          <Text
            style={[
              styles.cellText,
              { color: isInitial ? colors.text : colors.accent },
              isWrong && { color: '#EF4444' },
            ]}
          >
            {value}
          </Text>
        ) : (
          <View style={styles.notesContainer}>
            {cellNotes.map((hasNote, idx) =>
              hasNote ? (
                <Text
                  key={idx}
                  style={[styles.noteText, { color: colors.text + '60' }]}
                >
                  {idx + 1}
                </Text>
              ) : (
                <Text key={idx} style={styles.noteText}>
                  {' '}
                </Text>
              ),
            )}
          </View>
        )}
      </TouchableOpacity>
    );
  };

  const renderNumberButton = (num: number) => {
    // Count how many of this number are placed
    let count = 0;
    for (let r = 0; r < 9; r++) {
      for (let c = 0; c < 9; c++) {
        if (userGrid[r]?.[c] === num) count++;
      }
    }
    const isComplete = count >= 9;

    return (
      <TouchableOpacity
        key={num}
        style={[
          styles.numberButton,
          { backgroundColor: isComplete ? colors.border : colors.card },
        ]}
        onPress={() => enterNumber(num)}
        disabled={isComplete || gameOver || isComplete}
      >
        <Text
          style={[
            styles.numberButtonText,
            { color: isComplete ? colors.text + '40' : colors.text },
          ]}
        >
          {num}
        </Text>
        {!isComplete && (
          <Text style={[styles.numberCount, { color: colors.text + '50' }]}>
            {9 - count}
          </Text>
        )}
      </TouchableOpacity>
    );
  };

  if (gameOver || isComplete) {
    return (
      <View style={[styles.container, { backgroundColor: colors.background }]}>
        <Animated.View
          entering={FadeIn}
          style={[styles.resultContainer, { paddingTop: insets.top + 40 }]}
        >
          <Text
            style={[
              styles.resultTitle,
              { color: isComplete ? '#22C55E' : '#EF4444' },
            ]}
          >
            {isComplete ? 'Completed!' : 'Game Over'}
          </Text>
          <Text style={[styles.resultSubtitle, { color: colors.text }]}>
            {isComplete
              ? `Time: ${formatTime(timer)}`
              : `Too many mistakes (${mistakes}/${maxMistakes})`}
          </Text>

          <TouchableOpacity style={styles.resultButton} onPress={resetGame}>
            <LinearGradient
              colors={[
                colors.accent || '#F59E0B',
                colors.secondary || '#EC4899',
              ]}
              style={styles.resultButtonGradient}
            >
              <Text style={styles.resultButtonText}>Play Again</Text>
            </LinearGradient>
          </TouchableOpacity>

          <TouchableOpacity
            style={[styles.backToMenuButton, { borderColor: colors.border }]}
            onPress={() => router.back()}
          >
            <Text style={[styles.backToMenuText, { color: colors.text }]}>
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

        <View style={styles.statsContainer}>
          <View style={[styles.statBox, { backgroundColor: colors.card }]}>
            <Text style={[styles.statLabel, { color: colors.text + '70' }]}>
              Time
            </Text>
            <Text style={[styles.statValue, { color: colors.text }]}>
              {formatTime(timer)}
            </Text>
          </View>
          <View style={[styles.statBox, { backgroundColor: colors.card }]}>
            <Text style={[styles.statLabel, { color: colors.text + '70' }]}>
              Mistakes
            </Text>
            <Text
              style={[
                styles.statValue,
                { color: mistakes > 0 ? '#EF4444' : colors.text },
              ]}
            >
              {mistakes}/{maxMistakes}
            </Text>
          </View>
        </View>

        <TouchableOpacity
          style={[styles.pauseButton, { backgroundColor: colors.card }]}
          onPress={isRunning ? pauseGame : resumeGame}
        >
          {isRunning ? (
            <Pause size={24} color={colors.text} />
          ) : (
            <Play size={24} color={colors.text} />
          )}
        </TouchableOpacity>
      </View>

      {/* Board */}
      <Animated.View
        entering={FadeInUp.delay(100)}
        style={styles.boardContainer}
      >
        <View
          style={[
            styles.board,
            {
              width: BOARD_SIZE,
              height: BOARD_SIZE,
              backgroundColor: colors.background,
              borderColor: colors.text,
            },
          ]}
        >
          {Array.from({ length: 9 }).map((_, row) => (
            <View key={row} style={styles.row}>
              {Array.from({ length: 9 }).map((_, col) => renderCell(row, col))}
            </View>
          ))}
        </View>
      </Animated.View>

      {/* Action Buttons */}
      <View style={styles.actionsContainer}>
        <TouchableOpacity
          style={[styles.actionButton, { backgroundColor: colors.card }]}
          onPress={clearCell}
        >
          <Eraser size={22} color={colors.text} />
          <Text style={[styles.actionText, { color: colors.text }]}>Clear</Text>
        </TouchableOpacity>

        <TouchableOpacity
          style={[
            styles.actionButton,
            { backgroundColor: notesMode ? colors.accent : colors.card },
          ]}
          onPress={toggleNotesMode}
        >
          <PenLine size={22} color={notesMode ? '#fff' : colors.text} />
          <Text
            style={[
              styles.actionText,
              { color: notesMode ? '#fff' : colors.text },
            ]}
          >
            Notes
          </Text>
        </TouchableOpacity>

        <TouchableOpacity
          style={[styles.actionButton, { backgroundColor: colors.card }]}
          onPress={useHint}
        >
          <Lightbulb size={22} color="#F59E0B" />
          <Text style={[styles.actionText, { color: colors.text }]}>Hint</Text>
        </TouchableOpacity>

        <TouchableOpacity
          style={[styles.actionButton, { backgroundColor: colors.card }]}
          onPress={resetGame}
        >
          <RotateCcw size={22} color={colors.text} />
          <Text style={[styles.actionText, { color: colors.text }]}>Reset</Text>
        </TouchableOpacity>
      </View>

      {/* Number Pad */}
      <View style={styles.numberPad}>
        {[1, 2, 3, 4, 5, 6, 7, 8, 9].map(renderNumberButton)}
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
    paddingBottom: 16,
  },
  backButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  statsContainer: {
    flexDirection: 'row',
    gap: 12,
  },
  statBox: {
    paddingHorizontal: 16,
    paddingVertical: 8,
    borderRadius: 12,
    alignItems: 'center',
  },
  statLabel: {
    fontSize: 11,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  statValue: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  pauseButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  boardContainer: {
    alignItems: 'center',
    paddingVertical: 16,
  },
  board: {
    borderWidth: 3,
    borderRadius: 8,
    overflow: 'hidden',
  },
  row: {
    flexDirection: 'row',
  },
  cell: {
    width: CELL_SIZE,
    height: CELL_SIZE,
    justifyContent: 'center',
    alignItems: 'center',
    borderRightWidth: 1,
    borderBottomWidth: 1,
  },
  cellText: {
    fontSize: CELL_SIZE * 0.55,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  notesContainer: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    width: CELL_SIZE - 4,
    height: CELL_SIZE - 4,
    padding: 1,
  },
  noteText: {
    width: (CELL_SIZE - 6) / 3,
    height: (CELL_SIZE - 6) / 3,
    fontSize: (CELL_SIZE - 6) / 4,
    textAlign: 'center',
    fontFamily: 'SpaceGrotesk-Regular',
  },
  actionsContainer: {
    flexDirection: 'row',
    justifyContent: 'center',
    gap: 12,
    paddingHorizontal: 16,
    marginBottom: 16,
  },
  actionButton: {
    alignItems: 'center',
    paddingVertical: 10,
    paddingHorizontal: 16,
    borderRadius: 12,
    gap: 4,
  },
  actionText: {
    fontSize: 11,
    fontFamily: 'SpaceGrotesk-Medium',
  },
  numberPad: {
    flexDirection: 'row',
    justifyContent: 'center',
    flexWrap: 'wrap',
    gap: 8,
    paddingHorizontal: 16,
    paddingBottom: 20,
  },
  numberButton: {
    width: (SCREEN_WIDTH - 80) / 5,
    aspectRatio: 1,
    maxWidth: 60,
    maxHeight: 60,
    borderRadius: 12,
    justifyContent: 'center',
    alignItems: 'center',
  },
  numberButtonText: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  numberCount: {
    fontSize: 10,
    fontFamily: 'SpaceGrotesk-Regular',
    position: 'absolute',
    bottom: 4,
    right: 6,
  },
  resultContainer: {
    flex: 1,
    justifyContent: 'center',
    alignItems: 'center',
    padding: 20,
  },
  resultTitle: {
    fontSize: 32,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 8,
  },
  resultSubtitle: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Regular',
    marginBottom: 32,
  },
  resultButton: {
    borderRadius: 16,
    overflow: 'hidden',
    marginBottom: 16,
  },
  resultButtonGradient: {
    paddingVertical: 16,
    paddingHorizontal: 48,
  },
  resultButtonText: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
  },
  backToMenuButton: {
    paddingVertical: 12,
    paddingHorizontal: 24,
    borderRadius: 12,
    borderWidth: 2,
  },
  backToMenuText: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Medium',
  },
});
