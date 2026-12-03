import React, { useMemo } from 'react';
import { View, Text, StyleSheet, Pressable } from 'react-native';
import { useRouter } from 'expo-router';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { LinearGradient } from 'expo-linear-gradient';
import { ArrowLeft, Search, Clock, Trophy } from 'lucide-react-native';
import Animated, {
  FadeInDown,
  FadeInUp,
  FadeInLeft,
} from 'react-native-reanimated';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import { useWordSearchStore } from '../store/wordSearchStore';

type Difficulty = 'easy' | 'medium' | 'hard';

const DIFFICULTY_CONFIG: Record<
  Difficulty,
  { label: string; description: string; color: string }
> = {
  easy: { label: 'Easy', description: '8×8 grid • 5 words', color: '#4CAF50' },
  medium: {
    label: 'Medium',
    description: '10×10 grid • 7 words',
    color: '#FF9800',
  },
  hard: {
    label: 'Hard',
    description: '12×12 grid • 9 words',
    color: '#f44336',
  },
};

const AnimatedPressable = Animated.createAnimatedComponent(Pressable);

export default function WordSearch() {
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

  const { startGame, gamesPlayed, gamesWon, bestTime, initialize } =
    useWordSearchStore();

  React.useEffect(() => {
    initialize();
  }, []);

  const handleStartGame = (difficulty: Difficulty) => {
    startGame(difficulty);
    router.push('/word-search-game');
  };

  const formatTime = (seconds: number | null): string => {
    if (seconds === null) return '--:--';
    const mins = Math.floor(seconds / 60);
    const secs = seconds % 60;
    return `${mins}:${secs.toString().padStart(2, '0')}`;
  };

  const winRate =
    gamesPlayed > 0 ? Math.round((gamesWon / gamesPlayed) * 100) : 0;

  return (
    <View style={[styles.container, { backgroundColor: colors.background }]}>
      <LinearGradient
        colors={gradientColors}
        style={[styles.gradient, { paddingTop: insets.top }]}
      >
        <View style={styles.header}>
          <AnimatedPressable
            entering={FadeInLeft.delay(200)}
            onPress={() => router.back()}
            style={[
              styles.backButton,
              { backgroundColor: colors.card, borderColor: colors.border },
            ]}
          >
            <ArrowLeft size={22} color={colors.text} />
          </AnimatedPressable>

          <Animated.Text
            entering={FadeInUp.delay(200)}
            style={[styles.title, { color: colors.text }]}
          >
            Word Search
          </Animated.Text>

          <View style={styles.placeholder} />
        </View>
      </LinearGradient>

      <View style={styles.content}>
        {/* Stats */}
        <Animated.View
          entering={FadeInDown.delay(100)}
          style={[styles.statsCard, { backgroundColor: colors.card }]}
        >
          <View style={styles.statsRow}>
            <View style={styles.statItem}>
              <Trophy size={20} color={colors.primary} />
              <Text style={[styles.statValue, { color: colors.text }]}>
                {gamesWon}
              </Text>
              <Text style={[styles.statLabel, { color: colors.border }]}>
                Won
              </Text>
            </View>
            <View
              style={[styles.statDivider, { backgroundColor: colors.border }]}
            />
            <View style={styles.statItem}>
              <Search size={20} color={colors.primary} />
              <Text style={[styles.statValue, { color: colors.text }]}>
                {winRate}%
              </Text>
              <Text style={[styles.statLabel, { color: colors.border }]}>
                Win Rate
              </Text>
            </View>
            <View
              style={[styles.statDivider, { backgroundColor: colors.border }]}
            />
            <View style={styles.statItem}>
              <Clock size={20} color={colors.primary} />
              <Text style={[styles.statValue, { color: colors.text }]}>
                {formatTime(bestTime)}
              </Text>
              <Text style={[styles.statLabel, { color: colors.border }]}>
                Best Time
              </Text>
            </View>
          </View>
        </Animated.View>

        {/* Instructions */}
        <Animated.View
          entering={FadeInDown.delay(200)}
          style={[styles.instructionsCard, { backgroundColor: colors.card }]}
        >
          <Text style={[styles.instructionsTitle, { color: colors.text }]}>
            How to Play
          </Text>
          <Text style={[styles.instructionsText, { color: colors.border }]}>
            Find all hidden words in the grid. Words can be horizontal,
            vertical, or diagonal in any direction. Tap letters in sequence to
            select a word.
          </Text>
        </Animated.View>

        {/* Difficulty Selection */}
        <Animated.View
          entering={FadeInDown.delay(300)}
          style={styles.difficultySection}
        >
          <Text style={[styles.sectionTitle, { color: colors.text }]}>
            Select Difficulty
          </Text>

          {(Object.keys(DIFFICULTY_CONFIG) as Difficulty[]).map(
            (difficulty, index) => {
              const config = DIFFICULTY_CONFIG[difficulty];
              return (
                <Pressable
                  key={difficulty}
                  onPress={() => handleStartGame(difficulty)}
                  style={[
                    styles.difficultyButton,
                    { backgroundColor: colors.card },
                  ]}
                >
                  <View
                    style={[
                      styles.difficultyIndicator,
                      { backgroundColor: config.color },
                    ]}
                  />
                  <View style={styles.difficultyInfo}>
                    <Text
                      style={[styles.difficultyLabel, { color: colors.text }]}
                    >
                      {config.label}
                    </Text>
                    <Text
                      style={[
                        styles.difficultyDescription,
                        { color: colors.border },
                      ]}
                    >
                      {config.description}
                    </Text>
                  </View>
                  <View
                    style={[styles.playIcon, { backgroundColor: config.color }]}
                  >
                    <Search size={20} color="#fff" />
                  </View>
                </Pressable>
              );
            },
          )}
        </Animated.View>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  gradient: {
    paddingBottom: 20,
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
  placeholder: {
    width: 44,
  },
  content: {
    flex: 1,
    padding: 20,
  },
  statsCard: {
    borderRadius: 24,
    padding: 16,
    marginBottom: 16,
  },
  statsRow: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-around',
  },
  statItem: {
    alignItems: 'center',
    gap: 4,
  },
  statValue: {
    fontSize: 20,
    fontWeight: '700',
  },
  statLabel: {
    fontSize: 12,
  },
  statDivider: {
    width: 1,
    height: 40,
  },
  instructionsCard: {
    borderRadius: 24,
    padding: 16,
    marginBottom: 20,
  },
  instructionsTitle: {
    fontSize: 16,
    fontWeight: '600',
    marginBottom: 8,
  },
  instructionsText: {
    fontSize: 14,
    lineHeight: 20,
  },
  difficultySection: {
    gap: 12,
  },
  sectionTitle: {
    fontSize: 18,
    fontWeight: '600',
    marginBottom: 4,
  },
  difficultyButton: {
    flexDirection: 'row',
    alignItems: 'center',
    borderRadius: 50,
    padding: 16,
    gap: 12,
  },
  difficultyIndicator: {
    width: 8,
    height: 40,
    borderRadius: 4,
  },
  difficultyInfo: {
    flex: 1,
  },
  difficultyLabel: {
    fontSize: 18,
    fontWeight: '600',
  },
  difficultyDescription: {
    fontSize: 14,
    marginTop: 2,
  },
  playIcon: {
    width: 40,
    height: 40,
    borderRadius: 20,
    justifyContent: 'center',
    alignItems: 'center',
  },
});
