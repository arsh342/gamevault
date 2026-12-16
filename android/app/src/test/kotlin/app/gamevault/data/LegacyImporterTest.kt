package app.gamevault.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LegacyImporterTest {
    @Test
    fun unreadableValueRejectsThePartialImport() {
        val failedKeys = mutableListOf<String>()

        val values =
            readAllValues(
                keys = listOf("small", "oversized"),
                readValue = { key ->
                    if (key == "small") "readable" else throw IllegalStateException("cursor window exceeded")
                },
                onFailure = { key, _ -> failedKeys += key },
            )

        assertNull(values)
        assertEquals(listOf("oversized"), failedKeys)
    }
}
