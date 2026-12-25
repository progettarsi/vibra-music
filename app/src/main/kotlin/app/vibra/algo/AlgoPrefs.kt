/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/** Master switch: off means the app behaves exactly as it did before the engine existed. */
val AlgoEnabledKey = booleanPreferencesKey("vibraAlgoEnabled")

/** Lets the engine ask MusicBrainz, AcousticBrainz and ListenBrainz about a song (title and artist leave the phone). */
val AlgoExternalKey = booleanPreferencesKey("vibraAlgoExternal")

/** Tuning preset for the recommendation engine: familiar, dynamic (default) or discovery. */
val AlgoModeKey = stringPreferencesKey("vibraAlgoMode")

/**
 * Controls how boldly the engine explores new tracks, reacts to recent obsessions, and rotates
 * ignored items on Home.
 */
enum class AlgoMode {
    FAMILIAR,
    DYNAMIC,
    DISCOVERY,
    ;

    fun profile(): AlgoModeProfile =
        when (this) {
            FAMILIAR -> AlgoModeProfile.FAMILIAR
            DYNAMIC -> AlgoModeProfile.DYNAMIC
            DISCOVERY -> AlgoModeProfile.DISCOVERY
        }

    companion object {
        fun fromPreference(raw: String?): AlgoMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DYNAMIC
    }
}

/** Immutable parameter bundle derived from [AlgoMode]. */
data class AlgoModeProfile(
    val exploreFloor: Double,
    val exploreCap: Double,
    val exploreSessionCap: Double,
    val exploreBias: Double,
    val extraShare: Double,
    val forYouJitter: Double,
    val momentumWeight: Double,
    val ignorePenaltyStep: Double,
    val ignoreCooldownCount: Int,
    val poolUnservedRetentionDays: Int,
    val poolServedRetentionDays: Int,
) {
    val poolUnservedRetentionMs: Long get() = poolUnservedRetentionDays * AlgoTuning.DAY_MS
    val poolServedRetentionMs: Long get() = poolServedRetentionDays * AlgoTuning.DAY_MS

    companion object {
        val FAMILIAR =
            AlgoModeProfile(
                exploreFloor = 0.05,
                exploreCap = 0.28,
                exploreSessionCap = 0.38,
                exploreBias = -0.06,
                extraShare = 0.14,
                forYouJitter = 0.10,
                momentumWeight = 0.18,
                ignorePenaltyStep = 0.12,
                ignoreCooldownCount = 5,
                poolUnservedRetentionDays = 14,
                poolServedRetentionDays = 21,
            )

        val DYNAMIC =
            AlgoModeProfile(
                exploreFloor = 0.14,
                exploreCap = 0.48,
                exploreSessionCap = 0.60,
                exploreBias = 0.03,
                extraShare = 0.28,
                forYouJitter = 0.24,
                momentumWeight = 0.28,
                ignorePenaltyStep = 0.20,
                ignoreCooldownCount = 3,
                poolUnservedRetentionDays = 10,
                poolServedRetentionDays = 14,
            )

        val DISCOVERY =
            AlgoModeProfile(
                exploreFloor = 0.24,
                exploreCap = 0.62,
                exploreSessionCap = 0.72,
                exploreBias = 0.12,
                extraShare = 0.38,
                forYouJitter = 0.34,
                momentumWeight = 0.22,
                ignorePenaltyStep = 0.28,
                ignoreCooldownCount = 2,
                poolUnservedRetentionDays = 7,
                poolServedRetentionDays = 10,
            )
    }
}
