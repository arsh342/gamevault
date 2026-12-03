package app.gamevault.ui.tictactoe

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.core.Difficulty
import app.gamevault.core.GameSnapshot
import app.gamevault.core.PlayMode
import app.gamevault.core.PlayerResult
import app.gamevault.feedback.Feedback
import app.gamevault.ui.components.rememberReduceMotion
import app.gamevault.ui.theme.LocalVaultColors
import app.gamevault.ui.theme.Tokens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TicTacToeScreen(vm: TicTacToeViewModel, feedback: Feedback, onClose: () -> Unit) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    val reduceMotion = rememberReduceMotion()

    LaunchedEffect(vm) {
        vm.feedback.collect { feedback.play(it, view) }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    val board = snapshot.board as BoardView.TicTacToe
    val cells = board.cells
    val winning = remember(board.winningLine) { board.winningLine.map { it.toInt() and 0xFF } }
    val humanTurn = !snapshot.aiToMove && snapshot.result == null
    val moverMark = setup.seatLabels.getOrElse(snapshot.toMove.toInt()) { "" }

    Scaffold(
        modifier = Modifier
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.isCtrlPressed && event.key == Key.Z -> { vm.undo(); true }
                    else -> cellForKey(event.key.nativeKeyCode)?.let { vm.play(it); true } ?: false
                }
            },
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(setup.gameName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            modeLabel(setup.mode, setup.difficulty),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val landscape = maxWidth > maxHeight * 1.15f && maxHeight < 720.dp
            val boardView: @Composable (Dp) -> Unit = { size ->
                TicTacToeBoard(
                    cells = cells,
                    winningLine = winning,
                    canPlay = { humanTurn && it.toUInt() in snapshot.legalMoves },
                    placeLabel = stringResource(R.string.cell_place, moverMark),
                    onCell = vm::play,
                    reduceMotion = reduceMotion,
                    winColor = if (snapshot.result == PlayerResult.LOST) {
                        MaterialTheme.colorScheme.error
                    } else {
                        LocalVaultColors.current.success
                    },
                    modifier = Modifier.size(size),
                )
            }
            if (landscape) {
                val boardSize = minOf(maxHeight - Tokens.Space.l * 2, maxWidth * 0.55f, 560.dp)
                Row(
                    Modifier.fillMaxSize().padding(horizontal = Tokens.Space.xl),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xxl, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    boardView(boardSize)
                    Column(
                        Modifier.widthIn(max = 380.dp).weight(1f, fill = false),
                        verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                    ) {
                        Players(snapshot, setup.seatLabels)
                        Status(snapshot, vm, reduceMotion)
                    }
                }
            } else {
                val boardSize = minOf(maxWidth - Tokens.Space.l * 2, maxHeight - 260.dp, 560.dp).coerceAtLeast(200.dp)
                Column(
                    Modifier.fillMaxSize().padding(horizontal = Tokens.Space.l),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.l, Alignment.CenterVertically),
                ) {
                    Box(Modifier.widthIn(max = 560.dp)) { Players(snapshot, setup.seatLabels) }
                    boardView(boardSize)
                    Box(Modifier.widthIn(max = 560.dp).heightIn(min = 140.dp)) { Status(snapshot, vm, reduceMotion) }
                }
            }
        }
    }
}

