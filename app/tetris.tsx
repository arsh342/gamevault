import React, { useMemo, useEffect } from 'react';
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
import { ArrowLeft, Gamepad2, Trophy } from 'lucide-react-native';
import { useTetrisStore, TETROMINO_COLORS } from '../store/tetrisStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

export default function TetrisSetup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const { startGame, initialize, highScore } = useTetrisStore();

  useEffect(() => {
    initialize();
  }, []);

  const handleStartGame = () => {
    startGame();
    router.push('/tetris-game' as any);
  };

  // Mini tetromino display
  const MiniBlock = ({ color }: { color: string }) => (
    <View style={[styles.miniBlock, { backgroundColor: color }]} />
  );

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
            Tetris
          </Animated.Text>

          <View style={{ width: 44 }} />
        </View>

        {/* Game Preview */}
        <Animated.View
          entering={FadeInUp.duration(400).delay(100)}
          style={styles.content}
        >
          <View
            style={[
              styles.previewCard,
              { backgroundColor: colors.card, borderColor: colors.border },
            ]}
          >
            {/* Tetromino showcase */}
            <View style={styles.tetrominoShowcase}>
              {/* I piece */}
              <View style={styles.tetrominoRow}>
                <MiniBlock color={TETROMINO_COLORS.I} />
                <MiniBlock color={TETROMINO_COLORS.I} />
                <MiniBlock color={TETROMINO_COLORS.I} />
                <MiniBlock color={TETROMINO_COLORS.I} />
              </View>

              {/* T piece */}
              <View style={styles.tetrominoPiece}>
                <View style={styles.tetrominoRow}>
                  <View style={styles.emptyBlock} />
                  <MiniBlock color={TETROMINO_COLORS.T} />
                  <View style={styles.emptyBlock} />
                </View>
                <View style={styles.tetrominoRow}>
                  <MiniBlock color={TETROMINO_COLORS.T} />
                  <MiniBlock color={TETROMINO_COLORS.T} />
                  <MiniBlock color={TETROMINO_COLORS.T} />
                </View>
              </View>

              {/* O piece */}
              <View style={styles.tetrominoPiece}>
                <View style={styles.tetrominoRow}>
                  <MiniBlock color={TETROMINO_COLORS.O} />
                  <MiniBlock color={TETROMINO_COLORS.O} />
                </View>
                <View style={styles.tetrominoRow}>
                  <MiniBlock color={TETROMINO_COLORS.O} />
                  <MiniBlock color={TETROMINO_COLORS.O} />
                </View>
              </View>

              {/* L piece */}
              <View style={styles.tetrominoPiece}>
                <View style={styles.tetrominoRow}>
                  <View style={styles.emptyBlock} />
                  <View style={styles.emptyBlock} />
                  <MiniBlock color={TETROMINO_COLORS.L} />
                </View>
                <View style={styles.tetrominoRow}>
                  <MiniBlock color={TETROMINO_COLORS.L} />
                  <MiniBlock color={TETROMINO_COLORS.L} />
                  <MiniBlock color={TETROMINO_COLORS.L} />
                </View>
              </View>
            </View>

            <Text style={[styles.instructions, { color: colors.text }]}>
              Classic Block Puzzle
            </Text>
            <Text
              style={[styles.subInstructions, { color: colors.text + '70' }]}
            >
              Stack blocks • Clear lines • Don't let them reach the top!
            </Text>
          </View>

          {/* Controls Info */}
          <View
            style={[
              styles.controlsCard,
              { backgroundColor: colors.card, borderColor: colors.border },
            ]}
          >
            <Text style={[styles.controlsTitle, { color: colors.text }]}>
              Controls
            </Text>
            <View style={styles.controlsGrid}>
              <View style={styles.controlItem}>
                <Text
                  style={[
                    styles.controlKey,
                    { backgroundColor: colors.border, color: colors.text },
                  ]}
                >
                  ←→
                </Text>
                <Text
                  style={[styles.controlDesc, { color: colors.text + '70' }]}
                >
                  Move
                </Text>
              </View>
              <View style={styles.controlItem}>
                <Text
                  style={[
                    styles.controlKey,
                    { backgroundColor: colors.border, color: colors.text },
                  ]}
                >
                  ↓
                </Text>
                <Text
                  style={[styles.controlDesc, { color: colors.text + '70' }]}
                >
                  Soft Drop
                </Text>
              </View>
              <View style={styles.controlItem}>
                <Text
                  style={[
                    styles.controlKey,
                    { backgroundColor: colors.border, color: colors.text },
                  ]}
                >
                  ↻
                </Text>
                <Text
                  style={[styles.controlDesc, { color: colors.text + '70' }]}
                >
                  Rotate
                </Text>
              </View>
              <View style={styles.controlItem}>
                <Text
                  style={[
                    styles.controlKey,
                    { backgroundColor: colors.border, color: colors.text },
                  ]}
                >
                  ⬇
                </Text>
                <Text
                  style={[styles.controlDesc, { color: colors.text + '70' }]}
                >
                  Hard Drop
                </Text>
              </View>
            </View>
          </View>

          {/* High Score */}
          {highScore > 0 && (
            <Animated.View
              entering={FadeInUp.duration(400).delay(200)}
              style={[
                styles.highScoreCard,
                { backgroundColor: colors.card, borderColor: colors.border },
              ]}
            >
              <Trophy size={24} color="#F59E0B" />
              <View style={styles.highScoreText}>
                <Text
                  style={[styles.highScoreLabel, { color: colors.text + '70' }]}
                >
                  High Score
                </Text>
                <Text style={[styles.highScoreValue, { color: colors.text }]}>
                  {highScore.toLocaleString()}
                </Text>
              </View>
            </Animated.View>
          )}

          {/* Start Button */}
          <AnimatedTouchableOpacity
            entering={FadeInUp.duration(400).delay(300)}
            style={styles.startButton}
            onPress={handleStartGame}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={['#8B5CF6', '#7C3AED']}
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
    gap: 16,
  },
  previewCard: {
    borderRadius: 24,
    padding: 24,
    alignItems: 'center',
    borderWidth: 2,
  },
  tetrominoShowcase: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    justifyContent: 'center',
    gap: 16,
    marginBottom: 20,
  },
  tetrominoPiece: {
    alignItems: 'center',
  },
  tetrominoRow: {
    flexDirection: 'row',
  },
  miniBlock: {
    width: 16,
    height: 16,
    borderRadius: 3,
    margin: 1,
    borderWidth: 1,
    borderColor: 'rgba(255,255,255,0.3)',
  },
  emptyBlock: {
    width: 16,
    height: 16,
    margin: 1,
  },
  instructions: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    textAlign: 'center',
  },
  subInstructions: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Regular',
    textAlign: 'center',
    marginTop: 8,
  },
  controlsCard: {
    borderRadius: 24,
    padding: 16,
    borderWidth: 2,
  },
  controlsTitle: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 12,
  },
  controlsGrid: {
    flexDirection: 'row',
    justifyContent: 'space-around',
  },
  controlItem: {
    alignItems: 'center',
    gap: 6,
  },
  controlKey: {
    paddingHorizontal: 12,
    paddingVertical: 6,
    borderRadius: 8,
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
    overflow: 'hidden',
  },
  controlDesc: {
    fontSize: 11,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  highScoreCard: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 16,
    borderRadius: 24,
    borderWidth: 2,
    gap: 12,
  },
  highScoreText: {
    flex: 1,
  },
  highScoreLabel: {
    fontSize: 12,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  highScoreValue: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  startButton: {
    marginTop: 8,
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
