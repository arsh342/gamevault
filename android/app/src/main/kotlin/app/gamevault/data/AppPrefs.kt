package app.gamevault.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android-only preferences the core's settings don't carry. "Match wallpaper
 * colours" (Material You dynamic colour) is off by default: the fixed One UI
 * schemes win unless the user opts in (DESIGN_LANGUAGE.md section 9).
 */
class AppPrefs(
    context: Context,
) {
    private val prefs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)

    // Sensitive account data lives in its own file: backup_rules.xml and
    // data_extraction_rules.xml include only app_prefs.xml (and recent_games),
    // so account_prefs.xml is never cloud-backed-up or device-transferred.
    // A refresh token must not leave the device in a backup.
    private val accountPrefs = context.getSharedPreferences("account_prefs", Context.MODE_PRIVATE)

    init {
        // One-time move of the account keys out of the backed-up app_prefs file.
        val legacyDeviceId = prefs.getString(KEY_DEVICE_ID, null)
        val legacyToken = prefs.getString(KEY_REFRESH, null)
        if (legacyDeviceId != null || legacyToken != null) {
            accountPrefs.edit {
                if (legacyDeviceId != null && !accountPrefs.contains(KEY_DEVICE_ID)) {
                    putString(KEY_DEVICE_ID, legacyDeviceId)
                }
                if (legacyToken != null && !accountPrefs.contains(KEY_REFRESH)) {
                    putString(KEY_REFRESH, legacyToken)
                }
            }
            prefs.edit {
                remove(KEY_DEVICE_ID)
                remove(KEY_REFRESH)
            }
        }
    }

    private val _dynamicColor = MutableStateFlow(prefs.getBoolean(KEY_DYNAMIC, false))
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    fun setDynamicColor(on: Boolean) {
        prefs.edit { putBoolean(KEY_DYNAMIC, on) }
        _dynamicColor.value = on
    }

    /** Stable anonymous identity for online play (generated once, then persisted). */
    val deviceId: String
        get() =
            accountPrefs.getString(KEY_DEVICE_ID, null) ?: java.util.UUID
                .randomUUID()
                .toString()
                .also { accountPrefs.edit { putString(KEY_DEVICE_ID, it) } }

    /** Rotating refresh token for the online account; null until first auth. */
    var onlineRefreshToken: String?
        get() = accountPrefs.getString(KEY_REFRESH, null)
        set(value) {
            accountPrefs.edit { putString(KEY_REFRESH, value) }
        }

    private companion object {
        const val KEY_DYNAMIC = "dynamic_color"
        const val KEY_DEVICE_ID = "online_device_id"
        const val KEY_REFRESH = "online_refresh_token"
    }
}
