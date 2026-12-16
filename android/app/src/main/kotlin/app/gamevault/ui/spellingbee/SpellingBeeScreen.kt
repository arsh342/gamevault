package app.gamevault.ui.spellingbee

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.R
import app.gamevault.core.BoardView
import app.gamevault.feedback.Feedback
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
import kotlin.math.cos
import kotlin.math.sin
import app.gamevault.ui.components.ResultLine as SharedResultLine

/** Move codes, mirroring the core: 0–6 tap that hive position, 7 = Delete, 8 = Submit, 9 = Shuffle, 10 = Hint, 11 = Finish. */
private const val MOVE_DELETE = 7
private const val MOVE_SUBMIT = 8
private const val MOVE_SHUFFLE = 9
private const val MOVE_HINT = 10
private const val MOVE_FINISH = 11

/** `lastInvalid` codes from the core board view (0 = none). */
private const val INVALID_TOO_SHORT = 1
private const val INVALID_NO_CENTER = 2
private const val INVALID_OUTSIDE_LETTER = 3
private const val INVALID_NOT_WORD = 4
private const val INVALID_ALREADY_FOUND = 5

private val HiveMaxSize = 400.dp

/** A flat-top hexagon, for the hive cells. */
private val HexShape: Shape = GenericShape { size, _ ->
    val w = size.width
    val h = size.height
    moveTo(w * 0.25f, 0f)
    lineTo(w * 0.75f, 0f)
    lineTo(w, h * 0.5f)
    lineTo(w * 0.75f, h)
    lineTo(w * 0.25f, h)
    lineTo(0f, h * 0.5f)
    close()
}

/**
 * Spelling Bee (one-seat solo game, untimed): tap hive letters to
 * build a word of 4+ letters that uses the centre letter, Submit
 * it, Shuffle the outers when stuck, Hint for the first letter and
 * length of a missing word, and Finish when done. The board carries found
 * words and the running score only — never the answer list.
 */
