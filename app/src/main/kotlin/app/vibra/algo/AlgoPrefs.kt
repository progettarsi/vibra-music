/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo

import androidx.datastore.preferences.core.booleanPreferencesKey

/** Master switch: off means the app behaves exactly as it did before the engine existed. */
val AlgoEnabledKey = booleanPreferencesKey("vibraAlgoEnabled")

/** Lets the engine ask MusicBrainz, AcousticBrainz and ListenBrainz about a song (title and artist leave the phone). */
val AlgoExternalKey = booleanPreferencesKey("vibraAlgoExternal")

/** The listening history has been read into the taste profile once. */
val AlgoBackfillDoneKey = booleanPreferencesKey("vibraAlgoBackfillDone")
