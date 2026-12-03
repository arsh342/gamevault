package app.gamevault.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android-only preferences the core's settings don't carry. "Match wallpaper
 * colours" (Material You dynamic colour) is on by default (DESIGN_LANGUAGE.md §9).
 */
class AppPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    private val _dynamicColor = MutableStateFlow(prefs.getBoolean(KEY_DYNAMIC, true))
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    fun setDynamicColor(on: Boolean) {
        prefs.edit { putBoolean(KEY_DYNAMIC, on) }
        _dynamicColor.value = on
    }

    private companion object {
        const val KEY_DYNAMIC = "dynamic_color"
    }
}
