/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.dj

import app.vibra.algo.steer.AlgoManaged
import moe.rukamori.archivetune.playback.queues.EmptyQueue
import moe.rukamori.archivetune.playback.queues.ListQueue
import moe.rukamori.archivetune.playback.queues.LocalAlbumRadio
import moe.rukamori.archivetune.playback.queues.LocalMixQueue
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.queues.YouTubeAlbumRadio
import moe.rukamori.archivetune.playback.queues.YouTubePlaylistShuffleQueue
import moe.rukamori.archivetune.playback.queues.YouTubeQueue

/**
 * Playback sections where Auto DJ / Crossfade transitions can be independently enabled or disabled.
 *
 * By default, transitions are enabled everywhere **except** [ALBUMS] so full-album listening
 * preserves the artist's intended gapless track sequencing.
 */
enum class TransitionSection(val key: String) {
    ALBUMS("albums"),
    PLAYLISTS("playlists"),
    RADIO_AND_FOR_YOU("radio_and_for_you"),
    QUEUE_AND_SINGLES("queue_and_singles"),
}

/**
 * Pure-Kotlin policy classifying the active playback queue into a [TransitionSection] and
 * deciding whether a transition is permitted between two consecutive tracks.
 */
object TransitionSectionPolicy {
    val DEFAULT_ENABLED_SECTIONS: Set<TransitionSection> =
        setOf(
            TransitionSection.PLAYLISTS,
            TransitionSection.RADIO_AND_FOR_YOU,
            TransitionSection.QUEUE_AND_SINGLES,
        )

    val DEFAULT_ENABLED_KEYS: Set<String> =
        DEFAULT_ENABLED_SECTIONS.mapTo(linkedSetOf()) { it.key }

    fun fromPreferenceKeys(raw: Set<String>?): Set<TransitionSection> {
        if (raw == null) return DEFAULT_ENABLED_SECTIONS
        return TransitionSection.entries.filterTo(linkedSetOf()) { it.key in raw }
    }

    fun toPreferenceKeys(sections: Set<TransitionSection>): Set<String> =
        sections.mapTo(linkedSetOf()) { it.key }

    fun classifyQueue(
        queue: Queue,
        isSameAlbumConsecutive: Boolean,
    ): TransitionSection =
        when (queue) {
            is LocalAlbumRadio,
            is YouTubeAlbumRadio,
            -> TransitionSection.ALBUMS

            is AlgoManaged,
            is LocalMixQueue,
            -> TransitionSection.RADIO_AND_FOR_YOU

            is YouTubePlaylistShuffleQueue -> TransitionSection.PLAYLISTS

            is YouTubeQueue -> {
                val pid = queue.endpoint.playlistId
                when {
                    queue.followAutomixPreview || pid.isNullOrBlank() || pid.startsWith("RD") ->
                        TransitionSection.RADIO_AND_FOR_YOU
                    pid.startsWith("OLAK5uy_") || pid.startsWith("MPREb_") ->
                        TransitionSection.ALBUMS
                    else ->
                        TransitionSection.PLAYLISTS
                }
            }

            is ListQueue -> {
                when {
                    isSameAlbumConsecutive -> TransitionSection.ALBUMS
                    !queue.title.isNullOrBlank() -> TransitionSection.PLAYLISTS
                    else -> TransitionSection.QUEUE_AND_SINGLES
                }
            }

            is EmptyQueue ->
                if (isSameAlbumConsecutive) TransitionSection.ALBUMS else TransitionSection.QUEUE_AND_SINGLES

            else -> {
                val className = queue::class.java.simpleName
                when {
                    className.contains("Album", ignoreCase = true) -> TransitionSection.ALBUMS
                    className.contains("Playlist", ignoreCase = true) -> TransitionSection.PLAYLISTS
                    className.contains("Radio", ignoreCase = true) || className.contains("Mix", ignoreCase = true) ->
                        TransitionSection.RADIO_AND_FOR_YOU
                    isSameAlbumConsecutive -> TransitionSection.ALBUMS
                    else -> TransitionSection.QUEUE_AND_SINGLES
                }
            }
        }

    fun isTransitionAllowed(
        section: TransitionSection,
        enabledSections: Set<TransitionSection>,
        repeatCurrent: Boolean,
        isSameAlbumConsecutive: Boolean,
        gaplessAlbumGuard: Boolean,
    ): Boolean {
        if (repeatCurrent) return enabledSections.isNotEmpty()
        if (section !in enabledSections) return false
        if (gaplessAlbumGuard && isSameAlbumConsecutive && TransitionSection.ALBUMS !in enabledSections) {
            return false
        }
        return true
    }
}
