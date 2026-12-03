import React, { useMemo, useEffect } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  useWindowDimensions,
  ViewStyle,
  TextStyle,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useMemoryStore, Difficulty } from '../store/memoryStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInLeft,
  FadeInRight,
  useAnimatedStyle,
  withTiming,
  useSharedValue,
  interpolate,
  Extrapolation,
} from 'react-native-reanimated';
import { RotateCcw, ArrowLeft, Trophy } from 'lucide-react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

const GRID_COLS = 4;
const GRID_SIZES: Record<Difficulty, number> = {
  easy: 4,
  medium: 5,
  hard: 6,
};

interface CardComponentProps {
  id: number;
  emoji: string;
  isFlipped: boolean;
  isMatched: boolean;
  cardSize: number;
  onPress: () => void;
  colors: any;
}

const CardComponent = ({
  id,
  emoji,
  isFlipped,
  isMatched,
  cardSize,
  onPress,
  colors,
}: CardComponentProps) => {
  const flip = useSharedValue(isFlipped || isMatched ? 1 : 0);

  useEffect(() => {
    flip.value = withTiming(isFlipped || isMatched ? 1 : 0, { duration: 300 });
  }, [isFlipped, isMatched]);

  const frontStyle = useAnimatedStyle(() => {
    const rotateY = interpolate(
      flip.value,
      [0, 1],
      [0, 180],
      Extrapolation.CLAMP,
    );
    return {
      transform: [{ rotateY: `${rotateY}deg` }],
      backfaceVisibility: 'hidden',
    };
  });

  const backStyle = useAnimatedStyle(() => {
    const rotateY = interpolate(
      flip.value,
      [0, 1],
      [180, 360],
      Extrapolation.CLAMP,
    );
    return {
      transform: [{ rotateY: `${rotateY}deg` }],
      backfaceVisibility: 'hidden',
    };
  });

  return (
    <TouchableOpacity
      onPress={onPress}
      disabled={isFlipped || isMatched}
      activeOpacity={0.8}
      style={[styles.cardWrapper, { width: cardSize, height: cardSize * 1.2 }]}
    >
      {/* Back of card (face down) */}
      <Animated.View
        style={[
          styles.card,
          frontStyle,
          {
            backgroundColor: isMatched ? '#22C55E' : colors.accent,
            borderColor: colors.border,
          },
        ]}
      >
        <Text style={styles.cardBack}>❓</Text>
      </Animated.View>

      {/* Front of card (face up) */}
      <Animated.View
        style={[
          styles.card,
          styles.cardFront,
          backStyle,
          {
            backgroundColor: isMatched ? '#DCFCE7' : colors.card,
            borderColor: isMatched ? '#22C55E' : colors.border,
          },
        ]}
      >
        <Text style={styles.cardEmoji}>{emoji}</Text>
      </Animated.View>
    </TouchableOpacity>
  );
};

