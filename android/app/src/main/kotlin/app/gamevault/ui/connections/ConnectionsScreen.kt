package app.gamevault.ui.connections

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import app.gamevault.ui.components.ResultSheet
import app.gamevault.ui.components.ResultStatus
import app.gamevault.ui.components.UnavailableBoard
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.components.localizedGameName
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.delay

/** Move codes (the FFI contract): `0..15` = toggle a word, 16 = Submit, 17 = clear selection. */
private const val MOVE_SUBMIT = 16
private const val MOVE_CLEAR = 17

/** [BoardView.Connections.solved] value for a word not yet solved. */
private const val UNSOLVED = 255

/**
 * Connections (Word Groups) (one-seat solo game): sixteen words dealt
 * face-up belong to four hidden categories of four. Tap up to four
 * words to select them, then press Submit — a correct four solves
 * the category, a wrong four costs one of four mistakes (see the
 * core). Solved categories are listed above the grid under their
 * names; unsolved category names are never in the board view.
 * Shuffle only reorders the tiles locally; the selection itself is
 * owned by the core (`selectedMask`).
 *
 * BoardView contract assumed here (core candidate sketch): `words`
 * (16, deal order), `selectedMask` (16 bits), `solved` (group id per
 * word, 255 unsolved; the true ids once the game is over),
 * `mistakesLeft`, and `solvedCategories` (names of the solved
 * groups in group-id order, all four once the game is over).
 */
