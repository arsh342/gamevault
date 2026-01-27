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
import { useWordleStore } from '../store/wordleStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInDown,
  FadeInLeft,
} from 'react-native-reanimated';
import { ArrowLeft, Type, Trophy, Flame, BarChart3 } from 'lucide-react-native';
import { LinearGradient } from 'expo-linear-gradient';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import * as Haptics from 'expo-haptics';

const { width: SCREEN_WIDTH } = Dimensions.get('window');

export default function Wordle() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const { stats, initialize } = useWordleStore();

  useEffect(() => {
    initialize();
  }, []);

  const handleStart = () => {
    Haptics.impactAsync(Haptics.ImpactFeedbackStyle.Medium);
    router.push('/wordle-game' as any);
  };

  const winRate =
    stats.played > 0 ? Math.round((stats.won / stats.played) * 100) : 0;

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
          Wordle
        </Animated.Text>

        <View style={{ width: 44 }} />
      </View>

      {/* Stats */}
      <Animated.View
        entering={FadeInUp.delay(500)}
        style={styles.statsContainer}
      >
        <View style={[styles.statCard, { backgroundColor: colors.card }]}>
          <BarChart3 size={24} color="#22C55E" />
          <Text style={[styles.statValue, { color: colors.text }]}>
            {stats.played}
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
          <Flame size={24} color="#EF4444" />
          <Text style={[styles.statValue, { color: colors.text }]}>
            {stats.currentStreak}
          </Text>
          <Text style={[styles.statLabel, { color: colors.border }]}>
            Streak
          </Text>
        </View>
      </Animated.View>

      {/* Guess Distribution */}
      {/* {stats.played > 0 && (
        <Animated.View
          entering={FadeInUp.delay(600)}
          style={[
            styles.distributionContainer,
            { backgroundColor: colors.card },
          ]}
        >
          <Text style={[styles.distributionTitle, { color: colors.text }]}>
            Guess Distribution
          </Text>
          {stats.guessDistribution.map((count, index) => {
            const maxCount = Math.max(...stats.guessDistribution, 1);
            const width = (count / maxCount) * 100;
            return (
              <View key={index} style={styles.distributionRow}>
                <Text
                  style={[styles.distributionLabel, { color: colors.text }]}
                >
                  {index + 1}
                </Text>
                <View style={styles.distributionBarContainer}>
                  <LinearGradient
                    colors={
                      count > 0
                        ? ['#22C55E', '#16A34A']
                        : [colors.border, colors.border]
                    }
                    start={{ x: 0, y: 0 }}
                    end={{ x: 1, y: 0 }}
                    style={[
                      styles.distributionBar,
                      { width: `${Math.max(width, 8)}%` },
                    ]}
                  >
                    <Text style={styles.distributionCount}>{count}</Text>
                  </LinearGradient>
                </View>
              </View>
            );
          })}
        </Animated.View>
      )} */}

      {/* How to Play */}
      <Animated.View
        entering={FadeInUp.delay(700)}
        style={[styles.rulesContainer, { backgroundColor: colors.card }]}
      >
        <Text style={[styles.rulesTitle, { color: colors.text }]}>
          How to Play
        </Text>
        <View style={styles.ruleRow}>
          <View style={[styles.exampleTile, { backgroundColor: '#22C55E' }]}>
            <Text style={styles.exampleLetter}>A</Text>
          </View>
          <Text style={[styles.ruleText, { color: colors.border }]}>
            Correct letter & position
          </Text>
        </View>
        <View style={styles.ruleRow}>
          <View style={[styles.exampleTile, { backgroundColor: '#EAB308' }]}>
            <Text style={styles.exampleLetter}>B</Text>
          </View>
          <Text style={[styles.ruleText, { color: colors.border }]}>
            Correct letter, wrong position
          </Text>
        </View>
        <View style={styles.ruleRow}>
          <View style={[styles.exampleTile, { backgroundColor: '#6B7280' }]}>
            <Text style={styles.exampleLetter}>C</Text>
          </View>
          <Text style={[styles.ruleText, { color: colors.border }]}>
            Letter not in word
          </Text>
        </View>
      </Animated.View>

      {/* Start Button */}
      <Animated.View
        entering={FadeInDown.delay(800)}
        style={styles.buttonContainer}
      >
        <TouchableOpacity onPress={handleStart} activeOpacity={0.9}>
          <LinearGradient
            colors={['#22C55E', '#16A34A']}
            start={{ x: 0, y: 0 }}
            end={{ x: 1, y: 0 }}
            style={styles.startButton}
          >
            <Text style={styles.startButtonText}>Play Game</Text>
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
    fontSize: 24,
  },
  statLabel: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 12,
  },
  distributionContainer: {
    width: SCREEN_WIDTH - 40,
    padding: 16,
    borderRadius: 24,
    marginBottom: 16,
  },
  distributionTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
    marginBottom: 12,
  },
  distributionRow: {
    flexDirection: 'row',
    alignItems: 'center',
    marginBottom: 6,
  },
  distributionLabel: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 14,
    width: 20,
  },
  distributionBarContainer: {
    flex: 1,
    marginLeft: 8,
  },
  distributionBar: {
    height: 24,
    borderRadius: 8,
    justifyContent: 'center',
    alignItems: 'flex-end',
    paddingRight: 8,
    minWidth: 30,
  },
  distributionCount: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 12,
    color: '#fff',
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
    marginBottom: 12,
  },
  ruleRow: {
    flexDirection: 'row',
    alignItems: 'center',
    marginBottom: 8,
  },
  exampleTile: {
    width: 32,
    height: 32,
    borderRadius: 6,
    justifyContent: 'center',
    alignItems: 'center',
    marginRight: 12,
  },
  exampleLetter: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
    color: '#fff',
  },
  ruleText: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 14,
    flex: 1,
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
