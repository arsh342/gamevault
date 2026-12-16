package app.gamevault.ui

import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SAVED_STATE_REGISTRY_OWNER_KEY
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.enableSavedStateHandles
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.savedState
import app.gamevault.core.Difficulty
import app.gamevault.core.PlayMode
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
import app.gamevault.data.RecentGame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

enum class TopDestination { Games, Stats, Settings }

/** The choices last made in a game's setup sheet, so the sheet reopens with them. */
data class SetupChoices(
    val mode: PlayMode = PlayMode.VS_AI,
    val humanSeat: Int = 0,
    val difficulty: Difficulty = Difficulty.MEDIUM,
    val localNames: List<String>? = null,
    val puzzleLevel: PuzzleLevel = PuzzleLevel.EASY,
    val puzzleMode: PuzzleMode = PuzzleMode.SOLO,
    val noGuess: Boolean = false,
    val questionMarks: Boolean = true,
    val wordTheme: String? = null,
    val playerCount: Int = Int.MAX_VALUE,
    val boardStyle: String = "chess",
)

/**
 * App navigation: the selected tab, the game being played, and a pending
 * request to open a game's setup sheet (from "New setup" in a game). Each game
 * gets its own ViewModelStore, cleared once its screen is gone (on the next
 * game start or when this ViewModel is cleared), so its session and AI work
 * end with it without racing the screen's exit transition.
 *
 * The selected tab and the active game's setup identity are persisted in the
 * [SavedStateHandle], so a background kill/recreation returns to the same
 * screen: for a game that means the same setup, and the game VMs' own state
 * is restored through [ActiveGame]'s saved-state registry (move-history
 * recording is per-game-VM work — see `TurnGameHistory`). The setup request
 * is deliberately transient.
 */
