import React, { useEffect, useCallback, useMemo } from 'react';
import {
  View,
  Text,
  TouchableOpacity,
  StyleSheet,
  SafeAreaView,
  Dimensions,
} from 'react-native';
import { useRouter } from 'expo-router';
import { Ionicons } from '@expo/vector-icons';
import Animated, {
  useAnimatedStyle,
  useSharedValue,
  withRepeat,
  withTiming,
  withSequence,
  FadeIn,
} from 'react-native-reanimated';
import Svg, { Polygon } from 'react-native-svg';
import {
  useLudoStore,
  COLORS,
  PlayerColor,
  plot1Data,
  plot2Data,
  plot3Data,
  plot4Data,
  safeSpots,
  starSpots,
  COLOR_TO_PLAYER,
  getPlayerNoFromId,
  canPieceMove,
  PlayerPiece,
} from '../store/ludoStore';
import { useThemeStore, getThemeColors } from '../store/themeStore';

const { width: SCREEN_WIDTH } = Dimensions.get('window');
const BOARD_SIZE = Math.min(SCREEN_WIDTH - 48, 380);
const CELL_SIZE = BOARD_SIZE / 15;
const POCKET_SIZE = CELL_SIZE * 6;
const PATH_WIDTH = CELL_SIZE * 3;

const getPieceColor = (pieceId: string): PlayerColor => {
  const prefix = pieceId[0];
  if (prefix === 'A') return 'red';
  if (prefix === 'B') return 'green';
  if (prefix === 'C') return 'yellow';
  return 'blue';
};

interface CellProps {
  cellId: number;
  color: string;
  allPieces: PlayerPiece[];
  isSelectable: (pieceId: string) => boolean;
  onPiecePress: (pieceId: string) => void;
}

const Cell: React.FC<CellProps> = React.memo(
  ({ cellId, color, allPieces, isSelectable, onPiecePress }) => {
    const isSafeSpot = safeSpots.includes(cellId);
    const isStarSpot = starSpots.includes(cellId);
    const piecesOnCell = allPieces.filter(
      (p) => p.pos === cellId && p.travelCount < 57,
    );
    const backgroundColor = isSafeSpot ? color : COLORS.white;

    return (
      <View style={[styles.cell, { backgroundColor }]}>
        {isStarSpot && <Text style={styles.starIcon}>⭐</Text>}
        {piecesOnCell.map((piece, index) => {
          const pieceColor = COLORS[getPieceColor(piece.id)];
          const canSelect = isSelectable(piece.id);
          const scale = piecesOnCell.length === 1 ? 1 : 0.7;
          const translateX =
            piecesOnCell.length === 1 ? 0 : index % 2 === 0 ? -6 : 6;
          const translateY = piecesOnCell.length === 1 ? 0 : index < 2 ? -6 : 6;

          return (
            <TouchableOpacity
              key={piece.id}
              disabled={!canSelect}
              onPress={() => onPiecePress(piece.id)}
              style={[
                styles.pieceContainer,
                { transform: [{ scale }, { translateX }, { translateY }] },
              ]}
            >
              <View style={[styles.piece, { backgroundColor: pieceColor }]}>
                {canSelect && (
                  <View
                    style={[styles.pieceHighlight, { borderColor: '#fff' }]}
                  />
                )}
              </View>
            </TouchableOpacity>
          );
        })}
      </View>
    );
  },
);

interface HorizontalPathProps {
  cells: number[];
  color: string;
  allPieces: PlayerPiece[];
  isSelectable: (pieceId: string) => boolean;
  onPiecePress: (pieceId: string) => void;
}

