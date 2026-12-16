package app.gamevault.ui.home
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.gamevault.R
import app.gamevault.core.GameCategory
import app.gamevault.core.GameInfo
import app.gamevault.core.PlayMode
import app.gamevault.core.PuzzleLevel
import app.gamevault.core.PuzzleMode
import app.gamevault.ui.GameSetup
import app.gamevault.ui.SetupChoices
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.components.LocalReduceMotion
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.Piece
import app.gamevault.ui.components.PieceShape
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultMotion
import app.gamevault.ui.components.VaultSegmented
import app.gamevault.ui.components.VaultSwitch
import app.gamevault.ui.components.VaultTextField
import app.gamevault.ui.dotsSizeFor
import app.gamevault.ui.puzzle.PuzzleSetupLogic
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import app.gamevault.ui.tictactoe.difficultyLabel

/**
 * Mode, side, difficulty and names, then Start (§7 "Game setup"): a Material
 * bottom sheet with the game's cover strip on top and connected button groups
 * for each choice (§9). Options scroll on short windows; Start stays pinned.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SetupSheet(
    info: GameInfo,
    initial: SetupChoices,
    playerName: String,
    onDismiss: () -> Unit,
    onStart: (GameSetup) -> Unit,
) {
    val colors = VaultTheme.colors
    val isPuzzle = PuzzleSetupLogic.isPuzzle(info)
    val supportedPuzzleLevels = remember(info.kind) { app.gamevault.core.puzzleLevels(info.kind) }
    val puzzleModes = PuzzleSetupLogic.modes(info)
    val modes = info.modes.filter { it == PlayMode.VS_AI || it == PlayMode.LOCAL }
        .ifEmpty { if (PlayMode.SOLO in info.modes) listOf(PlayMode.SOLO) else listOf(PlayMode.VS_AI) }
    var mode by rememberSaveable(info.id) {
        mutableStateOf(
            when {
                isPuzzle && initial.puzzleMode == PuzzleMode.TWO_PLAYER -> PlayMode.LOCAL
                isPuzzle -> PlayMode.SOLO
                else -> initial.mode.takeIf { it in modes } ?: modes.first()
            },
        )
    }
    var puzzleLevel by rememberSaveable(info.kind) { mutableStateOf(PuzzleSetupLogic.level(info, initial)) }
    var puzzleMode by rememberSaveable(info.id) { mutableStateOf(initial.puzzleMode.takeIf { it in puzzleModes } ?: PuzzleMode.SOLO) }
    var noGuess by rememberSaveable(info.id) { mutableStateOf(initial.noGuess) }
    var questionMarks by rememberSaveable(info.id) { mutableStateOf(initial.questionMarks) }
    var wordTheme by rememberSaveable(info.id) { mutableStateOf(initial.wordTheme) }
    var playerCount by rememberSaveable(info.id) {
        mutableIntStateOf(
            initial.playerCount.takeIf { it in 2..4 } ?: initial.localNames?.size?.coerceIn(2, 4) ?: 4,
        )
    }
    // Coerce into the seats on offer (Ludo: the chosen player count, capped at
    // the catalog's seat labels): a stale recent can carry a seat index from a
    // wider earlier setup, which would leave the picker with no selection.
    val sideSeatCount = if (info.id == "ludo") playerCount.coerceAtMost(info.seatLabels.size.coerceAtLeast(1)) else info.seatLabels.size
    var side by rememberSaveable(info.id) {
        mutableIntStateOf(initial.humanSeat.coerceIn(0, (sideSeatCount - 1).coerceAtLeast(0)))
    }
    var difficulty by rememberSaveable(info.id) {
        mutableStateOf(
            initial.difficulty.takeIf { it in info.difficulties }
                ?: info.difficulties.firstOrNull()
                ?: initial.difficulty,
        )
    }
    var boardStyle by rememberSaveable(info.id) { mutableStateOf(initial.boardStyle) }
    val seatCount = info.seatLabels.size
    // Seat 1 uses the person's name once they've set one (the default "You" reads oddly here).
    val defaultName = stringResource(R.string.default_player_name)
    val ownName = playerName.takeIf { it.isNotBlank() && it != defaultName }
    val defaultLocal = List(seatCount) { i ->
        if (i == 0 && ownName != null) ownName else stringResource(R.string.default_local_name, i + 1)
    }
    val names = remember(info.id) {
        val initialNames = (initial.localNames ?: defaultLocal).toMutableList()
        while (initialNames.size < seatCount) initialNames.add(defaultLocal[initialNames.size])
        mutableStateListOf(*initialNames.take(seatCount).toTypedArray())
    }
    val aiName = stringResource(R.string.ai_name)
    val you = playerName.ifBlank { defaultName }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        // Pull pill centered inside the top padding band (xl tall, same
        // inset as the left/right padding below): drag down to dismiss
        // (back press/gesture dismisses as usual via onDismissRequest).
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
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = Tokens.Space.xl, end = Tokens.Space.xl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
            ) {
                CoverStrip(info)

                if (isPuzzle) {
                    if (supportedPuzzleLevels.size > 1) {
                        Section(stringResource(R.string.setup_difficulty)) {
                            VaultSegmented(
                                options = supportedPuzzleLevels.map {
                                    it to stringResource(
                                        when (it) {
                                            PuzzleLevel.EASY -> R.string.difficulty_easy
                                            PuzzleLevel.MEDIUM -> R.string.difficulty_medium
                                            PuzzleLevel.HARD -> R.string.difficulty_hard
                                            PuzzleLevel.EXPERT -> R.string.common_difficulty_expert
                                        },
                                    )
                                },
                                selected = puzzleLevel,
                                onSelect = { puzzleLevel = it },
                            )
                        }
                    }
                    if (puzzleModes.size > 1) {
                        Section(stringResource(R.string.setup_players)) {
                            VaultSegmented(
                                options = puzzleModes.map {
                                    it to stringResource(if (it == PuzzleMode.SOLO) R.string.mode_solo else R.string.mode_local)
                                },
                                selected = puzzleMode,
                                onSelect = { selectedMode ->
                                    puzzleMode = selectedMode
                                    mode = if (selectedMode == PuzzleMode.TWO_PLAYER) PlayMode.LOCAL else PlayMode.SOLO
                                },
                            )
                        }
                    }
                    if (info.id == "minesweeper") {
                        OptionSwitch(stringResource(R.string.setup_no_guess_boards), noGuess) { noGuess = it }
                        OptionSwitch(stringResource(R.string.setup_question_mark_flags), questionMarks) { questionMarks = it }
                    }
                    if (info.id == "wordsearch") {
                        Section(stringResource(R.string.setup_theme)) {
                            val themes = listOf(
                                null,
                                "animals",
                                "food",
                                "space",
                                "sports",
                                "nature",
                                "ocean",
                                "weather",
                                "music",
                            )
                            VaultSegmented(
                                options = themes.map {
                                    it to when (it) {
                                        "animals" -> stringResource(R.string.wordsearch_theme_animals)
                                        "food" -> stringResource(R.string.wordsearch_theme_food)
                                        "space" -> stringResource(R.string.wordsearch_theme_space)
                                        "sports" -> stringResource(R.string.wordsearch_theme_sports)
                                        "nature" -> stringResource(R.string.wordsearch_theme_nature)
                                        "ocean" -> stringResource(R.string.wordsearch_theme_ocean)
                                        "weather" -> stringResource(R.string.wordsearch_theme_weather)
                                        "music" -> stringResource(R.string.wordsearch_theme_music)
                                        null -> stringResource(R.string.wordsearch_random_theme)
                                        else -> it.replaceFirstChar(Char::uppercase)
                                    }
                                },
                                selected = wordTheme,
                                onSelect = { wordTheme = it },
                            )
                        }
                    }
                } else if (modes.size > 1) {
                    if (info.id == "ludo") {
                        Section(stringResource(R.string.setup_players)) {
                            VaultSegmented(
                                options = listOf(2, 3, 4).map { it to it.toString() },
                                selected = playerCount,
                                onSelect = { count ->
                                    playerCount = count
                                    if (side >= count) side = 0
                                },
                            )
                        }
                    }
                    Section(stringResource(R.string.setup_mode)) {
                        VaultSegmented(
                            options = modes.map { m ->
                                m to stringResource(if (m == PlayMode.VS_AI) R.string.mode_vs_ai else R.string.mode_local)
                            },
                            selected = mode,
                            onSelect = { mode = it },
                        )
                    }
                }
                if (!isPuzzle && mode == PlayMode.VS_AI) {
                    Section(
                        stringResource(R.string.setup_side),
                        hint = stringResource(R.string.setup_side_hint, info.seatLabels.firstOrNull().orEmpty()),
                    ) {
                        val sideSeats = (0 until if (info.id == "ludo") playerCount else info.seatLabels.size).toList()
                        if (info.id == "tictactoe") {
                            // The pieces themselves are the picker: big X / O
                            // in seat colours you tap, not letters in a form.
                            PieceChoiceRow(
                                labels = sideSeats.map { info.seatLabels[it] },
                                selected = side,
                                onSelect = { side = it },
                            )
                        } else {
                            VaultSegmented(
                                options = sideSeats.map { it to info.seatLabels[it] },
                                selected = side,
                                onSelect = { side = it },
                                dotColors = sideSeats.map { colors.seat(it) },
                            )
                        }
                    }
                    if (info.difficulties.size > 1) {
                        Section(
                            stringResource(R.string.setup_difficulty),
                            hint = if (info.id == "dotsboxes") {
                                stringResource(R.string.setup_dots_boxes_hint, dotsSizeFor(difficulty), dotsSizeFor(difficulty))
                            } else {
                                null
                            },
                        ) {
                            VaultSegmented(
                                options = info.difficulties.map { it to difficultyLabel(it) },
                                selected = difficulty,
                                onSelect = { difficulty = it },
                            )
                        }
                    }
                } else if (!isPuzzle && info.seatLabels.isNotEmpty()) {
                    Section(stringResource(R.string.setup_names)) {
                        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                            val nameCount = if (info.id == "ludo") playerCount else info.seatLabels.size
                            (0 until nameCount).forEach { i ->
                                val label = info.seatLabels[i]
                                val nameLabel = stringResource(R.string.setup_name_for, label)
                                VaultTextField(
                                    value = names[i],
                                    onValueChange = { names[i] = it.take(24) },
                                    placeholder = nameLabel,
                                    leadingIcon = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            if (info.id == "tictactoe") {
                                                Piece(
                                                    if (i == 0) PieceShape.X else PieceShape.O,
                                                    colors.seat(i),
                                                    Modifier.size(20.dp),
                                                )
                                            } else {
                                                Box(Modifier.size(18.dp).background(colors.seat(i), CircleShape))
                                            }
                                            Spacer(Modifier.width(8.dp))
                                        }
                                    },
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Words,
                                        imeAction = if (i == nameCount - 1) ImeAction.Done else ImeAction.Next,
                                    ),
                                    modifier = Modifier.fillMaxWidth().semantics {
                                        contentDescription = nameLabel
                                    },
                                )
                            }
                        }
                    }
                }
                // Solo levelled turn games: their VMs read setup.difficulty
                // (BoardOptions.level), not puzzleLevel. Puzzle-category games
                // spell solo as puzzleMode, the rest as mode.
                if (
                    info.id in setOf(
                        "nonogram", "lightsout", "fifteenpuzzle", "flow",
                        "numberguess", "sokoban", "watersort", "mahjongsolitaire", "simon",
                        "stackfall", "reactionsprint", "whackamole",
                        "snake", "stacker", "flappy", "breakout", "anagramrush",
                        // DoodleJump's ArcadeSession takes setup.difficulty too.
                        "doodlejump",
                    ) && info.difficulties.size > 1 &&
                    (if (isPuzzle) puzzleMode == PuzzleMode.SOLO else mode == PlayMode.SOLO)
                ) {
                    Section(stringResource(R.string.setup_difficulty)) {
                        VaultSegmented(
                            options = info.difficulties.map { it to difficultyLabel(it) },
                            selected = difficulty,
                            onSelect = { difficulty = it },
                        )
                    }
                }
            }
            VaultButton(
                onClick = {
                    onStart(
                        GameSetup.of(
                            info, mode, side, difficulty, you = you, aiName = aiName,
                            localNames = names.mapIndexed { i, n -> n.trim().ifEmpty { defaultLocal[i] } },
                            puzzleLevel = puzzleLevel,
                            puzzleMode = puzzleMode,
                            noGuess = noGuess,
                            questionMarks = questionMarks,
                            wordTheme = wordTheme,
                            playerCount = playerCount,
                            boardStyle = boardStyle,
                        ),
                    )
                },
                modifier = Modifier
                    .padding(Tokens.Space.xl)
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                containerColor = colors.gameAccent(info.id),
                contentColor = colors.gameOnAccent(info.id),
            ) {
                Text(stringResource(R.string.setup_start))
            }
        }
    }
}

/** Tic Tac Toe side picker: the actual X / O pieces, big and tappable. */
@Composable
private fun PieceChoiceRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = VaultTheme.colors
    val tactile = LocalTactileFeedback.current
    val reduceMotion = LocalReduceMotion.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { seat, label ->
            val isSelected = seat == selected
            val pieceInteraction = remember(seat) { MutableInteractionSource() }
            val piecePressed by pieceInteraction.collectIsPressedAsState()
            val piecePressScale by animateFloatAsState(
                if (piecePressed && !reduceMotion) 0.97f else 1f,
                spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow),
                label = "pieceChoicePress",
            )
            val pieceBg by animateColorAsState(
                targetValue = if (isSelected) {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                animationSpec = if (reduceMotion) VaultMotion.reduced() else tween(Tokens.Motion.quickMs),
                label = "pieceChoiceBg",
            )
            Box(
                Modifier
                    .weight(1f)
                    .graphicsLayer {
                        scaleX = piecePressScale
                        scaleY = piecePressScale
                    }
                    .heightIn(min = 64.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .background(pieceBg, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
                    .selectable(
                        selected = isSelected,
                        interactionSource = pieceInteraction,
                        role = Role.RadioButton,
                    ) {
                        if (!isSelected) tactile.select()
                        onSelect(seat)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Piece(
                        if (seat == 0) PieceShape.X else PieceShape.O,
                        colors.seat(seat),
                        Modifier.size(28.dp),
                    )
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** The header strip: name and tagline on the game's accent, cover art to the right. */
@Composable
private fun OptionSwitch(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        VaultSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun CoverStrip(info: GameInfo) {
    val colors = VaultTheme.colors
    val on = colors.gameOnAccent(info.id)
    // Shelf resources win over the core catalog (see GameShelf); the catalog
    // name/tagline are the fallback for a game with no shelf entry.
    val shelf = GameShelf.byId(info.id)
    val shownName = shelf?.let { stringResource(it.name) } ?: info.name
    val shownTagline = shelf?.let { stringResource(it.tagline) } ?: info.tagline
    Row(
        Modifier
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .background(colors.gameAccent(info.id))
            .heightIn(min = 112.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.weight(1f).padding(Tokens.Space.l),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs),
        ) {
            Text(
                shownName,
                style = MaterialTheme.typography.headlineSmall,
                color = on,
                modifier = Modifier.semantics { heading() },
            )
            Text(shownTagline, style = MaterialTheme.typography.bodyMedium, color = on)
        }
        GameCover(info.id, Modifier.size(112.dp), cornerRadius = 0.dp)
    }
}

@Composable
private fun Section(title: String, hint: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        content()
        if (hint != null) {
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
