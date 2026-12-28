/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.innertube.models

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class ThumbnailRenderer(
    @JsonNames("croppedSquareThumbnailRenderer")
    val musicThumbnailRenderer: MusicThumbnailRenderer? = null,
    val musicAnimatedThumbnailRenderer: MusicAnimatedThumbnailRenderer? = null,
    val croppedSquareThumbnailRenderer: MusicThumbnailRenderer? = null,
) {
    // Vibra: resolve static thumbnail with fallback to cropped square or animated thumbnail backupRenderer.
    fun getBestThumbnail(): Thumbnail? =
        musicThumbnailRenderer?.getBestThumbnail()
            ?: croppedSquareThumbnailRenderer?.getBestThumbnail()
            ?: musicAnimatedThumbnailRenderer?.backupRenderer?.getBestThumbnail()

    @Serializable
    data class MusicThumbnailRenderer(
        val thumbnail: Thumbnails? = null,
        val thumbnailCrop: String? = null,
        val thumbnailScale: String? = null,
    ) {
        fun getBestThumbnail(): Thumbnail? {
            val thumbnails = thumbnail?.thumbnails.orEmpty()
            return thumbnails
                .filter { candidate ->
                    candidate.normalizedUrl.isNotBlank() &&
                        (candidate.width ?: 0) > 0 &&
                        (candidate.height ?: 0) > 0
                }.maxByOrNull { candidate ->
                    val width = candidate.width ?: 0
                    val height = candidate.height ?: 0
                    width.toLong() * height.toLong()
                } ?: thumbnails.lastOrNull { it.normalizedUrl.isNotBlank() }
        }

        fun getThumbnailUrl() = getBestThumbnail()?.normalizedUrl
    }

    @Serializable
    data class MusicAnimatedThumbnailRenderer(
        val animatedThumbnail: Thumbnails? = null,
        val backupRenderer: MusicThumbnailRenderer? = null,
    )
}
