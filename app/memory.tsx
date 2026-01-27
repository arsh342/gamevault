import React, { useState, useMemo } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  TextInput,
  ScrollView,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useMemoryStore, GameMode, Difficulty } from '../store/memoryStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInLeft,
  FadeInRight,
} from 'react-native-reanimated';
import {
  ArrowLeft,
  Cpu,
  Users,
  ChevronRight,
  Zap,
  BarChart2,
  Award,
  User,
} from 'lucide-react-native';
import { LinearGradient } from 'expo-linear-gradient';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

const DIFFICULTIES: {
  difficulty: Difficulty;
  label: string;
  icon: any;
  grid: string;
  gradient: [string, string];
}[] = [
  {
    difficulty: 'easy',
    label: 'Easy',
    icon: Zap,
    grid: '4x4',
    gradient: ['#22C55E', '#16A34A'],
  },
  {
    difficulty: 'medium',
    label: 'Medium',
    icon: BarChart2,
    grid: '4x5',
    gradient: ['#F59E0B', '#D97706'],
  },
  {
    difficulty: 'hard',
    label: 'Hard',
    icon: Award,
    grid: '4x6',
    gradient: ['#EF4444', '#DC2626'],
  },
];

export default function MemorySetup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const {
    setMode,
    setDifficulty: storeSetDifficulty,
    setPlayerName,
    resetGame,
    initialize,
  } = useMemoryStore();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();

  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const [gameMode, setGameModeState] = useState<GameMode>('single');
  const [difficulty, setDifficultyState] = useState<Difficulty>('easy');
  const [player1Name, setPlayer1Name] = useState('');
  const [player2Name, setPlayer2Name] = useState('');

  const handleStartGame = async () => {
    await initialize();
    setMode(gameMode);
    storeSetDifficulty(difficulty);
    setPlayerName('player1', player1Name || 'Player 1');
    if (gameMode === 'multiplayer') {
      setPlayerName('player2', player2Name || 'Player 2');
    }
    resetGame();
    router.push('/memory-game');
  };

  return (
    <View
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
            styles.backButton,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <ArrowLeft size={22} color={colors.text} />
        </AnimatedTouchableOpacity>

        <Animated.Text
          entering={FadeInUp.delay(200)}
          style={[styles.title, { color: colors.text }]}
        >
          Memory Match
        </Animated.Text>

        <View style={{ width: 44 }} />
      </View>

      <ScrollView
        contentContainerStyle={styles.content}
        showsVerticalScrollIndicator={false}
      >
        <Animated.Text
          entering={FadeInUp.delay(300)}
          style={[styles.sectionTitle, { color: colors.text }]}
        >
          Select Mode
        </Animated.Text>

        <View style={styles.modeRow}>
          <AnimatedTouchableOpacity
            entering={FadeInUp.delay(400)}
            onPress={() => setGameModeState('single')}
            style={[
              styles.modeCard,
              gameMode === 'single' && styles.modeCardActive,
            ]}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={
                gameMode === 'single'
                  ? ['#8B5CF6', '#7C3AED']
                  : [colors.card, colors.card]
              }
              style={styles.modeGradient}
            >
              <User
                size={32}
                color={gameMode === 'single' ? '#fff' : colors.text}
              />
              <Text
                style={[
                  styles.modeName,
                  { color: gameMode === 'single' ? '#fff' : colors.text },
                ]}
              >
                Solo
              </Text>
              <Text
                style={[
                  styles.modeDesc,
                  {
                    color: gameMode === 'single' ? '#fff' : colors.text + '80',
                  },
                ]}
              >
                Beat the clock!
              </Text>
            </LinearGradient>
          </AnimatedTouchableOpacity>

          <AnimatedTouchableOpacity
            entering={FadeInUp.delay(500)}
            onPress={() => setGameModeState('multiplayer')}
            style={[
              styles.modeCard,
              gameMode === 'multiplayer' && styles.modeCardActive,
            ]}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={
                gameMode === 'multiplayer'
                  ? ['#EC4899', '#DB2777']
                  : [colors.card, colors.card]
              }
              style={styles.modeGradient}
            >
              <Users
                size={32}
                color={gameMode === 'multiplayer' ? '#fff' : colors.text}
              />
              <Text
                style={[
                  styles.modeName,
                  { color: gameMode === 'multiplayer' ? '#fff' : colors.text },
                ]}
              >
                Versus
              </Text>
              <Text
                style={[
                  styles.modeDesc,
                  {
                    color:
                      gameMode === 'multiplayer' ? '#fff' : colors.text + '80',
                  },
                ]}
              >
                2 Players
              </Text>
            </LinearGradient>
          </AnimatedTouchableOpacity>
        </View>

        <Animated.Text
          entering={FadeInUp.delay(600)}
          style={[styles.sectionTitle, { color: colors.text, marginTop: 24 }]}
        >
          Difficulty
        </Animated.Text>

        <View style={styles.difficultyRow}>
          {DIFFICULTIES.map((diff, index) => {
            const Icon = diff.icon;
            const isSelected = difficulty === diff.difficulty;
            return (
              <AnimatedTouchableOpacity
                key={diff.difficulty}
                entering={FadeInUp.delay(700 + index * 100)}
                onPress={() => setDifficultyState(diff.difficulty)}
                style={[
                  styles.difficultyCard,
                  isSelected && styles.difficultyCardActive,
                ]}
                activeOpacity={0.8}
              >
                <LinearGradient
                  colors={
                    isSelected ? diff.gradient : [colors.card, colors.card]
                  }
                  style={styles.difficultyGradient}
                >
                  <Text
                    style={[
                      styles.difficultyName,
                      { color: isSelected ? '#fff' : colors.text },
                    ]}
                  >
                    {diff.label}
                  </Text>
                  <Text
                    style={[
                      styles.difficultyGrid,
                      { color: isSelected ? '#fff' : colors.text + '80' },
                    ]}
                  >
                    {diff.grid}
                  </Text>
                </LinearGradient>
              </AnimatedTouchableOpacity>
            );
          })}
        </View>

        <Animated.Text
          entering={FadeInUp.delay(1000)}
          style={[styles.sectionTitle, { color: colors.text, marginTop: 24 }]}
        >
          Player Names
        </Animated.Text>

        <Animated.View
          entering={FadeInUp.delay(1100)}
          style={[
            styles.inputRow,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <View style={[styles.colorDot, { backgroundColor: '#8B5CF6' }]} />
          <TextInput
            style={[styles.input, { color: colors.text }]}
            placeholder="Player 1"
            placeholderTextColor={colors.text + '80'}
            value={player1Name}
            onChangeText={setPlayer1Name}
          />
        </Animated.View>

        {gameMode === 'multiplayer' && (
          <Animated.View
            entering={FadeIn}
            style={[
              styles.inputRow,
              { backgroundColor: colors.card, borderColor: colors.border },
            ]}
          >
            <View style={[styles.colorDot, { backgroundColor: '#EC4899' }]} />
            <TextInput
              style={[styles.input, { color: colors.text }]}
              placeholder="Player 2"
              placeholderTextColor={colors.text + '80'}
              value={player2Name}
              onChangeText={setPlayer2Name}
            />
          </Animated.View>
        )}

        <AnimatedTouchableOpacity
          entering={FadeInUp.delay(1200)}
          onPress={handleStartGame}
          style={styles.startButton}
          activeOpacity={0.8}
        >
          <LinearGradient
            colors={['#6366F1', '#4F46E5']}
            start={{ x: 0, y: 0 }}
            end={{ x: 1, y: 0 }}
            style={styles.startGradient}
          >
            <Text style={styles.startText}>Start Game</Text>
          </LinearGradient>
        </AnimatedTouchableOpacity>
      </ScrollView>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    paddingHorizontal: 16,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 16,
  },
  backButton: {
    padding: 10,
    borderRadius: 9999,
    borderWidth: 2,
  },
  title: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
    textAlign: 'center',
    flex: 1,
  },
  content: {
    paddingBottom: 32,
  },
  sectionTitle: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 12,
    marginTop: 8,
  },
  modeRow: {
    flexDirection: 'row',
    gap: 12,
  },
  modeCard: {
    flex: 1,
    borderRadius: 24,
    overflow: 'hidden',
  },
  modeCardActive: {
    transform: [{ scale: 1.02 }],
  },
  modeGradient: {
    paddingVertical: 20,
    alignItems: 'center',
    gap: 4,
  },
  modeName: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
    textAlign: 'center',
  },
  modeDesc: {
    fontSize: 12,
    fontFamily: 'SpaceGrotesk-Regular',
    textAlign: 'center',
  },
  difficultyRow: {
    flexDirection: 'row',
    gap: 8,
  },
  difficultyCard: {
    flex: 1,
    borderRadius: 24,
    overflow: 'hidden',
  },
  difficultyCardActive: {
    transform: [{ scale: 1.02 }],
  },
  difficultyGradient: {
    paddingVertical: 16,
    alignItems: 'center',
    gap: 4,
  },
  difficultyName: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  difficultyGrid: {
    fontSize: 12,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  inputRow: {
    flexDirection: 'row',
    alignItems: 'center',
    paddingHorizontal: 16,
    paddingVertical: 12,
    borderRadius: 9999,
    borderWidth: 2,
    marginBottom: 12,
  },
  colorDot: {
    width: 24,
    height: 24,
    borderRadius: 12,
    marginRight: 12,
  },
  input: {
    flex: 1,
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  startButton: {
    marginTop: 24,
    borderRadius: 9999,
    overflow: 'hidden',
  },
  startGradient: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    paddingVertical: 16,
    gap: 8,
  },
  startText: {
    color: '#fff',
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
  },
});
