package app.gamevault.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.gamevault.R
import app.gamevault.core.GameInfo
import app.gamevault.core.PlayMode
import app.gamevault.ui.GameSetup
import app.gamevault.ui.SetupChoices
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.components.Piece
import app.gamevault.ui.components.PieceShape
import app.gamevault.ui.components.SlabButton
import app.gamevault.ui.components.SlabPicker
import app.gamevault.ui.components.SlabStyle
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import app.gamevault.ui.tictactoe.difficultyLabel

/**
 * Mode, side, difficulty and names, then Start (§7 "Game setup"): a bottom
 * sheet with the game's cover strip on top. Options scroll on short windows;
 * Start stays pinned and visible.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupSheet(
    info: GameInfo,
    initial: SetupChoices,
    playerName: String,
    onDismiss: () -> Unit,
    onStart: (GameSetup) -> Unit,
) {
    val colors = VaultTheme.colors
    val modes = info.modes.filter { it == PlayMode.VS_AI || it == PlayMode.LOCAL }.ifEmpty { info.modes }
    var mode by remember { mutableStateOf(initial.mode.takeIf { it in modes } ?: modes.first()) }
    var side by remember { mutableIntStateOf(initial.humanSeat) }
    var difficulty by remember {
        mutableStateOf(initial.difficulty.takeIf { it in info.difficulties } ?: info.difficulties.firstOrNull() ?: initial.difficulty)
    }
    val seatCount = info.seatLabels.size
    // Seat 1 uses the person's name once they've set one (the default "You" reads oddly here).
    val defaultName = stringResource(R.string.default_player_name)
    val ownName = playerName.takeIf { it.isNotBlank() && it != defaultName }
    val defaultLocal = List(seatCount) { i ->
        if (i == 0 && ownName != null) ownName else stringResource(R.string.default_local_name, i + 1)
    }
    val names = remember { mutableStateListOf(*(initial.localNames ?: defaultLocal).toTypedArray()) }
    while (names.size < seatCount) names.add(defaultLocal[names.size])
    val aiName = stringResource(R.string.ai_name)
    val you = playerName.ifBlank { defaultName }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Tokens.Space.l),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.xl),
            ) {
                CoverStrip(info)

                if (modes.size > 1) {
                    Section(stringResource(R.string.setup_mode)) {
                        SlabPicker(
                            options = modes,
                            selected = mode,
                            onSelect = { mode = it },
                            label = { stringResource(if (it == PlayMode.VS_AI) R.string.mode_vs_ai else R.string.mode_local) },
                        )
                    }
                }

                if (mode == PlayMode.VS_AI) {
                    Section(stringResource(R.string.setup_side), hint = stringResource(R.string.setup_side_hint, info.seatLabels.firstOrNull().orEmpty())) {
                        SidePicker(info.seatLabels, side) { side = it }
                    }
                    if (info.difficulties.size > 1) {
                        Section(stringResource(R.string.setup_difficulty)) {
                            SlabPicker(
                                options = info.difficulties,
                                selected = difficulty,
                                onSelect = { difficulty = it },
                                label = { difficultyLabel(it) },
                            )
                        }
                    }
                } else {
                    Section(stringResource(R.string.setup_names)) {
                        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                            info.seatLabels.forEachIndexed { i, label ->
                                OutlinedTextField(
                                    value = names[i],
                                    onValueChange = { names[i] = it.take(24) },
                                    label = { Text(stringResource(R.string.setup_name_for, label)) },
                                    leadingIcon = {
                                        Piece(if (i == 0) PieceShape.X else PieceShape.O, colors.seat(i), Modifier.size(22.dp))
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(Tokens.Radius.m),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.textPrimary,
                                        unfocusedBorderColor = colors.border,
                                        focusedContainerColor = colors.surfaceRaised,
                                        unfocusedContainerColor = colors.surfaceRaised,
                                        focusedLabelColor = colors.textSecondary,
                                        cursorColor = colors.textPrimary,
                                    ),
                                    keyboardOptions = KeyboardOptions(
                                        capitalization = KeyboardCapitalization.Words,
                                        imeAction = if (i == seatCount - 1) ImeAction.Done else ImeAction.Next,
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
            SlabButton(
                text = stringResource(R.string.setup_start),
                onClick = {
                    onStart(
                        GameSetup.of(
                            info, mode, side, difficulty, you = you, aiName = aiName,
                            localNames = names.mapIndexed { i, n -> n.trim().ifEmpty { defaultLocal[i] } },
                        ),
                    )
                },
                style = SlabStyle.Game(info.id),
                icon = R.drawable.ic_play_arrow,
                modifier = Modifier
                    .padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.l)
                    .fillMaxWidth(),
            )
        }
    }
}

/** The header strip: name and tagline on the game's ink, cover art to the right. */
@Composable
private fun CoverStrip(info: GameInfo) {
    val colors = VaultTheme.colors
    val on = colors.gameOnAccent(info.id)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Tokens.Radius.l))
            .background(colors.gameAccent(info.id))
            .heightIn(min = 112.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(Tokens.Space.l), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Text(info.name, style = VaultTheme.type.title, color = on, modifier = Modifier.semantics { heading() })
            Text(info.tagline, style = VaultTheme.type.callout, color = on)
        }
        GameCover(info.id, Modifier.size(112.dp), cornerRadius = 0.dp)
    }
}

/** X and O as real pieces you tap. */
@Composable
private fun SidePicker(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = VaultTheme.colors
    SlabPicker(
        options = labels.indices.toList(),
        selected = selected,
        onSelect = onSelect,
        label = { labels[it] },
        minItemHeight = 64.dp,
        cornerRadius = Tokens.Radius.l,
    ) { seat, isSelected ->
        val label = stringResource(R.string.setup_side_option, labels[seat])
        Row(
            Modifier.semantics(mergeDescendants = true) { contentDescription = label },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Space.s),
        ) {
            Box(Modifier.size(34.dp)) {
                Piece(
                    if (seat == 0) PieceShape.X else PieceShape.O,
                    if (isSelected) colors.seat(seat) else colors.textTertiary,
                    Modifier.size(34.dp),
                )
            }
            Text(
                labels[seat],
                style = VaultTheme.type.headline,
                color = if (isSelected) colors.textPrimary else colors.textSecondary,
            )
        }
    }
}

@Composable
private fun Section(title: String, hint: String? = null, content: @Composable () -> Unit) {
    val colors = VaultTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(title, style = VaultTheme.type.headline, color = colors.textPrimary, modifier = Modifier.semantics { heading() })
        content()
        if (hint != null) {
            Text(hint, style = VaultTheme.type.caption, color = colors.textSecondary)
        }
    }
}
