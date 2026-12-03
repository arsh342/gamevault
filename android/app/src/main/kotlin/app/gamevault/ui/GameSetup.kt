package app.gamevault.ui

import app.gamevault.core.Controller
import app.gamevault.core.Difficulty
import app.gamevault.core.GameKind
import app.gamevault.core.PlayMode
import app.gamevault.core.SeatSetup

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
}
