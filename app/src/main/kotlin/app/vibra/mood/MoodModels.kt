/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package app.vibra.mood

import androidx.annotation.StringRes
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.graphics.shapes.RoundedPolygon
import app.vibra.ui.home.HomeCardModel
import app.vibra.ui.home.ImmutableItems
import app.vibra.ui.home.emptyImmutableItems
import app.vibra.ui.theme.SearchMoodTone
import app.vibra.ui.theme.VibraEmotionalShapes
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.WatchEndpoint

/**
 * Single source of truth for a Mood's visual identity (shape + 2-stop luminous palette)
 * and its multilingual InnerTube chip resolution aliases.
 */
@Immutable
data class MoodDescriptor(
    val id: String,
    val title: String,
    val baseColor: Color,
    val highlightColor: Color,
    val polygon: RoundedPolygon,
    val primaryAliases: ImmutableItems<String>,
    val secondaryAliases: ImmutableItems<String>,
    val fallbackQuery: String,
) {
    companion object {
        fun fromPreset(preset: SearchMoodTone): MoodDescriptor {
            val (primary, secondary, query) = aliasesFor(preset.id, preset.title)
            return MoodDescriptor(
                id = preset.id,
                title = preset.title,
                baseColor = preset.base,
                highlightColor = preset.highlight,
                polygon = preset.polygon,
                primaryAliases = ImmutableItems(primary),
                secondaryAliases = ImmutableItems(secondary),
                fallbackQuery = query,
            )
        }

        fun resolve(moodIdOrTitle: String): MoodDescriptor {
            val preset = VibraEmotionalShapes.findSearchMoodPreset(moodIdOrTitle)
            if (preset != null) return fromPreset(preset)

            val cleanTitle = moodIdOrTitle.replace('_', ' ').trim().ifBlank { "Mood" }
            val tone = VibraEmotionalShapes.moodTone(cleanTitle)
            val base = tone?.middle ?: Color(0xFF9B4DFF)
            val highlight = tone?.bright ?: Color(0xFFDFB3FF)
            val (primary, secondary, query) = aliasesFor(cleanTitle.lowercase(), cleanTitle)
            return MoodDescriptor(
                id = cleanTitle.lowercase().replace(Regex("\\s+"), "_"),
                title = cleanTitle.replaceFirstChar { it.uppercaseChar() },
                baseColor = base,
                highlightColor = highlight,
                polygon = VibraEmotionalShapes.moodPolygon(cleanTitle),
                primaryAliases = ImmutableItems(primary),
                secondaryAliases = ImmutableItems(secondary),
                fallbackQuery = query,
            )
        }

        private fun aliasesFor(
            id: String,
            title: String,
        ): Triple<List<String>, List<String>, String> =
            when (id.lowercase()) {
                "energy" ->
                    Triple(
                        listOf("energize", "energia", "energy", "carica", "caricati", "pumped"),
                        listOf("workout", "allenamento", "gym", "palestra", "party", "festa"),
                        "energize workout music",
                    )

                "gasing" ->
                    Triple(
                        listOf("party", "festa", "workout", "allenamento", "dance", "hype", "pump"),
                        listOf("energize", "energia", "gym", "club", "elettronica"),
                        "party hype dance hits",
                    )

                "chill" ->
                    Triple(
                        listOf("relax", "rilassamento", "rilassati", "chill", "calm", "calma", "ambient"),
                        listOf("sleep", "sonno", "lofi", "lo-fi", "acoustic"),
                        "chill relax music",
                    )

                "focus" ->
                    Triple(
                        listOf("focus", "concentrazione", "study", "studio", "concentrati", "work"),
                        listOf("classical", "classica", "ambient", "instrumental", "lofi"),
                        "focus study instrumental music",
                    )

                "late_night" ->
                    Triple(
                        listOf("sleep", "sonno", "dormire", "dormi", "late night", "notte", "night", "sad", "triste"),
                        listOf("relax", "rilassamento", "chill", "romance", "romantico", "ambient"),
                        "late night chill music",
                    )

                "feel_good" ->
                    Triple(
                        listOf("feel good", "buonumore", "happy", "felice", "positivo", "good vibes"),
                        listOf("commute", "in viaggio", "viaggio", "summer", "estate", "pop"),
                        "feel good happy hits",
                    )

                else ->
                    Triple(
                        listOf(title.lowercase()),
                        emptyList(),
                        "$title music",
                    )
            }
    }
}

/**
 * Clean, strongly immutable UI payload rendered by `VibraMoodScreen`.
 */
@Immutable
data class MoodContent(
    val quickPicks: ImmutableItems<SongItem> = emptyImmutableItems(),
    val quickPicksPlayEndpoint: WatchEndpoint? = null,
    val radioSeedSongs: ImmutableItems<SongItem> = emptyImmutableItems(),
    val featuredPlaylists: ImmutableItems<HomeCardModel> = emptyImmutableItems(),
    val morePlaylists: ImmutableItems<HomeCardModel> = emptyImmutableItems(),
    val albums: ImmutableItems<HomeCardModel> = emptyImmutableItems(),
    val artists: ImmutableItems<HomeCardModel> = emptyImmutableItems(),
    val playablePlaylists: ImmutableItems<PlaylistItem> = emptyImmutableItems(),
    val playableAlbums: ImmutableItems<AlbumItem> = emptyImmutableItems(),
    val sourceChipTitle: String? = null,
) {
    val isEmpty: Boolean
        get() =
            quickPicks.isEmpty() &&
                featuredPlaylists.isEmpty() &&
                morePlaylists.isEmpty() &&
                albums.isEmpty() &&
                artists.isEmpty()

    val hasAnyPlayableSource: Boolean
        get() = quickPicks.isNotEmpty() || radioSeedSongs.isNotEmpty() || playablePlaylists.isNotEmpty() || playableAlbums.isNotEmpty()
}

@Immutable
sealed interface MoodUiState {
    data object Loading : MoodUiState

    @Immutable
    data class Ready(
        val content: MoodContent,
    ) : MoodUiState

    @Immutable
    data class Error(
        val isOffline: Boolean,
        @param:StringRes val messageResId: Int,
    ) : MoodUiState
}

@Composable
fun MoodDescriptor.localizedTitle(): String =
    when (id.lowercase()) {
        "energy" -> stringResource(R.string.vibra_mood_energy)
        "gasing" -> stringResource(R.string.vibra_mood_gasing)
        "chill" -> stringResource(R.string.vibra_mood_chill)
        "focus" -> stringResource(R.string.vibra_mood_focus)
        "late_night" -> stringResource(R.string.vibra_mood_late_night)
        "feel_good" -> stringResource(R.string.vibra_mood_feel_good)
        else -> title
    }
