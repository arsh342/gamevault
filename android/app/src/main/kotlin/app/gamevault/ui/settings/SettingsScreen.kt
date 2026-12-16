package app.gamevault.ui.settings
import android.util.Log
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.Theme
import app.gamevault.ui.components.LocalTactileFeedback
import app.gamevault.ui.components.VaultButton
import app.gamevault.ui.components.VaultSegmented
import app.gamevault.ui.components.VaultSwitch
import app.gamevault.ui.components.VaultTextButton
import app.gamevault.ui.components.VaultTextField
import app.gamevault.ui.components.VaultTonalButton
import app.gamevault.ui.theme.OneUiBlockRadius
import app.gamevault.ui.theme.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.oneuiproject.oneui.R as OneUiR

/** At/above this width settings use two columns of section cards (foldables/tablets). */
private val WideMinWidth = 800.dp

/**
 * Settings as Material intends (§9): a large flexible app bar over grouped
 * list items, Switches, a connected button group for the theme, and dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(app: GameVaultApp) {
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    // Saveable so typed-but-unsaved text survives tab switches / process
    // death (the debounced write below then persists it on return).
    var name by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(settings.playerName) }
    // The vertical rail is an absolute overlay (like the phone pill):
    // no end clearance is reserved for it, content flows underneath.
    // Persist debounced (and allow clearing the name entirely): per-keystroke
    // writes churned the settings flow and the FFI writer queue.
    LaunchedEffect(name) {
        delay(400)
        val trimmed = name.trim()
        if (trimmed != settings.playerName) app.settings.update { it.apply { playerName = trimmed } }
    }
    // Section blocks shared verbatim by the single-column layout and the
    // wide two-column layout: only their arrangement changes below, so
    // taps, switch/segmented animations and semantics are identical.
    val appearanceGroup: @Composable () -> Unit = {
        Group(stringResource(R.string.settings_appearance)) {
            Item {
                Column(Modifier.padding(bottom = Tokens.Space.m)) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.settings_theme)) },
                        colors = ItemColors,
                    )
                    val themes = listOf(Theme.SYSTEM to R.string.theme_system, Theme.LIGHT to R.string.theme_light, Theme.DARK to R.string.theme_dark)
                    VaultSegmented(
                        options = themes.map { it.first to stringResource(it.second) },
                        selected = settings.theme,
                        onSelect = { theme -> app.settings.update { it.apply { this.theme = theme } } },
                        modifier = Modifier.padding(horizontal = Tokens.Space.m),
                    )
                }
            }
        }
    }
    val feedbackGroup: @Composable () -> Unit = {
        Group(stringResource(R.string.settings_feedback)) {
            Item(showDividerBelow = true) {
                SwitchItem(
                    title = stringResource(R.string.settings_sound),
                    body = stringResource(R.string.settings_sound_body),
                    checked = settings.sound,
                    onChange = { on -> app.settings.update { it.apply { sound = on } } },
                )
            }
            Item {
                SwitchItem(
                    title = stringResource(R.string.settings_haptics),
                    body = stringResource(R.string.settings_haptics_body),
                    checked = settings.haptics,
                    onChange = { on -> app.settings.update { it.apply { haptics = on } } },
                )
            }
        }
    }
    val profileGroup: @Composable () -> Unit = {
        Group(stringResource(R.string.settings_profile)) {
            Item {
                Column(Modifier.fillMaxWidth()) {
                    VaultTextField(
                        value = name,
                        onValueChange = { value -> name = value.take(24) },
                        placeholder = stringResource(R.string.settings_player_name),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                        // No outer padding: the input pill (28dp radius, same
                        // as the block) fills the card edge-to-edge, so there
                        // is no double border around it.
                    )
                }
            }
        }
    }
    val dataGroup: @Composable () -> Unit = {
        Group(stringResource(R.string.settings_data)) {
            Item {
                VaultButton(
                    onClick = { confirmReset = true },
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = scheme.error,
                    contentColor = scheme.onError,
                ) {
                    Text(stringResource(R.string.settings_reset))
                }
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(
                start = Tokens.Space.m,
                end = Tokens.Space.m,
            )
            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + Tokens.Space.l)
            .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 118.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        val wide = maxWidth >= WideMinWidth
        // Below 800dp (slot width after this box's 24dp side padding, e.g.
        // 828dp on an 852dp fold) this is exactly the original column:
        // widthIn(640dp) centered by the Box alignment above (phones
        // unchanged; 600-799dp slot shows a centered 640dp column, no
        // edge-to-edge stretch). At/above 800dp slot the column takes the
        // full available width and the four
        // section cards form two equal-width, top-aligned rows with 16dp
        // (Tokens.Space.l) gaps: Appearance | Sound & haptics, then
        // Player name | Data. The page still scrolls only if it overflows.
        Column(
            if (wide) Modifier.fillMaxWidth() else Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Tokens.Space.l),
        ) {
            Text(
                stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.semantics { heading() },
            )
            if (wide) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.weight(1f)) { appearanceGroup() }
                    Box(Modifier.weight(1f)) { feedbackGroup() }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.l),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.weight(1f)) { profileGroup() }
                    Box(Modifier.weight(1f)) { dataGroup() }
                }
            } else {
                appearanceGroup()
                feedbackGroup()
                profileGroup()
                dataGroup()
            }
        }
    }

    if (confirmReset) {
        val done = stringResource(R.string.reset_done)
        val failed = stringResource(R.string.reset_failed)
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { confirmReset = false },
            sheetState = sheetState,
            containerColor = scheme.surface,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = null,
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(
                    stringResource(R.string.reset_confirm_title),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.reset_confirm_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    VaultTonalButton(
                        onClick = { confirmReset = false },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.cancel)) }
                    VaultButton(
                        containerColor = scheme.error,
                        contentColor = scheme.onError,
                        onClick = {
                            confirmReset = false
                            scope.launch {
                                val error =
                                    withContext(Dispatchers.IO) {
                                        try {
                                            app.store.resetAllStats()
                                            null
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            e
                                        }
                                    }
                                if (error == null) {
                                    app.notifyStatsChanged()
                                    Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
                                } else {
                                    Log.e("SettingsScreen", "Failed to reset stats", error)
                                    Toast.makeText(context, failed, Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.reset_confirm)) }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

private val ItemColors
    @Composable get() = ListItemDefaults.colors(containerColor = Color.Transparent)

/**
 * A titled group of items, One UI style: one 28dp block on the surface tone,
 * items flush inside it separated by the page background showing through.
 */
@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp).semantics { heading() },
        )
        Column(
            Modifier
                .clip(OneUiBlockRadius)
                .background(MaterialTheme.colorScheme.surface),
            content = content,
        )
    }
}

@Composable
private fun Item(showDividerBelow: Boolean = false, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Surface(color = Color.Transparent, modifier = Modifier.fillMaxWidth()) { content() }
        if (showDividerBelow) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp),
                thickness = 0.7.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f),
            )
        }
    }
}

@Composable
private fun SwitchItem(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // Tapping the row toggles too: tick here like VaultSwitch does for
    // taps on the switch itself (the child switch consumes its own taps,
    // so this never double-fires).
    val tactile = LocalTactileFeedback.current
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        trailingContent = { VaultSwitch(checked = checked, onCheckedChange = onChange) },
        colors = ItemColors,
        modifier = Modifier.clickable {
            tactile.select()
            onChange(!checked)
        },
    )
}
