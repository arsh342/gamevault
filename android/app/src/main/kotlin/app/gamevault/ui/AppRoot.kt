package app.gamevault.ui
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.ui.anagramrush.AnagramRushScreen
import app.gamevault.ui.anagramrush.AnagramRushViewModel
import app.gamevault.ui.backgammon.BackgammonScreen
import app.gamevault.ui.backgammon.BackgammonViewModel
import app.gamevault.ui.battleship.BattleshipScreen
import app.gamevault.ui.battleship.BattleshipViewModel
import app.gamevault.ui.blackjack.BlackjackScreen
import app.gamevault.ui.blackjack.BlackjackViewModel
import app.gamevault.ui.blockblast.BlockBlastScreen
import app.gamevault.ui.blockblast.BlockBlastViewModel
import app.gamevault.ui.breakout.BreakoutScreen
import app.gamevault.ui.breakout.BreakoutViewModel
import app.gamevault.ui.cardbluff.CardBluffScreen
import app.gamevault.ui.cardbluff.CardBluffViewModel
import app.gamevault.ui.checkers.CheckersScreen
import app.gamevault.ui.checkers.CheckersViewModel
import app.gamevault.ui.chess.ChessScreen
import app.gamevault.ui.chess.ChessViewModel
import app.gamevault.ui.components.BottomEdgeFade
import app.gamevault.ui.components.FloatingTabBar
import app.gamevault.ui.components.LocalGameId
import app.gamevault.ui.components.LocalGameDockRegistration
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.TopEdgeFade
import app.gamevault.ui.components.rememberGameDockRegistration
import app.gamevault.ui.connections.ConnectionsScreen
import app.gamevault.ui.connections.ConnectionsViewModel
import app.gamevault.ui.crazyeights.CrazyEightsScreen
import app.gamevault.ui.crazyeights.CrazyEightsViewModel
import app.gamevault.ui.dicepoker.DicePokerScreen
import app.gamevault.ui.dicepoker.DicePokerViewModel
import app.gamevault.ui.dominoes.DominoesScreen
import app.gamevault.ui.dominoes.DominoesViewModel
import app.gamevault.ui.doodlejump.DoodleJumpScreen
import app.gamevault.ui.doodlejump.DoodleJumpViewModel
import app.gamevault.ui.dotsboxes.DotsBoxesScreen
import app.gamevault.ui.dotsboxes.DotsBoxesViewModel
import app.gamevault.ui.emojiguess.EmojiGuessScreen
import app.gamevault.ui.emojiguess.EmojiGuessViewModel
import app.gamevault.ui.farkle.FarkleScreen
import app.gamevault.ui.farkle.FarkleViewModel
import app.gamevault.ui.fifteenpuzzle.FifteenPuzzleScreen
import app.gamevault.ui.fifteenpuzzle.FifteenPuzzleViewModel
import app.gamevault.ui.flappy.FlappyScreen
import app.gamevault.ui.flappy.FlappyViewModel
import app.gamevault.ui.flow.FlowScreen
import app.gamevault.ui.flow.FlowViewModel
import app.gamevault.ui.fourinarow.FourInARowScreen
import app.gamevault.ui.fourinarow.FourInARowViewModel
import app.gamevault.ui.freecell.FreeCellScreen
import app.gamevault.ui.freecell.FreeCellViewModel
import app.gamevault.ui.ginrummy.GinRummyScreen
import app.gamevault.ui.ginrummy.GinRummyViewModel
import app.gamevault.ui.gofish.GoFishScreen
import app.gamevault.ui.gofish.GoFishViewModel
import app.gamevault.ui.gomoku.GomokuScreen
import app.gamevault.ui.gomoku.GomokuViewModel
import app.gamevault.ui.hangman.HangmanScreen
import app.gamevault.ui.hangman.HangmanViewModel
import app.gamevault.ui.hanoi.HanoiScreen
import app.gamevault.ui.hanoi.HanoiViewModel
import app.gamevault.ui.higherlower.HigherLowerScreen
import app.gamevault.ui.higherlower.HigherLowerViewModel
import app.gamevault.ui.home.HomeScreen
import app.gamevault.ui.klondike.KlondikeScreen
import app.gamevault.ui.klondike.KlondikeViewModel
import app.gamevault.ui.liarsdice.LiarsDiceScreen
import app.gamevault.ui.liarsdice.LiarsDiceViewModel
import app.gamevault.ui.lightsout.LightsOutScreen
import app.gamevault.ui.lightsout.LightsOutViewModel
import app.gamevault.ui.ludo.LudoScreen
import app.gamevault.ui.ludo.LudoViewModel
import app.gamevault.ui.mahjongsolitaire.MahjongSolitaireScreen
import app.gamevault.ui.mahjongsolitaire.MahjongSolitaireViewModel
import app.gamevault.ui.mancala.MancalaScreen
import app.gamevault.ui.mancala.MancalaViewModel
import app.gamevault.ui.mastermind.MastermindScreen
import app.gamevault.ui.mastermind.MastermindViewModel
import app.gamevault.ui.match3swap.Match3SwapScreen
import app.gamevault.ui.match3swap.Match3SwapViewModel
import app.gamevault.ui.ninemensmorris.NineMensMorrisScreen
import app.gamevault.ui.ninemensmorris.NineMensMorrisViewModel
import app.gamevault.ui.nonogram.NonogramScreen
import app.gamevault.ui.nonogram.NonogramViewModel
import app.gamevault.ui.numberguess.NumberGuessScreen
import app.gamevault.ui.numberguess.NumberGuessViewModel
import app.gamevault.ui.onitama.OnitamaScreen
import app.gamevault.ui.onitama.OnitamaViewModel
import app.gamevault.ui.pegsolitaire.PegSolitaireScreen
import app.gamevault.ui.pegsolitaire.PegSolitaireViewModel
import app.gamevault.ui.pig.PigScreen
import app.gamevault.ui.pig.PigViewModel
import app.gamevault.ui.puzzle.PuzzleViewModel
import app.gamevault.ui.puzzle.crossword.CrosswordScreen
import app.gamevault.ui.puzzle.memory.MemoryScreen
import app.gamevault.ui.puzzle.minesweeper.MinesweeperScreen
import app.gamevault.ui.puzzle.sudoku.SudokuScreen
import app.gamevault.ui.puzzle.wordsearch.WordSearchScreen
import app.gamevault.ui.quoridor.QuoridorScreen
import app.gamevault.ui.quoridor.QuoridorViewModel
import app.gamevault.ui.reactionsprint.ReactionSprintScreen
import app.gamevault.ui.reactionsprint.ReactionSprintViewModel
import app.gamevault.ui.reversi.ReversiScreen
import app.gamevault.ui.reversi.ReversiViewModel
import app.gamevault.ui.setgame.SetGameScreen
import app.gamevault.ui.setgame.SetGameViewModel
import app.gamevault.ui.settings.SettingsScreen
import app.gamevault.ui.simon.SimonScreen
import app.gamevault.ui.simon.SimonViewModel
import app.gamevault.ui.snake.SnakeScreen
import app.gamevault.ui.snake.SnakeViewModel
import app.gamevault.ui.sokoban.SokobanScreen
import app.gamevault.ui.sokoban.SokobanViewModel
import app.gamevault.ui.spellingbee.SpellingBeeScreen
import app.gamevault.ui.spellingbee.SpellingBeeViewModel
import app.gamevault.ui.stacker.StackerScreen
import app.gamevault.ui.stacker.StackerViewModel
import app.gamevault.ui.stackfall.StackfallScreen
import app.gamevault.ui.stackfall.StackfallViewModel
import app.gamevault.ui.stats.StatsScreen
import app.gamevault.ui.tangram.TangramScreen
import app.gamevault.ui.tangram.TangramViewModel
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.tictactoe.TicTacToeScreen
import app.gamevault.ui.tictactoe.TicTacToeViewModel
import app.gamevault.ui.tile2048.Tile2048Screen
import app.gamevault.ui.tile2048.Tile2048ViewModel
import app.gamevault.ui.tripeaks.TriPeaksScreen
import app.gamevault.ui.tripeaks.TriPeaksViewModel
import app.gamevault.ui.ultimatetictactoe.UltimateTicTacToeScreen
import app.gamevault.ui.ultimatetictactoe.UltimateTicTacToeViewModel
import app.gamevault.ui.videopoker.VideoPokerScreen
import app.gamevault.ui.videopoker.VideoPokerViewModel
import app.gamevault.ui.watersort.WaterSortScreen
import app.gamevault.ui.watersort.WaterSortViewModel
import app.gamevault.ui.whackamole.WhackamoleScreen
import app.gamevault.ui.whackamole.WhackamoleViewModel
import app.gamevault.ui.wordhunch.WordHunchScreen
import app.gamevault.ui.wordhunch.WordHunchViewModel
import app.gamevault.ui.wordladder.WordLadderScreen
import app.gamevault.ui.wordladder.WordLadderViewModel
import app.gamevault.ui.wordscramble.WordScrambleScreen
import app.gamevault.ui.wordscramble.WordScrambleViewModel
import app.gamevault.ui.yahtzee.YahtzeeScreen
import app.gamevault.ui.yahtzee.YahtzeeViewModel
import dev.chrisbanes.haze.hazeSource

