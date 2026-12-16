package app.gamevault.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.gamevault.R
import app.gamevault.ui.theme.Tokens
import dev.oneuiproject.oneui.R as OneUiR

/** Game id of the routed game screen, provided by AppRoot so the shared dock can show its rules. */
val LocalGameId = staticCompositionLocalOf<String?> { null }

/**
 * Structured how-to-play content for one game: the one-sentence [goalRes], the
 * numbered [stepsRes] (short imperative actions, in play order) and optional
 * [tipsRes] — rule nuances or version quirks worth knowing before starting.
 * All text is referenced by string resource id and resolved at composition.
 */
data class GameRulesData(
    @StringRes val titleRes: Int,
    @StringRes val goalRes: Int,
    val stepsRes: List<Int>,
    val tipsRes: List<Int> = emptyList(),
)

/** How-to-play content per game id. Every routed game (shelf/catalog id) must have an entry here. */
object GameRules {
    val rules: Map<String, GameRulesData> = mapOf(
        "tictactoe" to GameRulesData(
            titleRes = R.string.game_tictactoe,
            goalRes = R.string.rules_tictactoe_goal,
            stepsRes = listOf(
                R.string.rules_tictactoe_step_1,
                R.string.rules_tictactoe_step_2,
                R.string.rules_tictactoe_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_tictactoe_tip_1,
            ),
        ),
        "fourinarow" to GameRulesData(
            titleRes = R.string.game_fourinarow,
            goalRes = R.string.rules_fourinarow_goal,
            stepsRes = listOf(
                R.string.rules_fourinarow_step_1,
                R.string.rules_fourinarow_step_2,
                R.string.rules_fourinarow_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_fourinarow_tip_1,
            ),
        ),
        "checkers" to GameRulesData(
            titleRes = R.string.game_checkers,
            goalRes = R.string.rules_checkers_goal,
            stepsRes = listOf(
                R.string.rules_checkers_step_1,
                R.string.rules_checkers_step_2,
                R.string.rules_checkers_step_3,
                R.string.rules_checkers_step_4,
            ),
        ),
        "dotsboxes" to GameRulesData(
            titleRes = R.string.game_dotsboxes,
            goalRes = R.string.rules_dotsboxes_goal,
            stepsRes = listOf(
                R.string.rules_dotsboxes_step_1,
                R.string.rules_dotsboxes_step_2,
                R.string.rules_dotsboxes_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_dotsboxes_tip_1,
            ),
        ),
        "ludo" to GameRulesData(
            titleRes = R.string.game_ludo,
            goalRes = R.string.rules_ludo_goal,
            stepsRes = listOf(
                R.string.rules_ludo_step_1,
                R.string.rules_ludo_step_2,
                R.string.rules_ludo_step_3,
                R.string.rules_ludo_step_4,
            ),
        ),
        "chess" to GameRulesData(
            titleRes = R.string.game_chess,
            goalRes = R.string.rules_chess_goal,
            stepsRes = listOf(
                R.string.rules_chess_step_1,
                R.string.rules_chess_step_2,
                R.string.rules_chess_step_3,
                R.string.rules_chess_step_4,
            ),
        ),
        "reversi" to GameRulesData(
            titleRes = R.string.game_reversi,
            goalRes = R.string.rules_reversi_goal,
            stepsRes = listOf(
                R.string.rules_reversi_step_1,
                R.string.rules_reversi_step_2,
                R.string.rules_reversi_step_3,
                R.string.rules_reversi_step_4,
            ),
        ),
        "gomoku" to GameRulesData(
            titleRes = R.string.game_gomoku,
            goalRes = R.string.rules_gomoku_goal,
            stepsRes = listOf(
                R.string.rules_gomoku_step_1,
                R.string.rules_gomoku_step_2,
                R.string.rules_gomoku_step_3,
            ),
        ),
        "mancala" to GameRulesData(
            titleRes = R.string.game_mancala,
            goalRes = R.string.rules_mancala_goal,
            stepsRes = listOf(
                R.string.rules_mancala_step_1,
                R.string.rules_mancala_step_2,
                R.string.rules_mancala_step_3,
                R.string.rules_mancala_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_mancala_tip_1,
            ),
        ),
        "pig" to GameRulesData(
            titleRes = R.string.game_pig,
            goalRes = R.string.rules_pig_goal,
            stepsRes = listOf(
                R.string.rules_pig_step_1,
                R.string.rules_pig_step_2,
                R.string.rules_pig_step_3,
                R.string.rules_pig_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_pig_tip_1,
            ),
        ),
        "sudoku" to GameRulesData(
            titleRes = R.string.game_sudoku,
            goalRes = R.string.rules_sudoku_goal,
            stepsRes = listOf(
                R.string.rules_sudoku_step_1,
                R.string.rules_sudoku_step_2,
                R.string.rules_sudoku_step_3,
                R.string.rules_sudoku_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_sudoku_tip_1,
            ),
        ),
        "memory" to GameRulesData(
            titleRes = R.string.game_memory,
            goalRes = R.string.rules_memory_goal,
            stepsRes = listOf(
                R.string.rules_memory_step_1,
                R.string.rules_memory_step_2,
                R.string.rules_memory_step_3,
                R.string.rules_memory_step_4,
            ),
        ),
        "wordsearch" to GameRulesData(
            titleRes = R.string.game_wordsearch,
            goalRes = R.string.rules_wordsearch_goal,
            stepsRes = listOf(
                R.string.rules_wordsearch_step_1,
                R.string.rules_wordsearch_step_2,
                R.string.rules_wordsearch_step_3,
            ),
        ),
        "crossword" to GameRulesData(
            titleRes = R.string.game_crossword,
            goalRes = R.string.rules_crossword_goal,
            stepsRes = listOf(
                R.string.rules_crossword_step_1,
                R.string.rules_crossword_step_2,
                R.string.rules_crossword_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_crossword_tip_1,
            ),
        ),
        "minesweeper" to GameRulesData(
            titleRes = R.string.game_minesweeper,
            goalRes = R.string.rules_minesweeper_goal,
            stepsRes = listOf(
                R.string.rules_minesweeper_step_1,
                R.string.rules_minesweeper_step_2,
                R.string.rules_minesweeper_step_3,
                R.string.rules_minesweeper_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_minesweeper_tip_1,
            ),
        ),
        "wordhunch" to GameRulesData(
            titleRes = R.string.game_wordhunch,
            goalRes = R.string.rules_wordhunch_goal,
            stepsRes = listOf(
                R.string.rules_wordhunch_step_1,
                R.string.rules_wordhunch_step_2,
                R.string.rules_wordhunch_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_wordhunch_tip_1,
            ),
        ),
        "stackfall" to GameRulesData(
            titleRes = R.string.game_stackfall,
            goalRes = R.string.rules_stackfall_goal,
            stepsRes = listOf(
                R.string.rules_stackfall_step_1,
                R.string.rules_stackfall_step_2,
                R.string.rules_stackfall_step_3,
            ),
        ),
        "hanoi" to GameRulesData(
            titleRes = R.string.game_hanoi,
            goalRes = R.string.rules_hanoi_goal,
            stepsRes = listOf(
                R.string.rules_hanoi_step_1,
                R.string.rules_hanoi_step_2,
                R.string.rules_hanoi_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_hanoi_tip_1,
            ),
        ),
        "tile2048" to GameRulesData(
            titleRes = R.string.game_tile2048,
            goalRes = R.string.rules_tile2048_goal,
            stepsRes = listOf(
                R.string.rules_tile2048_step_1,
                R.string.rules_tile2048_step_2,
                R.string.rules_tile2048_step_3,
                R.string.rules_tile2048_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_tile2048_tip_1,
            ),
        ),
        "ninemensmorris" to GameRulesData(
            titleRes = R.string.game_ninemensmorris,
            goalRes = R.string.rules_ninemensmorris_goal,
            stepsRes = listOf(
                R.string.rules_ninemensmorris_step_1,
                R.string.rules_ninemensmorris_step_2,
                R.string.rules_ninemensmorris_step_3,
                R.string.rules_ninemensmorris_step_4,
                R.string.rules_ninemensmorris_step_5,
            ),
        ),
        "backgammon" to GameRulesData(
            titleRes = R.string.game_backgammon,
            goalRes = R.string.rules_backgammon_goal,
            stepsRes = listOf(
                R.string.rules_backgammon_step_1,
                R.string.rules_backgammon_step_2,
                R.string.rules_backgammon_step_3,
                R.string.rules_backgammon_step_4,
            ),
        ),
        "ultimatetictactoe" to GameRulesData(
            titleRes = R.string.game_ultimatetictactoe,
            goalRes = R.string.rules_ultimatetictactoe_goal,
            stepsRes = listOf(
                R.string.rules_ultimatetictactoe_step_1,
                R.string.rules_ultimatetictactoe_step_2,
                R.string.rules_ultimatetictactoe_step_3,
                R.string.rules_ultimatetictactoe_step_4,
            ),
        ),
        "hangman" to GameRulesData(
            titleRes = R.string.game_hangman,
            goalRes = R.string.rules_hangman_goal,
            stepsRes = listOf(
                R.string.rules_hangman_step_1,
                R.string.rules_hangman_step_2,
                R.string.rules_hangman_step_3,
            ),
        ),
        "blackjack" to GameRulesData(
            titleRes = R.string.game_blackjack,
            goalRes = R.string.rules_blackjack_goal,
            stepsRes = listOf(
                R.string.rules_blackjack_step_1,
                R.string.rules_blackjack_step_2,
                R.string.rules_blackjack_step_3,
                R.string.rules_blackjack_step_4,
            ),
        ),
        "farkle" to GameRulesData(
            titleRes = R.string.game_farkle,
            goalRes = R.string.rules_farkle_goal,
            stepsRes = listOf(
                R.string.rules_farkle_step_1,
                R.string.rules_farkle_step_2,
                R.string.rules_farkle_step_3,
                R.string.rules_farkle_step_4,
            ),
        ),
        "nonogram" to GameRulesData(
            titleRes = R.string.game_nonogram,
            goalRes = R.string.rules_nonogram_goal,
            stepsRes = listOf(
                R.string.rules_nonogram_step_1,
                R.string.rules_nonogram_step_2,
                R.string.rules_nonogram_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_nonogram_tip_1,
            ),
        ),
        "lightsout" to GameRulesData(
            titleRes = R.string.game_lightsout,
            goalRes = R.string.rules_lightsout_goal,
            stepsRes = listOf(
                R.string.rules_lightsout_step_1,
                R.string.rules_lightsout_step_2,
                R.string.rules_lightsout_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_lightsout_tip_1,
            ),
        ),
        "pegsolitaire" to GameRulesData(
            titleRes = R.string.game_pegsolitaire,
            goalRes = R.string.rules_pegsolitaire_goal,
            stepsRes = listOf(
                R.string.rules_pegsolitaire_step_1,
                R.string.rules_pegsolitaire_step_2,
                R.string.rules_pegsolitaire_step_3,
            ),
        ),
        "fifteenpuzzle" to GameRulesData(
            titleRes = R.string.game_fifteenpuzzle,
            goalRes = R.string.rules_fifteenpuzzle_goal,
            stepsRes = listOf(
                R.string.rules_fifteenpuzzle_step_1,
                R.string.rules_fifteenpuzzle_step_2,
                R.string.rules_fifteenpuzzle_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_fifteenpuzzle_tip_1,
            ),
        ),
        "flow" to GameRulesData(
            titleRes = R.string.game_flow,
            goalRes = R.string.rules_flow_goal,
            stepsRes = listOf(
                R.string.rules_flow_step_1,
                R.string.rules_flow_step_2,
                R.string.rules_flow_step_3,
                R.string.rules_flow_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_flow_tip_1,
            ),
        ),
        "wordscramble" to GameRulesData(
            titleRes = R.string.game_wordscramble,
            goalRes = R.string.rules_wordscramble_goal,
            stepsRes = listOf(
                R.string.rules_wordscramble_step_1,
                R.string.rules_wordscramble_step_2,
                R.string.rules_wordscramble_step_3,
            ),
        ),
        "wordladder" to GameRulesData(
            titleRes = R.string.game_wordladder,
            goalRes = R.string.rules_wordladder_goal,
            stepsRes = listOf(
                R.string.rules_wordladder_step_1,
                R.string.rules_wordladder_step_2,
                R.string.rules_wordladder_step_3,
            ),
        ),
        "gofish" to GameRulesData(
            titleRes = R.string.game_gofish,
            goalRes = R.string.rules_gofish_goal,
            stepsRes = listOf(
                R.string.rules_gofish_step_1,
                R.string.rules_gofish_step_2,
                R.string.rules_gofish_step_3,
                R.string.rules_gofish_step_4,
            ),
        ),
        "crazyeights" to GameRulesData(
            titleRes = R.string.game_crazyeights,
            goalRes = R.string.rules_crazyeights_goal,
            stepsRes = listOf(
                R.string.rules_crazyeights_step_1,
                R.string.rules_crazyeights_step_2,
                R.string.rules_crazyeights_step_3,
                R.string.rules_crazyeights_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_crazyeights_tip_1,
            ),
        ),
        "mastermind" to GameRulesData(
            titleRes = R.string.game_mastermind,
            goalRes = R.string.rules_mastermind_goal,
            stepsRes = listOf(
                R.string.rules_mastermind_step_1,
                R.string.rules_mastermind_step_2,
                R.string.rules_mastermind_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_mastermind_tip_1,
            ),
        ),
        "yahtzee" to GameRulesData(
            titleRes = R.string.game_yahtzee,
            goalRes = R.string.rules_yahtzee_goal,
            stepsRes = listOf(
                R.string.rules_yahtzee_step_1,
                R.string.rules_yahtzee_step_2,
                R.string.rules_yahtzee_step_3,
            ),
        ),
        "liarsdice" to GameRulesData(
            titleRes = R.string.game_liarsdice,
            goalRes = R.string.rules_liarsdice_goal,
            stepsRes = listOf(
                R.string.rules_liarsdice_step_1,
                R.string.rules_liarsdice_step_2,
                R.string.rules_liarsdice_step_3,
                R.string.rules_liarsdice_step_4,
            ),
        ),
        "cardbluff" to GameRulesData(
            titleRes = R.string.game_cardbluff,
            goalRes = R.string.rules_cardbluff_goal,
            stepsRes = listOf(
                R.string.rules_cardbluff_step_1,
                R.string.rules_cardbluff_step_2,
                R.string.rules_cardbluff_step_3,
                R.string.rules_cardbluff_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_cardbluff_tip_1,
                R.string.rules_cardbluff_tip_2,
                R.string.rules_cardbluff_tip_3,
            ),
        ),
        "setgame" to GameRulesData(
            titleRes = R.string.game_setgame,
            goalRes = R.string.rules_setgame_goal,
            stepsRes = listOf(
                R.string.rules_setgame_step_1,
                R.string.rules_setgame_step_2,
                R.string.rules_setgame_step_3,
            ),
        ),
        "klondike" to GameRulesData(
            titleRes = R.string.game_klondike,
            goalRes = R.string.rules_klondike_goal,
            stepsRes = listOf(
                R.string.rules_klondike_step_1,
                R.string.rules_klondike_step_2,
                R.string.rules_klondike_step_3,
                R.string.rules_klondike_step_4,
            ),
        ),
        "freecell" to GameRulesData(
            titleRes = R.string.game_freecell,
            goalRes = R.string.rules_freecell_goal,
            stepsRes = listOf(
                R.string.rules_freecell_step_1,
                R.string.rules_freecell_step_2,
                R.string.rules_freecell_step_3,
                R.string.rules_freecell_step_4,
            ),
        ),
        "simon" to GameRulesData(
            titleRes = R.string.game_simon,
            goalRes = R.string.rules_simon_goal,
            stepsRes = listOf(
                R.string.rules_simon_step_1,
                R.string.rules_simon_step_2,
                R.string.rules_simon_step_3,
                R.string.rules_simon_step_4,
            ),
        ),
        "reactionsprint" to GameRulesData(
            titleRes = R.string.game_reactionsprint,
            goalRes = R.string.rules_reactionsprint_goal,
            stepsRes = listOf(
                R.string.rules_reactionsprint_step_1,
                R.string.rules_reactionsprint_step_2,
                R.string.rules_reactionsprint_step_3,
                R.string.rules_reactionsprint_step_4,
            ),
        ),
        "whackamole" to GameRulesData(
            titleRes = R.string.game_whackamole,
            goalRes = R.string.rules_whackamole_goal,
            stepsRes = listOf(
                R.string.rules_whackamole_step_1,
                R.string.rules_whackamole_step_2,
                R.string.rules_whackamole_step_3,
            ),
        ),
        "snake" to GameRulesData(
            titleRes = R.string.game_snake,
            goalRes = R.string.rules_snake_goal,
            stepsRes = listOf(
                R.string.rules_snake_step_1,
                R.string.rules_snake_step_2,
                R.string.rules_snake_step_3,
            ),
        ),
        "stacker" to GameRulesData(
            titleRes = R.string.game_stacker,
            goalRes = R.string.rules_stacker_goal,
            stepsRes = listOf(
                R.string.rules_stacker_step_1,
                R.string.rules_stacker_step_2,
                R.string.rules_stacker_step_3,
                R.string.rules_stacker_step_4,
            ),
        ),
        "flappy" to GameRulesData(
            titleRes = R.string.game_flappy,
            goalRes = R.string.rules_flappy_goal,
            stepsRes = listOf(
                R.string.rules_flappy_step_1,
                R.string.rules_flappy_step_2,
                R.string.rules_flappy_step_3,
            ),
        ),
        "breakout" to GameRulesData(
            titleRes = R.string.game_breakout,
            goalRes = R.string.rules_breakout_goal,
            stepsRes = listOf(
                R.string.rules_breakout_step_1,
                R.string.rules_breakout_step_2,
                R.string.rules_breakout_step_3,
                R.string.rules_breakout_step_4,
            ),
        ),
        "numberguess" to GameRulesData(
            titleRes = R.string.game_numberguess,
            goalRes = R.string.rules_numberguess_goal,
            stepsRes = listOf(
                R.string.rules_numberguess_step_1,
                R.string.rules_numberguess_step_2,
                R.string.rules_numberguess_step_3,
            ),
        ),
        "higherorlower" to GameRulesData(
            titleRes = R.string.game_higherorlower,
            goalRes = R.string.rules_higherorlower_goal,
            stepsRes = listOf(
                R.string.rules_higherorlower_step_1,
                R.string.rules_higherorlower_step_2,
                R.string.rules_higherorlower_step_3,
                R.string.rules_higherorlower_step_4,
            ),
        ),
        "sokoban" to GameRulesData(
            titleRes = R.string.game_sokoban,
            goalRes = R.string.rules_sokoban_goal,
            stepsRes = listOf(
                R.string.rules_sokoban_step_1,
                R.string.rules_sokoban_step_2,
                R.string.rules_sokoban_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_sokoban_tip_1,
            ),
        ),
        "tripeaks" to GameRulesData(
            titleRes = R.string.game_tripeaks,
            goalRes = R.string.rules_tripeaks_goal,
            stepsRes = listOf(
                R.string.rules_tripeaks_step_1,
                R.string.rules_tripeaks_step_2,
                R.string.rules_tripeaks_step_3,
            ),
            tipsRes = listOf(
                R.string.rules_tripeaks_tip_1,
            ),
        ),
        "dominoes" to GameRulesData(
            titleRes = R.string.game_dominoes,
            goalRes = R.string.rules_dominoes_goal,
            stepsRes = listOf(
                R.string.rules_dominoes_step_1,
                R.string.rules_dominoes_step_2,
                R.string.rules_dominoes_step_3,
            ),
        ),
        "dicepoker" to GameRulesData(
            titleRes = R.string.game_dicepoker,
            goalRes = R.string.rules_dicepoker_goal,
            stepsRes = listOf(
                R.string.rules_dicepoker_step_1,
                R.string.rules_dicepoker_step_2,
                R.string.rules_dicepoker_step_3,
            ),
        ),
        "tangram" to GameRulesData(
            titleRes = R.string.game_tangram,
            goalRes = R.string.rules_tangram_goal,
            stepsRes = listOf(
                R.string.rules_tangram_step_1,
                R.string.rules_tangram_step_2,
                R.string.rules_tangram_step_3,
            ),
        ),
        "anagramrush" to GameRulesData(
            titleRes = R.string.game_anagramrush,
            goalRes = R.string.rules_anagramrush_goal,
            stepsRes = listOf(
                R.string.rules_anagramrush_step_1,
                R.string.rules_anagramrush_step_2,
                R.string.rules_anagramrush_step_3,
            ),
        ),
        "blockblast" to GameRulesData(
            titleRes = R.string.game_blockblast,
            goalRes = R.string.rules_blockblast_goal,
            stepsRes = listOf(
                R.string.rules_blockblast_step_1,
                R.string.rules_blockblast_step_2,
                R.string.rules_blockblast_step_3,
                R.string.rules_blockblast_step_4,
            ),
        ),
        "connections" to GameRulesData(
            titleRes = R.string.game_connections,
            goalRes = R.string.rules_connections_goal,
            stepsRes = listOf(
                R.string.rules_connections_step_1,
                R.string.rules_connections_step_2,
                R.string.rules_connections_step_3,
            ),
        ),
        "watersort" to GameRulesData(
            titleRes = R.string.game_watersort,
            goalRes = R.string.rules_watersort_goal,
            stepsRes = listOf(
                R.string.rules_watersort_step_1,
                R.string.rules_watersort_step_2,
                R.string.rules_watersort_step_3,
            ),
        ),
        "battleship" to GameRulesData(
            titleRes = R.string.game_battleship,
            goalRes = R.string.rules_battleship_goal,
            stepsRes = listOf(
                R.string.rules_battleship_step_1,
                R.string.rules_battleship_step_2,
                R.string.rules_battleship_step_3,
            ),
        ),
        "match3swap" to GameRulesData(
            titleRes = R.string.game_match3swap,
            goalRes = R.string.rules_match3swap_goal,
            stepsRes = listOf(
                R.string.rules_match3swap_step_1,
                R.string.rules_match3swap_step_2,
                R.string.rules_match3swap_step_3,
            ),
        ),
        "ginrummy" to GameRulesData(
            titleRes = R.string.game_ginrummy,
            goalRes = R.string.rules_ginrummy_goal,
            stepsRes = listOf(
                R.string.rules_ginrummy_step_1,
                R.string.rules_ginrummy_step_2,
                R.string.rules_ginrummy_step_3,
                R.string.rules_ginrummy_step_4,
            ),
        ),
        "quoridor" to GameRulesData(
            titleRes = R.string.game_quoridor,
            goalRes = R.string.rules_quoridor_goal,
            stepsRes = listOf(
                R.string.rules_quoridor_step_1,
                R.string.rules_quoridor_step_2,
                R.string.rules_quoridor_step_3,
            ),
        ),
        "spellingbee" to GameRulesData(
            titleRes = R.string.game_spellingbee,
            goalRes = R.string.rules_spellingbee_goal,
            stepsRes = listOf(
                R.string.rules_spellingbee_step_1,
                R.string.rules_spellingbee_step_2,
                R.string.rules_spellingbee_step_3,
                R.string.rules_spellingbee_step_4,
            ),
        ),
        "emojiguess" to GameRulesData(
            titleRes = R.string.game_emojiguess,
            goalRes = R.string.rules_emojiguess_goal,
            stepsRes = listOf(
                R.string.rules_emojiguess_step_1,
                R.string.rules_emojiguess_step_2,
                R.string.rules_emojiguess_step_3,
                R.string.rules_emojiguess_step_4,
            ),
            tipsRes = listOf(
                R.string.rules_emojiguess_tip_1,
                R.string.rules_emojiguess_tip_2,
            ),
        ),
        "videopoker" to GameRulesData(
            titleRes = R.string.game_videopoker,
            goalRes = R.string.rules_videopoker_goal,
            stepsRes = listOf(
                R.string.rules_videopoker_step_1,
                R.string.rules_videopoker_step_2,
                R.string.rules_videopoker_step_3,
                R.string.rules_videopoker_step_4,
            ),
        ),
        "onitama" to GameRulesData(
            titleRes = R.string.game_onitama,
            goalRes = R.string.rules_onitama_goal,
            stepsRes = listOf(
                R.string.rules_onitama_step_1,
                R.string.rules_onitama_step_2,
                R.string.rules_onitama_step_3,
            ),
        ),
        "mahjongsolitaire" to GameRulesData(
            titleRes = R.string.game_mahjongsolitaire,
            goalRes = R.string.rules_mahjongsolitaire_goal,
            stepsRes = listOf(
                R.string.rules_mahjongsolitaire_step_1,
                R.string.rules_mahjongsolitaire_step_2,
                R.string.rules_mahjongsolitaire_step_3,
            ),
        ),
        "doodlejump" to GameRulesData(
            titleRes = R.string.game_doodlejump,
            goalRes = R.string.rules_doodlejump_goal,
            stepsRes = listOf(
                R.string.rules_doodlejump_step_1,
                R.string.rules_doodlejump_step_2,
                R.string.rules_doodlejump_step_3,
            ),
        ),
    )