/** The two players, with the one to move highlighted. */
@Composable
private fun Players(snapshot: GameSnapshot, seatLabels: List<String>) {
    val vault = LocalVaultColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
        snapshot.seats.forEachIndexed { seat, player ->
            val active = snapshot.result == null && snapshot.toMove.toInt() == seat
            val color = vault.seats.getOrElse(seat) { vault.seats[0] }
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(Tokens.Radius.l))
                    .background(if (active) color.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainer)
                    .border(
                        width = 2.dp,
                        color = if (active) color else Color.Transparent,
                        shape = RoundedCornerShape(Tokens.Radius.l),
                    )
                    .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.m),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
            ) {
                Text(
                    seatLabels.getOrElse(seat) { "" },
                    style = MaterialTheme.typography.titleLarge,
                    color = color,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    player.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Status line and controls while playing; the result banner when the game is over. */
@Composable
private fun Status(snapshot: GameSnapshot, vm: TicTacToeViewModel, reduceMotion: Boolean) {
    val status = turnStatus(snapshot, vm.setup.mode, vm.setup.seatLabels)
    val over = snapshot.result != null
    AnimatedContent(
        targetState = over,
        transitionSpec = {
            if (reduceMotion) {
                fadeIn(tween(Tokens.Motion.quickMs)) togetherWith fadeOut(tween(Tokens.Motion.quickMs))
            } else {
                (fadeIn(tween(Tokens.Motion.standardMs)) + scaleIn(initialScale = 0.92f)) togetherWith
                    fadeOut(tween(Tokens.Motion.quickMs))
            }
        },
        label = "status",
    ) { finished ->
        if (finished) {
            ResultBanner(status, onPlayAgain = vm::restart)
        } else {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
            ) {
                Text(
                    statusText(status),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                    OutlinedButton(onClick = vm::undo, enabled = snapshot.canUndo) {
                        Icon(painterResource(R.drawable.ic_undo), contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(Tokens.Space.s))
                        Text(stringResource(R.string.undo))
                    }
                    FilledTonalButton(onClick = vm::restart, enabled = snapshot.moveCount > 0u) {
                        Icon(painterResource(R.drawable.ic_restart), contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(Tokens.Space.s))
                        Text(stringResource(R.string.restart))
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultBanner(status: TurnStatus, onPlayAgain: () -> Unit) {
    val vault = LocalVaultColors.current
    val (accent, subtitle) = when (status) {
        TurnStatus.YouWon, is TurnStatus.NamedWinner -> vault.success to R.string.result_subtitle_won
        is TurnStatus.OpponentWon -> MaterialTheme.colorScheme.error to R.string.result_subtitle_lost
        else -> vault.warning to R.string.result_subtitle_draw
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Tokens.Radius.xl))
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(Tokens.Radius.xl))
            .padding(Tokens.Space.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
    ) {
        Text(
            statusText(status),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Assertive
            },
        )
        Text(
            stringResource(subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Tokens.Space.s))
        Button(onClick = onPlayAgain) {
            Icon(painterResource(R.drawable.ic_restart), contentDescription = null, Modifier.size(18.dp))
            Spacer(Modifier.width(Tokens.Space.s))
            Text(stringResource(R.string.play_again))
        }
    }
}

@Composable
private fun statusText(status: TurnStatus): String = when (status) {
    is TurnStatus.YourTurn -> stringResource(R.string.status_your_turn, status.mark)
    is TurnStatus.AiThinking -> stringResource(R.string.status_ai_thinking, status.name)
    is TurnStatus.TurnOf -> stringResource(R.string.status_turn_of, status.name, status.mark)
    TurnStatus.YouWon -> stringResource(R.string.result_you_won)
    is TurnStatus.OpponentWon -> stringResource(R.string.result_you_lost, status.name)
    is TurnStatus.NamedWinner -> stringResource(R.string.result_named_won, status.name)
    TurnStatus.Draw -> stringResource(R.string.result_draw)
}

@Composable
fun modeLabel(mode: PlayMode, difficulty: Difficulty): String = when (mode) {
    PlayMode.VS_AI -> stringResource(R.string.mode_vs_ai) + " · " + difficultyLabel(difficulty)
    else -> stringResource(R.string.mode_local)
}

@Composable
fun difficultyLabel(d: Difficulty): String = stringResource(
    when (d) {
        Difficulty.EASY -> R.string.difficulty_easy
        Difficulty.MEDIUM -> R.string.difficulty_medium
        Difficulty.HARD -> R.string.difficulty_hard
    },
)