export default function MemoryGame() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { width, height } = useWindowDimensions();

  const {
    mode,
    difficulty,
    cards,
    currentPlayer,
    scores,
    playerNames,
    moves,
    gameOver,
    bestScores,
    flipCard,
    resetGame,
    initialize,
  } = useMemoryStore();

  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  useEffect(() => {
    initialize();
  }, []);

  const gridRows = GRID_SIZES[difficulty];
  const availableWidth = width - 48;
  const availableHeight = height - insets.top - insets.bottom - 250;
  const cardWidth = Math.min(
    (availableWidth - (GRID_COLS - 1) * 8) / GRID_COLS,
    80,
  );
  const cardHeight = cardWidth * 1.2;
  const maxCardsHeight = gridRows * cardHeight + (gridRows - 1) * 8;
  const cardSize =
    maxCardsHeight > availableHeight
      ? Math.min(
          cardWidth,
          (availableHeight - (gridRows - 1) * 8) / gridRows / 1.2,
        )
      : cardWidth;

  const getWinner = () => {
    if (!gameOver || mode === 'single') return null;
    if (scores.player1 > scores.player2) return playerNames.player1;
    if (scores.player2 > scores.player1) return playerNames.player2;
    return 'Draw';
  };

  const winner = getWinner();

  return (
    <Animated.View
      entering={FadeIn}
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
            styles.headerButton,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <ArrowLeft size={22} color={colors.text} />
        </AnimatedTouchableOpacity>

        <Animated.Text
          entering={FadeInUp.delay(200)}
          style={[styles.title, { color: colors.text }]}
        >
         Memory
        </Animated.Text>

        <AnimatedTouchableOpacity
          entering={FadeInRight.delay(200)}
          onPress={resetGame}
          style={[
            styles.headerButton,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <RotateCcw size={22} color={colors.text} />
        </AnimatedTouchableOpacity>
      </View>

      <View style={styles.gameContent}>
        {/* Score Display */}
        <Animated.View entering={FadeInUp.delay(300)} style={styles.scoreRow}>
          {mode === 'single' ? (
            <>
              <View
                style={[
                  styles.statCard,
                  { backgroundColor: colors.card, borderColor: colors.border },
                ]}
              >
                <Text style={[styles.statLabel, { color: colors.text + '80' }]}>
                  Moves
                </Text>
                <Text style={[styles.statValue, { color: colors.text }]}>
                  {moves}
                </Text>
              </View>
              <View
                style={[
                  styles.statCard,
                  { backgroundColor: colors.card, borderColor: colors.border },
                ]}
              >
                <Text style={[styles.statLabel, { color: colors.text + '80' }]}>
                  Pairs
                </Text>
                <Text style={[styles.statValue, { color: colors.text }]}>
                  {scores.player1}/{cards.length / 2}
                </Text>
              </View>
              {bestScores[difficulty] > 0 && (
                <View
                  style={[
                    styles.statCard,
                    {
                      backgroundColor: colors.card,
                      borderColor: colors.border,
                    },
                  ]}
                >
                  <Trophy size={16} color="#F59E0B" />
                  <Text style={[styles.statValue, { color: '#F59E0B' }]}>
                    {bestScores[difficulty]}
                  </Text>
                </View>
              )}
            </>
          ) : (
            <>
              <View
                style={[
                  styles.playerCard,
                  {
                    backgroundColor:
                      currentPlayer === 1 ? '#8B5CF6' : colors.card,
                    borderColor: '#8B5CF6',
                  },
                ]}
              >
                <Text
                  style={[
                    styles.playerName,
                    { color: currentPlayer === 1 ? '#fff' : colors.text },
                  ]}
                  numberOfLines={1}
                >
                  {playerNames.player1}
                </Text>
                <Text
                  style={[
                    styles.playerScore,
                    { color: currentPlayer === 1 ? '#fff' : colors.text },
                  ]}
                >
                  {scores.player1}
                </Text>
              </View>
              <Text style={[styles.vsText, { color: colors.text }]}>VS</Text>
              <View
                style={[
                  styles.playerCard,
                  {
                    backgroundColor:
                      currentPlayer === 2 ? '#EC4899' : colors.card,
                    borderColor: '#EC4899',
                  },
                ]}
              >
                <Text
                  style={[
                    styles.playerName,
                    { color: currentPlayer === 2 ? '#fff' : colors.text },
                  ]}
                  numberOfLines={1}
                >
                  {playerNames.player2}
                </Text>
                <Text
                  style={[
                    styles.playerScore,
                    { color: currentPlayer === 2 ? '#fff' : colors.text },
                  ]}
                >
                  {scores.player2}
                </Text>
              </View>
            </>
          )}
        </Animated.View>

        {/* Game Board */}
        <Animated.View
          entering={FadeInUp.delay(400)}
          style={[styles.board, { maxWidth: GRID_COLS * (cardSize + 8) }]}
        >
          {cards.map((card) => (
            <CardComponent
              key={card.id}
              id={card.id}
              emoji={card.emoji}
              isFlipped={card.isFlipped}
              isMatched={card.isMatched}
              cardSize={cardSize}
              onPress={() => flipCard(card.id)}
              colors={colors}
            />
          ))}
        </Animated.View>
      </View>

      {gameOver && (
        <Animated.View
          entering={FadeIn.delay(300)}
          style={styles.winnerOverlay}
        >
          <View
            style={[
              styles.winnerCard,
              { backgroundColor: colors.card, borderColor: '#6366F1' },
            ]}
          >
            <Text style={[styles.winnerTitle, { color: '#6366F1' }]}>
              {mode === 'single' ? 'Complete!' : 'Game Over!'}
            </Text>
            {mode === 'single' ? (
              <>
                <Text style={[styles.winnerName, { color: colors.text }]}>
                  Finished in {moves} moves
                </Text>
                {bestScores[difficulty] === moves && (
                  <Text style={[styles.newRecord, { color: '#F59E0B' }]}>
                    New Best Score!
                  </Text>
                )}
              </>
            ) : (
              <Text style={[styles.winnerName, { color: colors.text }]}>
                {winner === 'Draw' ? "It's a Draw!" : `${winner} wins!`}
              </Text>
            )}
            <TouchableOpacity
              onPress={resetGame}
              style={[styles.playAgainButton, { backgroundColor: '#6366F1' }]}
            >
              <Text style={styles.playAgainText}>Play Again</Text>
            </TouchableOpacity>
          </View>
        </Animated.View>
      )}
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    alignItems: 'center' as const,
    paddingHorizontal: 16,
  },
  header: {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    justifyContent: 'space-between' as const,
    width: '100%',
    marginBottom: 8,
  },
  headerButton: {
    padding: 10,
    borderRadius: 24,
    borderWidth: 2,
  },
  title: {
    fontSize: 22,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  gameContent: {
    flex: 1,
    alignItems: 'center' as const,
    justifyContent: 'center' as const,
  },
  scoreRow: {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    gap: 12,
    marginBottom: 16,
  },
  statCard: {
    flexDirection: 'row' as const,
    alignItems: 'center' as const,
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 24,
    borderWidth: 2,
    gap: 8,
  },
  statLabel: {
    fontSize: 12,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  statValue: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  playerCard: {
    alignItems: 'center' as const,
    paddingHorizontal: 12,
    paddingVertical: 8,
    borderRadius: 12,
    borderWidth: 2,
    gap: 4,
    minWidth: 80,
  },
  playerName: {
    fontSize: 12,
    fontFamily: 'SpaceGrotesk-Bold',
    maxWidth: 60,
  },
  playerScore: {
    fontSize: 20,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  vsText: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  board: {
    flexDirection: 'row' as const,
    flexWrap: 'wrap' as const,
    justifyContent: 'center' as const,
    gap: 8,
  },
  cardWrapper: {},
  card: {
    position: 'absolute' as const,
    width: '100%',
    height: '100%',
    borderRadius: 12,
    borderWidth: 2,
    justifyContent: 'center' as const,
    alignItems: 'center' as const,
  },
  cardFront: {
    position: 'absolute' as const,
  },
  cardBack: {
    fontSize: 28,
  },
  cardEmoji: {
    fontSize: 32,
  },
  winnerOverlay: {
    ...StyleSheet.absoluteFillObject,
    justifyContent: 'center' as const,
    alignItems: 'center' as const,
    backgroundColor: 'rgba(0,0,0,0.6)',
  },
  winnerCard: {
    padding: 32,
    borderRadius: 24,
    borderWidth: 4,
    alignItems: 'center' as const,
    marginHorizontal: 32,
  },
  winnerTitle: {
    fontSize: 28,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 8,
  },
  winnerName: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Regular',
    marginBottom: 8,
  },
  newRecord: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 16,
  },
  playAgainButton: {
    paddingHorizontal: 32,
    paddingVertical: 14,
    borderRadius: 25,
    marginTop: 8,
  },
  playAgainText: {
    color: '#fff',
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
  },
});
