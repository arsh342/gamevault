package app.gamevault.ui.wordscramble

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.GameOutcome
import app.gamevault.feedback.Feedback
import app.gamevault.ui.TurnGameViewModel
import app.gamevault.ui.components.ActionDock
import app.gamevault.ui.components.GameBoardSurface
import app.gamevault.ui.components.GameTopBar
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay

/** Move codes (the FFI contract): 0 = Check, `1 + from * 8 + to` = Swap. */
private const val MOVE_CHECK = 0
private const val MOVE_SWAP_BASE = 1

/**
 * Word Scramble (one-seat solo game): the answer's letters sit scrambled
 * in a row of tiles. Tap two tiles to swap them, then press Check —
 * only a correct Check wins, and three wrong checks lose (see the core).
 * Swaps are free and unlimited; the letter tiles are the only input.
 */
@Composable
fun WordScrambleScreen(
    vm: TurnGameViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.WordScramble
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val wrong = board.wrong.toInt()
    val maxWrong = board.maxWrong.toInt().coerceAtLeast(1)
    val checksLeft = (maxWrong - wrong).coerceAtLeast(0)
    // BoardView contract: tiles is the current letters, lowercase, in order.
    val letters = board.tiles.uppercase()
    val wordLength = board.wordLength.toInt().coerceAtLeast(letters.length)

    val statusText = when {
        over && snapshot.outcome is GameOutcome.Won -> stringResource(R.string.wordscramble_status_unscrambled)
        over && board.answer.isNotBlank() -> stringResource(R.string.wordscramble_status_word_was, board.answer.uppercase())
        over -> stringResource(R.string.wordscramble_status_out_of_checks)
        else -> stringResource(R.string.wordscramble_status_wrong_checks, wrong, maxWrong)
    }

    // Local swap selection: first tap selects, second tap sends the swap.
    var selected by remember { mutableStateOf<Int?>(null) }
    val tactile = LocalTactileFeedback.current
    val onTile: (Int) -> Unit = { index ->
        if (!over && index in letters.indices) {
            val first = selected
            when {
                // Select/deselect are screen-local (the swap goes to the
                // VM, which cues it), so those taps tick here.
                first == null -> {
                    tactile.select()
                    selected = index
                }

                first == index -> {
                    tactile.select()
                    selected = null
                }

                else -> {
                    val from = minOf(first, index)
                    val to = maxOf(first, index)
                    selected = null
                    vm.play(MOVE_SWAP_BASE + from * 8 + to)
                }
            }
        }
    }
    val onCheck: () -> Unit = {
        if (!over) {
            selected = null
            vm.play(MOVE_CHECK)
        }
    }
    val onRestart: () -> Unit = {
        selected = null
        vm.restart()
    }

    // The result sheet rises a moment after the final check lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            selected = null
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.wordscramble_caption, wordLength, checksLeft),
            onClose = onClose,
            onRestart = onRestart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = {
                ActionDock(
                    canUndo = snapshot.canUndo,
                    canRestart = snapshot.moveCount > 0u,
                    onUndo = {
                        selected = null
                        vm.undo()
                    },
                    onRestart = onRestart,
                    onNewSetup = onNewSetup,
                )
            },
        )
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
                    ),
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (wide600) Modifier else Modifier.widthIn(max = 600.dp))
                    .fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Text(
                        statusText,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                // Weighted board area absorbs the slack so Check stays
                // directly above the dock; the board itself is capped at
                // 320dp tall and centred in that area.
                BoxWithConstraints(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    val gap = 8.dp
                    val tileCount = letters.length.coerceAtLeast(1)
                    val gaps = gap * (tileCount - 1).toFloat()
                    val boardInset = Tokens.Space.s * 2f
                    val tileSize = minOf(
                        (maxWidth - gaps - boardInset).coerceAtLeast(0.dp) / tileCount.toFloat(),
                        (maxHeight - boardInset).coerceAtLeast(0.dp),
                        96.dp,
                    )
                    val boardWidth = tileSize * tileCount.toFloat() + gaps + boardInset
                    GameBoardSurface(
                        Modifier
                            .width(boardWidth)
                            .height(tileSize + boardInset),
                    ) {
                        Row(
                            Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            letters.forEachIndexed { index, letter ->
                                LetterTile(
                                    letter = letter,
                                    position = index + 1,
                                    selected = selected == index,
                                    enabled = !over,
                                    modifier = Modifier.weight(1f),
                                    onClick = { onTile(index) },
                                )
                            }
                        }
                    }
                }
                VaultButton(
                    onClick = onCheck,
                    enabled = !over,
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .fillMaxWidth()
                        .heightIn(min = 52.dp),
                ) {
                    Text(stringResource(R.string.wordscramble_check), maxLines = 1)
                }
            }
        }
    }

    if (showResult) {
        ResultSheet(
            gameId = setup.gameId,
            status = when (snapshot.outcome) {
                is GameOutcome.Won -> ResultStatus.WON
                is GameOutcome.Lost -> ResultStatus.LOST
                GameOutcome.Draw -> ResultStatus.DRAW
                GameOutcome.Ongoing -> ResultStatus.GAME_OVER
            },
            line = resultLine ?: wordScrambleResultLine(snapshot),
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                onRestart()
            },
            onChangeSetup = {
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

/** One scrambled letter tile; lifts and rings while selected (FarkleDie pattern). */
@Composable
private fun LetterTile(
    letter: Char,
    position: Int,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    val lift by animateDpAsState(
        targetValue = if (selected && !reduceMotion) (-8).dp else 0.dp,
        label = "wordScrambleTileLift",
    )
    val shape = RoundedCornerShape(14.dp)
    val tileDescription = stringResource(R.string.wordscramble_a11y_tile, position, letter.toString())
    val tileState = stringResource(if (selected) R.string.common_selected else R.string.common_not_selected)
    // Swap-landing settle: pops when this slot's letter changes (a swap).
    BoxWithConstraints(
        modifier
            .settlePop(settleKey = letter)
            .fillMaxHeight()
            .offset(y = lift)
            .clip(shape)
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                },
            )
            .then(
                if (selected) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = tileDescription
                stateDescription = tileState
            },
        contentAlignment = Alignment.Center,
    ) {
        // Letter sized from the tile box: grows with tile height (up to
        // displayMedium), never wider than the tile for long words.
        val fontSize = minOf(maxHeight.value * 0.55f, maxWidth.value * 0.75f)
            .coerceIn(16f, 57f)
        Text(
            letter.toString(),
            style = MaterialTheme.typography.displayMedium.copy(
                fontSize = fontSize.sp,
                lineHeight = (fontSize * 1.12f).sp,
            ),
            fontWeight = FontWeight.Bold,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

/**
 * Landing settle (H54 card pattern, copied screen-locally): snaps to
 * [fromScale] whenever [settleKey] changes and springs back to 1f with
 * [VaultMotion.piece]; [lifted] raises the piece while selected. With
 * Reduce Motion both settle and lift snap.
 */
@Composable
private fun Modifier.settlePop(
    settleKey: Any?,
    lifted: Boolean = false,
    fromScale: Float = 0.9f,
    playSettle: Boolean = true,
): Modifier {
    val reduceMotion = LocalReduceMotion.current
    val settle = remember { Animatable(1f) }
    LaunchedEffect(settleKey) {
        if (!playSettle || reduceMotion) {
            settle.snapTo(1f)
        } else {
            settle.snapTo(fromScale)
            settle.animateTo(1f, VaultMotion.piece())
        }
    }
    val lift by animateFloatAsState(
        targetValue = if (lifted && !reduceMotion) 1f else 0f,
        animationSpec = tween(Tokens.Motion.quickMs),
        label = "settlePopLift",
    )
    val liftPx = with(LocalDensity.current) { (-4).dp.toPx() } * lift
    return this.graphicsLayer {
        scaleX = settle.value * (1f + 0.07f * lift)
        scaleY = settle.value * (1f + 0.07f * lift)
        translationY = liftPx
    }
}
