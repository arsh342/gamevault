package app.gamevault.ui.settings

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.gamevault.BuildConfig
import app.gamevault.GameVaultApp
import app.gamevault.R
import app.gamevault.core.Theme
import app.gamevault.core.coreVersion
import app.gamevault.ui.components.ConnectedChoice
import app.gamevault.ui.theme.Tokens
import app.gamevault.ui.theme.dynamicColorAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings as Material intends (§9): a large flexible app bar over grouped
 * list items, Switches, a connected button group for the theme, and dialogs.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SettingsScreen(app: GameVaultApp) {
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val dynamicColor by app.prefs.dynamicColor.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    var showLicense by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf(settings.playerName) }
    val core = remember { coreVersion() }
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = { LargeFlexibleTopAppBar(title = { Text(stringResource(R.string.settings_title)) }, scrollBehavior = scroll) },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = Tokens.Space.m)
                .padding(bottom = Tokens.Space.l),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Tokens.Space.l)) {
                Group(stringResource(R.string.settings_appearance)) {
                    Item {
                        Column(Modifier.padding(bottom = Tokens.Space.m)) {
                            ListItem(
                                headlineContent = { Text(stringResource(R.string.settings_theme)) },
                                leadingContent = { RowIcon(R.drawable.ic_dark_mode) },
                                colors = ItemColors,
                            )
                            val themes = listOf(Theme.SYSTEM to R.string.theme_system, Theme.LIGHT to R.string.theme_light, Theme.DARK to R.string.theme_dark)
                            ConnectedChoice(
                                options = themes.map { it.first },
                                selected = settings.theme,
                                onSelect = { theme -> app.settings.update { it.apply { this.theme = theme } } },
                                modifier = Modifier.padding(horizontal = Tokens.Space.m),
                            ) { t, _ -> Text(stringResource(themes.first { it.first == t }.second)) }
                        }
                    }
                    if (dynamicColorAvailable) {
                        Item {
                            SwitchItem(
                                icon = R.drawable.ic_wallpaper,
                                title = stringResource(R.string.settings_dynamic_color),
                                body = stringResource(R.string.settings_dynamic_color_body),
                                checked = dynamicColor,
                                onChange = app.prefs::setDynamicColor,
                            )
                        }
                    }
                }

                Group(stringResource(R.string.settings_feedback)) {
                    Item {
                        SwitchItem(
                            icon = R.drawable.ic_volume_up,
                            title = stringResource(R.string.settings_sound),
                            body = stringResource(R.string.settings_sound_body),
                            checked = settings.sound,
                            onChange = { on -> app.settings.update { it.apply { sound = on } } },
                        )
                    }
                    Item {
                        SwitchItem(
                            icon = R.drawable.ic_vibration,
                            title = stringResource(R.string.settings_haptics),
                            body = stringResource(R.string.settings_haptics_body),
                            checked = settings.haptics,
                            onChange = { on -> app.settings.update { it.apply { haptics = on } } },
                        )
                    }
                }

                Group(stringResource(R.string.settings_profile)) {
                    Item {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { value ->
                                name = value.take(24)
                                val trimmed = name.trim()
                                if (trimmed.isNotEmpty()) app.settings.update { it.apply { playerName = trimmed } }
                            },
                            label = { Text(stringResource(R.string.settings_player_name)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_person), null) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                            modifier = Modifier.fillMaxWidth().padding(Tokens.Space.m),
                        )
                    }
                }

                Group(stringResource(R.string.settings_data)) {
                    Item {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.settings_reset)) },
                            supportingContent = { Text(stringResource(R.string.settings_reset_body)) },
                            leadingContent = { RowIcon(R.drawable.ic_delete) },
                            trailingContent = {
                                TextButton(
                                    onClick = { confirmReset = true },
                                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                                ) { Text(stringResource(R.string.reset_confirm)) }
                            },
                            colors = ItemColors,
                        )
                    }
                }

                Group(stringResource(R.string.settings_about)) {
                    Item {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.app_name)) },
                            supportingContent = {
                                Text(
                                    stringResource(R.string.about_version, BuildConfig.VERSION_NAME) + "\n" +
                                        stringResource(R.string.about_core, core),
                                )
                            },
                            leadingContent = { RowIcon(R.drawable.ic_info) },
                            colors = ItemColors,
                        )
                    }
                    Item {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.about_font)) },
                            supportingContent = { Text(stringResource(R.string.about_font_body)) },
                            leadingContent = { RowIcon(R.drawable.ic_text_fields) },
                            trailingContent = { TextButton(onClick = { showLicense = true }) { Text(stringResource(R.string.about_font_action)) } },
                            colors = ItemColors,
                        )
                    }
                }
            }
        }
    }

    if (confirmReset) {
        val done = stringResource(R.string.reset_done)
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            icon = { Icon(painterResource(R.drawable.ic_delete), null) },
            title = { Text(stringResource(R.string.reset_confirm_title)) },
            text = { Text(stringResource(R.string.reset_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { runCatching { app.store.resetAllStats() }.isSuccess }
                            app.notifyStatsChanged()
                            if (ok) Toast.makeText(context, done, Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = scheme.error),
                ) { Text(stringResource(R.string.reset_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.cancel)) }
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
            title = { Text(stringResource(R.string.about_font)) },
            text = {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { showLicense = false }) { Text(stringResource(R.string.close)) }
            },
        )
    }
}

private val ItemColors
    @Composable get() = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

/**
 * A titled group of items, Android 16 style: the group has large outer
 * corners and its items sit 2dp apart on the background.
 */
@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Tokens.Space.m, bottom = Tokens.Space.s).semantics { heading() },
        )
        Column(Modifier.clip(MaterialTheme.shapes.large), verticalArrangement = Arrangement.spacedBy(2.dp), content = content)
    }
}

@Composable
private fun Item(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) { content() }
}

@Composable
private fun RowIcon(@DrawableRes icon: Int) {
    Icon(painterResource(icon), null)
}

@Composable
private fun SwitchItem(@DrawableRes icon: Int, title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        leadingContent = { RowIcon(icon) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ItemColors,
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

