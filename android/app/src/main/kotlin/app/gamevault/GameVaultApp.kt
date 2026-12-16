package app.gamevault

import android.app.Application
import app.gamevault.core.VaultStore
import app.gamevault.data.AppPrefs
import app.gamevault.data.LegacyImporter
import app.gamevault.data.RecentGames
import app.gamevault.data.SettingsRepository
import app.gamevault.feedback.Feedback
import app.gamevault.feedback.GameSfxPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Owns the app-wide objects: the save store (opened once), settings and feedback. */
class GameVaultApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var store: VaultStore
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var feedback: Feedback
        private set
    lateinit var gameSfx: GameSfxPlayer
        private set
    lateinit var recent: RecentGames

    lateinit var prefs: AppPrefs
        private set

    private val _statsVersion = MutableStateFlow(0)

    /** Bumps whenever stats may have changed outside a game (old-data import, reset). */
    val statsVersion: StateFlow<Int> = _statsVersion.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        // A small file read; needed before the first frame for the theme.
        store = VaultStore.open(File(filesDir, "gamevault").apply { mkdirs() }.absolutePath)
        settings = SettingsRepository(store, appScope)
        feedback = Feedback(this, settings)
        gameSfx = GameSfxPlayer(this, settings)
        recent = RecentGames(this)
        prefs = AppPrefs(this)

        // One-time import of the old React Native app's data, off the main thread.
        // importOnce re-checks legacyImported() itself, so no FFI call is needed
        // on the main thread here during startup.
        appScope.launch(Dispatchers.IO) {
            if (LegacyImporter.importOnce(this@GameVaultApp, store)) {
                settings.reload()
                notifyStatsChanged()
            }
        }
    }

    fun notifyStatsChanged() = _statsVersion.update { it + 1 }
}
