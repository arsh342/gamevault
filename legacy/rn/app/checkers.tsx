import React, { useState, useMemo, useEffect } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  TextInput,
  ScrollView,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useCheckersStore } from '../store/checkersStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInLeft,
} from 'react-native-reanimated';
import { Cpu, Users, ArrowLeft, ChevronRight } from 'lucide-react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { LinearGradient } from 'expo-linear-gradient';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

type GameMode = 'ai' | 'multiplayer';

export default function CheckersSetup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();

  const { setMode, setPlayerName, playerNames, resetGame, initialize } =
    useCheckersStore();

  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const [selectedMode, setSelectedMode] = useState<GameMode | null>(null);
  const [step, setStep] = useState<'mode' | 'names'>('mode');
  const [redName, setRedName] = useState(playerNames.red);
  const [blackName, setBlackName] = useState(playerNames.black);

  useEffect(() => {
    initialize();
  }, []);

  const handleModeSelect = (mode: GameMode) => {
    setSelectedMode(mode);
    setMode(mode);
    setStep('names');

    if (mode === 'ai') {
      setRedName('You');
      setBlackName('AI');
    } else {
      setRedName('Red');
      setBlackName('Black');
    }
  };

  const handleStartGame = () => {
    setPlayerName('red', redName);
    setPlayerName('black', blackName);
    resetGame();
    router.push('/checkers-game');
  };

  const handleBack = () => {
    if (step === 'names') {
      setStep('mode');
      setSelectedMode(null);
    } else {
      router.back();
    }
  };

  return (
    <Animated.View
      entering={FadeIn}
      style={[
        styles.container,
        {
          backgroundColor: colors.background,
          paddingTop: insets.top + 16,
          paddingBottom: insets.bottom + 16,
        },
      ]}
    >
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
          Checkers
        </Animated.Text>

        <View style={{ width: 44 }} />
      </View>

      <ScrollView
        style={styles.content}
        contentContainerStyle={styles.contentContainer}
        showsVerticalScrollIndicator={false}
      >
        {step === 'mode' ? (
          <View style={styles.modesContainer}>
            <Animated.Text
              entering={FadeInUp.delay(200)}
              style={[styles.sectionTitle, { color: colors.text }]}
            >
              Select Game Mode
            </Animated.Text>

            <AnimatedTouchableOpacity
              entering={FadeInUp.delay(300)}
              onPress={() => handleModeSelect('ai')}
              activeOpacity={0.8}
            >
              <LinearGradient
                colors={['#8B5CF6', '#7C3AED']}
                start={{ x: 0, y: 0 }}
                end={{ x: 1, y: 1 }}
                style={styles.modeCard}
              >
                <View style={styles.modeIconContainer}>
                  <Cpu size={32} color="#fff" />
                </View>
                <View style={styles.modeTextContainer}>
                  <Text style={styles.modeTitle}>vs Computer</Text>
                  <Text style={styles.modeDescription}>Play against AI</Text>
                </View>
                <ChevronRight size={24} color="#fff" />
              </LinearGradient>
            </AnimatedTouchableOpacity>

            <AnimatedTouchableOpacity
              entering={FadeInUp.delay(400)}
              onPress={() => handleModeSelect('multiplayer')}
              activeOpacity={0.8}
            >
              <LinearGradient
                colors={['#F97316', '#EA580C']}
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
                    Play with a friend locally
                  </Text>
                </View>
                <ChevronRight size={24} color="#fff" />
              </LinearGradient>
            </AnimatedTouchableOpacity>
          </View>
        ) : (
          <View style={styles.namesContainer}>
            <Animated.Text
              entering={FadeInUp.delay(200)}
              style={[styles.sectionTitle, { color: colors.text }]}
            >
              Player Names
            </Animated.Text>

            <Animated.View
              entering={FadeInUp.delay(300)}
              style={[
                styles.card,
                { backgroundColor: colors.card, borderColor: colors.border },
              ]}
            >
              <View style={styles.inputRow}>
                <View
                  style={[styles.colorDot, { backgroundColor: '#EF4444' }]}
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
                  value={redName}
                  onChangeText={setRedName}
                  placeholder="Red Player"
                  placeholderTextColor={colors.border}
                  editable={selectedMode === 'multiplayer'}
                />
              </View>

              <View style={styles.inputRow}>
                <View
                  style={[styles.colorDot, { backgroundColor: '#1F2937' }]}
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
                  value={blackName}
                  onChangeText={setBlackName}
                  placeholder="Black Player"
                  placeholderTextColor={colors.border}
                  editable={selectedMode === 'multiplayer'}
                />
              </View>
            </Animated.View>

            <AnimatedTouchableOpacity
              entering={FadeInUp.delay(400)}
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
                style={styles.startButton}
              >
                <Text style={styles.startButtonText}>Start Game</Text>
              </LinearGradient>
            </AnimatedTouchableOpacity>
          </View>
        )}
      </ScrollView>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    marginBottom: 24,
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
    flex: 1,
  },
  contentContainer: {
    paddingHorizontal: 16,
    paddingBottom: 32,
  },
  modesContainer: {
    gap: 16,
  },
  namesContainer: {
    gap: 16,
  },
  sectionTitle: {
    fontSize: 18,
    fontFamily: 'SpaceGrotesk-Bold',
    marginBottom: 8,
  },
  modeCard: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 20,
    borderRadius: 24,
    gap: 16,
  },
  modeIconContainer: {
    width: 56,
    height: 56,
    borderRadius: 24,
    backgroundColor: 'rgba(255,255,255,0.2)',
    justifyContent: 'center',
    alignItems: 'center',
  },
  modeTextContainer: {
    flex: 1,
  },
  modeTitle: {
    fontSize: 18,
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
    gap: 16,
  },
  inputRow: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 12,
  },
  colorDot: {
    width: 24,
    height: 24,
    borderRadius: 12,
  },
  input: {
    flex: 1,
    height: 48,
    borderRadius: 9999,
    paddingHorizontal: 16,
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Regular',
    borderWidth: 1,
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
