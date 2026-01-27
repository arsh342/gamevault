import React, { useMemo, useEffect } from 'react';
import { View, Text, StyleSheet, Pressable, Dimensions } from 'react-native';
import { useRouter } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { LinearGradient } from 'expo-linear-gradient';
import { ArrowLeft, RotateCcw, Clock, Check } from 'lucide-react-native';
import Animated, { FadeIn, FadeInDown, ZoomIn } from 'react-native-reanimated';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import { useWordSearchStore } from '../store/wordSearchStore';

const SCREEN_WIDTH = Dimensions.get('window').width;
const GRID_PADDING = 16;

export default function WordSearchGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const gradientColors: readonly [string, string] = useMemo(() => {
    const primaryHex = colors.primary || '#6366F1';
    // Convert hex to rgba for better Android compatibility
    const r = parseInt(primaryHex.slice(1, 3), 16);
    const g = parseInt(primaryHex.slice(3, 5), 16);
    const b = parseInt(primaryHex.slice(5, 7), 16);
    return [`rgba(${r}, ${g}, ${b}, 0.125)`, 'transparent'] as const;
  }, [colors.primary]);

  const {
    grid,
    words,
    selectedCells,
    foundCells,
    gridSize,
    isPlaying,
    timeElapsed,
    selectCell,
    checkWord,
    resetGame,
    incrementTime,
  } = useWordSearchStore();

  // Timer
  useEffect(() => {
    if (!isPlaying) return;

    const interval = setInterval(() => {
      incrementTime();
    }, 1000);

    return () => clearInterval(interval);
  }, [isPlaying, incrementTime]);

  const cellSize = (SCREEN_WIDTH - GRID_PADDING * 2 - 8) / gridSize;

  const formatTime = (seconds: number): string => {
    const mins = Math.floor(seconds / 60);
    const secs = seconds % 60;
    return `${mins}:${secs.toString().padStart(2, '0')}`;
  };

  const isCellSelected = (row: number, col: number): boolean => {
    return selectedCells.some((c) => c.row === row && c.col === col);
  };

  const isCellFound = (row: number, col: number): boolean => {
    return foundCells.has(`${row}-${col}`);
  };

  const handleCellPress = (row: number, col: number) => {
    selectCell(row, col);
  };

  const handleSelectionEnd = () => {
    checkWord();
  };

  const allWordsFound = words.every((w) => w.found);
  const wordsFound = words.filter((w) => w.found).length;

  return (
    <View style={[styles.container, { backgroundColor: colors.background }]}>
      <LinearGradient
        colors={gradientColors}
        style={[styles.gradient, { paddingTop: insets.top }]}
      >
        <View style={styles.header}>
          <Pressable
            onPress={() => router.back()}
            style={[styles.backButton, { backgroundColor: colors.card }]}
          >
            <ArrowLeft size={24} color={colors.text} />
          </Pressable>
          <View style={styles.headerCenter}>
            <View style={[styles.timerBadge, { backgroundColor: colors.card }]}>
              <Clock size={16} color={colors.primary} />
              <Text style={[styles.timerText, { color: colors.text }]}>
                {formatTime(timeElapsed)}
              </Text>
            </View>
          </View>
          <Pressable
            onPress={resetGame}
            style={[styles.resetButton, { backgroundColor: colors.card }]}
          >
            <RotateCcw size={24} color={colors.text} />
          </Pressable>
        </View>
      </LinearGradient>

      {/* Progress */}
      <View style={styles.progressContainer}>
        <Text style={[styles.progressText, { color: colors.text }]}>
          {wordsFound} / {words.length} words found
        </Text>
        <View
          style={[
            styles.progressBar,
            { backgroundColor: colors.border + '40' },
          ]}
        >
          <View
            style={[
              styles.progressFill,
              {
                backgroundColor: colors.primary,
                width: `${(wordsFound / words.length) * 100}%`,
              },
            ]}
          />
        </View>
      </View>

      {/* Grid */}
      <View style={styles.gridContainer}>
        <View style={[styles.grid, { backgroundColor: colors.card }]}>
          {grid.map((row, rowIndex) => (
            <View key={rowIndex} style={styles.gridRow}>
              {row.map((letter, colIndex) => {
                const isSelected = isCellSelected(rowIndex, colIndex);
                const isFound = isCellFound(rowIndex, colIndex);

                return (
                  <Pressable
                    key={`${rowIndex}-${colIndex}`}
                    onPress={() => handleCellPress(rowIndex, colIndex)}
                    style={[
                      styles.cell,
                      {
                        width: cellSize,
                        height: cellSize,
                        backgroundColor: isFound
                          ? colors.primary + '30'
                          : isSelected
                            ? colors.primary + '50'
                            : 'transparent',
                        borderColor: isSelected
                          ? colors.primary
                          : 'transparent',
                      },
                    ]}
                  >
                    <Text
                      style={[
                        styles.cellText,
                        {
                          color: isFound ? colors.primary : colors.text,
                          fontWeight: isFound || isSelected ? '700' : '500',
                        },
                      ]}
                    >
                      {letter}
                    </Text>
                  </Pressable>
                );
              })}
            </View>
          ))}
        </View>

        {/* Submit button */}
        {selectedCells.length >= 2 && (
          <Animated.View
            entering={ZoomIn.duration(150)}
            style={styles.submitContainer}
          >
            <Pressable
              onPress={handleSelectionEnd}
              style={[styles.submitButton, { backgroundColor: colors.primary }]}
            >
              <Check size={20} color="#fff" />
              <Text style={styles.submitText}>Check Word</Text>
            </Pressable>
          </Animated.View>
        )}
      </View>

      {/* Word List */}
      <View
        style={[styles.wordListContainer, { backgroundColor: colors.card }]}
      >
        <Text style={[styles.wordListTitle, { color: colors.text }]}>
          Words to Find
        </Text>
        <View style={styles.wordList}>
          {words.map((word, index) => (
            <View
              key={word.word}
              style={[
                styles.wordItem,
                word.found && { backgroundColor: colors.primary + '20' },
              ]}
            >
              <Text
                style={[
                  styles.wordText,
                  {
                    color: word.found ? colors.primary : colors.text,
                    textDecorationLine: word.found ? 'line-through' : 'none',
                  },
                ]}
              >
                {word.word}
              </Text>
              {word.found && <Check size={14} color={colors.primary} />}
            </View>
          ))}
        </View>
      </View>

      {/* Win Modal */}
      {allWordsFound && (
        <Animated.View entering={FadeIn} style={styles.modalOverlay}>
          <Animated.View
            entering={FadeInDown.delay(200)}
            style={[styles.modal, { backgroundColor: colors.card }]}
          >
            <Text style={[styles.modalTitle, { color: colors.text }]}>
              🎉 Congratulations!
            </Text>
            <Text style={[styles.modalSubtitle, { color: colors.border }]}>
              You found all the words in {formatTime(timeElapsed)}!
            </Text>

            <View style={styles.modalButtons}>
              <Pressable
                onPress={resetGame}
                style={[
                  styles.modalButton,
                  { backgroundColor: colors.primary },
                ]}
              >
                <RotateCcw size={20} color="#fff" />
                <Text style={styles.modalButtonText}>Play Again</Text>
              </Pressable>

              <Pressable
                onPress={() => router.back()}
                style={[
                  styles.modalButtonSecondary,
                  { borderColor: colors.border },
                ]}
              >
                <Text
                  style={[
                    styles.modalButtonTextSecondary,
                    { color: colors.text },
                  ]}
                >
                  Back to Menu
                </Text>
              </Pressable>
            </View>
          </Animated.View>
        </Animated.View>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  gradient: {
    paddingBottom: 16,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 20,
    paddingTop: 10,
  },
  backButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  headerCenter: {
    alignItems: 'center',
  },
  timerBadge: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
    paddingVertical: 8,
    borderRadius: 20,
    gap: 6,
  },
  timerText: {
    fontSize: 18,
    fontWeight: '600',
  },
  resetButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  progressContainer: {
    paddingHorizontal: 20,
    marginBottom: 16,
  },
  progressText: {
    fontSize: 14,
    fontWeight: '500',
    marginBottom: 8,
    textAlign: 'center',
  },
  progressBar: {
    height: 8,
    borderRadius: 4,
    overflow: 'hidden',
  },
  progressFill: {
    height: '100%',
    borderRadius: 4,
  },
  gridContainer: {
    paddingHorizontal: GRID_PADDING,
    alignItems: 'center',
  },
  grid: {
    borderRadius: 16,
    padding: 4,
  },
  gridRow: {
    flexDirection: 'row',
  },
  cell: {
    justifyContent: 'center',
    alignItems: 'center',
    borderRadius: 4,
    borderWidth: 2,
  },
  cellText: {
    fontSize: 16,
  },
  submitContainer: {
    marginTop: 16,
  },
  submitButton: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 24,
    paddingVertical: 12,
    borderRadius: 24,
    gap: 8,
  },
  submitText: {
    color: '#fff',
    fontSize: 16,
    fontWeight: '600',
  },
  wordListContainer: {
    flex: 1,
    margin: 16,
    borderRadius: 16,
    padding: 16,
  },
  wordListTitle: {
    fontSize: 16,
    fontWeight: '600',
    marginBottom: 12,
  },
  wordList: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
  },
  wordItem: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 12,
    paddingVertical: 6,
    borderRadius: 16,
    gap: 4,
  },
  wordText: {
    fontSize: 14,
    fontWeight: '500',
  },
  modalOverlay: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: 'rgba(0,0,0,0.7)',
    justifyContent: 'center',
    alignItems: 'center',
    padding: 20,
  },
  modal: {
    width: '100%',
    borderRadius: 24,
    padding: 24,
    alignItems: 'center',
  },
  modalTitle: {
    fontSize: 28,
    fontWeight: '700',
    marginBottom: 8,
  },
  modalSubtitle: {
    fontSize: 16,
    marginBottom: 24,
    textAlign: 'center',
  },
  modalButtons: {
    width: '100%',
    gap: 12,
  },
  modalButton: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: 16,
    borderRadius: 16,
    gap: 8,
  },
  modalButtonText: {
    color: '#fff',
    fontSize: 18,
    fontWeight: '600',
  },
  modalButtonSecondary: {
    paddingVertical: 16,
    borderRadius: 16,
    borderWidth: 2,
    alignItems: 'center',
  },
  modalButtonTextSecondary: {
    fontSize: 18,
    fontWeight: '600',
  },
});
