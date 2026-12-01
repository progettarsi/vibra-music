/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Self-describing header written as the first entry of Vibra backup archives.
 *
 * Lets Vibra unambiguously distinguish its own native backups (mobile and future desktop builds,
 * including library-only archives without `settings.xml`) from third-party MD3 client backups,
 * while remaining invisible/harmless to external SQLite readers.
 */
@Serializable
data class VibraBackupManifest(
    val app: String = APP_ID,
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val platform: String = PLATFORM_ANDROID,
    val appVersion: String = "",
    val dbVersion: Int = 0,
    val exportedAt: String = "",
    val sections: List<String> = emptyList(),
) {
    fun encodeToJson(): String = json.encodeToString(serializer(), this)

    val isVibraApp: Boolean
        get() = app.equals(APP_ID, ignoreCase = true)

    companion object {
        const val FILENAME = "vibra_manifest.json"
        const val APP_ID = "vibra"
        const val CURRENT_FORMAT_VERSION = 2
        const val PLATFORM_ANDROID = "android"
        const val PLATFORM_DESKTOP = "desktop"
        const val MAX_BYTES = 64L * 1024L

        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        fun decodeOrNull(text: String): VibraBackupManifest? =
            runCatching {
                json.decodeFromString(serializer(), text)
            }.getOrNull()
    }
}
