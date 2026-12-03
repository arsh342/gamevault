package app.gamevault.ui

import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameInfo
import app.gamevault.core.GameKind
import app.gamevault.core.PlayMode
import app.gamevault.core.SeatSetup
import app.gamevault.data.RecentGame

/**
 * What the setup sheet produces: everything needed to start a game.
 * [names] has one entry per seat, in seat order.
 */
data class GameSetup(
    val kind: GameKind,
    val gameId: String,
    val gameName: String,
    val mode: PlayMode,
    /** Vs AI: which seat the person plays (0 = X, moves first). */
    val humanSeat: Int,
    val difficulty: Difficulty,
    val names: List<String>,
    val seatLabels: List<String>,
) {
    fun seats(): List<SeatSetup> = names.mapIndexed { seat, name ->
        val controller = if (mode == PlayMode.VS_AI && seat != humanSeat) {
            Controller.Ai(difficulty)
        } else {
            Controller.Human
        }
        SeatSetup(name, controller)
    }

    fun toRecent() = RecentGame(gameId, mode, humanSeat, difficulty, names)

    companion object {
        /**
         * Builds a setup for [info]. Vs AI, the person's seat gets [you] and the
         * others [aiName]; for local play, [localNames] are used in seat order.
         */
        fun of(
            info: GameInfo,
            mode: PlayMode,
            humanSeat: Int,
            difficulty: Difficulty,
            you: String,
            aiName: String,
            localNames: List<String>,
        ) = GameSetup(
            kind = info.kind,
            gameId = info.id,
            gameName = info.name,
            mode = mode,
            humanSeat = humanSeat.coerceIn(0, (info.seatLabels.size - 1).coerceAtLeast(0)),
            difficulty = difficulty,
            names = if (mode == PlayMode.VS_AI) {
                List(info.seatLabels.size) { if (it == humanSeat) you else aiName }
            } else {
                List(info.seatLabels.size) { localNames.getOrNull(it).orEmpty() }
            },
            seatLabels = info.seatLabels,
        )
    }
}
