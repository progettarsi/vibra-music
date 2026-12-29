/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.ui.screens

import android.net.Uri
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import app.vibra.ui.shell.composable
import moe.rukamori.archivetune.musicrecognition.MusicRecognitionDetailsRoute
import moe.rukamori.archivetune.musicrecognition.MusicRecognitionRoute
import moe.rukamori.archivetune.ui.screens.artist.ArtistAlbumsScreen
import moe.rukamori.archivetune.ui.screens.artist.ArtistItemsScreen
import moe.rukamori.archivetune.ui.screens.artist.ArtistScreen
import moe.rukamori.archivetune.ui.screens.artist.ArtistSongsScreen
import moe.rukamori.archivetune.ui.screens.playlist.AutoPlaylistScreen
import moe.rukamori.archivetune.ui.screens.playlist.CachePlaylistScreen
import moe.rukamori.archivetune.ui.screens.playlist.LocalPlaylistScreen
import moe.rukamori.archivetune.ui.screens.playlist.OnlinePlaylistScreen
import moe.rukamori.archivetune.ui.screens.playlist.SpotifyLikedSongsScreen
import moe.rukamori.archivetune.ui.screens.playlist.SpotifyPlaylistScreen
import moe.rukamori.archivetune.ui.screens.playlist.TopPlaylistScreen
import moe.rukamori.archivetune.ui.screens.podcast.PodcastRoute
import moe.rukamori.archivetune.ui.screens.podcast.PodcastScreen
import moe.rukamori.archivetune.ui.screens.search.OnlineSearchResultArgument
import moe.rukamori.archivetune.ui.screens.search.OnlineSearchResultRoute
import moe.rukamori.archivetune.viewmodels.HomeViewModel
import moe.rukamori.archivetune.viewmodels.OnlineSearchSort

