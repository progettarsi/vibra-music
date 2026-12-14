/*
 * Vibra (2026) — pure anti-wipe circuit breaker protecting local Room library rows from
 * empty, truncated, or session-corrupted remote YouTube Music sync responses.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.library

/**
 * Pure JVM-testable circuit breaker used by [moe.rukamori.archivetune.utils.SyncUtils] before
 * hiding (`bookmarkedAt = null`), un-liking (`liked = false`), detaching (`inLibrary = null`),
 * or clearing (`clearPlaylist`) local library records.
 */
object LibrarySyncAntiWipeGuard {
    const val NON_AUTHORITATIVE_MASS_WIPE_MIN_LOCAL: Int = 8
    const val NON_AUTHORITATIVE_MASS_WIPE_MIN_STALE: Int = 5
    const val NON_AUTHORITATIVE_MASS_WIPE_NUMERATOR: Int = 6 // 60%
    const val NON_AUTHORITATIVE_MASS_WIPE_DENOMINATOR: Int = 10

    const val SMALL_LIBRARY_TRUNCATION_MIN_LOCAL: Int = 4
    const val SMALL_LIBRARY_TRUNCATION_MIN_STALE: Int = 3
    const val SMALL_LIBRARY_TRUNCATION_NUMERATOR: Int = 7 // 70%
    const val SMALL_LIBRARY_TRUNCATION_DENOMINATOR: Int = 10

    const val PLAYLIST_TRUNCATION_MIN_LOCAL: Int = 10
    const val PLAYLIST_TRUNCATION_MAX_RETAINED_NUMERATOR: Int = 3 // <= 30% remaining (i.e. >= 70% drop)
    const val PLAYLIST_TRUNCATION_DENOMINATOR: Int = 10

    /**
     * Decides whether a sync sweep is allowed to mark [staleCount] local records as removed/hidden.
     *
     * Rules:
     * - No-op removals (`staleCount <= 0`) are always allowed.
     * - Explicit account/channel switches (`authoritative == true`) are allowed ONLY when
     *   [sessionVerified] confirmed the remote session is alive (e.g. `YouTube.accountInfo().isSuccess`).
     * - Routine syncs (`!authoritative`) or unverified authoritative runs:
     *   1. NEVER allow removals when `remoteCount == 0` (protects even 1-item libraries).
     *   2. Block suspicious mass truncation (`localCount >= 8 && staleCount >= 5 && staleCount >= 60% of localCount`).
     *   3. Block severe truncation on small libraries (`localCount >= 4 && staleCount >= 3 && staleCount >= 70% of localCount`,
     *      e.g. 5 playlists suddenly collapsing to 1).
     *   4. Allow legitimate small removals (e.g. user unsubscribed/deleted 1–2 items on web).
     */
    fun shouldAllowStaleRemoval(
        localCount: Int,
        remoteCount: Int,
        staleCount: Int,
        authoritative: Boolean,
        sessionVerified: Boolean = true,
    ): Boolean {
        if (staleCount <= 0) return true
        if (authoritative && sessionVerified) return true
        if (remoteCount <= 0) return false
        if (
            localCount >= NON_AUTHORITATIVE_MASS_WIPE_MIN_LOCAL &&
            staleCount >= NON_AUTHORITATIVE_MASS_WIPE_MIN_STALE &&
            staleCount * NON_AUTHORITATIVE_MASS_WIPE_DENOMINATOR >= localCount * NON_AUTHORITATIVE_MASS_WIPE_NUMERATOR
        ) {
            return false
        }
        if (
            localCount >= SMALL_LIBRARY_TRUNCATION_MIN_LOCAL &&
            staleCount >= SMALL_LIBRARY_TRUNCATION_MIN_STALE &&
            staleCount * SMALL_LIBRARY_TRUNCATION_DENOMINATOR >= localCount * SMALL_LIBRARY_TRUNCATION_NUMERATOR
        ) {
            return false
        }
        return true
    }

    /**
     * Decides whether `syncPlaylist` may call `database.clearPlaylist(playlistId)` and replace all
     * entries with [remoteTrackCount] songs. Prevents continuation truncation (e.g. 200 -> 1 track)
     * from wiping a user's local playlist.
     */
    fun shouldAllowPlaylistReplacement(
        localTrackCount: Int,
        remoteTrackCount: Int,
        authoritative: Boolean,
        sessionVerified: Boolean = true,
    ): Boolean {
        if (localTrackCount <= 0) return true
        if (authoritative && sessionVerified) return true
        if (remoteTrackCount <= 0) return false
        if (
            localTrackCount >= PLAYLIST_TRUNCATION_MIN_LOCAL &&
            remoteTrackCount * PLAYLIST_TRUNCATION_DENOMINATOR <= localTrackCount * PLAYLIST_TRUNCATION_MAX_RETAINED_NUMERATOR
        ) {
            return false
        }
        return true
    }
}