    /**
     * Rules for [id], or null when the game has no rules entry.
     * Kept in this shape for the dock's existence checks.
     */
    fun forId(id: String): GameRulesData? = rules[id]
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesSheet(gameId: String, onDismiss: () -> Unit) {
    val data = GameRules.rules[gameId] ?: return
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                Modifier.fillMaxWidth().height(Tokens.Space.xl).padding(horizontal = Tokens.Space.xl),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)),
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
            ) {
                GameCover(gameId, Modifier.size(72.dp), cornerRadius = 18.dp)
                Text(
                    text = stringResource(data.titleRes),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
            RulesSection(stringResource(R.string.rules_goal)) {
                Text(
                    text = stringResource(data.goalRes),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            RulesSection(stringResource(R.string.rules_how_to_play)) {
                data.stepsRes.forEachIndexed { index, stepRes ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Text(
                            text = stringResource(stepRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (data.tipsRes.isNotEmpty()) {
                RulesSection(stringResource(R.string.rules_tips)) {
                    data.tipsRes.forEach { tipRes ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                Modifier
                                    .padding(top = 7.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Text(
                                text = stringResource(tipRes),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** One surfaceContainerHigh block: a small-caps style section label over its content rows. */
@Composable
private fun RulesSection(label: String, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Tokens.Radius.l))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(Tokens.Space.l),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        content()
    }
}

/**
 * ℹ️ How-to-play button for screens with a local dock/toolbar (no shared
 * [ActionDock]). Mirrors the ActionDock info button.
 *
 * [onSheetOpen]/[onSheetDismiss] fire when the sheet shows/dismisses so
 * timed hosts can auto-pause while the player reads (the sheet is modal
 * but the activity stays STARTED, so tickers would otherwise run behind
 * it). Defaults are no-ops: untimed hosts compile and behave unchanged.
 */
@Composable
fun RulesInfoButton(
    modifier: Modifier = Modifier,
    onSheetOpen: () -> Unit = {},
    onSheetDismiss: () -> Unit = {},
) {
    val gameId = LocalGameId.current
    var showRules by remember(gameId) { mutableStateOf(false) }
    if (gameId == null || GameRules.forId(gameId) == null) return
    VaultIconButton(
        onClick = {
            showRules = true
            onSheetOpen()
        },
        modifier = modifier,
        tonal = false,
        contentDescription = stringResource(R.string.rules_how_to_play),
    ) {
        Icon(painterResource(id = OneUiR.drawable.ic_oui_info), contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
    }
    if (showRules) {
        RulesSheet(gameId) {
            showRules = false
            onSheetDismiss()
        }
    }
}
