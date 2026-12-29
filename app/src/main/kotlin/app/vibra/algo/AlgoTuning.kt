/*
 * Vibra (2026) — GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.algo

/** Every number the engine can be tuned with lives here, so a change is one edit. */
internal object AlgoTuning {
    const val DAY_MS = 24 * 60 * 60 * 1_000L
    const val MINUTE_MS = 60 * 1_000L

    // How a track ended.
    const val COMPLETE_FRACTION = 0.5
    const val COMPLETE_MS = 30_000L
    const val EARLY_SKIP_MS = 10_000L
    const val EARLY_SKIP_FRACTION = 0.10
    const val LISTENED_FRACTION = 0.80
    const val UNKNOWN_DURATION_LISTENED_MS = 120_000L
    const val CAUSE_FRESH_MS = 5_000L
    const val REMOVAL_CONFIRM_MS = 6_000L
    const val REMOVAL_BULK_LIMIT = 10

    // Long-term taste (faster half-lives so shifting habits surface in weeks, not quarters).
    const val SONG_HALF_LIFE_MS = 21 * DAY_MS
    const val ARTIST_HALF_LIFE_MS = 45 * DAY_MS
    const val TAG_HALF_LIFE_MS = 30 * DAY_MS
    const val ARTIST_SHARE = 0.5
    const val TAG_SHARE = 0.3
    const val GLOBAL_WEIGHT = 0.6
    const val BUCKET_WEIGHT = 0.4
    const val KNOWN_POSITIVE = 0.9

    // What the library says before any listening (likes, saved, playlists, follows, Spotify).
    const val LIBRARY_WEIGHT = 0.35
    const val LIBRARY_LIKED = 2.0
    const val LIBRARY_SAVED = 0.8
    const val LIBRARY_PLAYLIST = 1.0
    const val LIBRARY_PLAYLIST_MORE = 0.5
    const val LIBRARY_SPOTIFY_TOP = 2.5
    const val LIBRARY_SONG_CAP = 4.0
    const val LIBRARY_FOLLOWED = 2.0
    const val LIBRARY_SAVED_ALBUM = 0.8
    const val LIBRARY_ARTIST_FROM_SONG = 0.4
    const val LIBRARY_ARTIST_FROM_SONGS_CAP = 2.0
    const val LIBRARY_ARTIST_CAP = 4.0
    const val LIBRARY_REFRESH_DELAY_MS = 3_000L

    // The last minutes.
    const val SESSION_ALPHA = 0.3f
    const val SESSION_HALF_LIFE_MS = 20 * MINUTE_MS
    const val SESSION_IDLE_MS = 30 * MINUTE_MS
    const val SESSION_VECTOR_SIZE = 48
    const val SESSION_RECENT = 40

    // Short-term momentum (last 7 days) & loop relief for intentional repeats.
    const val MOMENTUM_HALF_LIFE_MS = 3 * DAY_MS
    const val MOMENTUM_SONG_MIN_WEIGHT = 1.5
    const val MOMENTUM_SONG_SATURATION = 6.0
    const val MOMENTUM_ARTIST_MIN_WEIGHT = 2.0
    const val MOMENTUM_ARTIST_SATURATION = 8.0
    const val VOLUNTARY_PLAY_WEIGHT = 1.35
    const val VOLUNTARY_LOOP_NON_VOLUNTARY_WEIGHT = 0.75
    const val VOLUNTARY_LOOP_THRESHOLD = 1.8
    const val VOLUNTARY_LOOP_SATURATION = 4.0
    const val VOLUNTARY_LOOP_MAX_RELIEF = 0.85

    // Variety: how long a song rests after it was heard, and how much of each batch must be fresh.
    const val PLAY_LOG_MS = 7 * DAY_MS
    const val REST_HARD_MS = 20 * MINUTE_MS
    const val REST_HALF_LIFE_MS = 90 * MINUTE_MS
    const val REST_SOFT_MS = 6 * 60 * MINUTE_MS
    const val FATIGUE_HALF_LIFE_MS = DAY_MS
    const val FATIGUE_PER_PLAY = 0.35
    const val ARTIST_FATIGUE_HALF_LIFE_MS = 2 * 60 * MINUTE_MS
    const val ARTIST_FATIGUE_PER_PLAY = 0.2
    const val FRESH_MS = 7 * DAY_MS
    const val FRESH_SHARE_MAX = 0.40
    const val FRESH_SHARE_MIN = 0.10
    const val STALE_MS = 3 * DAY_MS
    const val REPEAT_PRIOR_MEAN = 0.3
    const val REPEAT_PRIOR_STRENGTH = 6.0
    const val REPEAT_FORGET = 0.98
    /** How much a listener who loves repeats softens the tiredness penalties (never the rest window). */
    const val REPEAT_RELIEF = 0.7
    const val SERVED_MEMORY_MS = DAY_MS
    const val FAMILIAR_DRAW = 3

