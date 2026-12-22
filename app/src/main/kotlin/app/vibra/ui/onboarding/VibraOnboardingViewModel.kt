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
 *  ONBOARDING v2 — Option B (5-step Noir Moderno flow, UI in VibraOnboarding.kt)
 * ─────────────────────────────────────────────────────────────────────────────────────
 *
 *  1. Welcome     → Logo + atmospheric video/fallback + "→ Continue"
 *  2. Import      → YouTube Music, Spotify, Restore from backup; adaptive CTA
 *                   (text-only "Skip" when 0 sources -> "→ Continue" pill once active)
 *  3. Permissions → Optional Notifications + Music on this phone switches
 *  4. ChooseHome  → Side-by-side "vibra" vs "Classic" wireframes (persists HomeStyle)
 *  5. HowItWorks  → Dynamic Card 1 (adapts to Step 4 HomeStyle) + Card 2 (3-module Dock)
 *                   + "▶ Let's go" morph launch into Hero Play or Dock Miniplayer
 * ─────────────────────────────────────────────────────────────────────────────────────
 */

/** Exact 5-step Option B onboarding sequence. */
enum class OnboardingStep {
    Welcome,
    Import,
    Permissions,
    ChooseHome,
    HowItWorks,
}

/** Step 2 adaptive bottom CTA mode. */
enum class OnboardingImportCtaMode {
    /** Zero sources connected/importing: text-only Skip with no pill background. */
    SKIP_TEXT,

    /** At least one source connected, importing, or restored: full primary Continue pill. */
    CONTINUE_PILL,
}

/** Destination anchor for the Step 5 "▶ Let's go" morph flight into Home. */
enum class OnboardingMorphTarget {
    /** Hero "For You" circular glass Play button (`HomeStyle.VIBRA`). */
    HERO_PLAY,

    /** Floating Dock Miniplayer / Play pill (`HomeStyle.CLASSIC`). */
    DOCK_PLAY,
}

/** An artist imported from a connected account (kept for [OnboardingAccount] compatibility). */
@Immutable
data class OnboardingArtist(
    val id: String,
    val name: String,
    val thumbnailUrl: String?,
)

@Immutable
data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.Welcome,
    /** True when the last move went backwards (the scenes slide in reverse). */
    val back: Boolean = false,
    val youTubeConnected: Boolean = false,
    val spotifyConnected: Boolean = false,
    val backupRestored: Boolean = false,
    val loadingYouTube: Boolean = false,
    val loadingSpotify: Boolean = false,
    val accountName: String? = null,
    val accountAvatarUrl: String? = null,
    val selectedHomeStyle: HomeStyle = HomeStyle.VIBRA,
    /** True once the first-launch cinematic intro zoom-out has completed (never replays on back/re-entry). */
    val introCompleted: Boolean = false,
    /**
     * Monotonically incremented whenever onboarding advances past Welcome or connects/imports a
     * source, prompting silent background `For You` session preloading before Step 5.
     */
    val forYouPreloadEpoch: Int = 0,
) {
    /** Fixed 5-step Option B order. */
    val steps: List<OnboardingStep> get() = OnboardingStep.entries

    val anyConnected: Boolean get() = youTubeConnected || spotifyConnected

    /** True once any source is connected, actively importing, or restored from backup. */
    val anySourceActive: Boolean
        get() = youTubeConnected || spotifyConnected || backupRestored || loadingYouTube || loadingSpotify

    val loadingAccount: Boolean get() = loadingYouTube || loadingSpotify

    /** Step 2 anti-friction CTA state. */
    val importCtaMode: OnboardingImportCtaMode
        get() =
            if (anySourceActive) {
                OnboardingImportCtaMode.CONTINUE_PILL
            } else {
                OnboardingImportCtaMode.SKIP_TEXT
            }

    /** Step 5 morph landing target derived directly from the Step 4 [selectedHomeStyle]. */
    val launchMorphTarget: OnboardingMorphTarget
        get() =
            when (selectedHomeStyle) {
                HomeStyle.VIBRA -> OnboardingMorphTarget.HERO_PLAY
                HomeStyle.CLASSIC -> OnboardingMorphTarget.DOCK_PLAY
            }
}

/**
 * Account data the onboarding reads: YouTube Music profile and artists, Spotify artists,
 * unauthenticated discover artists, following. Implemented over the engine by [EngineOnboardingAccount].
 */
interface OnboardingAccount {
    suspend fun connections(): Pair<Boolean, Boolean> = false to false

    /** Name and picture of the signed-in YouTube Music account (null if not available). */
    suspend fun youTubeProfile(): Pair<String?, String?>

