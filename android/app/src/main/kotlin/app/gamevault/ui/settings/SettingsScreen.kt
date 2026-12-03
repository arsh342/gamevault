package app.gamevault.ui.settings

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.BuildConfig
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.Theme
import app.gamevault.core.coreVersion
import app.gamevault.ui.components.SlabButton
import app.gamevault.ui.components.SlabPicker
import app.gamevault.ui.components.SlabStyle
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.VaultTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A native grouped list (§7 "Settings"); the only tactile accent is the reset slab. */
@Composable
fun SettingsScreen(app: GameVaultApp) {
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val colors = VaultTheme.colors
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    var showLicense by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(settings.playerName) }
    val core = remember { coreVersion() }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = Tokens.Space.l)
            .padding(top = Tokens.Space.s, bottom = Tokens.Space.xxl)
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xl)) {
            Text(
                stringResource(R.string.settings_title),
                style = VaultTheme.type.display,
                color = colors.textPrimary,
                modifier = Modifier.padding(top = Tokens.Space.l).semantics { heading() },
            )

            Group(stringResource(R.string.settings_appearance)) {
                Column(Modifier.padding(Tokens.Space.l), verticalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
                    RowLabel(R.drawable.ic_palette, stringResource(R.string.settings_theme))
                    val themes = listOf(Theme.SYSTEM to R.string.theme_system, Theme.LIGHT to R.string.theme_light, Theme.DARK to R.string.theme_dark)
                    SlabPicker(
                        options = themes.map { it.first },
                        selected = settings.theme,
                        onSelect = { theme -> app.settings.update { it.apply { this.theme = theme } } },
                        label = { t -> stringResource(themes.first { it.first == t }.second) },
                    )
                }
            }

            Group(stringResource(R.string.settings_feedback)) {
                SwitchRow(
                    icon = R.drawable.ic_volume_up,
                    title = stringResource(R.string.settings_sound),
                    body = stringResource(R.string.settings_sound_body),
                    checked = settings.sound,
                    onChange = { on -> app.settings.update { it.apply { sound = on } } },
                )
                Divider()
                SwitchRow(
                    icon = R.drawable.ic_vibration,
                    title = stringResource(R.string.settings_haptics),
                    body = stringResource(R.string.settings_haptics_body),
                    checked = settings.haptics,
                    onChange = { on -> app.settings.update { it.apply { haptics = on } } },
                )
            }

            Group(stringResource(R.string.settings_profile)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value ->
                        name = value.take(24)
                        val trimmed = name.trim()
                        if (trimmed.isNotEmpty()) app.settings.update { it.apply { playerName = trimmed } }
                    },
                    label = { Text(stringResource(R.string.settings_player_name)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_person), null, tint = colors.textSecondary) },
                    singleLine = true,
                    shape = RoundedCornerShape(Tokens.Radius.m),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.textPrimary,
                        unfocusedBorderColor = colors.border,
                        focusedLabelColor = colors.textSecondary,
                        cursorColor = colors.textPrimary,
                    ),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().padding(Tokens.Space.l),
                )
            }

            Group(stringResource(R.string.settings_data)) {
                Row(
                    Modifier.fillMaxWidth().padding(Tokens.Space.l),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_reset), style = VaultTheme.type.body, color = colors.textPrimary)
                        Text(stringResource(R.string.settings_reset_body), style = VaultTheme.type.caption, color = colors.textSecondary)
                    }
                    SlabButton(
                        text = stringResource(R.string.reset_confirm),
                        onClick = { confirmReset = true },
                        style = SlabStyle.Danger,
                    )
                }
            }

            Group(stringResource(R.string.settings_about)) {
                Column(Modifier.padding(Tokens.Space.l), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xxs)) {
                    Text(stringResource(R.string.app_name), style = VaultTheme.type.headline, color = colors.textPrimary)
                    Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = VaultTheme.type.callout, color = colors.textSecondary)
                    Text(stringResource(R.string.about_core, core), style = VaultTheme.type.callout, color = colors.textSecondary)
                }
                Divider()
                Row(
                    Modifier.fillMaxWidth().padding(start = Tokens.Space.l, end = Tokens.Space.s, top = Tokens.Space.m, bottom = Tokens.Space.m),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(stringResource(R.string.about_font), style = VaultTheme.type.body, color = colors.textPrimary)
                        Text(stringResource(R.string.about_font_body), style = VaultTheme.type.caption, color = colors.textSecondary)
                    }
                    TextButton(onClick = { showLicense = true }) {
                        Text(stringResource(R.string.about_font_action), style = VaultTheme.type.callout, color = colors.textPrimary)
                    }
                }
            }
        }
    }

    if (confirmReset) {
        val done = stringResource(R.string.reset_done)
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = colors.surfaceRaised,
            title = { Text(stringResource(R.string.reset_confirm_title), style = VaultTheme.type.title) },
            text = { Text(stringResource(R.string.reset_confirm_body), style = VaultTheme.type.body) },
            confirmButton = {
                TextButton(onClick = {
                    confirmReset = false
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { app.store.resetAllStats() }.isSuccess }
                        app.notifyStatsChanged()
                        if (ok) Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
                    }
                }) { Text(stringResource(R.string.reset_confirm), color = colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel), color = colors.textPrimary) }
            },
        )
    }

    if (showLicense) {
        val text by produceState("") {
            value = withContext(Dispatchers.IO) {
                runCatching { context.assets.open("licenses/OFL.txt").bufferedReader().use { it.readText() } }.getOrDefault("")
            }
        }
        AlertDialog(
            onDismissRequest = { showLicense = false },
            containerColor = colors.surfaceRaised,
            title = { Text(stringResource(R.string.about_font), style = VaultTheme.type.title) },
            text = {
                Text(
                    text,
                    style = VaultTheme.type.caption.copy(fontFamily = FontFamily.Monospace),
                    color = colors.textSecondary,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { showLicense = false }) { Text(stringResource(R.string.close), color = colors.textPrimary) }
            },
        )
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    val colors = VaultTheme.colors
    val shape = RoundedCornerShape(Tokens.Radius.l)
    Column(verticalArrangement = Arrangement.spacedBy(Tokens.Space.s)) {
        Text(
            title,
            style = VaultTheme.type.callout,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = Tokens.Space.xs).semantics { heading() },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceRaised)
                .then(if (colors.isDark) Modifier.border(1.dp, colors.border, shape) else Modifier),
        ) { content() }
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(start = Tokens.Space.l + 24.dp + Tokens.Space.m), color = VaultTheme.colors.border)
}

@Composable
private fun RowLabel(@DrawableRes icon: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m)) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = VaultTheme.colors.textSecondary)
        Text(text, style = VaultTheme.type.body, color = VaultTheme.colors.textPrimary)
    }
}

@Composable
private fun SwitchRow(@DrawableRes icon: Int, title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = VaultTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = Tokens.Space.l, vertical = Tokens.Space.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Space.m),
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = colors.textSecondary)
        Column(Modifier.weight(1f)) {
            Text(title, style = VaultTheme.type.body, color = colors.textPrimary)
            Text(body, style = VaultTheme.type.caption, color = colors.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = colors.ink,
                checkedThumbColor = colors.onInk,
                checkedBorderColor = colors.ink,
                uncheckedTrackColor = colors.surfaceSunken,
                uncheckedThumbColor = colors.textTertiary,
                uncheckedBorderColor = colors.border,
            ),
        )
    }
}
