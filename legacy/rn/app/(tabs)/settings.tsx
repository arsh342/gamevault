import React, { useState } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  Platform,
  Switch,
  ScrollView,
  TextInput,
  Modal,
} from 'react-native';
import { useGameStore } from '../../store/gameStore';
import { useConnect4Store } from '../../store/connect4Store';
import { useLudoStore } from '../../store/ludoStore';
import { useCheckersStore } from '../../store/checkersStore';
import { useMemoryStore } from '../../store/memoryStore';
import { useChessStore } from '../../store/chessStore';
import { useDotsBoxesStore } from '../../store/dotsBoxesStore';
import { useSudokuStore } from '../../store/sudokuStore';
import { useTetrisStore } from '../../store/tetrisStore';
import { useWordleStore } from '../../store/wordleStore';
import { useMinesweeperStore } from '../../store/minesweeperStore';
import { useWordSearchStore } from '../../store/wordSearchStore';
import { useThemeStore, getThemeColors } from '../../store/themeStore';
import Animated, { FadeIn, FadeInDown } from 'react-native-reanimated';
import {
  Trash2,
  Sun,
  SunMoon,
  Moon,
  AlertTriangle,
  X,
} from 'lucide-react-native';
import BannerAdComponent from '../../components/BannerAdComponent';

const AnimatedView = Animated.createAnimatedComponent(View);

