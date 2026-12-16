package app.gamevault.ui.puzzle

import app.gamevault.core.GameCategory
import app.gamevault.core.GameInfo
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
import app.gamevault.core.puzzleLevels
import app.gamevault.ui.SetupChoices

/** Resolves persisted choices against the authoritative level/mode support of a game. */
object PuzzleSetupLogic {
    fun level(
        info: GameInfo,
        choices: SetupChoices,
    ): PuzzleLevel = level(info, choices) { kind -> puzzleLevels(kind) }

    /** [levelsFor] is injectable so JVM unit tests never load the native library. */
    fun level(
        info: GameInfo,
        choices: SetupChoices,
        levelsFor: (app.gamevault.core.GameKind) -> List<PuzzleLevel>,
    ): PuzzleLevel {
        val supported = levelsFor(info.kind)
        return choices.puzzleLevel.takeIf { it in supported } ?: supported.firstOrNull() ?: PuzzleLevel.EASY
    }

    fun mode(
        info: GameInfo,
        choices: SetupChoices,
    ): PuzzleMode {
        val supported = modes(info)
        return choices.puzzleMode.takeIf { it in supported } ?: PuzzleMode.SOLO
    }

    fun isPuzzle(info: GameInfo): Boolean = info.category == GameCategory.PUZZLE || info.id == "wordsearch" || info.id == "crossword"

    fun modes(info: GameInfo): List<PuzzleMode> = if (info.id ==
        "memory"
    ) {
        listOf(PuzzleMode.SOLO, PuzzleMode.TWO_PLAYER)
    } else {
        listOf(PuzzleMode.SOLO)
    }
}