const HorizontalPath: React.FC<HorizontalPathProps> = React.memo(
  ({ cells, color, allPieces, isSelectable, onPiecePress }) => {
    const groupedCells = useMemo(() => {
      const groups = [];
      for (let i = 0; i < cells.length; i += 6) {
        groups.push(cells.slice(i, i + 6));
      }
      return groups;
    }, [cells]);

    return (
      <View style={styles.horizontalPath}>
        {groupedCells.map((group, idx) => (
          <View key={idx} style={styles.cellRow}>
            {group.map((cellId) => (
              <Cell
                key={cellId}
                cellId={cellId}
                color={color}
                allPieces={allPieces}
                isSelectable={isSelectable}
                onPiecePress={onPiecePress}
              />
            ))}
          </View>
        ))}
      </View>
    );
  },
);

interface VerticalPathProps {
  cells: number[];
  color: string;
  allPieces: PlayerPiece[];
  isSelectable: (pieceId: string) => boolean;
  onPiecePress: (pieceId: string) => void;
}

const VerticalPath: React.FC<VerticalPathProps> = React.memo(
  ({ cells, color, allPieces, isSelectable, onPiecePress }) => {
    const groupedCells = useMemo(() => {
      const groups = [];
      for (let i = 0; i < cells.length; i += 3) {
        groups.push(cells.slice(i, i + 3));
      }
      return groups;
    }, [cells]);

    return (
      <View style={styles.verticalPath}>
        {groupedCells.map((group, idx) => (
          <View key={idx} style={styles.cellRow}>
            {group.map((cellId) => (
              <Cell
                key={cellId}
                cellId={cellId}
                color={color}
                allPieces={allPieces}
                isSelectable={isSelectable}
                onPiecePress={onPiecePress}
              />
            ))}
          </View>
        ))}
      </View>
    );
  },
);

interface FourTriangleProps {
  size: number;
}

const FourTriangle: React.FC<FourTriangleProps> = React.memo(({ size }) => {
  return (
    <View style={styles.fourTriangle}>
      <Svg height={size} width={size}>
        <Polygon
          points={`0,0 ${size / 2},${size / 2} ${size},0`}
          fill={COLORS.yellow}
        />
        <Polygon
          points={`${size},0 ${size},${size} ${size / 2},${size / 2}`}
          fill={COLORS.blue}
        />
        <Polygon
          points={`0,${size} ${size / 2},${size / 2} ${size},${size}`}
          fill={COLORS.red}
        />
        <Polygon
          points={`0,0 ${size / 2},${size / 2} 0,${size}`}
          fill={COLORS.green}
        />
      </Svg>
    </View>
  );
});

interface PocketProps {
  color: PlayerColor;
  pieces: PlayerPiece[];
  isSelectable: boolean;
  onPiecePress: (pieceId: string) => void;
}

const Pocket: React.FC<PocketProps> = React.memo(
  ({ color, pieces, isSelectable, onPiecePress }) => {
    const piecesAtHome = pieces.filter((p) => p.pos === 0);

    return (
      <View style={[styles.pocket, { backgroundColor: COLORS[color] }]}>
        <View style={styles.pocketInner}>
          <View style={styles.pocketRow}>
            {[0, 1].map((idx) => (
              <View
                key={idx}
                style={[styles.pocketSlot, { backgroundColor: COLORS[color] }]}
              >
                {piecesAtHome[idx] && (
                  <TouchableOpacity
                    disabled={!isSelectable}
                    onPress={() => onPiecePress(piecesAtHome[idx].id)}
                  >
                    <View
                      style={[
                        styles.pocketPiece,
                        isSelectable && styles.pocketPieceSelectable,
                      ]}
                    >
                      <View
                        style={[
                          styles.pocketPieceInner,
                          { backgroundColor: COLORS[color] },
                        ]}
                      />
                    </View>
                  </TouchableOpacity>
                )}
              </View>
            ))}
          </View>
          <View style={styles.pocketRow}>
            {[2, 3].map((idx) => (
              <View
                key={idx}
                style={[styles.pocketSlot, { backgroundColor: COLORS[color] }]}
              >
                {piecesAtHome[idx] && (
                  <TouchableOpacity
                    disabled={!isSelectable}
                    onPress={() => onPiecePress(piecesAtHome[idx].id)}
                  >
                    <View
                      style={[
                        styles.pocketPiece,
                        isSelectable && styles.pocketPieceSelectable,
                      ]}
                    >
                      <View
                        style={[
                          styles.pocketPieceInner,
                          { backgroundColor: COLORS[color] },
                        ]}
                      />
                    </View>
                  </TouchableOpacity>
                )}
              </View>
            ))}
          </View>
        </View>
      </View>
    );
  },
);

