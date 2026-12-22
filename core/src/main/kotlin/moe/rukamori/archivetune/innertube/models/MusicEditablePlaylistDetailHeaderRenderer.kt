/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.innertube.models

import kotlinx.serialization.Serializable

// Vibra: default optional header fields so minimal/editable YTM playlist responses deserialize cleanly.
@Serializable
data class MusicEditablePlaylistDetailHeaderRenderer(
    val header: Header? = null,
    val editHeader: EditHeader? = null,
) {
    @Serializable
    data class Header(
        val musicDetailHeaderRenderer: MusicDetailHeaderRenderer? = null,
        val musicResponsiveHeaderRenderer: MusicResponsiveHeaderRenderer? = null,
    )

    @Serializable
    data class EditHeader(
        val musicPlaylistEditHeaderRenderer: MusicPlaylistEditHeaderRenderer? = null,
    )
}

@Serializable
data class MusicDetailHeaderRenderer(
    val title: Runs,
    val subtitle: Runs? = null,
    val secondSubtitle: Runs? = null,
    val description: Runs? = null,
    val thumbnail: ThumbnailRenderer? = null,
    val menu: Menu? = null,
)

@Serializable
data class MusicPlaylistEditHeaderRenderer(
    val editTitle: Runs? = null,
)