    /** Name and picture of the signed-in Spotify account (null if not available). */
    suspend fun spotifyProfile(): Pair<String?, String?> = null to null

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
        private var hasExplicitHomeStyleChoice = false

        init {
            viewModelScope.launch {
                val connections = runCatching { account.connections() }.getOrDefault(false to false)
                if (connections.first) onYouTubeSignedIn(navigateToImport = false)
                if (connections.second) onSpotifySignedIn(navigateToImport = false)
            }
        }

        fun next() = move(+1)

        fun back() = move(-1)

        private fun move(delta: Int) {
            mutableState.update { s ->
                val steps = s.steps
                val currentIdx = steps.indexOf(s.step).let { if (it >= 0) it else 0 }
                val index = (currentIdx + delta).coerceIn(0, steps.lastIndex)
                val target = steps[index]
                val shouldTriggerPreload = delta > 0 && target != OnboardingStep.Welcome && s.forYouPreloadEpoch == 0
                s.copy(
                    step = target,
                    back = delta < 0,
                    forYouPreloadEpoch = if (shouldTriggerPreload) s.forYouPreloadEpoch + 1 else s.forYouPreloadEpoch,
                )
            }
        }

        /** The YouTube Music sign-in finished: load profile/artists and refresh silent For You preload. */
        fun onYouTubeSignedIn(navigateToImport: Boolean = true) {
            if (mutableState.value.youTubeConnected) return
            mutableState.update {
                it.copy(
                    youTubeConnected = true,
                    loadingYouTube = true,
                    step = if (navigateToImport) OnboardingStep.Import else it.step,
                    back = false,
                    forYouPreloadEpoch = it.forYouPreloadEpoch + 1,
                )
            }
            viewModelScope.launch {
                val profile = runCatching { account.youTubeProfile() }.getOrNull()
                val artists = runCatching { account.youTubeArtists() }.getOrDefault(emptyList())
                if (artists.isNotEmpty()) {
                    runCatching { account.follow(artists) }
                }
                mutableState.update {
                    it.copy(
                        loadingYouTube = false,
                        accountName = profile?.first ?: it.accountName,
                        accountAvatarUrl = profile?.second ?: it.accountAvatarUrl,
                        forYouPreloadEpoch = it.forYouPreloadEpoch + 1,
                    )
                }
            }
        }

        /** The Spotify sign-in finished: import followed artists, sync playlists, and trigger For You preload. */
        fun onSpotifySignedIn(navigateToImport: Boolean = true) {
            if (mutableState.value.spotifyConnected) return
            mutableState.update {
                it.copy(
                    spotifyConnected = true,
                    loadingSpotify = true,
                    step = if (navigateToImport) OnboardingStep.Import else it.step,
                    back = false,
                    forYouPreloadEpoch = it.forYouPreloadEpoch + 1,
                )
            }
            account.importSpotifyPlaylists()
            viewModelScope.launch {
                val profile = runCatching { account.spotifyProfile() }.getOrNull()
                val artists = runCatching { account.spotifyArtists() }.getOrDefault(emptyList())
                if (artists.isNotEmpty()) {
                    runCatching { account.follow(artists) }
                }
                mutableState.update {
                    it.copy(
                        loadingSpotify = false,
                        accountName = it.accountName ?: profile?.first?.takeIf { n -> n.isNotBlank() },
                        accountAvatarUrl = it.accountAvatarUrl ?: profile?.second?.takeIf { u -> u.isNotBlank() },
                        forYouPreloadEpoch = it.forYouPreloadEpoch + 1,
                    )
                }
            }
        }

        fun onBackupRestoreStarted() {
            mutableState.update {
                it.copy(
                    backupRestored = true,
                    forYouPreloadEpoch = it.forYouPreloadEpoch + 1,
                )
            }
        }

        fun onBackupRestoreFailed() {
            mutableState.update {
                if (!it.backupRestored) it else it.copy(backupRestored = false)
            }
        }

        fun markIntroCompleted() {
            mutableState.update { if (it.introCompleted) it else it.copy(introCompleted = true) }
        }

        fun setHomeStyle(style: HomeStyle) {
            hasExplicitHomeStyleChoice = true
            mutableState.update { it.copy(selectedHomeStyle = style) }
        }

        /** Syncs persisted [HomeStyle] (e.g. from DataStore or restored backup) unless the user already picked one in Step 4. */
        fun syncInitialHomeStyle(style: HomeStyle) {
            if (hasExplicitHomeStyleChoice) return
            mutableState.update { if (it.selectedHomeStyle == style) it else it.copy(selectedHomeStyle = style) }
        }
    }
