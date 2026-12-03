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
import { useConnect4Store, Difficulty } from '../store/connect4Store';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInDown,
  FadeInLeft,
} from 'react-native-reanimated';
import { Cpu, Users, ArrowLeft, ChevronRight, Disc } from 'lucide-react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { LinearGradient } from 'expo-linear-gradient';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

type GameMode = 'ai' | 'multiplayer';

const difficultyOptions: {
  value: Difficulty;
  label: string;
  description: string;
}[] = [
  { value: 'easy', label: 'Easy', description: ' ' },
  { value: 'medium', label: 'Medium', description: '' },
  { value: 'hard', label: 'Hard', description: '' },
];

export default function Connect4Setup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();

  const {
    playerRedName,
    playerYellowName,
    playerChoice,
    difficulty,
    setPlayerRedName,
    setPlayerYellowName,
    setPlayerChoice,
    setDifficulty,
    setMode,
    resetGame,
  } = useConnect4Store();

  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const [selectedMode, setSelectedMode] = useState<GameMode | null>(null);
  const [step, setStep] = useState<'mode' | 'options'>('mode');

  const handleModeSelect = (mode: GameMode) => {
    setSelectedMode(mode);
    setMode(mode);
    setStep('options');

    if (mode === 'ai') {
      setPlayerYellowName('AI');
    } else {
      setPlayerYellowName('Player 2');
    }
  };

  const handleStartGame = () => {
    resetGame();
    router.push('/connect4-game');
  };

  const handleBack = () => {
    if (step === 'options') {
      setStep('mode');
      setSelectedMode(null);
    } else {
      router.back();
    }
  };

  return (
    <ScrollView
      style={[styles.container, { backgroundColor: colors.background }]}
      contentContainerStyle={[
        styles.contentContainer,
        { paddingTop: insets.top + 20, paddingBottom: insets.bottom + 20 },
      ]}
    >
      {/* Header */}
      <View style={styles.header}>
        <AnimatedTouchableOpacity
          entering={FadeInLeft.delay(200)}
          onPress={handleBack}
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
          Connect 4
        </Animated.Text>

        <View style={{ width: 44 }} />
      </View>

      {step === 'mode' ? (
        <View style={styles.optionsContainer}>
          {/* Single Player */}
          <AnimatedTouchableOpacity
            entering={FadeInUp.delay(300)}
            onPress={() => handleModeSelect('ai')}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={['#3B82F6', '#2563EB']}
              start={{ x: 0, y: 0 }}
              end={{ x: 1, y: 1 }}
              style={styles.modeCard}
            >
              <View style={styles.modeIconContainer}>
                <Cpu size={32} color="#fff" />
              </View>
              <View style={styles.modeTextContainer}>
                <Text style={styles.modeTitle}>vs Computer</Text>
                <Text style={styles.modeDescription}>
                  Challenge the AI at different difficulty levels
                </Text>
              </View>
              <ChevronRight size={24} color="#fff" />
            </LinearGradient>
          </AnimatedTouchableOpacity>

          {/* Two Player */}
          <AnimatedTouchableOpacity
            entering={FadeInUp.delay(400)}
            onPress={() => handleModeSelect('multiplayer')}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={['#8B5CF6', '#7C3AED']}
              start={{ x: 0, y: 0 }}
              end={{ x: 1, y: 1 }}
              style={styles.modeCard}
            >
              <View style={styles.modeIconContainer}>
                <Users size={32} color="#fff" />
              </View>
              <View style={styles.modeTextContainer}>
                <Text style={styles.modeTitle}>Two Players</Text>
                <Text style={styles.modeDescription}>
                  Play with a friend on the same device
                </Text>
              </View>
              <ChevronRight size={24} color="#fff" />
            </LinearGradient>
          </AnimatedTouchableOpacity>
        </View>
      ) : (
        <View style={styles.optionsContainer}>
          {/* Player Names */}
          <Animated.View
            entering={FadeInUp.delay(300)}
            style={[
              styles.card,
              { backgroundColor: colors.card, borderColor: colors.border },
            ]}
          >
            <Text style={[styles.cardTitle, { color: colors.text }]}>
              Player Names
            </Text>

            <View style={styles.inputRow}>
              <View
                style={[styles.playerColor, { backgroundColor: '#EF4444' }]}
              />
              <TextInput
                style={[
                  styles.input,
                  {
                    backgroundColor: colors.background,
                    color: colors.text,
                    borderColor: colors.border,
                  },
                ]}
                value={playerRedName}
                onChangeText={setPlayerRedName}
                placeholder="Player 1"
                placeholderTextColor={colors.border}
              />
            </View>

            <View style={styles.inputRow}>
              <View
                style={[styles.playerColor, { backgroundColor: '#FBBF24' }]}
              />
              <TextInput
                style={[
                  styles.input,
                  {
                    backgroundColor: colors.background,
                    color: colors.text,
                    borderColor: colors.border,
                  },
                ]}
                value={playerYellowName}
                onChangeText={setPlayerYellowName}
                placeholder={selectedMode === 'ai' ? 'AI' : 'Player 2'}
                placeholderTextColor={colors.border}
                editable={selectedMode === 'multiplayer'}
              />
            </View>
          </Animated.View>

          {/* Color Choice (vs AI only) */}
          {selectedMode === 'ai' && (
            <Animated.View
              entering={FadeInUp.delay(400)}
              style={[
                styles.card,
                { backgroundColor: colors.card, borderColor: colors.border },
              ]}
            >
              <Text style={[styles.cardTitle, { color: colors.text }]}>
                Your Color
              </Text>
              <View style={styles.choiceRow}>
                <TouchableOpacity
                  onPress={() => setPlayerChoice('Red')}
                  style={[
                    styles.choiceButton,
                    {
                      backgroundColor: '#EF4444',
                      opacity: playerChoice === 'Red' ? 1 : 0.4,
                    },
                  ]}
                >
                  <Text style={styles.choiceText}>Red</Text>
                  {playerChoice === 'Red' && (
                    <Text style={styles.choiceSubtext}>(First)</Text>
                  )}
                </TouchableOpacity>
                <TouchableOpacity
                  onPress={() => setPlayerChoice('Yellow')}
                  style={[
                    styles.choiceButton,
                    {
                      backgroundColor: '#FBBF24',
                      opacity: playerChoice === 'Yellow' ? 1 : 0.4,
                    },
                  ]}
                >
                  <Text style={styles.choiceText}>Yellow</Text>
                  {playerChoice === 'Yellow' && (
                    <Text style={styles.choiceSubtext}>(Second)</Text>
                  )}
                </TouchableOpacity>
              </View>
            </Animated.View>
          )}

          {/* Difficulty (vs AI only) */}
          {selectedMode === 'ai' && (
            <Animated.View
              entering={FadeInUp.delay(500)}
              style={[
                styles.card,
                { backgroundColor: colors.card, borderColor: colors.border },
              ]}
            >
              <Text style={[styles.cardTitle, { color: colors.text }]}>
                Difficulty
              </Text>
              <View style={styles.difficultyRow}>
                {difficultyOptions.map((option) => (
                  <TouchableOpacity
                    key={option.value}
                    onPress={() => setDifficulty(option.value)}
                    style={[
                      styles.difficultyButton,
                      {
                        backgroundColor:
                          difficulty === option.value
                            ? colors.accent
                            : colors.secondary,
                        borderColor:
                          difficulty === option.value
                            ? colors.accent
                            : colors.border,
                      },
                    ]}
                  >
                    <Text
                      style={[
                        styles.difficultyLabel,
                        {
                          color:
                            difficulty === option.value ? '#fff' : colors.text,
                        },
                      ]}
                    >
                      {option.label}
                    </Text>
                  </TouchableOpacity>
                ))}
              </View>
            </Animated.View>
          )}

          {/* Start Button */}
          <AnimatedTouchableOpacity
            entering={FadeInDown.delay(600)}
            onPress={handleStartGame}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={[colors.accent || '#F59E0B', colors.accent || '#6366F1']}
              start={{ x: 0, y: 0 }}
              end={{ x: 1, y: 1 }}
              style={styles.startButton}
            >
              <Text style={styles.startButtonText}>Start Game</Text>
            </LinearGradient>
          </AnimatedTouchableOpacity>
        </View>
      )}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  contentContainer: {
    paddingHorizontal: 20,
  },
  header: {
    flexDirection: 'row',
    marginBottom: 20,
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  backButton: {
    padding: 12,
    borderRadius: 9999,
    borderWidth: 2,
  },
  titleContainer: {
    alignItems: 'center',
    marginBottom: 32,
  },
  iconContainer: {
    flexDirection: 'row',
    marginBottom: 16,
  },
  title: {
    fontSize: 24,
    fontFamily: 'SpaceGrotesk-Bold',
    textAlign: 'center',
    flex: 1,
  },
  subtitleContainer: {
    alignItems: 'center',
    marginBottom: 32,
  },
  subtitle: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  optionsContainer: {
    gap: 16,
  },
  modeCard: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 20,
    borderRadius: 24,
  },
  modeIconContainer: {
    width: 60,
    height: 60,
    borderRadius: 30,
    backgroundColor: 'rgba(255,255,255,0.2)',
    justifyContent: 'center',
    alignItems: 'center',
    marginRight: 16,
  },
  modeTextContainer: {
    flex: 1,
  },
  modeTitle: {
    fontSize: 20,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
    marginBottom: 4,
  },
  modeDescription: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Regular',
    color: 'rgba(255,255,255,0.8)',
  },
  card: {
    padding: 20,
    borderRadius: 24,
    borderWidth: 2,
  },
  cardTitle: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 16,
  },
  inputRow: {
    flexDirection: 'row',
    alignItems: 'center',
    marginBottom: 12,
  },
  playerColor: {
    width: 24,
    height: 24,
    borderRadius: 12,
    marginRight: 12,
  },
  input: {
    flex: 1,
    padding: 12,
    borderRadius: 9999,
    borderWidth: 1,
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Regular',
  },
  choiceRow: {
    flexDirection: 'row',
    gap: 12,
  },
  choiceButton: {
    flex: 1,
    padding: 16,
    borderRadius: 24,
    alignItems: 'center',
  },
  choiceText: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
  },
  choiceSubtext: {
    fontSize: 12,
    fontFamily: 'SpaceGrotesk-Regular',
    color: 'rgba(255,255,255,0.8)',
    marginTop: 4,
  },
  difficultyRow: {
    flexDirection: 'row',
    gap: 8,
  },
  difficultyButton: {
    flex: 1,
    padding: 12,
    borderRadius: 24,
    borderWidth: 2,
    alignItems: 'center',
  },
  difficultyLabel: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Bold',
  },
  difficultyDesc: {
    fontSize: 10,
    fontFamily: 'SpaceGrotesk-Regular',
    marginTop: 2,
  },
  startButton: {
    padding: 18,
    borderRadius: 9999,
    alignItems: 'center',
    marginTop: 8,
  },
  startButtonText: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
  },
});
