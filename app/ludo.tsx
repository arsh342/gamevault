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
  Dice6,
  Minus,
  Plus,
} from 'lucide-react-native';
import { useLudoStore, PlayerColor, PlayerCount } from '../store/ludoStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

type GameMode = 'ai' | 'multiplayer' | null;

const PLAYER_COLORS = [
  { name: 'Red', color: '#EF4444' },
  { name: 'Green', color: '#22C55E' },
  { name: 'Yellow', color: '#EAB308' },
  { name: 'Blue', color: '#3B82F6' },
];

export default function LudoSetup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const {
    setMode,
    setPlayerCount,
    setPlayerName,
    setPlayerAI,
    resetGame,
    initialize,
  } = useLudoStore();

  const [gameMode, setGameModeState] = useState<GameMode>(null);
  const [playerCount, setPlayerCountState] = useState<PlayerCount>(2);
  const [playerNames, setPlayerNames] = useState(['', '', '', '']);
  const [step, setStep] = useState(1);

  useEffect(() => {
    initialize();
  }, []);

  const handleModeSelect = (mode: GameMode) => {
    setGameModeState(mode);
    setStep(2);
  };

  const handleBack = () => {
    if (step > 1) {
      setStep(1);
      setGameModeState(null);
    } else {
      router.back();
    }
  };

  const handleStartGame = () => {
    const COLORS: PlayerColor[] = ['red', 'green', 'yellow', 'blue'];
    setMode(gameMode === 'ai' ? 'ai' : 'multiplayer');
    setPlayerCount(playerCount);

    for (let i = 0; i < playerCount; i++) {
      const name = playerNames[i].trim() || `Player ${i + 1}`;
      setPlayerName(COLORS[i], gameMode === 'ai' && i > 0 ? 'AI' : name);
      if (gameMode === 'ai' && i > 0) {
        setPlayerAI(COLORS[i], true);
      }
    }

    resetGame();
    router.push('/ludo-game');
  };

  const adjustPlayerCount = (delta: number) => {
    const newCount = playerCount + delta;
    if (newCount >= 2 && newCount <= 4) {
      setPlayerCountState(newCount as PlayerCount);
    }
  };

  const updatePlayerName = (index: number, name: string) => {
    const newNames = [...playerNames];
    newNames[index] = name;
    setPlayerNames(newNames);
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
            Ludo
          </Animated.Text>

          <View style={{ width: 44 }} />
        </View>

        {step === 1 ? (
          /* Step 1: Mode Selection */
          <Animated.View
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
                  <Text style={styles.modeTitle}>Multiplayer</Text>
                  <Text style={styles.modeSubtitle}>Play with friends</Text>
                </View>
                <ChevronRight size={24} color="#fff" />
              </LinearGradient>
            </AnimatedTouchableOpacity>
          </Animated.View>
        ) : (
          /* Step 2: Game Options */
          <Animated.View
            entering={FadeInUp.duration(400)}
            style={styles.content}
          >
            {/* Player Count */}
            <View
              style={[
                styles.optionCard,
                { backgroundColor: colors.card, borderColor: colors.border },
              ]}
            >
              <Text style={[styles.optionLabel, { color: colors.text }]}>
                Number of Players
              </Text>
              <View style={styles.playerCountSelector}>
                <TouchableOpacity
                  style={[
                    styles.countButton,
                    { backgroundColor: colors.border },
                  ]}
                  onPress={() => adjustPlayerCount(-1)}
                  disabled={playerCount <= 2}
                >
                  <Minus
                    size={20}
                    color={playerCount <= 2 ? colors.border : colors.text}
                  />
                </TouchableOpacity>
                <Text style={[styles.countText, { color: colors.text }]}>
                  {playerCount}
                </Text>
                <TouchableOpacity
                  style={[
                    styles.countButton,
                    { backgroundColor: colors.border },
                  ]}
                  onPress={() => adjustPlayerCount(1)}
                  disabled={playerCount >= 4}
                >
                  <Plus
                    size={20}
                    color={playerCount >= 4 ? colors.border : colors.text}
                  />
                </TouchableOpacity>
              </View>
            </View>

            {/* Player Names */}
            {Array.from({ length: playerCount }).map((_, index) => (
              <Animated.View
                key={index}
                entering={FadeInUp.duration(300).delay(index * 100)}
              >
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
                    {PLAYER_COLORS[index].name} Player
                  </Text>
                  <View style={styles.inputContainer}>
                    <View
                      style={[
                        styles.colorIndicator,
                        { backgroundColor: PLAYER_COLORS[index].color },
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
                      placeholder={
                        gameMode === 'ai' && index > 0 ? 'AI' : 'Enter name'
                      }
                      placeholderTextColor={colors.text + '60'}
                      value={playerNames[index]}
                      onChangeText={(text) => updatePlayerName(index, text)}
                      editable={!(gameMode === 'ai' && index > 0)}
                    />
                  </View>
                </View>
              </Animated.View>
            ))}

            {/* Start Button */}
            <AnimatedTouchableOpacity
              entering={FadeInUp.duration(400).delay(400)}
              style={styles.startButton}
              onPress={handleStartGame}
              activeOpacity={0.8}
            >
              <LinearGradient
                colors={[
                  colors.accent,
                  colors.accent,
                ]}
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
  sectionTitle: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Medium',
    marginBottom: 8,
  },
  modeCard: {
    borderRadius: 24,
    overflow: 'hidden',
  },
  modeGradient: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 20,
  },
  modeIconContainer: {
    width: 56,
    height: 56,
    borderRadius: 28,
    backgroundColor: 'rgba(255,255,255,0.2)',
    justifyContent: 'center',
    alignItems: 'center',
  },
  modeTextContainer: {
    flex: 1,
    marginLeft: 16,
  },
  modeTitle: {
    fontSize: 20,
    fontFamily: 'SpaceGrotesk-Bold',
    color: '#fff',
  },
  modeSubtitle: {
    fontSize: 14,
    fontFamily: 'SpaceGrotesk-Regular',
    color: 'rgba(255,255,255,0.8)',
    marginTop: 2,
  },
  optionCard: {
    borderRadius: 24,
    padding: 16,
    borderWidth: 2,
  },
  optionLabel: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Medium',
    marginBottom: 12,
  },
  playerCountSelector: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 24,
  },
  countButton: {
    width: 44,
    height: 44,
    borderRadius: 22,
    justifyContent: 'center',
    alignItems: 'center',
  },
  countText: {
    fontSize: 32,
    fontFamily: 'SpaceGrotesk-Bold',
    minWidth: 50,
    textAlign: 'center',
  },
  inputContainer: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  colorIndicator: {
    width: 24,
    height: 24,
    borderRadius: 12,
  },
  textInput: {
    flex: 1,
    height: 48,
    borderRadius: 9999,
    paddingHorizontal: 16,
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Regular',
    borderWidth: 1,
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