export default function Settings() {
  const {
    difficulty,
    setDifficulty,
    resetScores,
    soundEnabled,
    toggleSound,
    playerChoice,
    setPlayerChoice,
    playerXName,
    setPlayerXName,
    playerOName,
    setPlayerOName,
  } = useGameStore();

  // Get stores for resetting scores
  const connect4Store = useConnect4Store();
  const ludoStore = useLudoStore();
  const checkersStore = useCheckersStore();
  const memoryStore = useMemoryStore();
  const chessStore = useChessStore();
  const dotsBoxesStore = useDotsBoxesStore();
  const sudokuStore = useSudokuStore();
  const tetrisStore = useTetrisStore();
  const wordleStore = useWordleStore();
  const minesweeperStore = useMinesweeperStore();
  const wordSearchStore = useWordSearchStore();

  const {
    theme,
    themeMode,
    primaryColor,
    secondaryColor,
    accentColor,
    setThemeMode,
  } = useThemeStore();
  const colors = getThemeColors(theme, {
    primaryColor,
    secondaryColor,
    accentColor,
  });

  const [showResetModal, setShowResetModal] = useState(false);

  const handleResetAllScores = () => {
    // Tic Tac Toe
    resetScores();
    // Connect 4
    connect4Store.resetScores();
    // Ludo - reset scores
    useLudoStore.setState({ scores: { red: 0, green: 0, yellow: 0, blue: 0 } });
    // Checkers
    useCheckersStore.setState({ scores: { red: 0, black: 0 } });
    // Memory - reset best scores
    useMemoryStore.setState({
      bestScores: { easy: null, medium: null, hard: null },
    });
    // Chess
    useChessStore.setState({ scores: { white: 0, black: 0 } });
    // Dots & Boxes
    useDotsBoxesStore.setState({ scores: { blue: 0, red: 0 } });
    // Sudoku - reset scores
    useSudokuStore.setState({
      scores: {
        easy: { best: 0, games: 0, wins: 0 },
        medium: { best: 0, games: 0, wins: 0 },
        hard: { best: 0, games: 0, wins: 0 },
        expert: { best: 0, games: 0, wins: 0 },
      },
    });
    // Tetris
    useTetrisStore.setState({ highScore: 0 });
    // Wordle
    useWordleStore.setState({
      stats: {
        played: 0,
        won: 0,
        currentStreak: 0,
        maxStreak: 0,
        guessDistribution: [0, 0, 0, 0, 0, 0],
      },
    });
    // Minesweeper
    useMinesweeperStore.setState({
      stats: {
        easy: { played: 0, won: 0, bestTime: null },
        medium: { played: 0, won: 0, bestTime: null },
        hard: { played: 0, won: 0, bestTime: null },
      },
    });
    // Word Search
    useWordSearchStore.setState({
      gamesPlayed: 0,
      gamesWon: 0,
      bestTime: null,
    });

    setShowResetModal(false);
  };

  const difficulties = [
    { value: 'easy', label: 'Easy' },
    { value: 'hard', label: 'Hard' },
  ] as const;

  const handleThemeToggle = () => {
    const newTheme = theme === 'light' ? 'dark' : 'light';
    setThemeMode(newTheme);
  };

  return (
    <Animated.View
      entering={FadeIn}
      style={[styles.container, { backgroundColor: colors.background }]}
    >
      <ScrollView
        showsVerticalScrollIndicator={false}
        contentContainerStyle={{ paddingBottom: 100, alignItems: 'center' }}
      >
        <View style={{ marginTop: 60, paddingBottom: 20 }}>
          <BannerAdComponent />
        </View>
        <Text style={[styles.title, { color: colors.text }]}>Settings</Text>
        {/* Theme Section */}
        <View
          style={[
            styles.section,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <Text style={[styles.sectionTitle, { color: colors.text }]}>
            Theme
          </Text>
          <View style={styles.rowContainer}>
            <Text style={[styles.sectionDescription, { color: colors.text }]}>
              Switch between light and dark mode
            </Text>
          </View>
          {/* Theme Mode Buttons */}
          <View style={styles.themeButtons}>
            <TouchableOpacity
              style={[
                styles.themeButton,
                {
                  backgroundColor:
                    themeMode === 'light' ? colors.secondary : colors.card,
                  borderColor: colors.border,
                  shadowColor: colors.shadow,
                },
              ]}
              onPress={() => setThemeMode('light')}
            >
              <Sun size={24} color={colors.text} />
            </TouchableOpacity>

            <TouchableOpacity
              style={[
                styles.themeButton,
                {
                  backgroundColor:
                    themeMode === 'system' ? colors.secondary : colors.card,
                  borderColor: colors.border,
                  shadowColor: colors.shadow,
                },
              ]}
              onPress={() => setThemeMode('system')}
            >
              <SunMoon size={24} color={colors.text} />
            </TouchableOpacity>

            <TouchableOpacity
              style={[
                styles.themeButton,
                {
                  backgroundColor:
                    themeMode === 'dark' ? colors.secondary : colors.card,
                  borderColor: colors.border,
                  shadowColor: colors.shadow,
                },
              ]}
              onPress={() => setThemeMode('dark')}
            >
              <Moon size={24} color={colors.text} />
            </TouchableOpacity>
          </View>
        </View>

        {/* Sound Section */}
        <View
          style={[
            styles.section,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <Text style={[styles.sectionTitle, { color: colors.text }]}>
            Sound
          </Text>
          <Text style={[styles.sectionDescription, { color: colors.text }]}>
            Toggle game sound effects
          </Text>
          <View style={styles.rowContainerSpaceBetween}>
            <Text style={[styles.soundButtonText, { color: colors.text }]}>
              {soundEnabled ? 'Sound On' : 'Sound Off'}
            </Text>
            <Switch
              value={soundEnabled}
              onValueChange={toggleSound}
              trackColor={{ false: colors.background, true: colors.secondary }}
              thumbColor={
                Platform.OS === 'ios'
                  ? colors.accent
                  : soundEnabled
                    ? colors.secondary
                    : colors.secondary
              }
              ios_backgroundColor={colors.card}
              style={
                Platform.OS === 'android' ? styles.androidSwitch : undefined
              }
            />
          </View>
        </View>

        {/* Reset Scores Button */}
        <TouchableOpacity
          style={[
            styles.resetButton,
            {
              backgroundColor: colors.accent,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
          onPress={() => setShowResetModal(true)}
        >
          <Trash2 size={24} color={colors.text} />
          <Text style={[styles.resetButtonText, { color: colors.text }]}>
            Reset All Scores
          </Text>
        </TouchableOpacity>
      </ScrollView>

      {/* Custom Reset Confirmation Modal */}
      <Modal
        visible={showResetModal}
        transparent
        animationType="fade"
        onRequestClose={() => setShowResetModal(false)}
      >
        <View style={styles.modalOverlay}>
          <AnimatedView
            entering={FadeInDown.duration(300)}
            style={[
              styles.modalContainer,
              {
                backgroundColor: colors.card,
                borderColor: colors.border,
                shadowColor: colors.shadow,
              },
            ]}
          >
            {/* Close button */}
            <TouchableOpacity
              style={[
                styles.modalCloseButton,
                { backgroundColor: colors.background },
              ]}
              onPress={() => setShowResetModal(false)}
            >
              <X size={20} color={colors.text} />
            </TouchableOpacity>

            {/* Icon */}
            <View
              style={[
                styles.modalIconContainer,
                { backgroundColor: '#EF444420' },
              ]}
            >
              <AlertTriangle size={40} color="#EF4444" />
            </View>

            {/* Title */}
            <Text style={[styles.modalTitle, { color: colors.text }]}>
              Reset All Scores?
            </Text>

            {/* Message */}
            <Text style={[styles.modalMessage, { color: colors.text }]}>
              This will permanently delete all your game scores and statistics.
              This action cannot be undone.
            </Text>

            {/* Buttons */}
            <View style={styles.modalButtons}>
              <TouchableOpacity
                style={[
                  styles.modalButton,
                  styles.modalCancelButton,
                  {
                    backgroundColor: colors.background,
                    borderColor: colors.border,
                  },
                ]}
                onPress={() => setShowResetModal(false)}
              >
                <Text style={[styles.modalButtonText, { color: colors.text }]}>
                  Cancel
                </Text>
              </TouchableOpacity>

              <TouchableOpacity
                style={[
                  styles.modalButton,
                  styles.modalConfirmButton,
                  { backgroundColor: '#EF4444', borderColor: '#DC2626' },
                ]}
                onPress={handleResetAllScores}
              >
                <Trash2 size={18} color="#fff" />
                <Text style={[styles.modalButtonText, { color: '#fff' }]}>
                  Reset All
                </Text>
              </TouchableOpacity>
            </View>
          </AnimatedView>
        </View>
      </Modal>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    paddingBottom: 30,
  },
  title: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 32,
    marginBottom: 20,
    textAlign: 'center',
  },
  section: {
    marginBottom: 20,
    borderRadius: 30,
    padding: 15,
    borderWidth: 3,
    width: '95%',
    alignSelf: 'center',
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  sectionTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 20,
    marginBottom: 5,
  },
  sectionDescription: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 18,
    marginBottom: 15,
  },
  rowContainer: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  rowContainerSpaceBetween: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    gap: 10,
  },
  switchContainer: {
    minWidth: 50,
    alignItems: 'flex-end',
  },
  androidSwitch: {
    transform: [{ scale: 1.2 }],
  },
  themeButtons: {
    flexDirection: 'row',
    gap: 10,
    marginTop: 15,
  },
  themeButton: {
    flex: 1,
    padding: 15,
    borderRadius: 20,
    borderWidth: 3,
    alignItems: 'center',
    gap: 10,
    ...Platform.select({
      web: {
        cursor: 'pointer',
      },
      default: {
        elevation: 4,
      },
    }),
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  themeButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
  },
  soundContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    padding: 15,
    borderRadius: 12,
    borderWidth: 3,
    ...Platform.select({
      web: {
        cursor: 'pointer',
      },
      default: {
        elevation: 4,
      },
    }),
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  soundInfo: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
  },
  soundButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
  },
  difficultyButtons: {
    flexDirection: 'row',
    gap: 10,
    marginTop: 15,
  },
  difficultyButton: {
    flex: 1,
    padding: 15,
    borderRadius: 20,
    borderWidth: 3,
    alignItems: 'center',
    ...Platform.select({
      web: {
        cursor: 'pointer',
      },
      default: {
        elevation: 4,
      },
    }),
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  difficultyButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
  },
  resetButton: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    padding: 15,
    borderRadius: 30,
    borderWidth: 3,
    gap: 0,
    width: '95%',
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  resetButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 20,
  },
  playerChoiceButtons: {
    flexDirection: 'row',
    gap: 10,
    marginTop: 15,
  },
  playerChoiceButton: {
    flex: 1,
    padding: 15,
    borderRadius: 20,
    borderWidth: 3,
    alignItems: 'center',
    ...Platform.select({
      web: {
        cursor: 'pointer',
      },
      default: {
        elevation: 4,
      },
    }),
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  playerChoiceButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
  },
  nameInputContainer: {
    width: '100%',
    marginBottom: 2,
  },
  nameInputLabel: {
    fontFamily: 'SpaceGrotesk-Medium',
    fontSize: 18,
    marginBottom: 5,
  },
  nameInput: {
    borderWidth: 2,
    borderRadius: 20,
    paddingVertical: 10,
    paddingHorizontal: 15,
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  modalOverlay: {
    flex: 1,
    backgroundColor: 'rgba(0, 0, 0, 0.6)',
    justifyContent: 'center',
    alignItems: 'center',
    padding: 20,
  },
  modalContainer: {
    width: '100%',
    maxWidth: 400,
    borderRadius: 40,
    borderWidth: 3,
    padding: 25,
    alignItems: 'center',
    shadowOffset: {
      width: 6,
      height: 6,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  modalCloseButton: {
    position: 'absolute',
    top: 15,
    right: 15,
    width: 36,
    height: 36,
    borderRadius: 18,
    justifyContent: 'center',
    alignItems: 'center',
  },
  modalIconContainer: {
    width: 80,
    height: 80,
    borderRadius: 40,
    justifyContent: 'center',
    alignItems: 'center',
    marginBottom: 15,
  },
  modalTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 24,
    marginBottom: 10,
    textAlign: 'center',
  },
  modalMessage: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 16,
    textAlign: 'center',
    marginBottom: 25,
    lineHeight: 24,
    opacity: 0.8,
  },
  modalButtons: {
    flexDirection: 'row',
    gap: 12,
    width: '100%',
  },
  modalButton: {
    flex: 1,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    padding: 15,
    borderRadius: 20,
    borderWidth: 3,
    gap: 8,
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  modalCancelButton: {},
  modalConfirmButton: {},
  modalButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
  },
});