    // Discovery share & dynamic boldness (Blocco 2).
    const val EXPLORE_PRIOR_STRENGTH = 4.0
    const val EXPLORE_MIN = 0.06
    const val EXPLORE_MAX = 0.40
    const val EXPLORE_CAP = 0.40
    /** Upper bound when session momentum or familiar-skip boredom boosts exploration. */
    const val EXPLORE_SESSION_CAP = 0.55
    /** Anti-starvation floor when not in cooldown and no discoveries were just skipped. */
    const val EXPLORE_FLOOR = 0.08
    const val EXPLORE_ACCEPT_BOOST = 0.08
    const val EXPLORE_ACCEPT_BOOST_CAP = 0.20
    const val EXPLORE_BOREDOM_BOOST = 0.06
    const val EXPLORE_BOREDOM_BOOST_CAP = 0.18
    const val EXPLORE_REPEAT_INFLUENCE = 0.10
    const val EXPLORE_FORGET = 0.98
    const val DISCOVERY_COOLDOWN_TRACKS = 4

    // Per-moment audio preferences (Blocco 3) & lyrical context (Blocco 4).
    const val AUDIO_PREF_FORGET = 0.97
    const val AUDIO_PREF_MIN_WEIGHT = 2.0
    const val SESSION_AUDIO_SHARE = 0.70
    const val LYRICS_BATCH_SIZE = 40

    // Candidate score.
    const val W_YT_RANK = 0.20
    const val W_SONG = 0.20
    const val W_ARTIST = 0.15
    const val W_TAG = 0.15
    const val W_SESSION_LIKE = 0.20
    const val W_SESSION_DISLIKE = 0.25
    const val W_ENERGY = 0.12
    const val W_BPM = 0.08
    const val W_LYRIC_CONTEXT = 0.14
    const val W_BRIDGE_DISCOVERY = 0.08
    const val W_LIKED = 0.08
    const val W_DURATION = 0.03
    const val W_FATIGUE = 0.35
    const val W_REST = 0.90
    const val W_ARTIST_FATIGUE = 0.15
    const val W_SERVED = 0.10
    const val W_SKIPPED_NOW = 0.60
    const val W_RECENT_ARTIST = 0.15
    const val W_JUST_PLAYED = 0.50
    const val ARTIST_SHARE_CAP = 0.25

    // What the engine adds to a page of YouTube's proposals.
    const val MIN_PAGE = 8
    const val EXTRA_SHARE = 0.18
    const val EXTRA_DISCOVERY_MIN_SCORE = 0.12
    const val CONFIDENT_KNOWN_SONGS = 60.0
    const val CONFIDENT_LIBRARY_SONGS = 120.0
    /** Library alone can bootstrap familiarity, but full confidence requires real listening feedback. */
    const val LIBRARY_CONFIDENCE_CAP = 0.45
    const val FAMILIAR_PRIOR = 0.5
    const val FOR_YOU_FIRST = 20
    const val FOR_YOU_PAGE = 15
    const val FOR_YOU_JITTER = 0.15

    // Looking for candidates on the network: by event, inside a budget.
    const val POOL_REQUESTS_PER_HOUR = 6
    const val POOL_REQUESTS_PER_DAY = 40
    const val POOL_LOW_WATER = 60
    const val MUSICBRAINZ_PER_DAY = 30
    const val ACOUSTICBRAINZ_PER_DAY = 20
    const val LISTENBRAINZ_PER_DAY = 12
    const val MOOD_CRAWL_EVERY_MS = 6 * 60 * MINUTE_MS
    const val MISS_RETRY_MS = 30 * DAY_MS

    // When YouTube wanders off.
    const val DRIFT_SIMILARITY = 0.15
    const val DRIFT_BAD_SCORE = -0.2
    const val DRIFT_DROP_SCORE = -0.5
    const val DRIFT_SKIP_STREAK = 2
    const val RESEED_SKIP_STREAK = 3
    const val CURATE_TIMEOUT_MS = 400L
    const val RERANK_WINDOW = 60
    const val RERANK_HEAD = 8

    // Housekeeping.
    const val SIGNAL_RETENTION_MS = 180 * DAY_MS
    const val AFFINITY_RETENTION_MS = 120 * DAY_MS
    const val AFFINITY_FLOOR = 0.02
    const val CANDIDATE_SERVED_RETENTION_MS = 14 * DAY_MS
    const val CANDIDATE_UNSERVED_RETENTION_MS = 10 * DAY_MS
    const val CANDIDATE_CAP = 600
    const val HOME_IMPRESSION_RETENTION_MS = 30 * DAY_MS
    const val HOME_IMPRESSION_COOLDOWN_MS = 10 * DAY_MS
}
