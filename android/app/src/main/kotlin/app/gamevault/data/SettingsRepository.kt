package app.gamevault.data

import android.util.Log
import app.gamevault.core.AppSettings
import app.gamevault.core.VaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

/** App settings as a flow. Changes show at once and are saved in the background, in order. */
class SettingsRepository(
    private val store: VaultStore,
    private val scope: CoroutineScope,
) {
    private val _settings = MutableStateFlow(store.settings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writer = Dispatchers.IO.limitedParallelism(1)

    val current: AppSettings get() = _settings.value

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = _settings.updateAndGet { transform(it.copy()) }
        scope.launch(writer) {
            try {
                store.setSettings(next)
            } catch (e: Exception) {
                Log.w("SettingsRepository", "Could not save settings", e)
            }
        }
    }

    /** Re-reads settings from the store (after the old-data import). Runs on
     * the writer dispatcher so it cannot overtake a just-queued update. */
    fun reload() {
        scope.launch(writer) {
            try {
                _settings.value = store.settings()
            } catch (e: Exception) {
                Log.w("SettingsRepository", "Could not reload settings", e)
            }
        }
    }
}
