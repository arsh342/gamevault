package app.gamevault.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import app.gamevault.core.VaultStore

/**
 * Hands the old React Native app's AsyncStorage data (the `RKStorage` SQLite
 * database, table `catalystLocalStorage`) to the Rust core, which converts the
 * keys it knows once. The old database is opened read-only and never deleted.
 */
object LegacyImporter {
    private const val TAG = "LegacyImporter"
    private const val DB_NAME = "RKStorage"
    private const val TABLE = "catalystLocalStorage"

    /**
     * Returns true when the import ran (with or without old data). Returns
     * false if the old database exists but couldn't be read, so the next
     * launch tries again instead of marking the import done with nothing.
     */
    fun importOnce(
        context: Context,
        store: VaultStore,
    ): Boolean {
        if (store.legacyImported()) return false
        val file = context.getDatabasePath(DB_NAME)
        val pairs: Map<String, String> =
            if (file.exists()) {
                readAll(file.path) ?: return false
            } else {
                emptyMap()
            }
        return try {
            val converted = store.importLegacy(pairs)
            Log.i(TAG, "Imported old data: ${pairs.size} keys read, $converted converted")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Old data import failed; will retry next launch", e)
            false
        }
    }

    /** Reads every key/value pair, aborting if any value can't be read. */
    private fun readAll(path: String): Map<String, String>? = try {
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val keys =
                buildList {
                    db.rawQuery("SELECT key FROM $TABLE", null).use { c ->
                        while (c.moveToNext()) c.getString(0)?.let(::add)
                    }
                }
            readAllValues(
                keys = keys,
                readValue = { key ->
                    db.rawQuery("SELECT value FROM $TABLE WHERE key = ?", arrayOf(key)).use { c ->
                        if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
                    }
                },
                onFailure = { key, e ->
                    // For example a value larger than a cursor window (very long history).
                    Log.w(TAG, "Could not read legacy key $key; will retry next launch", e)
                },
            )
        }
    } catch (e: Exception) {
        Log.w(TAG, "Could not open the old database", e)
        null
    }
}

internal fun readAllValues(
    keys: Iterable<String>,
    readValue: (String) -> String?,
    onFailure: (String, Exception) -> Unit,
): Map<String, String>? {
    val values = linkedMapOf<String, String>()
    for (key in keys) {
        val value =
            try {
                readValue(key)
            } catch (e: Exception) {
                onFailure(key, e)
                return null
            }
        if (value != null) values[key] = value
    }
    return values
}
