import React, { useState, useEffect } from 'react';
import {
  View,
  Text,
  StyleSheet,
  Platform,
  FlatList,
  ScrollView,
  TouchableOpacity,
  ListRenderItemInfo,
} from 'react-native';
import { useGameStore, GameHistory } from '../../store/gameStore';
import { useConnect4Store } from '../../store/connect4Store';
import { useLudoStore } from '../../store/ludoStore';
import { useCheckersStore } from '../../store/checkersStore';
import { useMemoryStore } from '../../store/memoryStore';
import { useChessStore } from '../../store/chessStore';
import { useDotsBoxesStore } from '../../store/dotsBoxesStore';
import { useSudokuStore } from '../../store/sudokuStore';
import { useTetrisStore } from '../../store/tetrisStore';
import { useWordleStore } from '../../store/wordleStore';
import { useMinesweeperStore } from '../../store/minesweeperStore';
import { useWordSearchStore } from '../../store/wordSearchStore';
import Animated, { FadeIn } from 'react-native-reanimated';
import { useThemeStore, getThemeColors } from '../../store/themeStore';
import BannerAdComponent from '../../components/BannerAdComponent';

const indexToCoordinate = (index: number): string => {
  const row = Math.floor(index / 3);
  const col = index % 3;
  return `${String.fromCharCode(65 + row)}${col + 1}`;
};

