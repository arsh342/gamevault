package app.gamevault.ui.puzzle.memory
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.CardState
import app.gamevault.core.MemoryCard
import app.gamevault.core.PuzzleAction
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
import app.gamevault.core.PuzzleSnapshot
import app.gamevault.core.PuzzleStatus
import app.gamevault.core.PuzzleView
import app.gamevault.feedback.Feedback
import app.gamevault.ui.GameSetup
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.PuzzleResultSheet
import app.gamevault.ui.components.RulesInfoButton
import app.gamevault.ui.components.TopBarControlPill
import app.gamevault.ui.components.TopBarPause
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.puzzle.MemoryLogic
import app.gamevault.ui.puzzle.PuzzleViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

@Composable
fun MemoryScreen(
    vm: PuzzleViewModel,
    setup: GameSetup,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val errorText = error?.let { stringResource(it.resId, *it.args.toTypedArray()) }
    val lastRecord by vm.lastRecord.collectAsStateWithLifecycle()
    val fallbackName1 = stringResource(R.string.default_local_name, 1)
    val fallbackName2 = stringResource(R.string.default_local_name, 2)
    val memoryNames = if (setup.puzzleMode == PuzzleMode.TWO_PLAYER) {
        listOf(
            setup.names.getOrNull(0)?.takeIf { it.isNotBlank() } ?: fallbackName1,
            setup.names.getOrNull(1)?.takeIf { it.isNotBlank() } ?: fallbackName2,
        )
    } else {
        emptyList()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    var showResult by remember { mutableStateOf(false) }
    // Rules sheet pause uses the MANUAL origin, not pauseAuto(): AUTO is
    // reserved for the lifecycle observer (ON_PAUSE/ON_RESUME), whose
    // resumeAuto() must not resume the game behind the still-open sheet
    // after a background/foreground cycle. Manual resume on dismiss
    // restores PLAYING only when the puzzle was PLAYING at open (resume
    // also reschedules a pending card mismatch, via the VM).
    var rulesWasRunning by remember { mutableStateOf(false) }
    val onRulesOpen: () -> Unit = {
        rulesWasRunning = snapshot?.status == PuzzleStatus.PLAYING
        if (rulesWasRunning) vm.pause()
    }
    val onRulesDismiss: () -> Unit = {
        if (rulesWasRunning) vm.resume()
        rulesWasRunning = false
    }

    LaunchedEffect(vm) { vm.feedback.collect { event -> feedback.play(event, view) } }
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.resumeAuto()
                Lifecycle.Event.ON_PAUSE -> vm.pauseAuto()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(snapshot?.status, snapshot?.revision) {
        if (snapshot?.status == PuzzleStatus.WON || snapshot?.status == PuzzleStatus.LOST) {
            delay(350)
            showResult = true
        } else {
            showResult = false
        }
    }

    Column(Modifier.fillMaxSize()) {
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(
                if (setup.puzzleMode == PuzzleMode.TWO_PLAYER) R.string.memory_caption_two_players else R.string.memory_caption_solo,
                when (setup.puzzleLevel) {
                    PuzzleLevel.EASY -> stringResource(R.string.difficulty_easy)
                    PuzzleLevel.MEDIUM -> stringResource(R.string.difficulty_medium)
                    PuzzleLevel.HARD -> stringResource(R.string.difficulty_hard)
                    PuzzleLevel.EXPERT -> stringResource(R.string.common_difficulty_expert)
                },
            ),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            actions = {
                TopBarControlPill(onRestart = vm::restart, onNewSetup = onNewSetup) {
                    RulesInfoButton(onSheetOpen = onRulesOpen, onSheetDismiss = onRulesDismiss)
                    TopBarPause(
                        paused = snapshot?.status == PuzzleStatus.PAUSED,
                        onPause = vm::pause,
                        onResume = vm::resume,
                        enabled = snapshot?.status == PuzzleStatus.PLAYING ||
                            snapshot?.status == PuzzleStatus.PAUSED,
                    )
                }
            },
        )
        val loaded = snapshot
        if (loaded == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(errorText ?: stringResource(R.string.memory_preparing_cards))
            }
        } else {
            val state = loaded
            val board = state.view as? PuzzleView.Memory
            if (state.status == PuzzleStatus.PAUSED) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.puzzle_error_paused))
                }
            } else if (board != null) {
                val rows = board.rows.toInt()
                val cols = board.cols.toInt()
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        MemoryStats(state, board, setup.names, vm.elapsedMs)
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        val gap = 8.dp
                        val cellSize = minOf(
                            (maxWidth - gap * (cols - 1)).coerceAtLeast(0.dp) / cols,
                            (maxHeight - gap * (rows - 1)).coerceAtLeast(0.dp) / rows,
                        )
                        val boardWidth = cellSize * cols + gap * (cols - 1)
                        val boardHeight = cellSize * rows + gap * (rows - 1)
                        Column(
                            Modifier.width(boardWidth).height(boardHeight),
                            verticalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            repeat(rows) { row ->
                                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    repeat(cols) { col ->
                                        val index = row * cols + col
                                        val card = board.cards.getOrElse(index) {
                                            MemoryCard(null, CardState.FACE_DOWN, null)
                                        }
                                        MemoryCardView(
                                            index = index,
                                            card = card,
                                            mode = setup.puzzleMode,
                                            names = memoryNames,
                                            enabled = state.status == PuzzleStatus.PLAYING && !board.mismatchPending,
                                            onClick = { vm.act(PuzzleAction.MemoryFlip(index.toUByte())) },
                                            modifier = Modifier.weight(1f).aspectRatio(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    errorText?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.memory_board_unavailable), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (showResult) {
        val resultBoard = snapshot?.view as? PuzzleView.Memory
        val resultTitle = stringResource(
            if (snapshot?.status == PuzzleStatus.WON) R.string.memory_result_title_won else R.string.common_game_over,
        )
        val scoresSuffix = resultBoard?.let {
            stringResource(
                R.string.memory_result_details_scores_suffix,
                it.scores.getOrElse(0) { 0u }.toInt(),
                it.scores.getOrElse(1) { 0u }.toInt(),
            )
        } ?: ""
        val bestSuffix = lastRecord?.bestTimeMs?.toLong()?.let {
            stringResource(R.string.memory_result_details_best_suffix, it / 1_000)
        } ?: ""
        PuzzleResultSheet(
            gameId = setup.gameId,
            title = resultTitle,
            details = stringResource(
                R.string.memory_result_details_flips_time,
                snapshot?.moves?.toInt() ?: 0,
                snapshot?.elapsedMs?.toLong()?.div(1_000) ?: 0,
            ) + scoresSuffix + bestSuffix,
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                vm.restart()
            },
            onNewSetup = {
                showResult = false
                onNewSetup()
            },
            onExit = {
                showResult = false
                onClose()
            },
        )
    }
}

@Composable
private fun MemoryStats(
    snapshot: PuzzleSnapshot,
    board: PuzzleView.Memory,
    names: List<String>,
    elapsedMsState: StateFlow<Long>,
) {
    val elapsedMs by elapsedMsState.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (snapshot.mode == PuzzleMode.TWO_PLAYER) {
            val currentName = names.getOrElse(board.currentPlayer.toInt()) {
                stringResource(R.string.default_local_name, board.currentPlayer.toInt() + 1)
            }
            Text(stringResource(R.string.status_turn_of, currentName), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    R.string.memory_pairs_score,
                    board.scores.getOrElse(0) { 0u }.toInt(),
                    board.scores.getOrElse(1) { 0u }.toInt(),
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
        } else {
            Text(
                pluralStringResource(R.plurals.memory_pairs_left, board.pairsLeft.toInt(), board.pairsLeft.toInt()),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Text(stringResource(R.string.memory_stats_time_flips, elapsedMs / 1_000, snapshot.moves.toInt()))
    }
}

@Composable
private fun MemoryCardView(
    index: Int,
    card: MemoryCard,
    mode: PuzzleMode,
    names: List<String>,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val faceUp = card.state != CardState.FACE_DOWN
    // Flip settle: the card pop-settles when its state changes (reveal,
    // match, flip-back); the previous state is seeded with the current
    // one so the dealt board does not pop on first composition. Reduce
    // Motion snaps to scale 1 (TangramCell pattern).
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val cardPop = remember { Animatable(1f) }
    var prevCardState by remember { mutableStateOf(card.state) }
    LaunchedEffect(card.state) {
        val wasState = prevCardState
        prevCardState = card.state
        if (wasState != card.state && !reduceMotionNow.value) {
            cardPop.snapTo(0.8f)
            cardPop.animateTo(1f, VaultMotion.piece())
        }
    }
    val cardDescriptionData = MemoryLogic.cardDescriptionRes(index, card, mode, names)
    val cardDescription = stringResource(cardDescriptionData.resId, *cardDescriptionData.args.toTypedArray())
    BoxWithConstraints(
        modifier
            .graphicsLayer {
                scaleX = cardPop.value
                scaleY = cardPop.value
            }
            .background(
                if (card.state == CardState.MATCHED) {
                    val owner = card.matchedBy?.toInt()
                    if (owner != null) {
                        app.gamevault.ui.theme.VaultTheme.colors.seat(owner).copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    }
                } else if (faceUp) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
                RoundedCornerShape(12.dp),
            )
            .then(
                if (card.state == CardState.FACE_DOWN) {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                } else {
                    Modifier
                },
            )
            // Semantics before the clickable so the description merges into
            // the card's button node. A just-flipped card is a polite live
            // region, so the revealed symbol is announced on flip-up (not
            // re-announced when a mismatch turns cards back down, and not
            // for already-matched cards).
            .semantics {
                contentDescription = cardDescription
                if (card.state == CardState.FACE_UP) {
                    liveRegion = LiveRegionMode.Polite
                }
            }
            .then(
                if (enabled && card.state == CardState.FACE_DOWN) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (faceUp) {
            // Symbol scales with the (possibly tall, portrait-filled) card
            // instead of the old fixed headline size.
            val symbolFontSize = with(LocalDensity.current) { (maxHeight * 0.35f).toSp() }
            Text(
                MemoryLogic.symbol(card.symbol),
                fontSize = symbolFontSize,
                lineHeight = symbolFontSize,
                fontWeight = FontWeight.Bold,
            )
        } else {
            // The real launcher icon, flattened to a bitmap (Compose's
            // painterResource cannot load adaptive-icon mipmaps).
            val context = LocalContext.current
            val logoPainter = remember(context) {
                val bmp = android.graphics.Bitmap.createBitmap(192, 192, android.graphics.Bitmap.Config.ARGB_8888)
                val drawable = androidx.core.content.ContextCompat.getDrawable(context, R.mipmap.ic_launcher)
                drawable?.setBounds(0, 0, 192, 192)
                drawable?.draw(android.graphics.Canvas(bmp))
                androidx.compose.ui.graphics.painter.BitmapPainter(bmp.asImageBitmap())
            }
            Image(
                logoPainter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
            )
        }
    }
}