@Composable
fun AppRoot(
    app: GameVaultApp,
    nav: NavViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                // The activity's registry, forwarded into by each ActiveGame
                // under its per-instance key so game-VM handles survive death.
                NavViewModel(
                    createSavedStateHandle(),
                    this[SAVED_STATE_REGISTRY_OWNER_KEY]?.savedStateRegistry,
                )
            }
        },
    ),
) {
    val game by nav.game.collectAsStateWithLifecycle()
    val reduceMotion = LocalReduceMotion.current
    // Hoisted above AnimatedContent: this composable never leaves composition
    // when a game opens (TopLevel/HomeScreen do), so Home's scroll position
    // survives closing a game and tab switches. rememberLazyGridState is
    // saveable (LazyGridState.Saver), so it also survives process death.
    val homeGridState = rememberLazyGridState()

    AnimatedContent(
        targetState = game,
        transitionSpec = {
            if (reduceMotion) {
                (fadeIn(tween(Tokens.Motion.quickMs)) togetherWith fadeOut(tween(Tokens.Motion.quickMs))) using
                    SizeTransform(clip = false)
            } else if (targetState != null) {
                // Opening a game: it slides in from the right (+ fade)
                // over the fading-out top level.
                (
                    slideInHorizontally(
                        animationSpec = tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing),
                    ) { it } +
                        fadeIn(tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
                    ) togetherWith
                    fadeOut(tween(Tokens.Motion.quickMs)) using
                    SizeTransform(clip = false)
            } else {
                // Closing back to the top level: the game slides out to
                // the right (+ fade) as the top level fades in.
                fadeIn(tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing)) togetherWith
                    (
                        slideOutHorizontally(
                            animationSpec = tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing),
                        ) { it } +
                            fadeOut(tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
                        ) using
                    SizeTransform(clip = false)
            }
        },
        label = "screen",
    ) { active ->
        if (active == null) {
            TopLevel(app, nav, homeGridState)
        } else {
            BackHandler { nav.closeGame() }
            androidx.compose.material3.Surface(
                Modifier.fillMaxSize(),
                color = androidx.compose.material3.MaterialTheme.colorScheme.background,
            ) {
                CompositionLocalProvider(
                    LocalGameId provides active.setup.gameId,
                    LocalGameDockRegistration provides rememberGameDockRegistration(),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        // Route by the stable game id; ids without a screen never get here (see GameScreens).
                        when (GameScreens.route(active.setup.gameId)) {
                            GameScreenRoute.TicTacToe -> {
                                val vm: TicTacToeViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = TicTacToeViewModel.factory(app, active.setup),
                                )
                                TicTacToeScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.FourInARow -> {
                                val vm: FourInARowViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = FourInARowViewModel.factory(app, active.setup),
                                )
                                FourInARowScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Checkers -> {
                                val vm: CheckersViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = CheckersViewModel.factory(app, active.setup),
                                )
                                CheckersScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.DotsBoxes -> {
                                val vm: DotsBoxesViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = DotsBoxesViewModel.factory(app, active.setup),
                                )
                                DotsBoxesScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Chess -> {
                                val vm: ChessViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = ChessViewModel.factory(app, active.setup),
                                )
                                ChessScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Ludo -> {
                                val vm: LudoViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = LudoViewModel.factory(app, active.setup),
                                )
                                LudoScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Reversi -> {
                                val vm: ReversiViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = ReversiViewModel.factory(app, active.setup),
                                )
                                ReversiScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Gomoku -> {
                                val vm: GomokuViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = GomokuViewModel.factory(app, active.setup),
                                )
                                GomokuScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Mancala -> {
                                val vm: MancalaViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = MancalaViewModel.factory(app, active.setup),
                                )
                                MancalaScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Pig -> {
                                val vm: PigViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = PigViewModel.factory(app, active.setup),
                                )
                                PigScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Crossword -> {
                                val vm: PuzzleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = PuzzleViewModel.factory(app, active.setup),
                                )
                                CrosswordScreen(
                                    vm,
                                    active.setup,
                                    app.feedback,
                                    nav::closeGame,
                                ) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.WordSearch -> {
                                val vm: PuzzleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = PuzzleViewModel.factory(app, active.setup),
                                )
                                WordSearchScreen(
                                    vm,
                                    active.setup,
                                    app.feedback,
                                    nav::closeGame,
                                ) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Minesweeper -> {
                                val vm: PuzzleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = PuzzleViewModel.factory(app, active.setup),
                                )
                                MinesweeperScreen(
                                    vm,
                                    active.setup,
                                    app.feedback,
                                    nav::closeGame,
                                ) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Memory -> {
                                val vm: PuzzleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = PuzzleViewModel.factory(app, active.setup),
                                )
                                MemoryScreen(
                                    vm,
                                    active.setup,
                                    app.feedback,
                                    nav::closeGame,
                                ) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Sudoku -> {
                                val vm: PuzzleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = PuzzleViewModel.factory(app, active.setup),
                                )
                                SudokuScreen(
                                    vm,
                                    active.setup,
                                    app.feedback,
                                    nav::closeGame,
                                ) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.WordHunch -> {
                                val vm: WordHunchViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = WordHunchViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                WordHunchScreen(vm, active.setup, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Stackfall -> {
                                val vm: StackfallViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = StackfallViewModel.factory(app, active.setup),
                                )
                                StackfallScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Hanoi -> {
                                val vm: HanoiViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = HanoiViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                HanoiScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Tiles2048 -> {
                                val vm: Tile2048ViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = Tile2048ViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                Tile2048Screen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.NineMensMorris -> {
                                val vm: NineMensMorrisViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = NineMensMorrisViewModel.factory(app, active.setup),
                                )
                                NineMensMorrisScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Backgammon -> {
                                val vm: BackgammonViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = BackgammonViewModel.factory(app, active.setup),
                                )
                                BackgammonScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.UltimateTicTacToe -> {
                                val vm: UltimateTicTacToeViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = UltimateTicTacToeViewModel.factory(app, active.setup),
                                )
                                UltimateTicTacToeScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Hangman -> {
                                val vm: HangmanViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = HangmanViewModel.factory(app, active.setup),
                                )
                                HangmanScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Blackjack -> {
                                val vm: BlackjackViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = BlackjackViewModel.factory(app, active.setup),
                                )
                                BlackjackScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Farkle -> {
                                val vm: FarkleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = FarkleViewModel.factory(app, active.setup),
                                )
                                FarkleScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Nonogram -> {
                                val vm: NonogramViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = NonogramViewModel.factory(app, active.setup),
                                )
                                NonogramScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.LightsOut -> {
                                val vm: LightsOutViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = LightsOutViewModel.factory(app, active.setup),
                                )
                                LightsOutScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.PegSolitaire -> {
                                val vm: PegSolitaireViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = PegSolitaireViewModel.factory(app, active.setup),
                                )
                                PegSolitaireScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.FifteenPuzzle -> {
                                val vm: FifteenPuzzleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = FifteenPuzzleViewModel.factory(app, active.setup),
                                )
                                FifteenPuzzleScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Flow -> {
                                val vm: FlowViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = FlowViewModel.factory(app, active.setup),
                                )
                                FlowScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.WordScramble -> {
                                val vm: WordScrambleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = WordScrambleViewModel.factory(app, active.setup),
                                )
                                WordScrambleScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.WordLadder -> {
                                val vm: WordLadderViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = WordLadderViewModel.factory(app, active.setup),
                                )
                                WordLadderScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.GoFish -> {
                                val vm: GoFishViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = GoFishViewModel.factory(app, active.setup),
                                )
                                GoFishScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.CrazyEights -> {
                                val vm: CrazyEightsViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = CrazyEightsViewModel.factory(app, active.setup),
                                )
                                CrazyEightsScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Mastermind -> {
                                val vm: MastermindViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = MastermindViewModel.factory(app, active.setup),
                                )
                                MastermindScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Yahtzee -> {
                                val vm: YahtzeeViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = YahtzeeViewModel.factory(app, active.setup),
                                )
                                YahtzeeScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.LiarsDice -> {
                                val vm: LiarsDiceViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = LiarsDiceViewModel.factory(app, active.setup),
                                )
                                LiarsDiceScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.CardBluff -> {
                                val vm: CardBluffViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = CardBluffViewModel.factory(app, active.setup),
                                )
                                CardBluffScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.SetGame -> {
                                val vm: SetGameViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = SetGameViewModel.factory(app, active.setup),
                                )
                                SetGameScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Klondike -> {
                                val vm: KlondikeViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = KlondikeViewModel.factory(app, active.setup),
                                )
                                KlondikeScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.FreeCell -> {
                                val vm: FreeCellViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = FreeCellViewModel.factory(app, active.setup),
                                )
                                FreeCellScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Simon -> {
                                val vm: SimonViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = SimonViewModel.factory(app, active.setup),
                                )
                                SimonScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.ReactionSprint -> {
                                val vm: ReactionSprintViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = ReactionSprintViewModel.factory(app, active.setup),
                                )
                                ReactionSprintScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.WhackAMole -> {
                                val vm: WhackamoleViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = WhackamoleViewModel.factory(app, active.setup),
                                )
                                WhackamoleScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Snake -> {
                                val vm: SnakeViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = SnakeViewModel.factory(app, active.setup),
                                )
                                SnakeScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Stacker -> {
                                val vm: StackerViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = StackerViewModel.factory(app, active.setup),
                                )
                                StackerScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Flappy -> {
                                val vm: FlappyViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = FlappyViewModel.factory(app, active.setup),
                                )
                                FlappyScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Breakout -> {
                                val vm: BreakoutViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = BreakoutViewModel.factory(app, active.setup),
                                )
                                BreakoutScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.NumberGuess -> {
                                val vm: NumberGuessViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = NumberGuessViewModel.factory(app, active.setup),
                                )
                                NumberGuessScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.HigherOrLower -> {
                                val vm: HigherLowerViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = HigherLowerViewModel.factory(app, active.setup),
                                )
                                HigherLowerScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Sokoban -> {
                                val vm: SokobanViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = SokobanViewModel.factory(app, active.setup),
                                )
                                SokobanScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.TriPeaks -> {
                                val vm: TriPeaksViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = TriPeaksViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                TriPeaksScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Dominoes -> {
                                val vm: DominoesViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = DominoesViewModel.factory(app, active.setup),
                                )
                                DominoesScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.DicePoker -> {
                                val vm: DicePokerViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = DicePokerViewModel.factory(app, active.setup),
                                )
                                DicePokerScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Tangram -> {
                                val vm: TangramViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = TangramViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                TangramScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.AnagramRush -> {
                                val vm: AnagramRushViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = AnagramRushViewModel.factory(app, active.setup),
                                )
                                AnagramRushScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.BlockBlast -> {
                                val vm: BlockBlastViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = BlockBlastViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                BlockBlastScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Connections -> {
                                val vm: ConnectionsViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = ConnectionsViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                ConnectionsScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.WaterSort -> {
                                val vm: WaterSortViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = WaterSortViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                WaterSortScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Battleship -> {
                                val vm: BattleshipViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = BattleshipViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                BattleshipScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Match3Swap -> {
                                val vm: Match3SwapViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = Match3SwapViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                Match3SwapScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.GinRummy -> {
                                val vm: GinRummyViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = GinRummyViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                GinRummyScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Quoridor -> {
                                val vm: QuoridorViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = QuoridorViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                QuoridorScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.SpellingBee -> {
                                val vm: SpellingBeeViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = SpellingBeeViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                SpellingBeeScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.EmojiGuess -> {
                                val vm: EmojiGuessViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = EmojiGuessViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                EmojiGuessScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.VideoPoker -> {
                                val vm: VideoPokerViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = VideoPokerViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                VideoPokerScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.Onitama -> {
                                val vm: OnitamaViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = OnitamaViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                OnitamaScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.MahjongSolitaire -> {
                                val vm: MahjongSolitaireViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = MahjongSolitaireViewModel.factory(app, active.setup, nav.savedStateHandle),
                                )
                                MahjongSolitaireScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            GameScreenRoute.DoodleJump -> {
                                val vm: DoodleJumpViewModel = viewModel(
                                    viewModelStoreOwner = active,
                                    factory = DoodleJumpViewModel.factory(app, active.setup),
                                )
                                DoodleJumpScreen(vm, app.feedback, nav::closeGame) { nav.reopenSetup(active.setup.gameId) }
                            }

                            null -> LaunchedEffect(active) { nav.closeGame() }
                        }
                        TopEdgeFade(
                            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                                .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 16.dp),
                        )
                        BottomEdgeFade(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 48.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopLevel(app: GameVaultApp, nav: NavViewModel, homeGridState: LazyGridState) {
    val tab by nav.tab.collectAsStateWithLifecycle()
    val tabReduceMotion = LocalReduceMotion.current
    // Bumped by the bottom/rail Search button; Home scrolls to top on
    // each change and requests focus on its search field, so the typing
    // cursor shows and the keyboard pops up ready to type (see HomeScreen).
    var searchRequests by rememberSaveable { mutableIntStateOf(0) }
    if (tab != TopDestination.Games) BackHandler { nav.select(TopDestination.Games) }
    // Floating capsule tab bar (Pods/One UI style) overlays scrolling
    // content: content is the haze source, the bar blurs it behind the pill.
    // Screens reserve their own bottom scroll clearance.
    val hazeState = dev.chrisbanes.haze.rememberHazeState()
    androidx.compose.material3.Surface(
        Modifier.fillMaxSize(),
        color = androidx.compose.material3.MaterialTheme.colorScheme.background,
    ) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().hazeSource(hazeState)) {
                // Directional slide between tabs (was a crossfade, before
                // that an abrupt when{} swap); same token durations as the
                // game open/close transition above. Forward (toward
                // Settings) enters from the right and exits left; backward
                // is the mirror image.
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        if (tabReduceMotion) {
                            fadeIn(tween(Tokens.Motion.quickMs)) togetherWith fadeOut(tween(Tokens.Motion.quickMs))
                        } else if (targetState.ordinal > initialState.ordinal) {
                            (
                                slideInHorizontally(
                                    animationSpec = tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing),
                                ) { it } +
                                    fadeIn(tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
                                ) togetherWith
                                (
                                    slideOutHorizontally(
                                        animationSpec = tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing),
                                    ) { -it } +
                                        fadeOut(tween(Tokens.Motion.quickMs))
                                    )
                        } else {
                            (
                                slideInHorizontally(
                                    animationSpec = tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing),
                                ) { -it } +
                                    fadeIn(tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing))
                                ) togetherWith
                                (
                                    slideOutHorizontally(
                                        animationSpec = tween(Tokens.Motion.standardMs, easing = FastOutSlowInEasing),
                                    ) { it } +
                                        fadeOut(tween(Tokens.Motion.quickMs))
                                    )
                        }
                    },
                    label = "tab",
                ) { dest ->
                    when (dest) {
                        TopDestination.Games -> HomeScreen(app = app, nav = nav, searchRequest = searchRequests, gridState = homeGridState)
                        TopDestination.Stats -> StatsScreen(app = app)
                        TopDestination.Settings -> SettingsScreen(app = app)
                    }
                }
            }
            TopEdgeFade(
                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 16.dp),
            )
            run {
                // Nav inset + 20dp max: only the gesture-bar sliver and the
                // dock pill's bottom edge fade. A taller zone (was +72dp)
                // washed covers resting at the screen bottom to the
                // background colour. Home's own bottom content padding
                // (118dp + gap + nav inset) still provides scroll clearance.
                BottomEdgeFade(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .height(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 20.dp),
                )
            }
            run {
                FloatingTabBar(
                    selected = tab,
                    onSelect = nav::select,
                    hazeState = hazeState,
                    onSearchClick = {
                        if (tab != TopDestination.Games) nav.select(TopDestination.Games)
                        searchRequests++
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                        .padding(bottom = 2.dp),
                )
            }
        }
    }
}
