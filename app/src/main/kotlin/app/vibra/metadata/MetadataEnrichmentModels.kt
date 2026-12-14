/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.metadata

import androidx.compose.runtime.Immutable
import app.vibra.metadata.db.MetadataEnrichmentEntity

/**
 * Strict quality precedence for visual metadata & artwork:
 * APPLE_MUSIC (30) > SPOTIFY (20) > YTM (10) > NEGATIVE (0).
 * A lower-priority source may NEVER overwrite a valid, non-expired higher-priority record.
 */
enum class EnrichmentSource(val priority: Int) {
    APPLE_MUSIC(30),
    SPOTIFY(20),
    YTM(10),
    NEGATIVE(0),
    ;

    companion object {
        fun fromStored(value: String): EnrichmentSource =
            entries.firstOrNull { it.name == value } ?: NEGATIVE
    }
}

enum class EnrichmentEntityType {
    ARTIST,
    ALBUM,
    PLAYLIST,
    SONG,
    ;

    companion object {
        fun fromStored(value: String): EnrichmentEntityType =
            entries.firstOrNull { it.name == value } ?: ALBUM
    }
}

@Immutable
data class EnrichedMetadata(
    val entityKey: String,
    val entityType: EnrichmentEntityType,
    val lookupAlias: String? = null,
    val source: EnrichmentSource,
    val imageUrl: String? = null,
    /** Animated artwork URL (HLS/MP4) — MUST ONLY be rendered in Detail and Full Player screens. */
    val animatedArtworkUrl: String? = null,
    val animatedFallbackUrl: String? = null,
    val animatedPortraitUrl: String? = null,
    val logoUrl: String? = null,
    val logoAspect: Float? = null,
    val externalId: String? = null,
    val bgColor: Int? = null,
    val accentColor: Int? = null,
    val updatedAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
) {
    fun isExpired(nowMs: Long): Boolean = expiresAtMs <= nowMs

    fun toEntity(): MetadataEnrichmentEntity =
        MetadataEnrichmentEntity(
            entityKey = entityKey,
            entityType = entityType.name,
            lookupAlias = lookupAlias,
            source = source.name,
            sourcePriority = source.priority,
            imageUrl = imageUrl,
            animatedArtworkUrl = animatedArtworkUrl,
            animatedFallbackUrl = animatedFallbackUrl,
            animatedPortraitUrl = animatedPortraitUrl,
            logoUrl = logoUrl,
            logoAspect = logoAspect,
            externalId = externalId,
            bgColor = bgColor,
            accentColor = accentColor,
            updatedAtMs = updatedAtMs,
            expiresAtMs = expiresAtMs,
        )

    companion object {
        fun fromEntity(entity: MetadataEnrichmentEntity): EnrichedMetadata =
            EnrichedMetadata(
                entityKey = entity.entityKey,
                entityType = EnrichmentEntityType.fromStored(entity.entityType),
                lookupAlias = entity.lookupAlias,
                source = EnrichmentSource.fromStored(entity.source),
                imageUrl = entity.imageUrl,
                animatedArtworkUrl = entity.animatedArtworkUrl,
                animatedFallbackUrl = entity.animatedFallbackUrl,
                animatedPortraitUrl = entity.animatedPortraitUrl,
                logoUrl = entity.logoUrl,
                logoAspect = entity.logoAspect,
                externalId = entity.externalId,
                bgColor = entity.bgColor,
                accentColor = entity.accentColor,
                updatedAtMs = entity.updatedAtMs,
                expiresAtMs = entity.expiresAtMs,
            )
    }
}