@Composable
fun SpellingBeeScreen(
    vm: SpellingBeeViewModel,
    feedback: Feedback,
    onClose: () -> Unit,
    onNewSetup: () -> Unit,
) {
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val stickyReject by vm.rejectReason.collectAsStateWithLifecycle()
    val resultLine by vm.resultLine.collectAsStateWithLifecycle()
    val bestScore by vm.bestScore.collectAsStateWithLifecycle()
    val newBestScore by vm.newBestScore.collectAsStateWithLifecycle()
    val setup = vm.setup
    val view = LocalView.current
    LaunchedEffect(vm) { vm.feedback.collect { feedback.play(it, view) } }

    val board = snapshot.board as? BoardView.SpellingBee
    if (board == null) {
        UnavailableBoard(onClose)
        return
    }

    val over = snapshot.result != null
    // Hive letters as ints (lowercase ASCII bytes from the core);
    // index 0 is the centre letter.
    val letters = board.letters.map { it.toInt() }
    val current = board.current.map { it.toInt() }
    val found = board.found
    val score = board.score.toInt()
    val hintsUsed = board.hintsUsed.toInt()
    // The board's single-u8 hint transport packs length + first
    // letter (see pack_hint in the core): 0 = none, else
    // 1 + ((len - 4) << 5 | first - 'a').
    val hintPacked = board.hintLength.toInt()
    val hintLength = if (hintPacked == 0) 0 else 4 + ((hintPacked - 1) shr 5)
    val hintFirstLetter = if (hintPacked == 0) 0 else 'a'.code + ((hintPacked - 1) and 31)
    // Sticky reject reason from the VM (the core clears its own
    // reason on the next tap, which used to erase the explanation).
    val shownInvalid = stickyReject
    val legal = remember(snapshot.legalMoves) { snapshot.legalMoves.map { it.toInt() }.toSet() }

    // The entry being built, from the raw bytes (already lowercase),
    // so the preview is locale-proof.
    val currentWord = current
        .filter { it in 1..127 }
        .joinToString("") { it.toChar().uppercaseChar().toString() }

    val canSubmit = !over && current.isNotEmpty() && MOVE_SUBMIT in legal

    // Briefly pulse the hinted word's first letter in the hive.
    var hintPulseLetter by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(hintsUsed, hintFirstLetter) {
        if (hintsUsed > 0 && hintFirstLetter in 97..122) {
            hintPulseLetter = hintFirstLetter
            delay(1600)
            hintPulseLetter = null
        } else {
            hintPulseLetter = null
        }
    }

    // The result sheet rises a moment after the game ends.
    var showResult by remember { mutableStateOf(false) }
    LaunchedEffect(over, snapshot.revision) {
        if (over) {
            delay(Tokens.Motion.resultDelayMs.toLong())
            showResult = true
        } else {
            showResult = false
        }
    }

    val previewRow: @Composable (Modifier) -> Unit = { modifier ->
        val currentWordDesc = if (currentWord.isEmpty()) {
            stringResource(R.string.spellingbee_a11y_no_word)
        } else {
            stringResource(R.string.spellingbee_a11y_current_word, currentWord)
        }
        Row(
            modifier,
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (currentWord.isEmpty()) "—" else currentWord,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics {
                    contentDescription = currentWordDesc
                },
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(Tokens.Radius.pill),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        "${stringResource(R.string.spellingbee_found_words)} ${found.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(Tokens.Radius.pill),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        stringResource(R.string.common_score_value, score),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
                    )
                }
            }
        }
    }
    val feedbackLine: @Composable (Modifier) -> Unit = { modifier ->
        val messageRes = when (shownInvalid) {
            INVALID_TOO_SHORT -> R.string.spellingbee_feedback_too_short
            INVALID_NO_CENTER -> R.string.spellingbee_feedback_no_centre
            INVALID_OUTSIDE_LETTER -> R.string.spellingbee_feedback_outside_letter
            INVALID_NOT_WORD -> R.string.spellingbee_feedback_not_word
            INVALID_ALREADY_FOUND -> R.string.spellingbee_feedback_already_found
            else -> null
        }
        val message = messageRes?.let { stringResource(it) }
        val hintText = if (hintLength > 0 && hintFirstLetter in 97..122) {
            stringResource(
                R.string.spellingbee_hint_first_letter,
                hintLength,
                hintFirstLetter.toChar().uppercaseChar().toString(),
            )
        } else if (hintLength > 0) {
            stringResource(R.string.spellingbee_hint_still_out_there, hintLength)
        } else {
            null
        }
        val text = message ?: hintText
        if (text != null) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (message != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = modifier
                    .heightIn(min = 24.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        } else if (hintsUsed > 0) {
            Text(
                pluralStringResource(R.plurals.spellingbee_hints_used, hintsUsed, hintsUsed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier.heightIn(min = 24.dp),
            )
        }
    }
    val buttonRow: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            VaultTonalButton(
                onClick = { vm.play(MOVE_DELETE) },
                enabled = !over && current.isNotEmpty() && MOVE_DELETE in legal,
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.spellingbee_delete), maxLines = 1) }
            VaultButton(
                onClick = { vm.play(MOVE_SUBMIT) },
                enabled = canSubmit,
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.spellingbee_submit), maxLines = 1) }
            VaultTonalButton(
                onClick = { vm.play(MOVE_FINISH) },
                enabled = !over && MOVE_FINISH in legal,
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.spellingbee_finish), maxLines = 1) }
        }
    }
    val buttonRow2: @Composable (Modifier) -> Unit = { modifier ->
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
            VaultTonalButton(
                onClick = { vm.play(MOVE_SHUFFLE) },
                enabled = !over && MOVE_SHUFFLE in legal,
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.spellingbee_shuffle), maxLines = 1) }
            VaultTonalButton(
                onClick = { vm.play(MOVE_HINT) },
                enabled = !over && MOVE_HINT in legal,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    stringResource(R.string.spellingbee_hint_button, hintsUsed),
                    maxLines = 1,
                )
            }
        }
    }
    val foundWords: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            Text(
                stringResource(R.string.spellingbee_found_words),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (found.isEmpty()) {
                Text(
                    stringResource(R.string.spellingbee_no_words_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                FoundWordChips(found, letters)
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
    ) {
        val wide600 = LocalConfiguration.current.screenWidthDp >= 600
        val hiveMax = if (wide600) 640.dp else HiveMaxSize
        GameTopBar(
            title = localizedGameName(setup.gameId, setup.gameName),
            caption = stringResource(R.string.mode_solo),
            onClose = onClose,
            onRestart = vm::restart,
            onNewSetup = onNewSetup,
            showActions = false,
            actions = {
                ActionDock(
                    canUndo = snapshot.canUndo,
                    canRestart = snapshot.moveCount > 0u,
                    onUndo = vm::undo,
                    onRestart = vm::restart,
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
                .padding(horizontal = Tokens.Space.m, vertical = Tokens.Space.s),
        ) {
            val availableWidth = maxWidth
            val availableHeight = maxHeight
            if (availableHeight < 520.dp) {
                // Short windows (landscape phones, foldable half-open):
                // hive left, status/buttons/words right.
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val hiveSize = minOf(availableHeight, availableWidth * 0.55f, hiveMax)
                    // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Hive(
                            letters = letters,
                            current = current,
                            legal = legal,
                            enabled = !over,
                            onTap = vm::play,
                            highlightLetter = hintPulseLetter,
                            modifier = Modifier.size(hiveSize),
                        )
                    }
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(
                            Tokens.Space.m,
                            Alignment.CenterVertically,
                        ),
                    ) {
                        previewRow(Modifier.fillMaxWidth().widthIn(max = 420.dp))
                        Column(
                            Modifier.fillMaxWidth().widthIn(max = 420.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            feedbackLine(Modifier.fillMaxWidth())
                            buttonRow(Modifier.fillMaxWidth())
                            buttonRow2(Modifier.fillMaxWidth().padding(top = Tokens.Space.s))
                        }
                        foundWords(Modifier.fillMaxWidth().widthIn(max = 420.dp))
                    }
                }
            } else if (wide600 || availableHeight >= 640.dp) {
                // Tall/wide windows (foldables, tablets): the screen itself
                // must not scroll. Top bar and dock sit outside this stage,
                // so they are already excluded from availableHeight. The
                // hive takes the height left after the preview/score row,
                // feedback and action rows, plus a minimum found-words region
                // (heading + gap + one chip row). Buttons stay pinned
                // above the found-words region, which scrolls internally.
                val buttonsReserve = 48.dp + Tokens.Space.s + 48.dp
                val hiveHeightBudget = maxOf(
                    availableHeight - 40.dp - 24.dp - buttonsReserve -
                        Tokens.Space.m * 4f - 64.dp,
                    0.dp,
                )
                val hiveSize = minOf(availableWidth, hiveHeightBudget)
                Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    previewRow(Modifier.fillMaxWidth().widthIn(max = hiveSize))
                    // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Hive(
                            letters = letters,
                            current = current,
                            legal = legal,
                            enabled = !over,
                            onTap = vm::play,
                            highlightLetter = hintPulseLetter,
                            modifier = Modifier.size(hiveSize),
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().widthIn(max = hiveSize),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        feedbackLine(Modifier.fillMaxWidth())
                        buttonRow(Modifier.fillMaxWidth())
                        buttonRow2(Modifier.fillMaxWidth().padding(top = Tokens.Space.s))
                    }
                    Box(
                        Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        foundWords(
                            Modifier
                                .fillMaxWidth()
                                .widthIn(max = hiveSize)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = Tokens.Space.s),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    // Board geometry is absolute (offset-positioned children): force LTR so it does not mirror in RTL locales.
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Hive(
                            letters = letters,
                            current = current,
                            legal = legal,
                            enabled = !over,
                            onTap = vm::play,
                            highlightLetter = hintPulseLetter,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = hiveMax)
                                .aspectRatio(1f),
                        )
                    }
                    previewRow(Modifier.fillMaxWidth().widthIn(max = hiveMax))
                    Column(
                        Modifier.fillMaxWidth().widthIn(max = hiveMax),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        feedbackLine(Modifier.fillMaxWidth())
                        buttonRow(Modifier.fillMaxWidth())
                        buttonRow2(Modifier.fillMaxWidth().padding(top = Tokens.Space.s))
                    }
                    foundWords(Modifier.fillMaxWidth().widthIn(max = hiveMax))
                }
            }
        }
    }

    if (showResult) {
        // Finish-anytime score chase (the core reports Won even at
        // score 0): Score/Best only, never a win title.
        ResultSheet(
            gameId = setup.gameId,
            status = ResultStatus.GAME_OVER,
            titleOverride = if (newBestScore) {
                stringResource(R.string.common_new_best_score)
            } else {
                stringResource(R.string.common_score_value, score)
            },
            line = resultLine ?: if (board.pangramFound) {
                SharedResultLine.Record(R.string.result_spelling_score_best_pangram, score, bestScore, found.size)
            } else {
                SharedResultLine.Record(R.string.result_spelling_score_best, score, bestScore, found.size)
            },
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

/** The hive: centre hex (index 0) with six outer hexes around it. */
@Composable
private fun Hive(
    letters: List<Int>,
    current: List<Int>,
    legal: Set<Int>,
    enabled: Boolean,
    onTap: (Int) -> Unit,
    modifier: Modifier = Modifier,
    highlightLetter: Int? = null,
) {
    GameBoardSurface(modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cell = maxWidth * 0.31f
            val radiusX = maxWidth * 0.335f
            val radiusY = maxHeight * 0.335f
            // Centre cell (position 0).
            HiveCell(
                letterCode = letters.getOrElse(0) { 0 },
                isCenter = true,
                position = 0,
                tapCount = current.count { it == letters.getOrNull(0) },
                canTap = enabled && 0 in legal,
                highlighted = highlightLetter != null && letters.getOrNull(0) == highlightLetter,
                onClick = { onTap(0) },
                modifier = Modifier
                    .size(cell)
                    .offset(
                        x = (maxWidth - cell) / 2,
                        y = (maxHeight - cell) / 2,
                    ),
            )
            // Outer cells (positions 1..6) every 60°, starting up.
            for (position in 1..6) {
                val angle = Math.toRadians(-90.0 + (position - 1) * 60.0)
                val dx = radiusX * cos(angle).toFloat()
                val dy = radiusY * sin(angle).toFloat()
                HiveCell(
                    letterCode = letters.getOrElse(position) { 0 },
                    isCenter = false,
                    position = position,
                    tapCount = letters.getOrNull(position)?.let { letter ->
                        current.count { it == letter }
                    } ?: 0,
                    canTap = enabled && position in legal,
                    highlighted = highlightLetter != null &&
                        letters.getOrNull(position) == highlightLetter,
                    onClick = { onTap(position) },
                    modifier = Modifier
                        .size(cell)
                        .offset(
                            x = (maxWidth - cell) / 2 + dx,
                            y = (maxHeight - cell) / 2 + dy,
                        ),
                )
            }
        }
    }
}

/**
 * One hive cell: a hexagon letter tile. The centre is raised on the
 * primary container; outers sit on the highest surface container.
 * Tapping sends the cell's hive position — the core appends its
 * letter to the current entry.
 */
@Composable
private fun HiveCell(
    letterCode: Int,
    isCenter: Boolean,
    position: Int,
    tapCount: Int,
    canTap: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val letter = if (letterCode in 1..127) letterCode.toChar().uppercaseChar().toString() else "—"
    val background = when {
        highlighted -> scheme.secondaryContainer
        isCenter -> scheme.primaryContainer
        else -> scheme.surfaceContainerHighest
    }
    val hiveDesc = if (isCenter) {
        stringResource(R.string.spellingbee_a11y_centre_letter, letter)
    } else {
        stringResource(R.string.spellingbee_a11y_outer_letter, letter, position)
    }
    val hiveState = when {
        tapCount == 0 -> stringResource(R.string.spellingbee_a11y_not_in_current_word)
        tapCount == 1 -> stringResource(R.string.spellingbee_a11y_used_once)
        else -> stringResource(R.string.spellingbee_a11y_used_times, tapCount)
    }
    // Tap settle: pops each time this letter joins the current entry.
    Box(
        modifier
            .settlePop(settleKey = tapCount)
            .clip(HexShape)
            .background(background)
            .clickable(enabled = canTap, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = hiveDesc
                stateDescription = hiveState
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            letter,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = when {
                highlighted -> scheme.onSecondaryContainer
                isCenter -> scheme.onPrimaryContainer
                else -> scheme.onSurface
            },
            maxLines = 1,
        )
    }
}

/** Found words as labelled chips, in submission order; pangrams are raised. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoundWordChips(words: List<String>, hiveLetters: List<Int>) {
    val hiveSet = hiveLetters.filter { it in 1..127 }.map { it.toChar().lowercaseChar() }.toSet()
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.xs, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs),
    ) {
        words.forEach { word ->
            val label = word.uppercase()
            val isPangram = hiveSet.size == 7 && word.lowercase().toSet() == hiveSet
            val chipDesc = stringResource(
                if (isPangram) {
                    R.string.spellingbee_a11y_found_pangram
                } else {
                    R.string.spellingbee_a11y_found_word
                },
                label,
            )
            Surface(
                shape = RoundedCornerShape(Tokens.Radius.pill),
                color = if (isPangram) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier.semantics(mergeDescendants = true) {
                    contentDescription = chipDesc
                },
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isPangram) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    modifier = Modifier.padding(
                        horizontal = Tokens.Space.m,
                        vertical = Tokens.Space.s,
                    ),
                )
            }
        }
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