interface DiceProps {
  value: number;
  isRolling: boolean;
  disabled: boolean;
  onPress: () => void;
  color: PlayerColor;
}

const Dice: React.FC<DiceProps> = React.memo(
  ({ value, isRolling, disabled, onPress, color }) => {
    const rotation = useSharedValue(0);

    useEffect(() => {
      if (isRolling) {
        rotation.value = withRepeat(
          withSequence(
            withTiming(360, { duration: 200 }),
            withTiming(0, { duration: 0 }),
          ),
          3,
          false,
        );
      }
    }, [isRolling]);

    const animatedStyle = useAnimatedStyle(() => ({
      transform: [{ rotate: `${rotation.value}deg` }] as const,
    }));

    const dotPositions: Record<
      number,
      Array<{ top?: string; left?: string; right?: string; bottom?: string }>
    > = {
      1: [{ top: '42%', left: '42%' }],
      2: [
        { top: '18%', left: '18%' },
        { bottom: '18%', right: '18%' },
      ],
      3: [
        { top: '18%', left: '18%' },
        { top: '42%', left: '42%' },
        { bottom: '18%', right: '18%' },
      ],
      4: [
        { top: '18%', left: '18%' },
        { top: '18%', right: '18%' },
        { bottom: '18%', left: '18%' },
        { bottom: '18%', right: '18%' },
      ],
      5: [
        { top: '18%', left: '18%' },
        { top: '18%', right: '18%' },
        { top: '42%', left: '42%' },
        { bottom: '18%', left: '18%' },
        { bottom: '18%', right: '18%' },
      ],
      6: [
        { top: '15%', left: '18%' },
        { top: '15%', right: '18%' },
        { top: '42%', left: '18%' },
        { top: '42%', right: '18%' },
        { bottom: '15%', left: '18%' },
        { bottom: '15%', right: '18%' },
      ],
    };

    return (
      <TouchableOpacity
        onPress={onPress}
        disabled={disabled || isRolling}
        activeOpacity={0.8}
      >
        <Animated.View
          style={[
            styles.dice,
            { borderColor: COLORS[color] },
            animatedStyle,
            disabled && styles.diceDisabled,
          ]}
        >
          {dotPositions[value]?.map((pos, idx) => (
            <View key={idx} style={[styles.diceDot, pos as any]} />
          ))}
        </Animated.View>
      </TouchableOpacity>
    );
  },
);

