/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.domain.playback

import androidx.compose.runtime.Immutable

/**
 * Live visual state of an active AutoDJ dual-deck transition emitted by the playback engine
 * so the full-screen player can drive its synchronized two-disc MD3 morph animation.
 */
@Immutable
data class AutoDjVisualTransition(
    val active: Boolean = false,
    val transitionId: Long = 0L,
    val outgoingMediaId: String = "",
    val outgoingThumbnailUrl: String? = null,
    val incomingMediaId: String = "",
    val incomingThumbnailUrl: String? = null,
    val progress: Float = 0f,
    val durationMs: Long = 6_500L,
)
