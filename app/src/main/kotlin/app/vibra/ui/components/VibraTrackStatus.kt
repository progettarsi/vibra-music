/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.exoplayer.offline.Download
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.playback.DownloadUtil
import moe.rukamori.archivetune.ui.utils.HeaderDownloadState
import moe.rukamori.archivetune.ui.utils.headerDownloadState
import moe.rukamori.archivetune.utils.isLocalMediaId

/**
 * Root-collected reactive store of liked track IDs and ExoPlayer download states.
 *
 * Accepts either `State<Map<String, Int>>` (from `DownloadUtil.downloadStates`, preferred so
 * byte progress ticks never invalidate rows) or `State<Map<String, Download>>`.
 * Rows read status through `derivedStateOf` keyed by `songId`, so only the specific row whose
 * liked or download state actually flipped recomposes.
 */
@Stable
class VibraTrackStatusStore(
    private val likedSongIdsState: State<Set<String>>,
    private val downloadsState: State<Map<String, Any>>,
) {
    fun isLiked(songId: String): Boolean = songId in likedSongIdsState.value

    fun downloadState(songId: String): Int? =
        when (val entry = downloadsState.value[songId]) {
            is Int -> entry
            is Download -> entry.state
            else -> null
        }
}

val LocalVibraTrackStatus = staticCompositionLocalOf<VibraTrackStatusStore?> { null }

/**
 * Observes [HeaderDownloadState] for [songIds] off the Main Thread, pre-computing distinct
 * non-local track IDs once per list change and suppressing recompositions whenever unrelated
 * downloads emit progress ticks.
 */
@Composable
fun rememberHeaderDownloadState(
    downloadUtil: DownloadUtil,
    songIds: List<String>,
): HeaderDownloadState {
    val distinctNonLocalIds =
        remember(songIds) {
            songIds.asSequence().filterNot { it.isLocalMediaId() }.distinct().toList()
        }
    val initial =
        remember(downloadUtil, distinctNonLocalIds) {
            val currentDownloads = downloadUtil.downloads.value
            if (distinctNonLocalIds.isEmpty() || currentDownloads.isEmpty()) {
                HeaderDownloadState.None
            } else {
                headerDownloadState(distinctNonLocalIds, currentDownloads)
            }
        }
    val stateFlow =
        remember(downloadUtil, distinctNonLocalIds) {
            if (distinctNonLocalIds.isEmpty()) {
                null
            } else {
                downloadUtil.downloads
                    .map { downloads ->
                        if (downloads.isEmpty()) {
                            HeaderDownloadState.None
                        } else {
                            headerDownloadState(distinctNonLocalIds, downloads)
                        }
                    }.flowOn(Dispatchers.Default)
                    .distinctUntilChanged()
            }
        }
    return if (stateFlow != null) {
        stateFlow.collectAsStateWithLifecycle(initialValue = initial).value
    } else {
        HeaderDownloadState.None
    }
}

/**
 * Track subtitle line displaying an optional tightly grouped cluster of status badges
 * (explicit, liked, downloaded / downloading) slightly separated from the artist name.
 */
@Composable
fun VibraTrackSubtitleRow(
    subtitle: String,
    modifier: Modifier = Modifier,
    songId: String? = null,
    isExplicit: Boolean = false,
    isLiked: Boolean? = null,
    downloadState: Int? = null,
    textStyle: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = VibraNoir.Secondary,
    badgeColor: Color = color,
    badgeSize: Dp = 12.5.dp,
    explicitBadgeSize: Dp = 14.dp,
    badgeSpacing: Dp = 4.dp,
    badgeToSubtitleSpacing: Dp = 8.dp,
) {
    val store = LocalVibraTrackStatus.current
    val resolvedLiked by remember(songId, store, isLiked) {
        derivedStateOf {
            isLiked ?: (songId != null && store != null && store.isLiked(songId))
        }
    }
    val resolvedDownloadState by remember(songId, store, downloadState) {
        derivedStateOf {
            downloadState ?: if (songId != null && store != null) store.downloadState(songId) else null
        }
    }

    val isDownloaded = resolvedDownloadState == Download.STATE_COMPLETED
    val isDownloading =
        resolvedDownloadState == Download.STATE_QUEUED ||
            resolvedDownloadState == Download.STATE_DOWNLOADING
    val hasAnyBadge = isExplicit || resolvedLiked || isDownloaded || isDownloading

    if (subtitle.isBlank() && !hasAnyBadge) return

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasAnyBadge) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(badgeSpacing),
            ) {
                if (isExplicit) {
                    Icon(
                        painter = painterResource(VibraIcons.Explicit),
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(explicitBadgeSize),
                    )
                }
                if (resolvedLiked) {
                    Icon(
                        painter = painterResource(VibraIcons.HeartFilled),
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(badgeSize),
                    )
                }
                if (isDownloaded) {
                    Icon(
                        painter = painterResource(VibraIcons.Download),
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(badgeSize),
                    )
                } else if (isDownloading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(badgeSize),
                        strokeWidth = 1.5.dp,
                        color = VibraNoir.Muted,
                        trackColor = VibraNoir.SurfaceStroke,
                    )
                }
            }
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.width(badgeToSubtitleSpacing))
            }
        }
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = textStyle,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}