@Composable
fun ConnectionsScreen(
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

    val board = snapshot.board as? BoardView.Connections
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    val words = board.words
    // Unsigned read (Mancala/Reversi pattern): core's 255 sentinel arrives as
    // signed Byte -1 via UniFFI, so `and 0xFF` restores 255 and group ids stay 0..3.
    val solvedIds = board.solved.map { it.toInt() and 0xFF }
    val solvedAt: (Int) -> Int = { pos -> solvedIds.getOrElse(pos) { UNSOLVED } }
    val selectedMask = board.selectedMask.toInt()
    val isSelected: (Int) -> Boolean = { pos -> (selectedMask shr pos) and 1 == 1 }
    val selectedCount = words.indices.count { isSelected(it) }
    val mistakesLeft = board.mistakesLeft.toInt()

    // Solved groups in group-id order; solvedCategories holds exactly
    // their names in that same order (all four once the game is over,
    // with `solved` carrying the true ids), so the two zip together.
    val solvedGroups = words.indices.map { solvedAt(it) }.filter { it != UNSOLVED }.distinct().sorted()
    val nameByGroup = solvedGroups.zip(board.solvedCategories).toMap()
    val unsolvedCount = words.indices.count { solvedAt(it) == UNSOLVED }

    // Local tile order for Shuffle: a permutation of deal positions,
    // reset whenever a new deal arrives, untouched by core moves
    // (undo included — positions simply reappear where they were).
    val dealKey = words.joinToString("|")
    var displayOrder by remember(dealKey) { mutableStateOf(words.indices.toList()) }
    val orderedUnsolved = displayOrder.filter { it in words.indices && solvedAt(it) == UNSOLVED }

    val statusText = when {
        over && snapshot.outcome is GameOutcome.Won -> stringResource(R.string.connections_status_all_sorted)
        over -> stringResource(R.string.connections_status_out_of_mistakes)
        else -> pluralStringResource(R.plurals.connections_mistakes, mistakesLeft, mistakesLeft)
    }

    // The result sheet rises a moment after the final submit lands.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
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
            caption = stringResource(R.string.connections_caption_groups_mistakes, mistakesLeft),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = {
                if (wide600) {
                    ActionDock(
                        canUndo = snapshot.canUndo,
                        canRestart = snapshot.moveCount > 0u,
                        onUndo = vm::undo,
                        onRestart = vm::restart,
                        onNewSetup = onNewSetup,
                    )
                }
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
            // Short stages keep the scrolling column; taller stages use
            // the bounded column below so the weighted unsolved grid can
            // absorb the slack and the button row sits over the dock. A
            // weighted child inside a scroll column cannot absorb slack
            // — its height is unbounded when measured.
            val shortWindow = maxHeight < 520.dp
            val scrollState = rememberScrollState()
            Column(
                Modifier
                    .fillMaxWidth()
                    .then(if (wide600) Modifier else Modifier.widthIn(max = 600.dp))
                    .then(
                        if (shortWindow) {
                            Modifier.verticalScroll(scrollState)
                        } else {
                            Modifier.fillMaxHeight()
                        },
                    ),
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

                // Solved categories, each under its revealed name.
                solvedGroups.forEach { group ->
                    val groupWords = words.indices
                        .filter { solvedAt(it) == group }
                        .map { words[it] }
                    SolvedGroupRow(
                        label = nameByGroup[group] ?: stringResource(R.string.connections_caption_group, group + 1),
                        words = groupWords,
                        group = group,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (orderedUnsolved.isNotEmpty()) {
                    GameBoardSurface(
                        Modifier.fillMaxWidth().then(
                            if (shortWindow) Modifier else Modifier.weight(1f),
                        ),
                    ) {
                        Column(
                            Modifier.then(
                                if (shortWindow) Modifier else Modifier.fillMaxSize(),
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            orderedUnsolved.chunked(4).forEach { rowPositions ->
                                Row(
                                    Modifier.fillMaxWidth().then(
                                        if (shortWindow) Modifier else Modifier.weight(1f),
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    rowPositions.forEach { pos ->
                                        val selected = isSelected(pos)
                                        WordTile(
                                            word = words[pos],
                                            selected = selected,
                                            enabled = !over && (selected || selectedCount < 4),
                                            modifier = Modifier.weight(1f).then(
                                                if (shortWindow) Modifier else Modifier.fillMaxHeight(),
                                            ),
                                            onClick = { vm.play(pos) },
                                        )
                                    }
                                    // Keep a partial last row's tiles square-ish.
                                    repeat(4 - rowPositions.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                // With no unsolved grid left, this spacer (instead of
                // the weighted grid) keeps the button row over the dock.
                if (!shortWindow && orderedUnsolved.isEmpty()) {
                    Spacer(Modifier.weight(1f))
                }

                Row(
                    Modifier.fillMaxWidth().widthIn(max = 460.dp),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                ) {
                    VaultTonalButton(
                        onClick = { displayOrder = displayOrder.shuffled() },
                        enabled = !over && unsolvedCount > 1,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.connections_action_shuffle), maxLines = 1) }
                    VaultTonalButton(
                        onClick = { vm.play(MOVE_CLEAR) },
                        enabled = !over && selectedCount > 0,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.connections_action_deselect_all), maxLines = 1) }
                    VaultButton(
                        onClick = { vm.play(MOVE_SUBMIT) },
                        enabled = !over && selectedCount == 4,
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.connections_action_submit), maxLines = 1) }
                }
                Spacer(Modifier.heightIn(min = 4.dp))
            }
        }
        if (!wide600) {
            Box(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                ActionDock(
                    canUndo = snapshot.canUndo,
                    canRestart = snapshot.moveCount > 0u,
                    onUndo = vm::undo,
                    onRestart = vm::restart,
                    onNewSetup = onNewSetup,
                )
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
            line = resultLine ?: connectionsResultLine(snapshot),
            onDismiss = { showResult = false },
            onPlayAgain = {
                showResult = false
                vm.restart()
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

/** One word tile in the unsolved grid; fills and rings while selected. */
@Composable
private fun WordTile(
    word: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val wordDesc = stringResource(R.string.connections_a11y_word, word)
    val selectedStateDesc = stringResource(R.string.common_selected)
    val notSelectedStateDesc = stringResource(R.string.common_not_selected)
    // Select pulse: pop when this tile becomes selected (deselect pops
    // back the same way). Seeded with the current state so a dealt
    // board does not pop on first composition.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val tilePop = remember { Animatable(1f) }
    var prevSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        val wasSelected = prevSelected
        prevSelected = selected
        if (wasSelected != selected && !reduceMotionNow.value) {
            tilePop.snapTo(if (selected) 0.85f else 0.92f)
            tilePop.animateTo(1f, VaultMotion.piece())
        }
    }
    Box(
        modifier
            .graphicsLayer {
                scaleX = tilePop.value
                scaleY = tilePop.value
            }
            .heightIn(min = 52.dp)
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
                contentDescription = wordDesc
                stateDescription = if (selected) selectedStateDesc else notSelectedStateDesc
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            word,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
}

/** A solved category row: its revealed name over its four words. */
@Composable
private fun SolvedGroupRow(
    label: String,
    words: List<String>,
    group: Int,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val containers = listOf(
        scheme.primaryContainer,
        scheme.secondaryContainer,
        scheme.tertiaryContainer,
        scheme.surfaceContainerHigh,
    )
    val onContainers = listOf(
        scheme.onPrimaryContainer,
        scheme.onSecondaryContainer,
        scheme.onTertiaryContainer,
        scheme.onSurface,
    )
    val container = containers[group % containers.size]
    val onContainer = onContainers[group % onContainers.size]
    val wordList = words.joinToString(", ")
    val solvedGroupDesc = stringResource(R.string.connections_a11y_solved_group, label, wordList)
    // Reveal settle: a newly solved group row pops in as it appears.
    val reduceMotionNow = rememberUpdatedState(LocalReduceMotion.current)
    val groupPop = remember { Animatable(1f) }
    LaunchedEffect(group) {
        if (!reduceMotionNow.value) {
            groupPop.snapTo(0.9f)
            groupPop.animateTo(1f, VaultMotion.piece())
        }
    }
    Surface(
        color = container,
        shape = MaterialTheme.shapes.large,
        modifier = modifier
            .graphicsLayer {
                scaleX = groupPop.value
                scaleY = groupPop.value
            }
            .semantics(mergeDescendants = true) {
                contentDescription = solvedGroupDesc
            },
    ) {
        Column(
            Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = onContainer,
                textAlign = TextAlign.Center,
            )
            Text(
                wordList,
                style = MaterialTheme.typography.bodyMedium,
                color = onContainer,
                textAlign = TextAlign.Center,
            )
        }
    }
}
