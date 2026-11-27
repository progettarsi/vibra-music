/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import app.vibra.algo.home.AlgoHomePlan
import app.vibra.algo.home.AlgoHomeSection
import app.vibra.home.HomeShelfItem
import app.vibra.ui.components.ShelfEntry
import app.vibra.ui.components.SmallArtworkPx
import app.vibra.ui.components.VibraArtwork
import app.vibra.ui.components.VibraChip
import app.vibra.ui.components.VibraHomeClassicSkeleton
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.components.VibraMessageCard
import app.vibra.ui.components.VibraPrimaryWhiteButton
import app.vibra.ui.components.VibraSectionHeader
import app.vibra.ui.components.vibraGlassCard
import app.vibra.ui.navigation.VibraItemActions
import app.vibra.ui.shell.VibraRoutes
import app.vibra.ui.theme.LocalVibraRadii
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraNoir
import java.time.LocalTime
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.entities.Artist
import moe.rukamori.archivetune.home.HomeScreenState
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeed
import moe.rukamori.archivetune.spotify.models.SpotifyHomeFeedItem
import moe.rukamori.archivetune.ui.screens.Screens

/**
 * Classic Home mode (Figma 02b · Home classica):
 * - Time-of-day greeting (36 sp Bold)
 * - Horizontal filter chips wired to real HomeViewModel chips (HomeAction.SelectChip)
 * - 2×3 compact Quick pick horizontal glass pills
 * - Horizontal "Recently played" & "Made for you" large square cards + blended Algo/Spotify shelves
 */