export default function LudoGameScreen() {
  const router = useRouter();
  const { theme } = useThemeStore();
  const isDarkMode = theme === 'dark';

  const {
    players,
    currentPlayerIndex,
    diceValue,
    isDiceRolled,
    isRolling,
    pileSelectionPlayer,
    cellSelectionPlayer,
    touchDiceBlock,
    winner,
    fireworks,
    rollDice,
    handlePieceMove,
    resetGame,
  } = useLudoStore();

  const currentPlayer = players[currentPlayerIndex];

  useEffect(() => {
    if (currentPlayer?.isAI && !winner && !isRolling && !touchDiceBlock) {
      const timeout = setTimeout(() => rollDice(), 1000);
      return () => clearTimeout(timeout);
    }
  }, [currentPlayerIndex, winner, isRolling, touchDiceBlock]);

  const allPieces = useMemo(() => players.flatMap((p) => p.pieces), [players]);

  const handleCellPiecePress = useCallback(
    (pieceId: string) => {
      const playerNo = getPlayerNoFromId(pieceId);
      const playerIndex = players.findIndex(
        (p) => COLOR_TO_PLAYER[p.color] === playerNo,
      );
      const piece = players[playerIndex].pieces.find((p) => p.id === pieceId);
      if (piece && cellSelectionPlayer === playerIndex)
        handlePieceMove(pieceId, piece.pos);
    },
    [cellSelectionPlayer, players, handlePieceMove],
  );

  const handlePocketPiecePress = useCallback(
    (pieceId: string) => {
      const playerNo = getPlayerNoFromId(pieceId);
      const playerIndex = players.findIndex(
        (p) => COLOR_TO_PLAYER[p.color] === playerNo,
      );
      if (pileSelectionPlayer === playerIndex && diceValue === 6)
        handlePieceMove(pieceId, 0);
    },
    [pileSelectionPlayer, diceValue, players, handlePieceMove],
  );

  const isSelectableForCell = useCallback(
    (pieceId: string): boolean => {
      const playerNo = getPlayerNoFromId(pieceId);
      const playerIndex = players.findIndex(
        (p) => COLOR_TO_PLAYER[p.color] === playerNo,
      );
      const piece = players[playerIndex].pieces.find((p) => p.id === pieceId);
      if (!piece || piece.pos === 0 || cellSelectionPlayer !== playerIndex)
        return false;
      return canPieceMove(piece, diceValue, playerNo);
    },
    [cellSelectionPlayer, diceValue, players],
  );

  const getPlayerByColor = (color: PlayerColor) =>
    players.find((p) => p.color === color);
  const triangleSize = PATH_WIDTH;

  const backgroundColor = isDarkMode ? '#121212ff' : '#f5f5f5';
  const textColor = isDarkMode ? '#ffffff' : '#121212ff';

  return (
    <SafeAreaView style={[styles.container, { backgroundColor }]}>
      <View style={styles.header}>
        <TouchableOpacity
          onPress={() => router.back()}
          style={styles.backButton}
        >
          <Ionicons name="arrow-back" size={24} color={textColor} />
        </TouchableOpacity>
        <Text style={[styles.headerTitle, { color: textColor }]}>Ludo</Text>
        <TouchableOpacity onPress={resetGame} style={styles.resetButton}>
          <Ionicons name="refresh" size={24} color={textColor} />
        </TouchableOpacity>
      </View>

      <View
        style={[
          styles.playerIndicator,
          { backgroundColor: COLORS[currentPlayer.color] },
        ]}
      >
        <Text style={styles.playerIndicatorText}>
          {currentPlayer.name}'s Turn
        </Text>
      </View>

      <View style={styles.boardWrapper}>
        <View style={[styles.board, { width: BOARD_SIZE, height: BOARD_SIZE }]}>
          <View style={styles.boardRow}>
            <Pocket
              color="green"
              pieces={getPlayerByColor('green')?.pieces || []}
              isSelectable={
                pileSelectionPlayer ===
                  players.findIndex((p) => p.color === 'green') &&
                diceValue === 6
              }
              onPiecePress={handlePocketPiecePress}
            />
            <VerticalPath
              cells={plot2Data}
              color={COLORS.yellow}
              allPieces={allPieces}
              isSelectable={isSelectableForCell}
              onPiecePress={handleCellPiecePress}
            />
            <Pocket
              color="yellow"
              pieces={getPlayerByColor('yellow')?.pieces || []}
              isSelectable={
                pileSelectionPlayer ===
                  players.findIndex((p) => p.color === 'yellow') &&
                diceValue === 6
              }
              onPiecePress={handlePocketPiecePress}
            />
          </View>

          <View style={styles.boardRowMiddle}>
            <HorizontalPath
              cells={plot1Data}
              color={COLORS.green}
              allPieces={allPieces}
              isSelectable={isSelectableForCell}
              onPiecePress={handleCellPiecePress}
            />
            <FourTriangle size={triangleSize} />
            <HorizontalPath
              cells={plot3Data}
              color={COLORS.blue}
              allPieces={allPieces}
              isSelectable={isSelectableForCell}
              onPiecePress={handleCellPiecePress}
            />
          </View>

          <View style={styles.boardRow}>
            <Pocket
              color="red"
              pieces={getPlayerByColor('red')?.pieces || []}
              isSelectable={
                pileSelectionPlayer ===
                  players.findIndex((p) => p.color === 'red') && diceValue === 6
              }
              onPiecePress={handlePocketPiecePress}
            />
            <VerticalPath
              cells={plot4Data}
              color={COLORS.red}
              allPieces={allPieces}
              isSelectable={isSelectableForCell}
              onPiecePress={handleCellPiecePress}
            />
            <Pocket
              color="blue"
              pieces={getPlayerByColor('blue')?.pieces || []}
              isSelectable={
                pileSelectionPlayer ===
                  players.findIndex((p) => p.color === 'blue') &&
                diceValue === 6
              }
              onPiecePress={handlePocketPiecePress}
            />
          </View>
        </View>
      </View>

      <View style={styles.diceContainer}>
        <Dice
          value={diceValue}
          isRolling={isRolling}
          disabled={touchDiceBlock || winner !== null || currentPlayer.isAI}
          onPress={rollDice}
          color={currentPlayer.color}
        />
      </View>

      {winner && (
        <Animated.View
          entering={FadeIn.duration(300)}
          style={styles.winnerOverlay}
        >
          <View
            style={[
              styles.winnerCard,
              { backgroundColor: isDarkMode ? '#121212ff' : '#fff' },
            ]}
          >
            <Text style={[styles.winnerTitle, { color: COLORS[winner] }]}>
              Winner!
            </Text>
            <Text style={[styles.winnerName, { color: textColor }]}>
              {players.find((p) => p.color === winner)?.name}
            </Text>
            <View style={styles.winnerButtons}>
              <TouchableOpacity
                style={[styles.winnerButton, { backgroundColor: COLORS.green }]}
                onPress={resetGame}
              >
                <Text style={styles.winnerButtonText}>Play Again</Text>
              </TouchableOpacity>
              <TouchableOpacity
                style={[styles.winnerButton, { backgroundColor: COLORS.blue }]}
                onPress={() => router.back()}
              >
                <Text style={styles.winnerButtonText}>Exit</Text>
              </TouchableOpacity>
            </View>
          </View>
        </Animated.View>
      )}
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  container: { flex: 1 },
  header: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    paddingVertical: 8,
    marginTop: 40,
  },
  backButton: {
    padding: 8,
    borderColor: '#333',
    borderWidth: 2,
    borderRadius: 24,
  },
  headerTitle: { fontSize: 20, fontWeight: 'bold' },
  resetButton: {
    padding: 8,
    borderColor: '#333',
    borderWidth: 2,
    borderRadius: 24,
  },
  playerIndicator: {
    paddingVertical: 8,
    paddingHorizontal: 20,
    borderRadius: 20,
    alignSelf: 'center',
    marginTop: 10,
    marginBottom: 15,
  },
  playerIndicatorText: { color: '#fff', fontWeight: 'bold', fontSize: 16 },
  boardWrapper: { flex: 1, alignItems: 'center', justifyContent: 'center' },
  board: { backgroundColor: '#ccc', flexDirection: 'column' },
  boardRow: { flexDirection: 'row', height: POCKET_SIZE },
  boardRowMiddle: { flexDirection: 'row', height: PATH_WIDTH },
  pocket: {
    width: POCKET_SIZE,
    height: POCKET_SIZE,
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: 0.5,
    borderColor: '#333',
  },
  emptyPocket: {
    width: POCKET_SIZE,
    height: POCKET_SIZE,
    backgroundColor: '#ccc',
  },
  pocketInner: {
    width: '70%',
    height: '70%',
    backgroundColor: COLORS.white,
    borderRadius: 8,
    padding: 10,
    justifyContent: 'space-around',
  },
  pocketRow: {
    flexDirection: 'row',
    justifyContent: 'space-around',
    flex: 1,
    alignItems: 'center',
  },
  pocketSlot: {
    width: CELL_SIZE * 1.4,
    height: CELL_SIZE * 1.4,
    borderRadius: CELL_SIZE * 0.7,
    alignItems: 'center',
    justifyContent: 'center',
  },
  pocketPiece: {
    width: CELL_SIZE * 1.2,
    height: CELL_SIZE * 1.2,
    borderRadius: CELL_SIZE * 0.6,
    backgroundColor: '#fff',
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: 2,
    borderColor: 'rgba(0,0,0,0.2)',
  },
  pocketPieceSelectable: {
    borderWidth: 3,
    borderColor: '#fff',
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 2 },
    shadowOpacity: 0.4,
    shadowRadius: 4,
    elevation: 5,
  },
  pocketPieceInner: {
    width: CELL_SIZE * 0.6,
    height: CELL_SIZE * 0.6,
    borderRadius: CELL_SIZE * 0.3,
  },
  horizontalPath: {
    width: POCKET_SIZE,
    height: PATH_WIDTH,
    backgroundColor: COLORS.white,
  },
  verticalPath: {
    width: PATH_WIDTH,
    height: POCKET_SIZE,
    backgroundColor: COLORS.white,
  },
  cellRow: { flexDirection: 'row', flex: 1 },
  cell: {
    width: CELL_SIZE,
    height: CELL_SIZE,
    borderWidth: StyleSheet.hairlineWidth,
    borderColor: '#999',
    alignItems: 'center',
    justifyContent: 'center',
  },
  starIcon: { fontSize: CELL_SIZE * 0.5 },
  pieceContainer: { position: 'absolute', zIndex: 99 },
  piece: {
    width: CELL_SIZE * 0.75,
    height: CELL_SIZE * 0.75,
    borderRadius: CELL_SIZE * 0.375,
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: 2,
    borderColor: '#333',
  },
  pieceHighlight: {
    position: 'absolute',
    width: CELL_SIZE,
    height: CELL_SIZE,
    borderRadius: CELL_SIZE * 0.5,
    borderWidth: 2,
  },
  fourTriangle: {
    width: PATH_WIDTH,
    height: PATH_WIDTH,
    backgroundColor: COLORS.white,
    alignItems: 'center',
    justifyContent: 'center',
    borderWidth: 0.5,
    borderColor: '#333',
  },
  diceContainer: {
    paddingVertical: 60,
    alignItems: 'center',
    justifyContent: 'center',
  },
  dice: {
    width: 60,
    height: 60,
    backgroundColor: '#fff',
    borderRadius: 10,
    borderWidth: 3,
    position: 'relative',
    shadowColor: '#000',
    shadowOffset: { width: 0, height: 3 },
    shadowOpacity: 0.3,
    shadowRadius: 4,
    elevation: 6,
  },
  diceDisabled: { opacity: 0.5 },
  diceDot: {
    position: 'absolute',
    width: 10,
    height: 10,
    backgroundColor: '#333',
    borderRadius: 5,
  },
  diceValue: { marginTop: 8, fontSize: 24, fontWeight: 'bold' },
  winnerOverlay: {
    ...StyleSheet.absoluteFillObject,
    backgroundColor: 'rgba(0,0,0,0.7)',
    alignItems: 'center',
    justifyContent: 'center',
    zIndex: 100,
  },
  winnerCard: {
    width: '80%',
    padding: 24,
    borderRadius: 20,
    alignItems: 'center',
  },
  fireworksEmoji: { fontSize: 60, marginBottom: 16 },
  winnerTitle: { fontSize: 28, fontWeight: 'bold', marginBottom: 8 },
  winnerName: { fontSize: 22, fontWeight: '600', marginBottom: 24 },
  winnerButtons: { flexDirection: 'row', gap: 16 },
  winnerButton: {
    paddingVertical: 12,
    paddingHorizontal: 24,
    borderRadius: 12,
  },
  winnerButtonText: { color: '#fff', fontSize: 16, fontWeight: 'bold' },
});
