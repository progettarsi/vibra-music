/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.onboarding

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.constants.HomeStyle

/*
 * ─────────────────────────────────────────────────────────────────────────────────────
 *  ONBOARDING v2 — continuous single-stage setup (UI in VibraOnboarding.kt)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  Welcome → Import → [PickArtists] → Permissions → HowItWorks → ChooseHome
 *
 *   • Import: YouTube Music, Spotify, or Restore from backup.
 *   • PickArtists: shown ONLY when the user skipped accounts and backup.
 *   • Permissions: optional Notifications + Local music switches.
 *   • HowItWorks: live miniature For You + Floating Glass Dock preview.
 *   • ChooseHome: vibra editorial vs Classic layout selector.
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/** The onboarding's screens, in order. */
enum class OnboardingStep {
    Welcome,
    Import,
    PickArtists,
    Permissions,
    HowItWorks,
    ChooseHome,
}

/** An artist offered in the PickArtists step. */
@Immutable
data class OnboardingArtist(
    val id: String,
    val name: String,
    val thumbnailUrl: String?,
)

@Immutable
data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.Welcome,
    /** True when the last move went backwards (the screens slide the other way). */
    val back: Boolean = false,
    val youTubeConnected: Boolean = false,
    val spotifyConnected: Boolean = false,
    val backupRestored: Boolean = false,
    val loadingYouTube: Boolean = false,
    val loadingSpotify: Boolean = false,
    val loadingDiscoverArtists: Boolean = false,
    val discoverLoaded: Boolean = false,
    val accountName: String? = null,
    val accountAvatarUrl: String? = null,
    val artists: List<OnboardingArtist> = emptyList(),
    val selectedArtists: Set<String> = emptySet(),
    val selectedHomeStyle: HomeStyle = HomeStyle.VIBRA,
) {
    val anyConnected: Boolean get() = youTubeConnected || spotifyConnected

    val loadingAccount: Boolean get() = loadingYouTube || loadingSpotify

    /** PickArtists is shown only when the user skipped both accounts and backup restore. */
    val steps: List<OnboardingStep>
        get() = OnboardingStep.entries.filter { it != OnboardingStep.PickArtists || (!anyConnected && !backupRestored) }
}

/**
 * Account data the onboarding reads: YouTube Music profile and artists, Spotify artists,
 * unauthenticated discover artists, following. Implemented over the engine by [EngineOnboardingAccount].
 */
interface OnboardingAccount {
    suspend fun connections(): Pair<Boolean, Boolean> = false to false

    /** Name and picture of the signed-in YouTube Music account (null if not available). */
    suspend fun youTubeProfile(): Pair<String?, String?>

    suspend fun youTubeArtists(): List<OnboardingArtist>

    suspend fun spotifyArtists(): List<OnboardingArtist>

    suspend fun discoverArtists(): List<OnboardingArtist> = emptyList()

    /** Copies the Spotify playlists into the library; returns at once, the copy runs on its own. */
    fun importSpotifyPlaylists()

    suspend fun follow(artists: List<OnboardingArtist>)
}

@HiltViewModel
class VibraOnboardingViewModel
    @Inject
    constructor(
        private val account: OnboardingAccount,
    ) : ViewModel() {
        private val mutableState = MutableStateFlow(OnboardingUiState())
        val state: StateFlow<OnboardingUiState> = mutableState.asStateFlow()

        init {
            viewModelScope.launch {
                val connections = runCatching { account.connections() }.getOrDefault(false to false)
                if (connections.first) onYouTubeSignedIn()
                if (connections.second) onSpotifySignedIn()
            }
        }

        fun next() = move(+1)

        fun back() = move(-1)

        private fun move(delta: Int) {
            var enteredPickArtists = false
            mutableState.update { s ->
                val steps = s.steps
                val currentIdx = steps.indexOf(s.step).let { if (it >= 0) it else 0 }
                val index = (currentIdx + delta).coerceIn(0, steps.lastIndex)
                val target = steps[index]
                enteredPickArtists = target == OnboardingStep.PickArtists
                s.copy(step = target, back = delta < 0)
            }
            if (enteredPickArtists) ensureDiscoverArtistsLoaded()
        }

        private fun ensureDiscoverArtistsLoaded() {
            val s = mutableState.value
            if (s.discoverLoaded || s.loadingDiscoverArtists || s.artists.isNotEmpty()) return
            mutableState.update { it.copy(loadingDiscoverArtists = true) }
            viewModelScope.launch {
                val found = runCatching { account.discoverArtists() }.getOrDefault(emptyList())
                mutableState.update { cur ->
                    val fresh = found.filter { a -> cur.artists.none { it.id == a.id } }
                    cur.copy(
                        loadingDiscoverArtists = false,
                        discoverLoaded = true,
                        artists = cur.artists + fresh,
                    )
                }
            }
        }

        /** The YouTube Music sign-in finished: load the profile and the library's artists. */
        fun onYouTubeSignedIn() {
            if (mutableState.value.youTubeConnected) return
            mutableState.update {
                it.copy(
                    youTubeConnected = true,
                    loadingYouTube = true,
                    step = OnboardingStep.Import,
                    back = false,
                )
            }
            viewModelScope.launch {
                val profile = runCatching { account.youTubeProfile() }.getOrNull()
                val artists = runCatching { account.youTubeArtists() }.getOrDefault(emptyList())
                mutableState.update {
                    it.copy(
                        loadingYouTube = false,
                        accountName = profile?.first ?: it.accountName,
                        accountAvatarUrl = profile?.second ?: it.accountAvatarUrl,
                    ).withArtists(artists)
                }
            }
        }

        /** The Spotify sign-in finished: import its followed artists and copy its playlists. */
        fun onSpotifySignedIn() {
            if (mutableState.value.spotifyConnected) return
            mutableState.update {
                it.copy(
                    spotifyConnected = true,
                    loadingSpotify = true,
                    step = OnboardingStep.Import,
                    back = false,
                )
            }
            account.importSpotifyPlaylists()
            viewModelScope.launch {
                val artists = runCatching { account.spotifyArtists() }.getOrDefault(emptyList())
                mutableState.update { it.copy(loadingSpotify = false).withArtists(artists) }
            }
        }

        fun onBackupRestoreStarted() {
            mutableState.update { it.copy(backupRestored = true) }
        }

        fun setHomeStyle(style: HomeStyle) {
            mutableState.update { it.copy(selectedHomeStyle = style) }
        }

        /** Adds [found] to the artists on offer; everything found is preselected (the account already says you like them). */
        private fun OnboardingUiState.withArtists(found: List<OnboardingArtist>): OnboardingUiState {
            val fresh = found.filter { a -> artists.none { it.id == a.id } }
            return copy(artists = artists + fresh, selectedArtists = selectedArtists + fresh.map { it.id })
        }

        fun toggleArtist(id: String) {
            mutableState.update { s ->
                s.copy(selectedArtists = if (id in s.selectedArtists) s.selectedArtists - id else s.selectedArtists + id)
            }
        }

        /** Follows the selected artists (in the background) and moves on. */
        fun followSelected() {
            val s = mutableState.value
            val chosen = s.artists.filter { it.id in s.selectedArtists }
            if (chosen.isNotEmpty()) viewModelScope.launch { runCatching { account.follow(chosen) } }
            next()
        }
    }
