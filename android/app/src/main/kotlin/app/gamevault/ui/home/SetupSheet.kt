package app.gamevault.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.painterResource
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
import app.gamevault.ui.components.ConnectedChoice
import app.gamevault.ui.components.GameCover
import app.gamevault.ui.components.Piece
import app.gamevault.ui.components.PieceShape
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
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Tokens.Space.l),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
            ) {
                CoverStrip(info)

                if (modes.size > 1) {
                    Section(stringResource(R.string.setup_mode)) {
                        ConnectedChoice(modes, mode, { mode = it }) { m, _ ->
                            Text(stringResource(if (m == PlayMode.VS_AI) R.string.mode_vs_ai else R.string.mode_local))
                        }
                    }
                }

                if (mode == PlayMode.VS_AI) {
                    Section(stringResource(R.string.setup_side), hint = stringResource(R.string.setup_side_hint, info.seatLabels.firstOrNull().orEmpty())) {
                        ConnectedChoice(info.seatLabels.indices.toList(), side, { side = it }, minHeight = 56.dp) { seat, checked ->
                            val label = stringResource(R.string.setup_side_option, info.seatLabels[seat])
                            Row(
                                Modifier.semantics(mergeDescendants = true) { contentDescription = label },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                // On the filled (checked) button the mark takes the content colour so it stays legible.
                                Piece(
                                    if (seat == 0) PieceShape.X else PieceShape.O,
                                    if (checked) LocalContentColor.current else colors.seat(seat),
                                    Modifier.size(22.dp),
                                )
                                Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                                Text(info.seatLabels[seat])
                            }
                        }
                    }
                    if (info.difficulties.size > 1) {
                        Section(stringResource(R.string.setup_difficulty)) {
                            ConnectedChoice(info.difficulties, difficulty, { difficulty = it }) { d, _ -> Text(difficultyLabel(d)) }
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
                                        Piece(if (i == 0) PieceShape.X else PieceShape.O, colors.seat(i), Modifier.size(20.dp))
                                    },
                                    singleLine = true,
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
            Button(
                onClick = {
                    onStart(
                        GameSetup.of(
                            info, mode, side, difficulty, you = you, aiName = aiName,
                            localNames = names.mapIndexed { i, n -> n.trim().ifEmpty { defaultLocal[i] } },
                        ),
                    )
                },
                shapes = ButtonDefaults.shapesFor(ButtonDefaults.MediumContainerHeight),
                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight, hasStartIcon = true),
                modifier = Modifier
                    .padding(Tokens.Space.l)
                    .fillMaxWidth()
                    .heightIn(min = ButtonDefaults.MediumContainerHeight),
            ) {
                Icon(painterResource(R.drawable.ic_play_arrow), null, Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MediumContainerHeight)))
                Spacer(Modifier.size(ButtonDefaults.iconSpacingFor(ButtonDefaults.MediumContainerHeight)))
                Text(stringResource(R.string.setup_start), style = ButtonDefaults.textStyleFor(ButtonDefaults.MediumContainerHeight))
            }
        }
    }
}

/** The header strip: name and tagline on the game's accent, cover art to the right. */
@Composable
private fun CoverStrip(info: GameInfo) {
    val colors = VaultTheme.colors
    val on = colors.gameOnAccent(info.id)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.gameAccent(info.id))
            .heightIn(min = 112.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(Tokens.Space.l), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
            Text(info.name, style = MaterialTheme.typography.headlineSmall, color = on, modifier = Modifier.semantics { heading() })
            Text(info.tagline, style = MaterialTheme.typography.bodyMedium, color = on)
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