@Composable
internal fun VibraClassicHome(
    state: HomeScreenState,
    algoPlan: AlgoHomePlan,
    spotifyFeed: SpotifyHomeFeed?,
    listState: LazyListState,
    navController: NavController,
    actions: VibraItemActions,
    onToggleChip: (HomePage.Chip?) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: (String?) -> Unit,
    onOpenSpotify: (SpotifyHomeFeedItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val bottomPadding = LocalPlayerAwareWindowInsets.current.asPaddingValues().calculateBottomPadding()
    val topPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val success = state as? HomeScreenState.Success
    val ui = success?.uiState

    val greeting =
        remember {
            when (LocalTime.now().hour) {
                in 5..11 -> R.string.vibra_greeting_morning
                in 12..17 -> R.string.vibra_greeting_afternoon
                else -> R.string.vibra_greeting_evening
            }
        }

    LazyColumn(
        state = listState,
        contentPadding =
            PaddingValues(
                top = topPadding + 20.dp,
                bottom = bottomPadding + 20.dp,
            ),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier =
            modifier
                .fillMaxSize()
                .testTag(if (success != null) "home_content" else "home_loading")
                .semantics { testTagsAsResourceId = true },
    ) {
        item(key = "classic_greeting") {
            Text(
                text = stringResource(greeting),
                style = MaterialTheme.typography.displaySmall,
                color = VibraNoir.Accent,
                modifier =
                    Modifier
                        .padding(horizontal = VibraDimens.Gutter)
                        .semantics { heading() },
            )
        }

        val chips = ui?.homePage?.chips.orEmpty()
        if (chips.isNotEmpty()) {
            item(key = "classic_chips") {
                val selectedChip = ui?.selectedChip
                LazyRow(
                    contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "chip_all") {
                        VibraChip(
                            label = stringResource(R.string.vibra_filter_all),
                            selected = selectedChip == null,
                            onClick = { onToggleChip(null) },
                        )
                    }
                    items(chips, key = { it.title }) { chip ->
                        VibraChip(
                            label = chip.title,
                            selected = selectedChip == chip,
                            onClick = { onToggleChip(if (selectedChip == chip) null else chip) },
                        )
                    }
                }
            }
        }

        when (val current = state) {
            HomeScreenState.Loading -> {
                item(key = "classic_skeleton") { VibraHomeClassicSkeleton() }
            }

            HomeScreenState.Empty -> {
                item(key = "classic_empty") {
                    VibraMessageCard(
                        title = stringResource(R.string.vibra_home_empty_title),
                        body = stringResource(R.string.vibra_home_empty_body),
                        modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                        action = {
                            VibraPrimaryWhiteButton(
                                text = stringResource(R.string.vibra_open_profile),
                                onClick = { navController.navigate(VibraRoutes.Profile) },
                            )
                        },
                    )
                }
            }

            is HomeScreenState.Error -> {
                item(key = "classic_error") {
                    VibraMessageCard(
                        title = stringResource(R.string.vibra_home_error_title),
                        body = stringResource(current.messageResId),
                        modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                        action = {
                            VibraPrimaryWhiteButton(
                                text = stringResource(R.string.retry),
                                onClick = onRefresh,
                            )
                        },
                    )
                }
            }

            is HomeScreenState.Success -> {
                val homeUi = current.uiState
                val quickPicks = homeUi.quickPicks.orEmpty().take(6)
                if (quickPicks.isNotEmpty()) {
                    item(key = "classic_quick_picks") {
                        Column(
                            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            quickPicks.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    pair.forEach { song ->
                                        QuickPickPill(
                                            title = song.title,
                                            thumbnailUrl = song.thumbnailUrl,
                                            onClick = { actions.playSongs(quickPicks, quickPicks.indexOf(song), null) },
                                            onLongClick = { actions.showMenu(song) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                val keepListening =
                    homeUi.keepListening.orEmpty().map { item ->
                        ShelfEntry(
                            key = "kl_${item.id}",
                            title = item.title,
                            subtitle = null,
                            thumbnailUrl = item.thumbnailUrl,
                            circular = item is Artist,
                            onClick = { actions.open(item) },
                            onLongClick = { actions.showMenu(item) },
                        )
                    }
                if (keepListening.isNotEmpty()) {
                    item(key = "classic_recently_played") {
                        ClassicHorizontalCarousel(
                            title = stringResource(R.string.vibra_recently_played),
                            entries = keepListening,
                            onSeeAll = { navController.navigate("history") },
                        )
                    }
                }

                val madeForYou =
                    algoPlan.sections
                        .firstOrNull { it.kind == AlgoHomeSection.Kind.DISCOVERIES || it.kind == AlgoHomeSection.Kind.MOMENT }
                        ?.songs
                        .orEmpty()
                        .map { meta ->
                            ShelfEntry(
                                key = "algo_mfy_${meta.id}",
                                title = meta.title,
                                subtitle = meta.artists.joinToString { it.name },
                                thumbnailUrl = meta.thumbnailUrl,
                                playable = true,
                                onClick = { actions.playPick(meta) },
                                onLongClick = null,
                            )
                        }
                if (madeForYou.isNotEmpty()) {
                    item(key = "classic_made_for_you") {
                        ClassicHorizontalCarousel(
                            title = stringResource(R.string.vibra_made_for_you),
                            entries = madeForYou,
                        )
                    }
                }

                // Blended YouTube + Spotify shelves if planned, else raw YouTube sections
                val blended = algoPlan.blendedShelves
                if (blended.isNotEmpty()) {
                    items(blended, key = { "classic_bl_${it.key}" }) { shelf ->
                        val entries =
                            shelf.items.map { item ->
                                when (item) {
                                    is HomeShelfItem.YouTube -> item.item.toShelfEntry(actions)
                                    is HomeShelfItem.Spotify -> item.item.toShelfEntry(onClick = { onOpenSpotify(item.item) })
                                }
                            }
                        val title = shelf.title
                        if (entries.isNotEmpty() && !title.isNullOrBlank()) {
                            ClassicHorizontalCarousel(
                                title = title,
                                entries = entries,
                                onSeeAll = shelf.browseId?.let { id -> { navController.navigate("browse/$id") } },
                            )
                        }
                    }
                } else {
                    val sections = homeUi.homePage?.sections.orEmpty()
                    items(
                        items = sections,
                        key = { "classic_sec_${it.title}_${it.items.firstOrNull()?.id.orEmpty()}" },
                    ) { section ->
                        val entries = section.items.map { it.toShelfEntry(actions) }
                        if (entries.isNotEmpty()) {
                            ClassicHorizontalCarousel(
                                title = section.title,
                                entries = entries,
                                onSeeAll = section.endpoint?.browseId?.let { id -> { navController.navigate("browse/$id") } },
                            )
                        }
                    }
                }

                val cont = homeUi.homePage?.continuation
                if (cont != null) {
                    item(key = "classic_load_more") {
                        LaunchedEffect(cont) { onLoadMore(cont) }
                        if (homeUi.isLoadingMore) {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                VibraLoadingIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickPickPill(
    title: String,
    thumbnailUrl: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val radii = LocalVibraRadii.current
    Row(
        modifier =
            modifier
                .height(58.dp)
                .vibraGlassCard(shape = radii.glassRowShape)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        VibraArtwork(
            url = thumbnailUrl,
            shape = radii.glassThumbShape,
            sizePx = SmallArtworkPx,
            modifier = Modifier.size(46.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = VibraNoir.Accent,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClassicHorizontalCarousel(
    title: String,
    entries: List<ShelfEntry>,
    onSeeAll: (() -> Unit)? = null,
) {
    val radii = LocalVibraRadii.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        VibraSectionHeader(
            title = title,
            actionLabel = if (onSeeAll != null) stringResource(R.string.vibra_see_all) else null,
            onActionClick = onSeeAll,
            modifier = Modifier.padding(horizontal = VibraDimens.Gutter),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = VibraDimens.Gutter),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(entries, key = { it.key }) { entry ->
                Box(
                    modifier =
                        Modifier
                            .size(164.dp)
                            .clip(if (entry.circular) CircleShape else radii.glassCardShape)
                            .border(
                                1.dp,
                                VibraNoir.SurfaceStroke,
                                if (entry.circular) CircleShape else radii.glassCardShape,
                            ).combinedClickable(onClick = entry.onClick, onLongClick = entry.onLongClick),
                ) {
                    VibraArtwork(
                        url = entry.thumbnailUrl,
                        shape = if (entry.circular) CircleShape else radii.glassCardShape,
                        sizePx = 480,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!entry.circular) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            0.4f to Color.Transparent,
                                            1f to Color.Black.copy(alpha = 0.82f),
                                        ),
                                    ).padding(12.dp),
                            contentAlignment = Alignment.BottomStart,
                        ) {
                            Column {
                                Text(
                                    text = entry.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = VibraNoir.Accent,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                entry.subtitle?.let { sub ->
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = VibraNoir.Muted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
