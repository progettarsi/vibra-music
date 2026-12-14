/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.mood

import android.content.Context
import android.os.SystemClock
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.aicontentfilter.FilterAiContentUseCase
import moe.rukamori.archivetune.aicontentfilter.LoadAiContentFilterPolicyUseCase
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.extensions.filterBlockedArtists
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.filterExplicit
import moe.rukamori.archivetune.innertube.pages.BrowseResult
import moe.rukamori.archivetune.innertube.pages.HomePage
import moe.rukamori.archivetune.innertube.pages.MoodAndGenres
import moe.rukamori.archivetune.innertube.pages.SearchSummaryPage
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.get

/**
 * Single source of truth for loading YouTube Music Mood pages via live Home mood chips
 * (`FEmusic_home` + chip `params`), with deterministic multilingual matching, clean-audio
 * filtering, account/explicit-aware TTL caching, and multi-tier fallback (`moodAndGenres` ->
 * `browse`, then `searchSummary`).
 */
@Singleton
class MoodRepository
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val loadAiContentFilterPolicy: LoadAiContentFilterPolicyUseCase,
        private val filterAiContent: FilterAiContentUseCase,
    ) {
        private data class CachedChips(
            val accountFingerprint: String,
            val chips: List<HomePage.Chip>,
            val timestampMs: Long,
        )

        private data class CachedMoodAndGenres(
            val accountFingerprint: String,
            val items: List<MoodAndGenres.Item>,
            val timestampMs: Long,
        )

        private data class CacheKey(
            val moodId: String,
            val accountFingerprint: String,
            val hideExplicit: Boolean,
        )

        private data class CachedMoodContent(
            val content: MoodContent,
            val timestampMs: Long,
        )

        private val chipsMutex = Mutex()
        private val moodAndGenresMutex = Mutex()
        private val contentCache = ConcurrentHashMap<CacheKey, CachedMoodContent>()

        @Volatile
        private var cachedHomeChips: CachedChips? = null

        @Volatile
        private var cachedMoodAndGenres: CachedMoodAndGenres? = null

        /** Called by [moe.rukamori.archivetune.viewmodels.HomeViewModel] whenever Home finishes loading chips. */
        fun updateHomeChips(chips: List<HomePage.Chip>?) {
            if (chips.isNullOrEmpty()) return
            cachedHomeChips =
                CachedChips(
                    accountFingerprint = currentAccountFingerprint(),
                    chips = chips,
                    timestampMs = SystemClock.elapsedRealtime(),
                )
        }

        fun peekCached(moodId: String): MoodContent? {
            val now = SystemClock.elapsedRealtime()
            val fingerprint = currentAccountFingerprint()
            val entry =
                contentCache.entries.firstOrNull { (key, value) ->
                    key.moodId == moodId &&
                        key.accountFingerprint == fingerprint &&
                        now - value.timestampMs <= CACHE_TTL_MS
                }
            return entry?.value?.content
        }

        suspend fun loadMood(
            descriptor: MoodDescriptor,
            forceRefresh: Boolean = false,
        ): Result<MoodContent> =
            withContext(Dispatchers.IO) {
                runCatching {
                    val accountFingerprint = currentAccountFingerprint()
                    val hideExplicit = context.dataStore.get(HideExplicitKey, false)
                    val cacheKey = CacheKey(descriptor.id, accountFingerprint, hideExplicit)
                    val now = SystemClock.elapsedRealtime()

                    if (!forceRefresh) {
                        contentCache[cacheKey]?.takeIf { now - it.timestampMs <= CACHE_TTL_MS }?.let { cached ->
                            return@runCatching cached.content
                        }
                    }

                    val blockedArtists = database.getBlockedArtistIds().toSet()
                    val aiPolicy = loadAiContentFilterPolicy()

                    // Tier 1 (Primary): Live YouTube Music Home Mood Chips (`FEmusic_home` + chip `params`)
                    val homeChips = resolveHomeChips(accountFingerprint, forceRefresh)
                    val matchedChip = MoodContentParser.matchHomeChip(descriptor, homeChips)
                    if (matchedChip?.endpoint?.params != null) {
                        val chipPage = YouTube.home(params = matchedChip.endpoint?.params).getOrNull()
                        if (chipPage != null) {
                            val filtered = applyHomeFilters(chipPage, hideExplicit, blockedArtists, aiPolicy)
                            val parsed = MoodContentParser.parseFromHomePage(filtered, matchedChip.title)
                            if (!parsed.isEmpty) {
                                pruneAndStore(cacheKey, parsed)
                                return@runCatching parsed
                            }
                        }
                    }

                    // Tier 2 (Fallback): `FEmusic_moods_and_genres` -> `YouTube.browse(browseId, params)`
                    val moodAndGenresItems = resolveMoodAndGenres(accountFingerprint, forceRefresh)
                    val matchedBrowse = MoodContentParser.matchMoodAndGenresItem(descriptor, moodAndGenresItems)
                    if (matchedBrowse != null) {
                        val browseResult =
                            YouTube
                                .browse(
                                    browseId = matchedBrowse.endpoint.browseId,
                                    params = matchedBrowse.endpoint.params,
                                ).getOrNull()
                        if (browseResult != null) {
                            val filtered = applyBrowseFilters(browseResult, hideExplicit, blockedArtists, aiPolicy)
                            val parsed = MoodContentParser.parseFromBrowseResult(filtered, matchedBrowse.title)
                            if (!parsed.isEmpty) {
                                pruneAndStore(cacheKey, parsed)
                                return@runCatching parsed
                            }
                        }
                    }

                    // Tier 3 (Final safe fallback): clean-audio search summary for the mood
                    val searchSummary = YouTube.searchSummary(descriptor.fallbackQuery).getOrThrow()
                    val filteredSummary = applySearchSummaryFilters(searchSummary, hideExplicit, blockedArtists, aiPolicy)
                    val parsed = MoodContentParser.parseFromSearchSummary(filteredSummary, descriptor.title)
                    if (parsed.isEmpty) {
                        throw IllegalStateException("Empty mood payload for ${descriptor.id}")
                    }
                    pruneAndStore(cacheKey, parsed)
                    parsed
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                }
            }

        private suspend fun resolveHomeChips(
            accountFingerprint: String,
            forceRefresh: Boolean,
        ): List<HomePage.Chip> {
            val now = SystemClock.elapsedRealtime()
            val existing = cachedHomeChips
            if (!forceRefresh &&
                existing != null &&
                existing.accountFingerprint == accountFingerprint &&
                now - existing.timestampMs <= CACHE_TTL_MS
            ) {
                return existing.chips
            }
            return chipsMutex.withLock {
                val refreshed = cachedHomeChips
                val lockNow = SystemClock.elapsedRealtime()
                if (!forceRefresh &&
                    refreshed != null &&
                    refreshed.accountFingerprint == accountFingerprint &&
                    lockNow - refreshed.timestampMs <= CACHE_TTL_MS
                ) {
                    return@withLock refreshed.chips
                }
                val fetched = YouTube.home().getOrNull()?.chips.orEmpty()
                if (fetched.isNotEmpty()) {
                    cachedHomeChips =
                        CachedChips(
                            accountFingerprint = accountFingerprint,
                            chips = fetched,
                            timestampMs = SystemClock.elapsedRealtime(),
                        )
                }
                fetched
            }
        }

        private suspend fun resolveMoodAndGenres(
            accountFingerprint: String,
            forceRefresh: Boolean,
        ): List<MoodAndGenres.Item> {
            val now = SystemClock.elapsedRealtime()
            val existing = cachedMoodAndGenres
            if (!forceRefresh &&
                existing != null &&
                existing.accountFingerprint == accountFingerprint &&
                now - existing.timestampMs <= CACHE_TTL_MS
            ) {
                return existing.items
            }
            return moodAndGenresMutex.withLock {
                val refreshed = cachedMoodAndGenres
                val lockNow = SystemClock.elapsedRealtime()
                if (!forceRefresh &&
                    refreshed != null &&
                    refreshed.accountFingerprint == accountFingerprint &&
                    lockNow - refreshed.timestampMs <= CACHE_TTL_MS
                ) {
                    return@withLock refreshed.items
                }
                val fetched =
                    YouTube
                        .moodAndGenres()
                        .getOrNull()
                        ?.flatMap { it.items }
                        .orEmpty()
                        .ifEmpty { YouTube.explore().getOrNull()?.moodAndGenres.orEmpty() }
                if (fetched.isNotEmpty()) {
                    cachedMoodAndGenres =
                        CachedMoodAndGenres(
                            accountFingerprint = accountFingerprint,
                            items = fetched,
                            timestampMs = SystemClock.elapsedRealtime(),
                        )
                }
                fetched
            }
        }

        private fun applyHomeFilters(
            page: HomePage,
            hideExplicit: Boolean,
            blockedArtists: Set<String>,
            aiPolicy: moe.rukamori.archivetune.aicontentfilter.AiContentFilterPolicy,
        ): HomePage =
            page.copy(
                sections =
                    page.sections.map { section ->
                        section.copy(
                            items =
                                filterAiContent(
                                    section.items
                                        .filterExplicit(hideExplicit)
                                        .filterBlockedArtists(blockedArtists),
                                    aiPolicy,
                                ),
                        )
                    },
            )

        private fun applyBrowseFilters(
            result: BrowseResult,
            hideExplicit: Boolean,
            blockedArtists: Set<String>,
            aiPolicy: moe.rukamori.archivetune.aicontentfilter.AiContentFilterPolicy,
        ): BrowseResult =
            result
                .filterExplicit(hideExplicit)
                .filterBlockedArtists(blockedArtists)
                .let { filtered ->
                    filtered.copy(
                        items =
                            filtered.items.map { section ->
                                section.copy(items = filterAiContent(section.items, aiPolicy))
                            },
                    )
                }

        private fun applySearchSummaryFilters(
            summary: SearchSummaryPage,
            hideExplicit: Boolean,
            blockedArtists: Set<String>,
            aiPolicy: moe.rukamori.archivetune.aicontentfilter.AiContentFilterPolicy,
        ): SearchSummaryPage =
            summary.copy(
                summaries =
                    summary.summaries.map { group ->
                        group.copy(
                            items =
                                filterAiContent(
                                    group.items
                                        .filterExplicit(hideExplicit)
                                        .filterBlockedArtists(blockedArtists),
                                    aiPolicy,
                                ),
                        )
                    },
            )

        private fun pruneAndStore(
            key: CacheKey,
            content: MoodContent,
        ) {
            val now = SystemClock.elapsedRealtime()
            // Invalidate stale account entries so switching accounts never keeps stale cache.
            contentCache.entries.removeIf { (k, v) ->
                k.accountFingerprint != key.accountFingerprint || now - v.timestampMs > CACHE_TTL_MS
            }
            contentCache[key] = CachedMoodContent(content = content, timestampMs = now)
        }

        private fun currentAccountFingerprint(): String {
            val auth = YouTube.authState
            val cookieHash = auth.cookie?.hashCode() ?: 0
            val dataSync = auth.dataSyncId.orEmpty()
            val visitor = auth.visitorData.orEmpty()
            val locale = "${YouTube.locale.hl}_${YouTube.locale.gl}"
            return "$cookieHash|$dataSync|$visitor|$locale"
        }

        private companion object {
            const val CACHE_TTL_MS = 10L * 60L * 1000L
        }
    }