export default function Leaderboard() {
  const { scores, gameHistory, deleteHistoryItem } = useGameStore();
  const { scores: connect4Scores } = useConnect4Store();
  const { scores: ludoScores } = useLudoStore();
  const { scores: checkersScores } = useCheckersStore();
  const { bestScores: memoryScores } = useMemoryStore();
  const { scores: chessScores } = useChessStore();
  const { scores: dotsBoxesScores } = useDotsBoxesStore();
  const { scores: sudokuScores } = useSudokuStore();
  const {
    highScore: tetrisHighScore,
    lines: tetrisLines,
    level: tetrisLevel,
  } = useTetrisStore();
  const { stats: wordleStats } = useWordleStore();
  const { stats: minesweeperStats } = useMinesweeperStore();
  const {
    gamesPlayed: wordSearchPlayed,
    gamesWon: wordSearchWon,
    bestTime: wordSearchBestTime,
  } = useWordSearchStore();

  const { theme, primaryColor, secondaryColor, accentColor } = useThemeStore();
  const colors = getThemeColors(theme, {
    primaryColor,
    secondaryColor,
    accentColor,
  });

  // Track expanded state for each history card by index
  // const [expandedIndices, setExpandedIndices] = useState<
  //   Record<number, boolean>
  // >({});
  // const toggleExpanded = (index: number) => {
  //   setExpandedIndices((prev) => ({ ...prev, [index]: !prev[index] }));
  // };

  const renderScores = () => {
    return (
      <View
        style={[
          styles.section,
          {
            backgroundColor: colors.card,
            borderColor: colors.border,
            shadowColor: colors.shadow,
          },
        ]}
      >
        <Text style={[styles.sectionTitle, { color: colors.text }]}>
          Game Scores
        </Text>

        {/* Tic Tac Toe */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#3B82F6' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>
              Tic Tac Toe
            </Text>
          </View>
          <View style={styles.scoreContainer}>
            <View style={styles.scoreSection}>
              <Text style={[styles.scoreSectionTitle, { color: colors.text }]}>
                Single
              </Text>
              <View style={styles.scoreRow}>
                <Text style={[styles.scoreText, { color: colors.text }]}>
                  X: {scores.single.X}
                </Text>
                <Text style={[styles.scoreText, { color: colors.text }]}>
                  O: {scores.single.O}
                </Text>
              </View>
            </View>
            <View
              style={[styles.scoreDivider, { backgroundColor: colors.border }]}
            />
            <View style={styles.scoreSection}>
              <Text style={[styles.scoreSectionTitle, { color: colors.text }]}>
                Multi
              </Text>
              <View style={styles.scoreRow}>
                <Text style={[styles.scoreText, { color: colors.text }]}>
                  X: {scores.multi.X}
                </Text>
                <Text style={[styles.scoreText, { color: colors.text }]}>
                  O: {scores.multi.O}
                </Text>
              </View>
            </View>
          </View>
        </View>

        {/* Connect 4 */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#EC4899' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>Connect 4</Text>
          </View>
          <View style={styles.scoreContainer}>
            <View style={styles.scoreSection}>
              <Text style={[styles.scoreSectionTitle, { color: colors.text }]}>
                vs AI
              </Text>
              <View style={styles.scoreRow}>
                <Text style={[styles.scoreText, { color: '#EF4444' }]}>
                  🔴 {connect4Scores.ai.Red}
                </Text>
                <Text style={[styles.scoreText, { color: '#EAB308' }]}>
                  🟡 {connect4Scores.ai.Yellow}
                </Text>
              </View>
            </View>
            <View
              style={[styles.scoreDivider, { backgroundColor: colors.border }]}
            />
            <View style={styles.scoreSection}>
              <Text style={[styles.scoreSectionTitle, { color: colors.text }]}>
                Multi
              </Text>
              <View style={styles.scoreRow}>
                <Text style={[styles.scoreText, { color: '#EF4444' }]}>
                  🔴 {connect4Scores.multiplayer.Red}
                </Text>
                <Text style={[styles.scoreText, { color: '#EAB308' }]}>
                  🟡 {connect4Scores.multiplayer.Yellow}
                </Text>
              </View>
            </View>
          </View>
        </View>

        {/* Ludo */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#F59E0B' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>Ludo</Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: '#EF4444' }]}>
              🔴 {ludoScores.red}
            </Text>
            <Text style={[styles.scoreText, { color: '#22C55E' }]}>
              🟢 {ludoScores.green}
            </Text>
            <Text style={[styles.scoreText, { color: '#EAB308' }]}>
              🟡 {ludoScores.yellow}
            </Text>
            <Text style={[styles.scoreText, { color: '#3B82F6' }]}>
              🔵 {ludoScores.blue}
            </Text>
          </View>
        </View>

        {/* Checkers */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#8B5CF6' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>Checkers</Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: '#EF4444' }]}>
              Red: {checkersScores.red}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Black: {checkersScores.black}
            </Text>
          </View>
        </View>

        {/* Chess */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#10B981' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>Chess</Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              ⬜ White: {chessScores.white}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              ⬛ Black: {chessScores.black}
            </Text>
          </View>
        </View>

        {/* Dots & Boxes */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#14B8A6' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>
              Dots & Boxes
            </Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: '#3B82F6' }]}>
              🔵 Blue: {dotsBoxesScores.blue}
            </Text>
            <Text style={[styles.scoreText, { color: '#EF4444' }]}>
              🔴 Red: {dotsBoxesScores.red}
            </Text>
          </View>
        </View>

        {/* Memory Match */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#EF4444' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>
              Memory Match (Best Moves)
            </Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Easy: {memoryScores.easy || '-'}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Medium: {memoryScores.medium || '-'}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Hard: {memoryScores.hard || '-'}
            </Text>
          </View>
        </View>

        {/* Sudoku */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#3B82F6' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>
              Sudoku (Best Times)
            </Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Easy:{' '}
              {sudokuScores.easy.best
                ? `${Math.floor(sudokuScores.easy.best / 60)}:${(sudokuScores.easy.best % 60).toString().padStart(2, '0')}`
                : '-'}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Med:{' '}
              {sudokuScores.medium.best
                ? `${Math.floor(sudokuScores.medium.best / 60)}:${(sudokuScores.medium.best % 60).toString().padStart(2, '0')}`
                : '-'}
            </Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Hard:{' '}
              {sudokuScores.hard.best
                ? `${Math.floor(sudokuScores.hard.best / 60)}:${(sudokuScores.hard.best % 60).toString().padStart(2, '0')}`
                : '-'}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Expert:{' '}
              {sudokuScores.expert.best
                ? `${Math.floor(sudokuScores.expert.best / 60)}:${(sudokuScores.expert.best % 60).toString().padStart(2, '0')}`
                : '-'}
            </Text>
          </View>
        </View>

        {/* Tetris */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#A855F7' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>Tetris</Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              High Score: {tetrisHighScore}
            </Text>
          </View>
        </View>

        {/* Wordle */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#22C55E' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>Wordle</Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Played: {wordleStats.played}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Won: {wordleStats.won}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Streak: {wordleStats.currentStreak}
            </Text>
          </View>
        </View>

        {/* Minesweeper */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#6B7280' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>
              Minesweeper
            </Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Easy: {minesweeperStats.easy.won}/{minesweeperStats.easy.played}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Med: {minesweeperStats.medium.won}/
              {minesweeperStats.medium.played}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Hard: {minesweeperStats.hard.won}/{minesweeperStats.hard.played}
            </Text>
          </View>
        </View>

        {/* Word Search */}
        <View
          style={[
            styles.card,
            {
              backgroundColor: colors.card,
              borderColor: colors.border,
              shadowColor: colors.shadow,
            },
          ]}
        >
          <View
            style={[
              styles.cardHeader,
              { borderBottomColor: colors.border, backgroundColor: '#F97316' },
            ]}
          >
            <Text style={[styles.cardTitle, { color: '#fff' }]}>
              Word Search
            </Text>
          </View>
          <View style={styles.scoreRow}>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Games Won: {wordSearchWon}/{wordSearchPlayed}
            </Text>
            <Text style={[styles.scoreText, { color: colors.text }]}>
              Best Time:{' '}
              {wordSearchBestTime !== null
                ? `${Math.floor(wordSearchBestTime / 60)}:${(wordSearchBestTime % 60).toString().padStart(2, '0')}`
                : '--:--'}
            </Text>
          </View>
        </View>
      </View>
    );
  };

  /*
  const renderHistoryItem = ({
    item,
    index,
  }: ListRenderItemInfo<GameHistory>) => {
    const expanded = !!expandedIndices[index];
    return (
      <View
        style={[
          styles.historyItem,
          {
            backgroundColor: colors.card,
            borderColor: colors.border,
            shadowColor: colors.shadow,
          },
        ]}
      >
        <View style={styles.deleteButtonWrapper}>
          <TouchableOpacity
            style={[
              styles.deleteButton,
              {
                borderColor: colors.accent,
                backgroundColor: colors.background,
              },
            ]}
            onPress={() => deleteHistoryItem(index)}
          >
            <Text
              style={{
                color: colors.accent,
                fontFamily: 'SpaceGrotesk-Bold',
                fontSize: 16,
              }}
            >
              Delete
            </Text>
          </TouchableOpacity>
        </View>
        <TouchableOpacity
          onPress={() => toggleExpanded(index)}
          style={styles.historyHeader}
        >
          <Text style={[styles.historyText, { color: colors.text }]}>
            {item.mode === 'single'
              ? `${item.playerXName} vs AI`
              : `${item.playerXName} vs ${item.playerOName}`}
          </Text>
          <Text style={[styles.historyText, { color: colors.text }]}>
            {item.winner === 'draw'
              ? "It's a draw!"
              : item.mode === 'single'
                ? `${
                    item.winner === item.playerChoice ? item.playerXName : 'AI'
                  } wins!`
                : `${
                    item.winner === 'X' ? item.playerXName : item.playerOName
                  } wins!`}
          </Text>
          <Text style={[styles.expandIcon, { opacity: 0 }]}>
            {expanded ? '▲' : '▼'}
          </Text>
        </TouchableOpacity>
        {item.timestamp && (
          <Text
            style={[styles.historyDate, { color: colors.text, opacity: 0.7 }]}
          >
            {new Date(item.timestamp).toLocaleString()}
          </Text>
        )}
        {expanded && (
          <>
            <Text
              style={[
                styles.historyText,
                styles.movesTitle,
                { color: colors.text },
              ]}
            >
              Moves:
            </Text>
            <View style={[styles.movesTable, { borderColor: colors.border }]}>
              <View
                style={[
                  styles.movesHeaderRow,
                  { borderBottomColor: colors.border },
                ]}
              >
                <Text style={[styles.movesHeaderText, { color: colors.text }]}>
                  Player
                </Text>
                <Text style={[styles.movesHeaderText, { color: colors.text }]}>
                  Position
                </Text>
              </View>
              {item.moves.map((move, moveIdx) => {
                const isLast = moveIdx === item.moves.length - 1;
                return (
                  <View
                    key={moveIdx}
                    style={[
                      styles.movesRow,
                      {
                        borderBottomColor: colors.border,
                        borderBottomWidth: isLast ? 0 : 1,
                      },
                    ]}
                  >
                    <Text style={[styles.movesCell, { color: colors.text }]}>
                      {move.player === 'X'
                        ? item.playerXName
                        : item.mode === 'single'
                          ? 'AI'
                          : item.playerOName}
                    </Text>
                    <Text style={[styles.movesCell, { color: colors.text }]}>
                      {indexToCoordinate(move.position)}
                    </Text>
                  </View>
                );
              })}
            </View>
          </>
        )}
      </View>
    );
  };
  */

  const renderHeader = () => (
    <>
      {/* Banner Ad below scores */}
      <View style={{ marginTop: 60 }}>
        <BannerAdComponent />
      </View>
      <Text style={[styles.title, { color: colors.text }]}>Leaderboard</Text>

      {renderScores()}
      {/* <Text style={[styles.title, { color: colors.text }]}>History</Text> */}
    </>
  );

  return (
    <Animated.View
      entering={FadeIn}
      style={[styles.container, { backgroundColor: colors.background }]}
    >
      <ScrollView
        showsVerticalScrollIndicator={false}
        contentContainerStyle={{ paddingBottom: 100 }}
      >
        {renderHeader()}
      </ScrollView>
      {/* History FlatList - commented out
      <FlatList
        data={gameHistory}
        renderItem={renderHistoryItem}
        keyExtractor={(_, index) => index.toString()}
        ListHeaderComponent={renderHeader}
        showsVerticalScrollIndicator={false}
        extraData={expandedIndices}
        contentContainerStyle={{ paddingBottom: 100 }}
      />
      */}
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  deleteButtonWrapper: {
    position: 'absolute',
    top: 8,
    right: 12,
    zIndex: 2,
  },
  container: {
    flex: 1,
    padding: 0,
    paddingTop: 0,
    paddingBottom: 30,
  },
  title: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 32,
    marginTop: 20,
    marginBottom: 20,
    textAlign: 'center',
  },
  section: {
    marginBottom: 10,
    borderRadius: 30,
    marginHorizontal: 10,
    padding: 15,
    paddingBottom: 2,
    borderWidth: 3,
    borderColor: '#263238',
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 4,
  },
  sectionTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 24,
    marginBottom: 15,
  },
  card: {
    marginBottom: 15,
    borderRadius: 20,
    borderWidth: 3,
    borderColor: '#263238',
    overflow: 'hidden',
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  cardHeader: {
    padding: 10,
    borderBottomWidth: 3,
    borderBottomColor: '#263238',
  },
  cardTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 18,
  },
  scoreRow: {
    flexDirection: 'row',
    justifyContent: 'space-around',
    padding: 15,
    flexWrap: 'wrap',
  },
  scoreText: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 16,
  },
  scoreContainer: {
    flexDirection: 'row',
  },
  scoreSection: {
    flex: 1,
    padding: 10,
  },
  scoreSectionTitle: {
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 14,
    textAlign: 'center',
    marginBottom: 8,
  },
  scoreDivider: {
    width: 1,
    backgroundColor: '#E5E7EB',
  },
  historyItem: {
    padding: 15,
    marginVertical: 8,
    marginHorizontal: 10,
    borderRadius: 30,
    borderWidth: 3,
    shadowOffset: {
      width: 4,
      height: 4,
    },
    shadowOpacity: 1,
    shadowRadius: 0,
  },
  historyText: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 16,
    marginBottom: 5,
  },
  movesTitle: {
    marginTop: 10,
    marginBottom: 5,
    fontFamily: 'SpaceGrotesk-Bold',
    fontSize: 16,
  },
  movesTable: {
    borderWidth: 1,
    borderRadius: 20,
    marginBottom: 1,
  },
  movesHeaderRow: {
    flexDirection: 'row',
    borderBottomWidth: 1,
    paddingVertical: 8,
  },
  movesHeaderText: {
    flex: 1,
    fontSize: 14,
    textAlign: 'center',
  },
  movesRow: {
    flexDirection: 'row',
    borderBottomWidth: 1,
    paddingVertical: 6,
  },
  movesCell: {
    flex: 1,
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 14,
    textAlign: 'center',
  },
  historyDate: {
    fontFamily: 'SpaceGrotesk-Regular',
    fontSize: 14,
    opacity: 0.7,
    marginTop: 5,
  },
  deleteButton: {
    paddingVertical: 4,
    paddingHorizontal: 12,
    borderRadius: 16,
    borderWidth: 2,
    alignSelf: 'flex-end',
    marginTop: 2,
    marginRight: 0,
    backgroundColor: 'transparent',
  },
  historyHeader: {
    paddingVertical: 8,
    paddingRight: 32,
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
  },
  expandIcon: {
    fontSize: 18,
    marginLeft: 8,
    color: '#888',
  },
});
