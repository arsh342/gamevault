import React, { useState, useMemo, useEffect } from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  ScrollView,
  TextInput,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInDown,
  FadeInLeft,
} from 'react-native-reanimated';
import { LinearGradient } from 'expo-linear-gradient';
import {
  ArrowLeft,
  Cpu,
  Users,
  ChevronRight,
  Grid3x3,
  Minus,
  Plus,
} from 'lucide-react-native';
import { useDotsBoxesStore, Difficulty } from '../store/dotsBoxesStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';
const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);
type GameMode = 'ai' | 'multiplayer' | null;
export default function DotsBoxesSetup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );
  const {
    setMode,
    setGridSize: storeSetGridSize,
    setDifficulty: storeSetDifficulty,
    setPlayerName,
    startGame,
    resetGame,
    initialize,
  } = useDotsBoxesStore();
  const [gameMode, setGameMode] = useState<GameMode>(null);
  const [gridSize, setGridSize] = useState<number>(4);
  const [difficulty, setDifficulty] = useState<Difficulty>('medium');
  const [playerNames, setPlayerNames] = useState({ player1: '', player2: '' });
  const [step, setStep] = useState(1);
  useEffect(() => {
    initialize();
  }, []);
  const handleModeSelect = (mode: GameMode) => {
    setGameMode(mode);
    setStep(2);
  };
  const handleBack = () => {
    if (step > 1) {
      setStep(1);
      setGameMode(null);
    } else {
      router.back();
    }
  };
  const handleStartGame = () => {
    const p1Name = playerNames.player1.trim() || 'Player 1';
    const p2Name =
      gameMode === 'ai' ? 'AI' : playerNames.player2.trim() || 'Player 2';
    setMode(gameMode === 'ai' ? 'ai' : 'local');
    storeSetGridSize(gridSize);
    storeSetDifficulty(difficulty);
    setPlayerName('blue', p1Name);
    setPlayerName('red', p2Name);
    startGame();
    router.push('/dots-boxes-game');
  };
  const adjustGridSize = (delta: number) => {
    const newSize = gridSize + delta;
    if (newSize >= 3 && newSize <= 6) {
      setGridSize(newSize);
    }
  };
  return (
    <View style={[styles.container, { backgroundColor: colors.background }]}>
      <ScrollView
        style={styles.scrollView}
        contentContainerStyle={[
          styles.scrollContent,
          { paddingTop: insets.top + 10, paddingBottom: insets.bottom + 20 },
        ]}
        showsVerticalScrollIndicator={false}
      >
        {/* Header */}
        <View style={styles.header}>
          <AnimatedTouchableOpacity
            entering={FadeInLeft.delay(200)}
            style={[
              styles.backButton,
              { backgroundColor: colors.card, borderColor: colors.border },
            ]}
            onPress={handleBack}
          >
            <ArrowLeft size={22} color={colors.text} />
          </AnimatedTouchableOpacity>

          <Animated.Text
            entering={FadeInUp.delay(200)}
            style={[styles.title, { color: colors.text }]}
          >
            Dots & Boxes
          </Animated.Text>

          <View style={{ width: 44 }} />
        </View>
        {step === 1 ? (
          /* Step 1: Mode Selection */ <Animated.View
            entering={FadeInUp.duration(400).delay(100)}
            style={styles.content}
          >
            <Text style={[styles.sectionTitle, { color: colors.text + '80' }]}>
              Select Game Mode
            </Text>
            {/* AI Mode */}
            <AnimatedTouchableOpacity
              entering={FadeInUp.duration(400).delay(200)}
              style={styles.modeCard}
              onPress={() => handleModeSelect('ai')}
              activeOpacity={0.8}
            >
              <LinearGradient
                colors={['#3B82F6', '#1D4ED8']}
                start={{ x: 0, y: 0 }}
                end={{ x: 1, y: 1 }}
                style={styles.modeGradient}
              >
                <View style={styles.modeIconContainer}>
                  <Cpu size={32} color="#fff" />
                </View>
                <View style={styles.modeTextContainer}>
                  <Text style={styles.modeTitle}>Play vs AI</Text>
                  <Text style={styles.modeSubtitle}>
                    Challenge the computer
                  </Text>
                </View>
                <ChevronRight size={24} color="#fff" />
              </LinearGradient>
            </AnimatedTouchableOpacity>
            {/* Multiplayer Mode */}
            <AnimatedTouchableOpacity
              entering={FadeInUp.duration(400).delay(300)}
              style={styles.modeCard}
              onPress={() => handleModeSelect('multiplayer')}
              activeOpacity={0.8}
            >
              <LinearGradient
                colors={['#8B5CF6', '#6D28D9']}
                start={{ x: 0, y: 0 }}
                end={{ x: 1, y: 1 }}
                style={styles.modeGradient}
              >
                <View style={styles.modeIconContainer}>
                  <Users size={32} color="#fff" />
                </View>
                <View style={styles.modeTextContainer}>
                  <Text style={styles.modeTitle}>2 Players</Text>
                  <Text style={styles.modeSubtitle}>Play with a friend</Text>
                </View>
                <ChevronRight size={24} color="#fff" />
              </LinearGradient>
            </AnimatedTouchableOpacity>
          </Animated.View>
        ) : (
          /* Step 2: Game Options */ <Animated.View
            entering={FadeInUp.duration(400)}
            style={styles.content}
          >
            {/* Grid Size */}
            <View
              style={[
                styles.optionCard,
                { backgroundColor: colors.card, borderColor: colors.border },
              ]}
            >
              <Text style={[styles.optionLabel, { color: colors.text }]}>
                Grid Size
              </Text>
              <View style={styles.gridSizeSelector}>
                <TouchableOpacity
                  style={[
                    styles.gridSizeButton,
                    { backgroundColor: colors.border },
                  ]}
                  onPress={() => adjustGridSize(-1)}
                  disabled={gridSize <= 3}
                >
                  <Minus
                    size={20}
                    color={gridSize <= 3 ? colors.border : colors.text}
                  />
                </TouchableOpacity>
                <Text style={[styles.gridSizeText, { color: colors.text }]}>
                  {gridSize} × {gridSize}
                </Text>
                <TouchableOpacity
                  style={[
                    styles.gridSizeButton,
                    { backgroundColor: colors.border },
                  ]}
                  onPress={() => adjustGridSize(1)}
                  disabled={gridSize >= 6}
                >
                  <Plus
                    size={20}
                    color={gridSize >= 6 ? colors.border : colors.text}
                  />
                </TouchableOpacity>
              </View>
            </View>
            {/* Player Names */}
            <View
              style={[
                styles.optionCard,
                { backgroundColor: colors.card, borderColor: colors.border },
              ]}
            >
              <Text style={[styles.optionLabel, { color: colors.text }]}>
                Player 1
              </Text>
              <View style={styles.inputContainer}>
                <View
                  style={[
                    styles.colorIndicator,
                    { backgroundColor: '#3B82F6' },
                  ]}
                />
                <TextInput
                  style={[
                    styles.textInput,
                    {
                      color: colors.text,
                      backgroundColor: colors.background,
                      borderColor: colors.border,
                    },
                  ]}
                  placeholder="Enter name"
                  placeholderTextColor={colors.text + '60'}
                  value={playerNames.player1}
                  onChangeText={(text) =>
                    setPlayerNames({ ...playerNames, player1: text })
                  }
                />
              </View>
            </View>
            {gameMode === 'multiplayer' && (
              <Animated.View entering={FadeInUp.duration(300)}>
                <View
                  style={[
                    styles.optionCard,
                    {
                      backgroundColor: colors.card,
                      borderColor: colors.border,
                    },
                  ]}
                >
                  <Text style={[styles.optionLabel, { color: colors.text }]}>
                    Player 2
                  </Text>
                  <View style={styles.inputContainer}>
                    <View
                      style={[
                        styles.colorIndicator,
                        { backgroundColor: '#EF4444' },
                      ]}
                    />
                    <TextInput
                      style={[
                        styles.textInput,
                        {
                          color: colors.text,
                          backgroundColor: colors.secondary,
                          borderColor: colors.border,
                        },
                      ]}
                      placeholder="Enter name"
                      placeholderTextColor={colors.text + '60'}
                      value={playerNames.player2}
                      onChangeText={(text) =>
                        setPlayerNames({ ...playerNames, player2: text })
                      }
                    />
                  </View>
                </View>
              </Animated.View>
            )}
            {/* Difficulty Selection (AI only) */}
            {gameMode === 'ai' && (
              <Animated.View
                entering={FadeInUp.duration(300)}
                style={[
                  styles.optionCard,
                  { backgroundColor: colors.card, borderColor: colors.border },
                ]}
              >
                <Text style={[styles.optionLabel, { color: colors.text }]}>
                  Difficulty
                </Text>
                <View style={styles.difficultyContainer}>
                  {(['easy', 'medium', 'hard'] as Difficulty[]).map((level) => (
                    <TouchableOpacity
                      key={level}
                      style={[
                        styles.difficultyButton,
                        { backgroundColor: colors.border },
                        difficulty === level && styles.difficultySelected,
                      ]}
                      onPress={() => setDifficulty(level)}
                    >
                      <Text
                        style={[
                          styles.difficultyText,
                          {
                            color:
                              difficulty === level
                                ? '#fff'
                                : colors.text + '80',
                          },
                        ]}
                      >
                        {level.charAt(0).toUpperCase() + level.slice(1)}
                      </Text>
                    </TouchableOpacity>
                  ))}
                </View>
              </Animated.View>
            )}
            {/* Start Button */}
            <AnimatedTouchableOpacity
              entering={FadeInUp.duration(400).delay(200)}
              style={styles.startButton}
              onPress={handleStartGame}
              activeOpacity={0.8}
            >
              <LinearGradient
                colors={['#5364f9ff', '#5364f9ff']}
                start={{ x: 0, y: 0 }}
                end={{ x: 1, y: 1 }}
                style={styles.startGradient}
              >
                <Text style={styles.startText}>Start Game</Text>
              </LinearGradient>
            </AnimatedTouchableOpacity>
          </Animated.View>
        )}
      </ScrollView>
    </View>
  );
}
const styles = StyleSheet.create({
  container: { flex: 1 },
  scrollView: { flex: 1 },
  scrollContent: { paddingHorizontal: 20 },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 30,
  },
  backButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    borderWidth: 2,
    justifyContent: 'center',
    alignItems: 'center',
  },
  title: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
    textAlign: 'center',
    flex: 1,
  },
  content: { gap: 16 },
  sectionTitle: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Medium',
    marginBottom: 8,
  },
  modeCard: { borderRadius: 24, overflow: 'hidden' },
  modeGradient: { flexDirection: 'row', alignItems: 'center', padding: 20 },
  modeIconContainer: {
    width: 56,
    height: 56,
    borderRadius: 28,
    backgroundColor: 'rgba(255,255,255,0.2)',
    justifyContent: 'center',
    alignItems: 'center',
  },
  modeTextContainer: { flex: 1, marginLeft: 16 },
  modeTitle: { fontSize: 20, fontFamily: 'SpaceGrotesk-Bold', color: '#fff' },
  modeSubtitle: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Regular',
    color: 'rgba(255,255,255,0.8)',
    marginTop: 2,
  },
  optionCard: { borderRadius: 24, padding: 16, borderWidth: 2 },
  optionLabel: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Medium',
    marginBottom: 12,
  },
  gridSizeSelector: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 20,
  },
  gridSizeButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  gridSizeText: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
    minWidth: 80,
    textAlign: 'center',
    lineHeight: 44,
  },
  inputContainer: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  colorIndicator: { width: 24, height: 24, borderRadius: 12 },
  textInput: {
    flex: 1,
    height: 48,
    borderRadius: 24,
    paddingHorizontal: 16,
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Regular',
    borderWidth: 1,
  },
  difficultyContainer: { flexDirection: 'row', gap: 12 },
  difficultyButton: {
    flex: 1,
    height: 44,
    borderRadius: 24,
    justifyContent: 'center',
    alignItems: 'center',
  },
  difficultySelected: { backgroundColor: '#3B82F6' },
  difficultyText: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Medium',
  },
  startButton: {
    marginTop: 8,
    borderRadius: 32,
    overflow: 'hidden',
  },
  startGradient: {
    paddingVertical: 18,
    alignItems: 'center',
  },
  startText: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
  },
});
