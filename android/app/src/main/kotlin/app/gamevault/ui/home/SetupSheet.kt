package app.gamevault.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.tictactoe.difficultyLabel

/** Mode, side, difficulty and names in one place, then Start. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupSheet(
    info: GameInfo,
    initial: SetupChoices,
    playerName: String,
    onDismiss: () -> Unit,
    onStart: (GameSetup) -> Unit,
) {
    val modes = info.modes.filter { it == PlayMode.VS_AI || it == PlayMode.LOCAL }
    var mode by remember { mutableStateOf(initial.mode.takeIf { it in modes } ?: modes.first()) }
    var side by remember { mutableIntStateOf(initial.humanSeat) }
    var difficulty by remember {
        mutableStateOf(initial.difficulty.takeIf { it in info.difficulties } ?: info.difficulties.first())
    }
    val seatCount = info.seatLabels.size
    // Seat 1 uses the person's name once they've set one (the default "You" reads oddly here).
    val ownName = playerName.takeIf { it.isNotBlank() && it != stringResource(R.string.default_player_name) }
    val defaultLocal = List(seatCount) { i ->
        if (i == 0 && ownName != null) ownName else stringResource(R.string.default_local_name, i + 1)
    }
    val names = remember { mutableStateListOf(*(initial.localNames ?: defaultLocal).toTypedArray()) }
    val aiName = stringResource(R.string.ai_name)
    val you = playerName.ifBlank { stringResource(R.string.default_player_name) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),) {
        // Options scroll if the window is short (landscape); Start stays visible.
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Tokens.Space.xl),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
            ) {
                Column {
                    Text(info.name, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
                    Text(info.tagline, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                if (modes.size > 1) {
                    Section(stringResource(R.string.setup_mode)) {
                        Segmented(
                            options = modes,
                            selected = mode,
                            label = { stringResource(if (it == PlayMode.VS_AI) R.string.mode_vs_ai else R.string.mode_local) },
                            onSelect = { mode = it },
                        )
                    }
                }

                if (mode == PlayMode.VS_AI) {
                    Section(stringResource(R.string.setup_side), hint = stringResource(R.string.setup_side_hint, info.seatLabels[0])) {
                        Segmented(
                            options = info.seatLabels.indices.toList(),
                            selected = side,
                            label = { info.seatLabels[it] },
                            onSelect = { side = it },
                        )
                    }
                    Section(stringResource(R.string.setup_difficulty)) {
                        Segmented(
                            options = info.difficulties,
                            selected = difficulty,
                            label = { difficultyLabel(it) },
                            onSelect = { difficulty = it },
                        )
                    }
                } else {
                    Section(stringResource(R.string.setup_names)) {
                        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
                            info.seatLabels.forEachIndexed { i, label ->
                                OutlinedTextField(
                                    value = names[i],
                                    onValueChange = { names[i] = it.take(24) },
                                    label = { Text(stringResource(R.string.setup_name_for, label)) },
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
                    val seatNames = if (mode == PlayMode.VS_AI) {
                        List(seatCount) { if (it == side) you else aiName }
                    } else {
                        names.mapIndexed { i, n -> n.trim().ifEmpty { defaultLocal[i] } }
                    }
                    onStart(
                        GameSetup(
                            kind = info.kind,
                            gameId = info.id,
                            gameName = info.name,
                            mode = mode,
                            humanSeat = side,
                            difficulty = difficulty,
                            names = seatNames,
                            seatLabels = info.seatLabels,
                        ),
                    )
                },
                modifier = Modifier
                    .padding(horizontal = Tokens.Space.xl, vertical = Tokens.Space.l)
                    .fillMaxWidth()
                    .heightIn(min = 52.dp),
            ) {
                Text(stringResource(R.string.setup_start), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun Section(title: String, hint: String? = null, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
        if (hint != null) {
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Segmented(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label(option)) }
        }
    }
}
