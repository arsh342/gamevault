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
import { useChessStore } from '../store/chessStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';
import Animated, { FadeInUp, FadeInLeft } from 'react-native-reanimated';
import { ArrowLeft, Cpu, Users, ChevronRight } from 'lucide-react-native';
import { LinearGradient } from 'expo-linear-gradient';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

type GameMode = 'ai' | 'local';

export default function ChessSetup() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { setMode, setPlayerNames, resetGame, initialize } = useChessStore();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();

  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  const [gameMode, setGameModeState] = useState<GameMode>('ai');
  const [whiteName, setWhiteName] = useState('');
  const [blackName, setBlackName] = useState('');

  const handleStartGame = async () => {
    await initialize();
    setMode(gameMode);
    setPlayerNames({
      white: whiteName || 'Player 1',
      black: gameMode === 'ai' ? 'AI' : blackName || 'Player 2',
    });
    resetGame();
    router.push('/chess-game');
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
          Chess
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
            onPress={() => setGameModeState('ai')}
            style={[
              styles.modeCard,
              gameMode === 'ai' && styles.modeCardActive,
            ]}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={
                gameMode === 'ai'
                  ? ['#10B981', '#059669']
                  : [colors.card, colors.card]
              }
              style={styles.modeGradient}
            >
              <Cpu size={32} color={gameMode === 'ai' ? '#fff' : colors.text} />
              <Text
                style={[
                  styles.modeName,
                  { color: gameMode === 'ai' ? '#fff' : colors.text },
                ]}
              >
                vs AI
              </Text>
            </LinearGradient>
          </AnimatedTouchableOpacity>

          <AnimatedTouchableOpacity
            entering={FadeInUp.delay(500)}
            onPress={() => setGameModeState('local')}
            style={[
              styles.modeCard,
              gameMode === 'local' && styles.modeCardActive,
            ]}
            activeOpacity={0.8}
          >
            <LinearGradient
              colors={
                gameMode === 'local'
                  ? ['#10B981', '#059669']
                  : [colors.card, colors.card]
              }
              style={styles.modeGradient}
            >
              <Users
                size={32}
                color={gameMode === 'local' ? '#fff' : colors.text}
              />
              <Text
                style={[
                  styles.modeName,
                  { color: gameMode === 'local' ? '#fff' : colors.text },
                ]}
              >
                Local 2P
              </Text>
            </LinearGradient>
          </AnimatedTouchableOpacity>
        </View>

        <Animated.Text
          entering={FadeInUp.delay(600)}
          style={[styles.sectionTitle, { color: colors.text, marginTop: 24 }]}
        >
          Player Names
        </Animated.Text>

        <Animated.View
          entering={FadeInUp.delay(700)}
          style={[
            styles.inputRow,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <View
            style={[
              styles.colorDot,
              {
                backgroundColor: '#F5F5F5',
                borderColor: '#1F2937',
                borderWidth: 2,
              },
            ]}
          />
          <TextInput
            style={[styles.input, { color: colors.text }]}
            placeholder="White (Player 1)"
            placeholderTextColor={colors.text + '80'}
            value={whiteName}
            onChangeText={setWhiteName}
          />
        </Animated.View>

        <Animated.View
          entering={FadeInUp.delay(800)}
          style={[
            styles.inputRow,
            { backgroundColor: colors.card, borderColor: colors.border },
          ]}
        >
          <View style={[styles.colorDot, { backgroundColor: '#1F2937' }]} />
          <TextInput
            style={[styles.input, { color: colors.text }]}
            placeholder={gameMode === 'ai' ? 'AI' : 'Black (Player 2)'}
            placeholderTextColor={colors.text + '80'}
            value={blackName}
            onChangeText={setBlackName}
            editable={gameMode !== 'ai'}
          />
        </Animated.View>

        <AnimatedTouchableOpacity
          entering={FadeInUp.delay(900)}
          onPress={handleStartGame}
          style={styles.startButton}
          activeOpacity={0.8}
        >
          <LinearGradient
            colors={['#10B981', '#059669']}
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
    paddingVertical: 24,
    alignItems: 'center',
    gap: 8,
  },
  modeName: {
    fontSize: 16,
    fontFamily: 'SpaceGrotesk-Bold',
    textAlign: 'center',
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
