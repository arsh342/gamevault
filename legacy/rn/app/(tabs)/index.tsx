import React, { useMemo } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  ScrollView,
} from 'react-native';
import { useRouter } from 'expo-router';
import { useThemeStore, getThemeColors } from '../../store/themeStore';
import Animated, {
  FadeIn,
  FadeInUp,
  FadeInDown,
} from 'react-native-reanimated';
import {
  Grid3x3,
  Disc,
  Dice6,
  Crown,
  Brain,
  Castle,
  Grip,
  Gamepad2,
  Hash,
  Type,
  Bomb,
  Circle,
  Search,
} from 'lucide-react-native';
import { LinearGradient } from 'expo-linear-gradient';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import BannerAdComponent from '../../components/BannerAdComponent';

const AnimatedTouchableOpacity =
  Animated.createAnimatedComponent(TouchableOpacity);

interface GameCardProps {
  title: string;
  description: string;
  icon: React.ReactNode;
  colors: [string, string];
  onPress: () => void;
  delay: number;
}

const GameCard = ({
  title,
  description,
  icon,
  colors,
  onPress,
  delay,
}: GameCardProps) => (
  <AnimatedTouchableOpacity
    entering={FadeInUp.delay(delay)}
    onPress={onPress}
    activeOpacity={0.85}
  >
    <LinearGradient
      colors={colors}
      start={{ x: 0, y: 0 }}
      end={{ x: 1, y: 1 }}
      style={styles.gameCard}
    >
      <View style={styles.gameIconContainer}>{icon}</View>
      <View style={styles.gameTextContainer}>
        <Text style={styles.gameTitle}>{title}</Text>
        <Text style={styles.gameDescription}>{description}</Text>
      </View>
    </LinearGradient>
  </AnimatedTouchableOpacity>
);

export default function Home() {
  const router = useRouter();
  const insets = useSafeAreaInsets();
  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = useMemo(
    () => getThemeColors(theme, { primaryColor, secondaryColor, accentColor }),
    [theme, primaryColor, secondaryColor, accentColor],
  );

  return (
    <ScrollView
      style={[styles.container, { backgroundColor: colors.background }]}
      contentContainerStyle={[
        styles.contentContainer,
        { paddingTop: insets.top + 20, paddingBottom: insets.bottom + 20 },
      ]}
    >
      <Animated.Text
        entering={FadeInUp.delay(100)}
        style={[styles.title, { color: colors.text }]}
      >
        GameVault
      </Animated.Text>

      <View style={styles.gamesGrid}>
        <GameCard
          title="Tic Tac Toe"
          description="Classic 3x3 strategy"
          icon={<Grid3x3 size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#6366F1', '#4F46E5']}
          onPress={() => router.push('/tictactoe')}
          delay={300}
        />

        <GameCard
          title="Connect 4"
          description="Get four in a row"
          icon={<Disc size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#EC4899', '#DB2777']}
          onPress={() => router.push('/connect4')}
          delay={400}
        />

        <GameCard
          title="Ludo"
          description="Race to the finish"
          icon={<Dice6 size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#F59E0B', '#D97706']}
          onPress={() => router.push('/ludo')}
          delay={500}
        />

        <GameCard
          title="Checkers"
          description="Classic board game"
          icon={<Crown size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#8B5CF6', '#7C3AED']}
          onPress={() => router.push('/checkers')}
          delay={600}
        />

        <GameCard
          title="Memory Match"
          description="Find the pairs"
          icon={<Brain size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#EF4444', '#DC2626']}
          onPress={() => router.push('/memory')}
          delay={700}
        />

        <GameCard
          title="Chess"
          description="The ultimate strategy"
          icon={<Castle size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#10B981', '#059669']}
          onPress={() => router.push('/chess')}
          delay={800}
        />

        <GameCard
          title="Dots & Boxes"
          description="Capture the squares"
          icon={<Grip size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#14B8A6', '#0D9488']}
          onPress={() => router.push('/dots-boxes')}
          delay={900}
        />

        <GameCard
          title="Sudoku"
          description="Number puzzle challenge"
          icon={<Hash size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#3B82F6', '#2563EB']}
          onPress={() => router.push('/sudoku' as any)}
          delay={1000}
        />

        <GameCard
          title="Tetris"
          description="Classic block puzzle"
          icon={<Gamepad2 size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#A855F7', '#9333EA']}
          onPress={() => router.push('/tetris' as any)}
          delay={1100}
        />

        <GameCard
          title="Wordle"
          description="Guess the 5-letter word"
          icon={<Type size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#22C55E', '#16A34A']}
          onPress={() => router.push('/wordle' as any)}
          delay={1200}
        />

        <GameCard
          title="Minesweeper"
          description="Clear the minefield"
          icon={<Bomb size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#6B7280', '#4B5563']}
          onPress={() => router.push('/minesweeper' as any)}
          delay={1300}
        />

        <GameCard
          title="Word Search"
          description="Find hidden words"
          icon={<Search size={36} color="#fff" strokeWidth={2.5} />}
          colors={['#F97316', '#EA580C']}
          onPress={() => router.push('/word-search' as any)}
          delay={1400}
        />
      </View>

      <Animated.View
        entering={FadeInDown.delay(600)}
        style={styles.adContainer}
      >
        <BannerAdComponent />
      </Animated.View>
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
  },
  contentContainer: {
    alignItems: 'center',
    paddingHorizontal: 20,
  },
  title: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 36,
    marginBottom: 60,
  },
  subtitle: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 16,
    marginBottom: 32,
  },
  gamesGrid: {
    width: '100%',
    maxWidth: 400,
    gap: 16,
  },
  gameCard: {
    flexDirection: 'row',
    alignItems: 'center',
    padding: 20,
    borderRadius: 24,
    minHeight: 100,
  },
  gameIconContainer: {
    width: 64,
    height: 64,
    borderRadius: 32,
    backgroundColor: 'rgba(255,255,255,0.2)',
    justifyContent: 'center',
    alignItems: 'center',
    marginRight: 16,
  },
  gameTextContainer: {
    flex: 1,
  },
  gameTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 22,
    color: '#fff',
    marginBottom: 4,
  },
  gameDescription: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 14,
    color: 'rgba(255,255,255,0.85)',
  },
  adContainer: {
    marginTop: 32,
    width: '100%',
    alignItems: 'center',
  },
});
