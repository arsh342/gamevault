import React, { useState, useMemo, useEffect } from 'react';
import {
  View,
  Text,
  StyleSheet,
  TouchableOpacity,
  ScrollView,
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
  Grid3x3,
  ChevronRight,
  Zap,
  BarChart2,
  Award,
  Flame,
} from 'lucide-react-native';
import { useSudokuStore, Difficulty } from '../store/sudokuStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

const DIFFICULTIES: {
  value: Difficulty;
  label: string;
  icon: any;
  description: string;
  gradient: [string, string];
}[] = [
  {
    value: 'easy',
    label: 'Easy',
    icon: Zap,
    description: '35 empty cells',
    gradient: ['#22C55E', '#16A34A'],
  },
  {
    value: 'medium',
    label: 'Medium',
    icon: BarChart2,
    description: '45 empty cells',
    gradient: ['#F59E0B', '#D97706'],
  },
  {
    value: 'hard',
    label: 'Hard',
    icon: Award,
    description: '52 empty cells',
    gradient: ['#EF4444', '#DC2626'],
  },
  {
    value: 'expert',
    label: 'Expert',
    icon: Flame,
    description: '58 empty cells',
    gradient: ['#8B5CF6', '#7C3AED'],
  },
];

export default function SudokuSetup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const { setDifficulty, startGame, initialize, scores } = useSudokuStore();
  const [selectedDifficulty, setSelectedDifficulty] =
    useState<Difficulty>('easy');

  useEffect(() => {
    initialize();
  }, []);

  const handleStartGame = () => {
    setDifficulty(selectedDifficulty);
    startGame();
    router.push('/sudoku-game' as any);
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
            onPress={() => router.back()}
          >
            <ArrowLeft size={22} color={colors.text} />
          </AnimatedTouchableOpacity>

          <Animated.Text
            entering={FadeInUp.delay(200)}
            style={[styles.title, { color: colors.text }]}
          >
            Sudoku
          </Animated.Text>

          <View style={{ width: 44 }} />
        </View>

        {/* Difficulty Selection */}
        <Animated.View
          entering={FadeInUp.duration(400).delay(100)}
          style={styles.content}
        >
          <Text style={[styles.sectionTitle, { color: colors.text + '80' }]}>
            Select Difficulty
          </Text>

          {DIFFICULTIES.map((diff, index) => {
            const Icon = diff.icon;
            const isSelected = selectedDifficulty === diff.value;
            const stats = scores[diff.value];

            return (
              <AnimatedTouchableOpacity
                key={diff.value}
                entering={FadeInUp.duration(400).delay(200 + index * 100)}
                style={[
                  styles.difficultyCard,
                  isSelected && styles.selectedCard,
                ]}
                onPress={() => setSelectedDifficulty(diff.value)}
                activeOpacity={0.8}
              >
                <LinearGradient
                  colors={
                    isSelected ? diff.gradient : [colors.card, colors.card]
                  }
                  start={{ x: 0, y: 0 }}
                  end={{ x: 1, y: 1 }}
                  style={styles.difficultyGradient}
                >
                  <View
                    style={[
                      styles.iconContainer,
                      {
                        backgroundColor: isSelected
                          ? 'rgba(255,255,255,0.2)'
                          : colors.border,
                      },
                    ]}
                  >
                    <Icon size={28} color={isSelected ? '#fff' : colors.text} />
                  </View>
                  <View style={styles.textContainer}>
                    <Text
                      style={[
                        styles.difficultyTitle,
                        { color: isSelected ? '#fff' : colors.text },
                      ]}
                    >
                      {diff.label}
                    </Text>
                    <Text
                      style={[
                        styles.difficultyDesc,
                        {
                          color: isSelected
                            ? 'rgba(255,255,255,0.8)'
                            : colors.text + '60',
                        },
                      ]}
                    >
                      {diff.description}
                    </Text>
                    {stats.games > 0 && (
                      <Text
                        style={[
                          styles.statsText,
                          {
                            color: isSelected
                              ? 'rgba(255,255,255,0.7)'
                              : colors.text + '50',
                          },
                        ]}
                      >
                        Best: {Math.floor(stats.best / 60)}:
                        {(stats.best % 60).toString().padStart(2, '0')} •{' '}
                        {stats.wins}/{stats.games} wins
                      </Text>
                    )}
                  </View>
                  {isSelected && <ChevronRight size={24} color="#fff" />}
                </LinearGradient>
              </AnimatedTouchableOpacity>
            );
          })}

          {/* Start Button */}
          <AnimatedTouchableOpacity
            entering={FadeInUp.duration(400).delay(600)}
            style={styles.startButton}
            onPress={handleStartGame}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={['#7884efff', '#7884efff']}
              start={{ x: 0, y: 0 }}
              end={{ x: 1, y: 1 }}
              style={styles.startGradient}
            >
              <Text style={styles.startText}>Start Game</Text>
            </LinearGradient>
          </AnimatedTouchableOpacity>
        </Animated.View>
      </ScrollView>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  scrollView: {
    flex: 1,
  },
  scrollContent: {
    paddingHorizontal: 20,
  },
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
  content: {
    gap: 12,
  },
  sectionTitle: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Medium',
    marginBottom: 8,
  },
  difficultyCard: {
    borderRadius: 50,
    overflow: 'hidden',
  },
  selectedCard: {
    transform: [{ scale: 1.02 }],
  },
  difficultyGradient: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 16,
  },
  iconContainer: {
    width: 52,
    height: 52,
    borderRadius: 26,
    justifyContent: 'center',
    alignItems: 'center',
  },
  textContainer: {
    flex: 1,
    marginLeft: 14,
  },
  difficultyTitle: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  difficultyDesc: {
    fontSize: 13,
    fontFamily: 'SpaceGrotesk-Regular',
    marginTop: 2,
  },
  statsText: {
    fontSize: 11,
    fontFamily: 'SpaceGrotesk-Regular',
    marginTop: 4,
  },
  startButton: {
    marginTop: 12,
    borderRadius: 9999,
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
