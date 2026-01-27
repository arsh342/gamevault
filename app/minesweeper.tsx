import React, { useEffect, useMemo } from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  Dimensions,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import { useMinesweeperStore, Difficulty } from '../store/minesweeperStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInDown,
  FadeInLeft,
} from 'react-native-reanimated';
import { ArrowLeft, Bomb, Trophy, Clock, Target } from 'lucide-react-native';
import { LinearGradient } from 'expo-linear-gradient';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';

const { width: SCREEN_WIDTH } = Dimensions.get('window');

const DIFFICULTY_INFO: Record<
  Difficulty,
  { label: string; grid: string; mines: number; color: string }
> = {
  easy: { label: 'Easy', grid: '8×8', mines: 10, color: '#22C55E' },
  medium: { label: 'Medium', grid: '12×10', mines: 25, color: '#EAB308' },
  hard: { label: 'Hard', grid: '16×12', mines: 50, color: '#EF4444' },
};

export default function Minesweeper() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const { difficulty, setDifficulty, stats, initialize } =
    useMinesweeperStore();

  useEffect(() => {
    initialize();
  }, []);

  const handleStart = () => {
    Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
    router.push('/minesweeper-game' as any);
  };

  const formatTime = (seconds: number | null): string => {
    if (seconds === null) return '--:--';
    const mins = Math.floor(seconds / 60);
    const secs = seconds % 60;
    return `${mins}:${secs.toString().padStart(2, '0')}`;
  };

  const currentStats = stats[difficulty];
  const winRate =
    currentStats.played > 0
      ? Math.round((currentStats.won / currentStats.played) * 100)
      : 0;

  const AnimatedTouchableOpacity =
    Animated.createAnimatedComponent(TouchableOpacity);

  return (
    <View style={[styles.container, { backgroundColor: colors.background }]}>
      {/* Header */}
      <View style={[styles.header, { paddingTop: insets.top + 10 }]}>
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
          Minesweeper
        </Animated.Text>

        <View style={{ width: 44 }} />
      </View>

      {/* Difficulty Selection */}
      <Animated.View
        entering={FadeInUp.delay(500)}
        style={styles.difficultyContainer}
      >
        <Text style={[styles.sectionTitle, { color: colors.text }]}>
          Difficulty
        </Text>
        <View style={styles.difficultyButtons}>
          {(Object.keys(DIFFICULTY_INFO) as Difficulty[]).map((diff) => {
            const info = DIFFICULTY_INFO[diff];
            const isSelected = difficulty === diff;
            return (
              <TouchableOpacity
                key={diff}
                onPress={() => {
                  Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Light);
                  setDifficulty(diff);
                }}
                style={[
                  styles.difficultyButton,
                  {
                    backgroundColor: isSelected ? info.color : colors.card,
                    borderColor: isSelected ? info.color : colors.border,
                  },
                ]}
              >
                <Text
                  style={[
                    styles.difficultyLabel,
                    { color: isSelected ? '#fff' : colors.text },
                  ]}
                >
                  {info.label}
                </Text>
                <View style={styles.difficultyInfoRow}>
                  <Text
                    style={[
                      styles.difficultyInfo,
                      {
                        color: isSelected
                          ? 'rgba(255,255,255,0.8)'
                          : colors.border,
                      },
                    ]}
                  >
                    {info.grid} • {info.mines}
                  </Text>
                  <Bomb
                    size={12}
                    color={isSelected ? 'rgba(255,255,255,0.8)' : colors.border}
                  />
                </View>
              </TouchableOpacity>
            );
          })}
        </View>
      </Animated.View>

      {/* Stats */}
      <Animated.View
        entering={FadeInUp.delay(600)}
        style={styles.statsContainer}
      >
        <View style={[styles.statCard, { backgroundColor: colors.card }]}>
          <Target size={24} color="#3B82F6" />
          <Text style={[styles.statValue, { color: colors.text }]}>
            {currentStats.played}
          </Text>
          <Text style={[styles.statLabel, { color: colors.border }]}>
            Played
          </Text>
        </View>

        <View style={[styles.statCard, { backgroundColor: colors.card }]}>
          <Trophy size={24} color="#EAB308" />
          <Text style={[styles.statValue, { color: colors.text }]}>
            {winRate}%
          </Text>
          <Text style={[styles.statLabel, { color: colors.border }]}>
            Win Rate
          </Text>
        </View>

        <View style={[styles.statCard, { backgroundColor: colors.card }]}>
          <Clock size={24} color="#22C55E" />
          <Text style={[styles.statValue, { color: colors.text }]}>
            {formatTime(currentStats.bestTime)}
          </Text>
          <Text style={[styles.statLabel, { color: colors.border }]}>
            Best Time
          </Text>
        </View>
      </Animated.View>

      {/* How to Play */}
      <Animated.View
        entering={FadeInUp.delay(700)}
        style={[styles.rulesContainer, { backgroundColor: colors.card }]}
      >
        <Text style={[styles.rulesTitle, { color: colors.text }]}>
          How to Play
        </Text>
        <Text style={[styles.ruleText, { color: colors.border }]}>
          • Tap to reveal cells{'\n'}• Numbers show adjacent mines{'\n'}• Long
          press or use flag mode to mark mines{'\n'}• Reveal all non-mine cells
          to win
        </Text>
      </Animated.View>

      {/* Start Button */}
      <Animated.View
        entering={FadeInDown.delay(800)}
        style={styles.buttonContainer}
      >
        <TouchableOpacity onPress={handleStart} activeOpacity={0.9}>
          <LinearGradient
            colors={['#6B7280', '#4B5563']}
            start={{ x: 0, y: 0 }}
            end={{ x: 1, y: 0 }}
            style={styles.startButton}
          >
            <Text style={styles.startButtonText}>Start Game</Text>
          </LinearGradient>
        </TouchableOpacity>
      </Animated.View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    alignItems: 'center',
  },
  header: {
    width: '100%',
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 20,
    marginBottom: 20,
  },
  backButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    borderWidth: 2,
    justifyContent: 'center',
    alignItems: 'center',
  },
  iconContainer: {
    marginBottom: 16,
  },
  iconGradient: {
    width: 120,
    height: 120,
    borderRadius: 32,
    justifyContent: 'center',
    alignItems: 'center',
  },
  title: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 24,
    textAlign: 'center',
    flex: 1,
  },
  subtitle: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 16,
    marginBottom: 24,
    textAlign: 'center',
  },
  sectionTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
    marginBottom: 12,
  },
  difficultyContainer: {
    width: SCREEN_WIDTH - 40,
    marginBottom: 20,
  },
  difficultyButtons: {
    flexDirection: 'row',
    gap: 10,
  },
  difficultyButton: {
    flex: 1,
    padding: 16,
    borderRadius: 24,
    borderWidth: 2,
    alignItems: 'center',
  },
  difficultyLabel: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
    marginBottom: 4,
  },
  difficultyInfo: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 12,
  },
  difficultyInfoRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 4,
  },
  statsContainer: {
    flexDirection: 'row',
    gap: 12,
    marginBottom: 20,
    paddingHorizontal: 20,
  },
  statCard: {
    flex: 1,
    alignItems: 'center',
    padding: 16,
    borderRadius: 24,
    gap: 8,
  },
  statValue: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 20,
  },
  statLabel: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 12,
  },
  rulesContainer: {
    width: SCREEN_WIDTH - 40,
    padding: 16,
    borderRadius: 24,
    marginBottom: 20,
  },
  rulesTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
    marginBottom: 8,
  },
  ruleText: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 14,
    lineHeight: 22,
  },
  buttonContainer: {
    position: 'absolute',
    bottom: 40,
    width: '100%',
    paddingHorizontal: 20,
  },
  startButton: {
    height: 56,
    borderRadius: 9999,
    justifyContent: 'center',
    alignItems: 'center',
  },
  startButtonText: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
    color: '#fff',
  },
});