@OptIn(ExperimentalMaterial3Api::class)
fun NavGraphBuilder.navigationBuilder(
    navController: NavHostController,
    scrollBehavior: TopAppBarScrollBehavior,
    homeViewModel: HomeViewModel,
    onlineSearchSort: OnlineSearchSort = OnlineSearchSort.DEFAULT,
) {
    composable(Screens.Home.route) {
        // Vibra: the Figma home replaces the engine home; same HomeViewModel/data.
        app.vibra.ui.home.VibraHomeScreen(
            navController = navController,
            viewModel = homeViewModel,
        )
    }
    composable(Screens.Library.route) {
        // Vibra: Library is natively integrated into the Profile screen.
        app.vibra.ui.profile.VibraProfileScreen(
            navController = navController,
            homeViewModel = homeViewModel,
        )
    }
    composable("local_songs") {
        // Vibra: Noir Moderno 120 Hz local device music screen.
        app.vibra.ui.local.VibraLocalSongsScreen(navController)
    }
    composable("history") {
        // Vibra: Noir Moderno 120 Hz history screen.
        app.vibra.ui.history.VibraHistoryScreen(navController)
    }
    composable("news") {
        // Vibra: Noir Moderno 120 Hz news feed screen.
        app.vibra.ui.news.VibraNewsScreen(navController)
    }
    composable(
        route = "view_news/{newsId}",
        arguments =
            listOf(
                navArgument("newsId") { type = NavType.StringType },
            ),
    ) {
        // Vibra: Noir Moderno 120 Hz news article reader screen.
        app.vibra.ui.news.VibraViewNewsScreen(navController)
    }
    composable(
        route = "year_in_music?year={year}",
        arguments =
            listOf(
                navArgument("year") {
                    type = NavType.IntType
                    defaultValue = -1
                },
            ),
    ) { backStackEntry ->
        val selectedYear = backStackEntry.arguments?.getInt("year")?.takeIf { it > 0 }
        // Vibra: Noir Moderno 120 Hz Year in Music story screen.
        app.vibra.ui.yearinmusic.VibraYearInMusicScreen(
            navController = navController,
            initialYear = selectedYear,
        )
    }
    composable(MusicRecognitionRoute) {
        // Vibra: Noir Moderno 120 Hz music recognition screen.
        app.vibra.ui.recognition.VibraMusicRecognitionScreen(navController)
    }
    composable(MusicRecognitionDetailsRoute) { backStackEntry ->
        val encodedTrack = backStackEntry.arguments?.getString("encodedTrack").orEmpty()
        // Vibra: Noir Moderno 120 Hz music recognition details screen.
        app.vibra.ui.recognition.VibraMusicRecognitionDetailsScreen(navController, encodedTrack)
    }
    composable(Screens.MoodAndGenres.route) {
        // Vibra: Noir Moderno 120 Hz browse screen.
        app.vibra.ui.browse.VibraMoodAndGenresScreen(navController)
    }
    composable("account") {
        // Vibra: Noir Moderno 120 Hz account library screen.
        app.vibra.ui.browse.VibraAccountScreen(navController)
    }
    composable("new_release") {
        // Vibra: Noir Moderno 120 Hz new releases screen.
        app.vibra.ui.browse.VibraNewReleaseScreen(navController)
    }
    composable("charts_screen") {
        // Vibra: Noir Moderno 120 Hz charts screen.
        app.vibra.ui.browse.VibraChartsScreen(navController)
    }
    composable(
        route = "browse/{browseId}",
        arguments =
            listOf(
                navArgument("browseId") {
                    type = NavType.StringType
                },
            ),
    ) {
        // Vibra: Noir Moderno 120 Hz browse grid screen.
        app.vibra.ui.browse.VibraBrowseScreen(navController)
    }
    // Vibra: results move like every other page (app.vibra.ui.shell.PageMotion: they
    // appear and dissolve in place of the search overlay).
    composable(
        route = OnlineSearchResultRoute,
        arguments =
            listOf(
                navArgument(OnlineSearchResultArgument) {
                    type = NavType.StringType
                },
            ),
    ) {
        // Vibra: Noir Moderno 120 Hz online search results (replaces WithVibraTopBar + OnlineSearchResult).
        app.vibra.ui.browse.VibraOnlineSearchResultScreen(
            navController = navController,
            searchSort = onlineSearchSort,
        )
    }
    composable(
        route = "album/{albumId}",
        arguments =
            listOf(
                navArgument("albumId") {
                    type = NavType.StringType
                },
            ),
    ) {
        AlbumScreen(navController, scrollBehavior)
    }
    composable(
        route = PodcastRoute,
        arguments =
            listOf(
                navArgument("browseId") {
                    type = NavType.StringType
                },
            ),
    ) {
        PodcastScreen(navController)
    }
    composable(
        route = "artist/{artistId}",
        arguments =
            listOf(
                navArgument("artistId") {
                    type = NavType.StringType
                },
            ),
    ) {
        ArtistScreen(navController, scrollBehavior)
    }
    composable(
        route = "artist/{artistId}/songs",
        arguments =
            listOf(
                navArgument("artistId") {
                    type = NavType.StringType
                },
            ),
    ) {
        // Vibra: native Noir Moderno scaffold.
        ArtistSongsScreen(navController, scrollBehavior)
    }
    composable(
        route = "artist/{artistId}/albums",
        arguments =
            listOf(
                navArgument("artistId") {
                    type = NavType.StringType
                },
            ),
    ) {
        // Vibra: native Noir Moderno scaffold.
        ArtistAlbumsScreen(navController, scrollBehavior)
    }
    composable(
        route = "artist/{artistId}/items?browseId={browseId}&params={params}",
        arguments =
            listOf(
                navArgument("artistId") {
                    type = NavType.StringType
                },
                navArgument("browseId") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("params") {
                    type = NavType.StringType
                    nullable = true
                },
            ),
    ) {
        // Vibra: native Noir Moderno scaffold.
        ArtistItemsScreen(navController, scrollBehavior)
    }
    composable(
        route = "online_playlist/{playlistId}",
        arguments =
            listOf(
                navArgument("playlistId") {
                    type = NavType.StringType
                },
            ),
    ) {
        OnlinePlaylistScreen(navController, scrollBehavior)
    }
    composable(
        route = "local_playlist/{playlistId}",
        arguments =
            listOf(
                navArgument("playlistId") {
                    type = NavType.StringType
                },
            ),
    ) {
        LocalPlaylistScreen(navController, scrollBehavior)
    }
    composable(
        route = "spotify_playlist/{playlistId}",
        arguments =
            listOf(
                navArgument("playlistId") {
                    type = NavType.StringType
                },
            ),
    ) {
        SpotifyPlaylistScreen(navController, scrollBehavior)
    }
    composable(route = "spotify_liked_songs") {
        SpotifyLikedSongsScreen(navController, scrollBehavior)
    }
    composable(
        route = "auto_playlist/{playlist}?tab={tab}",
        arguments =
            listOf(
                navArgument("playlist") {
                    type = NavType.StringType
                },
                navArgument("tab") {
                    type = NavType.StringType
                    defaultValue = "downloaded"
                },
            ),
    ) {
        AutoPlaylistScreen(navController, scrollBehavior)
    }
    composable(
        route = "cache_playlist/{playlist}",
        arguments =
            listOf(
                navArgument("playlist") {
                    type = NavType.StringType
                },
            ),
    ) {
        CachePlaylistScreen(navController, scrollBehavior)
    }
    composable(
        route = "top_playlist/{top}",
        arguments =
            listOf(
                navArgument("top") {
                    type = NavType.StringType
                },
            ),
    ) {
        TopPlaylistScreen(navController, scrollBehavior)
    }
    composable(
        route = "youtube_browse/{browseId}?params={params}&color={color}",
        arguments =
            listOf(
                navArgument("browseId") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("params") {
                    type = NavType.StringType
                    nullable = true
                },
                navArgument("color") {
                    type = NavType.LongType
                    defaultValue = 0L
                },
            ),
    ) {
        // Vibra: Noir Moderno 120 Hz YouTube browse screen aligned with VibraMoodScreen.
        app.vibra.ui.browse.VibraYouTubeBrowseScreen(navController)
    }
    // Vibra: redesigned 1:1 Figma Settings screens (native 120 Hz VibraSettingsScaffold).
    composable("settings") {
        app.vibra.ui.settings.VibraSettingsScreen(
            navController = navController,
            homeViewModel = homeViewModel,
        )
    }
    composable("settings/account") {
        app.vibra.ui.settings.VibraAccountSettingsScreen(
            navController = navController,
            viewModel = homeViewModel,
        )
    }

    composable("settings/homepage") {
        app.vibra.ui.settings.VibraAppearanceSettingsScreen(navController)
    }

    composable("settings/appearance") {
        app.vibra.ui.settings.VibraAppearanceSettingsScreen(navController)
    }

    composable("settings/streaming_quality") {
        app.vibra.ui.settings.VibraStreamingQualityScreen(navController)
    }

    composable("settings/library_sources") {
        app.vibra.ui.settings.VibraLibrarySourcesScreen(navController)
    }

    composable("settings/notifications") {
        app.vibra.ui.settings.VibraNotificationsSettingsScreen(navController)
    }

    composable("settings/advanced/content") {
        app.vibra.ui.settings.VibraAdvancedContentSettingsScreen(navController)
    }
    composable("settings/lyrics") {
        app.vibra.ui.settings.VibraLyricsSettingsScreen(navController)
    }
    composable("settings/advanced/account") {
        app.vibra.ui.settings.VibraAdvancedAccountSettingsScreen(navController)
    }
    composable("settings/advanced") {
        app.vibra.ui.settings.VibraAdvancedSettingsScreen(navController)
    }
    composable("settings/advanced/playback") {
        app.vibra.ui.settings.VibraAdvancedPlaybackSettingsScreen(navController)
    }
    composable("settings/player") {
        app.vibra.ui.settings.VibraPlaybackSettingsScreen(navController)
    }
    // Vibra: external modules & addons (Mochy + BitChord).
    composable("settings/modules") {
        app.vibra.modules.ui.ModulesSettingsScreen(navController)
    }
    composable("settings/modules/{moduleId}") { backStackEntry ->
        val moduleId = android.net.Uri.decode(backStackEntry.arguments?.getString("moduleId").orEmpty())
        app.vibra.modules.ui.ModuleDetailScreen(navController, moduleId)
    }

    composable("settings/storage") {
        app.vibra.ui.settings.VibraDownloadsSettingsScreen(navController)
    }
    composable("settings/privacy") {
        app.vibra.ui.settings.VibraPrivacySettingsScreen(navController)
    }
    composable("settings/backup_restore") {
        app.vibra.ui.settings.VibraBackupRestoreScreen(navController)
    }

    composable("settings/integrations") {
        app.vibra.ui.settings.VibraLibrarySourcesScreen(navController)
    }
    composable("settings/ai_integration") {
        app.vibra.ui.settings.VibraAiIntegrationSettingsScreen(navController)
    }
    composable("settings/lastfm") {
        app.vibra.ui.settings.VibraLastFmSettingsScreen(navController)
    }

    composable("settings/logcat") {
        app.vibra.ui.settings.VibraLogcatScreen(navController)
    }
    composable("settings/about/licenses") {
        app.vibra.ui.settings.VibraThirdPartyLicensesScreen(navController)
    }
    composable("settings/about/open-source") {
        app.vibra.ui.settings.VibraOpenSourceLicensesScreen(navController)
    }
    composable("settings/about/fonts") {
        app.vibra.ui.settings.VibraFontLicensesScreen(navController)
    }
    composable("settings/about/license/{kind}") { entry ->
        app.vibra.ui.settings.VibraLicenseTextScreen(
            navController = navController,
            kind = entry.arguments?.getString("kind").orEmpty(),
        )
    }
    composable("settings/about") {
        app.vibra.ui.settings.VibraAboutSettingsScreen(navController)
    }

    composable(
        route = "$LOGIN_ROUTE?$LOGIN_URL_ARGUMENT={$LOGIN_URL_ARGUMENT}",
        arguments =
            listOf(
                navArgument(LOGIN_URL_ARGUMENT) {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
    ) { backStackEntry ->
        LoginScreen(
            navController,
            startUrl = backStackEntry.arguments?.getString(LOGIN_URL_ARGUMENT)?.let(Uri::decode),
        )
    }
}