class NavViewModel(
    private val handle: SavedStateHandle = SavedStateHandle(),
    private val hostSavedStateRegistry: SavedStateRegistry? = null,
) : ViewModel() {

    /**
     * The store (and saved-state owner) for one game session.
     *
     * A proper [SavedStateRegistryOwner]: its own [SavedStateRegistry]
     * (controller-backed) is what `createSavedStateHandle()` reads when a
     * game VM is created with `viewModelStoreOwner = active`, via
     * [defaultViewModelCreationExtras]. The registry cannot simply *be* the
     * activity's: the `SavedStateHandlesProvider` that backs every handle
     * saves the handles of the store it was registered for, and identity is
     * per-owner. So this registry's state is forwarded into the host
     * (activity) registry under a per-instance key ([registryKey]): the
     * provider registered there calls `performSave` on [controller] when the
     * activity saves state, and a recreated instance consumes the same key
     * and `performRestore`s it before its lifecycle reaches CREATED (the
     * attacher in `enableSavedStateHandles()` then hands restored handles to
     * the recreated VMs). [instanceId] is generated per game start and
     * persisted by [NavViewModel] next to the setup, so a restored instance
     * reuses the same key — and a new game never collides with a dead one's
     * state. With no host registry (tests, previews) the owner still works
     * in-process; only process-death forwarding is skipped.
     */
    class ActiveGame(
        val setup: GameSetup,
        val instanceId: String,
        private val hostRegistry: SavedStateRegistry? = null,
    ) : ViewModelStoreOwner,
        SavedStateRegistryOwner,
        HasDefaultViewModelProviderFactory {

        override val viewModelStore = ViewModelStore()

        private val lifecycleRegistry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = lifecycleRegistry

        private val controller = SavedStateRegistryController.create(this)

        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

        /** Key under which this instance's state lives in the host registry. */
        val registryKey: String = "activeGame:${setup.gameId}:$instanceId"

        private var closed = false
        private var disposed = false

        init {
            controller.performAttach()
            // The host registry is restored during the activity's onCreate,
            // before composition creates us; consumeRestoredStateForKey throws
            // if it somehow is not restored yet — then start fresh and leave
            // the host's copy to be re-saved unconsumed.
            val restored =
                hostRegistry?.let { runCatching { it.consumeRestoredStateForKey(registryKey) }.getOrNull() }
            controller.performRestore(restored)
            enableSavedStateHandles()
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            if (hostRegistry != null) {
                if (hostRegistry.getSavedStateProvider(registryKey) != null) {
                    hostRegistry.unregisterSavedStateProvider(registryKey)
                }
                hostRegistry.registerSavedStateProvider(
                    registryKey,
                    SavedStateRegistry.SavedStateProvider {
                        val out = savedState()
                        controller.performSave(out)
                        out
                    },
                )
            }
        }

        override val defaultViewModelCreationExtras: CreationExtras
            get() =
                MutableCreationExtras().apply {
                    set(SAVED_STATE_REGISTRY_OWNER_KEY, this@ActiveGame)
                    set(VIEW_MODEL_STORE_OWNER_KEY, this@ActiveGame)
                }

        /**
         * Stops forwarding state into the host registry (so a later save
         * cannot resurrect this game's handles), but deliberately leaves the
         * store intact. `AnimatedContent` keeps the exiting game screen
         * composed while it fades out; if that screen recomposes and calls
         * `viewModel(viewModelStoreOwner = active)` after a clear, Compose
         * would mint a fresh VM (and session) into the already-cleared store,
         * which nothing would ever clear. Calling [dispose] once the screen
         * can no longer recompose (next game start or `NavViewModel.onCleared`)
         * closes the VMs instead. Idempotent.
         */
        fun close() {
            if (closed) return
            closed = true
            hostRegistry?.unregisterSavedStateProvider(registryKey)
        }

        /**
         * Releases the session for good: destroys the lifecycle and clears
         * the store (running VMs' `onCleared`). Only safe once the exiting
         * screen is gone. Idempotent.
         */
        fun dispose() {
            if (disposed) return
            disposed = true
            close()
            if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
            viewModelStore.clear()
        }
    }

    /**
     * The handle passed to factories of game VMs that take it directly (see
     * `TurnGameHistory`): activity-scoped like the setup keys, and cleared
     * whenever a game starts or closes. VMs that instead call
     * `createSavedStateHandle()` in their factory get their own handle from
     * [ActiveGame], which is a proper saved-state owner.
     */
    val savedStateHandle: SavedStateHandle get() = handle

    private val _tab = MutableStateFlow(
        handle.get<String>(KEY_TAB)?.let { runCatching { TopDestination.valueOf(it) }.getOrNull() }
            ?: TopDestination.Games,
    )
    val tab: StateFlow<TopDestination> = _tab.asStateFlow()

    private val _game =
        MutableStateFlow(
            GameSetup.restoreFrom(handle)?.let { setup ->
                ActiveGame(setup, restoredInstanceId(), hostSavedStateRegistry)
            },
        )
    val game: StateFlow<ActiveGame?> = _game.asStateFlow()

    /**
     * The most recently closed game, whose store is kept alive through
     * `AnimatedContent`'s exit transition and cleared on the next [startGame]
     * or in [onCleared]. Clearing it in [closeGame] would let an exiting
     * screen's recomposition mint a new VM into the emptied store.
     */
    private var retiredGame: ActiveGame? = null

    /**
     * The instance id persisted at game start, so a recreated [ActiveGame]
     * forwards/restores under the same registry key as the pre-death
     * instance. State saved by older builds has a setup but no id (their
     * game state was never saved); mint and persist one so the next death
     * restores under it.
     */
    private fun restoredInstanceId(): String = handle.get<String>(KEY_INSTANCE_ID) ?: UUID.randomUUID().toString().also { handle[KEY_INSTANCE_ID] = it }

    private val _setupRequest = MutableStateFlow<String?>(null)

    /** A game id whose setup sheet Home should open, or null. */
    val setupRequest: StateFlow<String?> = _setupRequest.asStateFlow()

    private val choices = mutableMapOf<String, SetupChoices>()

    fun select(tab: TopDestination) {
        _tab.value = tab
        handle[KEY_TAB] = tab.name
    }

    fun choicesFor(gameId: String, recent: RecentGame?): SetupChoices = choices[gameId]
        ?: recent?.takeIf { it.gameId == gameId }?.let {
            SetupChoices(
                mode = when {
                    it.gameId == "memory" && it.puzzleMode == PuzzleMode.TWO_PLAYER -> PlayMode.LOCAL

                    it.gameId == "memory" || it.gameId == "wordsearch" -> PlayMode.SOLO

                    it.mode == PlayMode.ONLINE -> PlayMode.VS_AI

                    // legacy recents: online dropped
                    else -> it.mode
                },
                humanSeat = it.humanSeat,
                // Simon's levelled difficulties are new: recents from
                // before then carry the untouched MEDIUM default even
                // though the game played was always Easy — read that
                // one value back as Easy so an old recent doesn't
                // silently open the 6-pad game. (A Medium picked this
                // session is remembered in `choices` above and kept;
                // a Medium recent from a cold start reads as Easy —
                // the setup sheet shows the choice either way.)
                difficulty =
                if (gameId == "simon" && it.difficulty == Difficulty.MEDIUM) Difficulty.EASY else it.difficulty,
                localNames = it.names.takeIf { _ -> it.mode == PlayMode.LOCAL && it.gameId != "memory" },
                puzzleLevel = it.puzzleLevel,
                puzzleMode = it.puzzleMode,
                noGuess = it.noGuess,
                questionMarks = it.questionMarks,
                wordTheme = it.wordTheme,
                playerCount = it.playerCount,
                boardStyle = it.boardStyle,
            )
        }
        // Simon opens on Easy (its original 4-pad game), not the
        // MEDIUM every other new setup defaults to.
        ?: if (gameId == "simon") SetupChoices(difficulty = Difficulty.EASY) else SetupChoices()

    fun startGame(setup: GameSetup) {
        choices[setup.gameId] = SetupChoices(
            mode = setup.mode,
            humanSeat = setup.humanSeat,
            difficulty = setup.difficulty,
            localNames = if (setup.mode == PlayMode.LOCAL && setup.gameId != "memory") setup.names else choices[setup.gameId]?.localNames,
            puzzleLevel = setup.puzzleLevel,
            puzzleMode = setup.puzzleMode,
            noGuess = setup.noGuess,
            questionMarks = setup.questionMarks,
            wordTheme = setup.wordTheme,
            playerCount = setup.names.size,
            boardStyle = setup.boardStyle,
        )
        _setupRequest.value = null
        // Starting a game is past any previous exit transition: release the
        // active game being replaced directly and the last retired one.
        _game.value?.let {
            it.close()
            it.dispose()
        }
        retiredGame?.dispose()
        retiredGame = null
        TURN_HISTORY_KEYS.forEach { handle.remove<String>(it) }
        val instanceId = UUID.randomUUID().toString()
        _game.value = ActiveGame(setup, instanceId, hostSavedStateRegistry)
        setup.saveTo(handle)
        handle[KEY_INSTANCE_ID] = instanceId
    }

    fun closeGame() {
        val closing = _game.value
        _game.value = null
        if (closing != null) {
            closing.close()
            // Keep its store until the exit transition ends so a recomposing
            // exiting screen gets the existing VM instead of minting a new
            // one into a cleared store.
            retiredGame?.dispose()
            retiredGame = closing
        }
        SETUP_KEYS.forEach { handle.remove<String>(it) }
        TURN_HISTORY_KEYS.forEach { handle.remove<String>(it) }
    }

    /** Leaves the game and reopens its setup sheet on Home. */
    fun reopenSetup(gameId: String) {
        closeGame()
        select(TopDestination.Games)
        _setupRequest.value = gameId
    }

    fun clearSetupRequest() {
        _setupRequest.value = null
    }

    override fun onCleared() {
        closeGame()
        retiredGame?.dispose()
        retiredGame = null
    }

    private companion object {
        const val KEY_TAB = "nav_tab"

        /** Per-game instance id; the [ActiveGame] registry key derives from it. */
        const val KEY_INSTANCE_ID = "setup_instance_id"

        /** Mirrors the keys written by `GameSetup.saveTo` (plus [KEY_INSTANCE_ID]), cleared on close. */
        val SETUP_KEYS =
            listOf(
                KEY_INSTANCE_ID,
                "setup_kind",
                "setup_game_id",
                "setup_game_name",
                "setup_mode",
                "setup_human_seat",
                "setup_difficulty",
                "setup_names",
                "setup_seat_labels",
                "setup_puzzle_level",
                "setup_puzzle_mode",
                "setup_no_guess",
                "setup_question_marks",
                "setup_word_theme",
                "setup_board_rows",
                "setup_board_cols",
                "setup_board_style",
            )

        /** Keys written by `TurnGameHistory.saveTo`, cleared on game start/close. */
        val TURN_HISTORY_KEYS =
            listOf(
                TurnGameHistory.KEY_SEED,
                TurnGameHistory.KEY_CODES,
                TurnGameHistory.KEY_KINDS,
                TurnGameHistory.KEY_SEATS,
            )
    }
}
