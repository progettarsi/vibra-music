/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import androidx.compose.runtime.Immutable
import app.vibra.ui.player.PlayerStyleSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Ecosystem a third-party module or addon originates from. */
enum class ModuleEcosystem {
    MOCHY_WEB,
    MOCHY_CODE,
    MOCHY_SKIN,
    BITCHORD_ADDON,
    BITCHORD_QUICKJS,
    BUILT_IN,
}

/** Capabilities an external module can declare. */
enum class ModuleCapability {
    AUDIO_SOURCE,
    LYRICS,
    METADATA,
    ANIMATED_ARTWORK,
    PLAYER_SKIN,
    UI_MODIFICATION,
    AUDIO_PROCESSOR,
}

/** Where a module was installed from. */
@Immutable
sealed interface ModuleOrigin {
    data object BuiltIn : ModuleOrigin
    data class WebUrl(val baseUrl: String) : ModuleOrigin
    data class QuickJsIndex(val indexUrl: String) : ModuleOrigin
    data class MochyCodeZip(val fileName: String, val certSha256: String) : ModuleOrigin
    data class MochySkinZip(val fileName: String) : ModuleOrigin
    data class GitHubRelease(val owner: String, val repo: String, val tag: String) : ModuleOrigin
}

/** Live health/availability state shown in Settings. */
@Immutable
sealed interface ModuleHealth {
    data class Ok(val detail: String? = null) : ModuleHealth
    data object SignInRequired : ModuleHealth
    data class Expired(val reason: String) : ModuleHealth
    data class Unreachable(val reason: String) : ModuleHealth
    data class Rejected(val reason: String) : ModuleHealth
    data object BitChordExclusiveAuth : ModuleHealth
    data object BlockedUiOnly : ModuleHealth
    data object BlockedAudioFxOnly : ModuleHealth

    val isUsable: Boolean get() = this is Ok
}

/** Descriptor for modules that declare UI/skin/surface modifications and parsed declarative player skins. */
@Immutable
data class DeclaredUiExtension(
    val hasLook: Boolean,
    val hasSkinManifest: Boolean,
    val hasSurfaceBridge: Boolean,
    val rawKeys: Set<String> = emptySet(),
    val playerSkins: List<PlayerStyleSpec> = emptyList(),
    val ignoredFeatures: Set<String> = emptySet(),
    val rejectedSurfaceCount: Int = 0,
) {
    val hasDeclarativePlayerSkin: Boolean get() = playerSkins.isNotEmpty()
    val hasIgnoredOrBlockedUi: Boolean get() = hasSurfaceBridge || ignoredFeatures.isNotEmpty() || rejectedSurfaceCount > 0
}

/** Extension seam for declarative player skins (safe native Compose projection). */
interface UiExtensionSlot {
    val isEnabled: Boolean
    fun register(moduleId: String, extension: DeclaredUiExtension, enabled: Boolean = true)
    fun unregister(moduleId: String) = Unit
    fun setModuleEnabled(moduleId: String, enabled: Boolean) = Unit
    fun reconcileModules(activeModuleIds: Set<String>) = Unit
}

@Singleton
class BlockedUiExtensionSlot @Inject constructor() : UiExtensionSlot {
    override val isEnabled: Boolean = false
    override fun register(moduleId: String, extension: DeclaredUiExtension, enabled: Boolean) = Unit
    override fun unregister(moduleId: String) = Unit
    override fun setModuleEnabled(moduleId: String, enabled: Boolean) = Unit
    override fun reconcileModules(activeModuleIds: Set<String>) = Unit
}

/** Lightweight zero-network, zero-DEX module runtime for pure declarative Mochy player skins. */
class DeclarativePlayerSkinModule(
    override val info: ExternalModuleInfo,
    val skins: List<PlayerStyleSpec>,
    val ignoredFeatures: Set<String> = emptySet(),
    override val fields: List<ModuleField> = emptyList(),
) : ExternalModule {
    override val capabilities: Set<ModuleCapability> = setOf(ModuleCapability.PLAYER_SKIN)
    override fun health(): ModuleHealth = ModuleHealth.Ok()
}

/** Preserved inert descriptor for modules that declare DSP audio processors (.eel / native). */
@Immutable
data class DeclaredAudioFx(
    val rawAudioJson: String?,
)

/** Future extension seam for DSP audio processors; blocked in v1. */
interface AudioFxSlot {
    val isEnabled: Boolean
    fun register(moduleId: String, fx: DeclaredAudioFx)
}

@Singleton
class BlockedAudioFxSlot @Inject constructor() : AudioFxSlot {
    override val isEnabled: Boolean = false
    override fun register(moduleId: String, fx: DeclaredAudioFx) = Unit
}

/** Metadata query sent to external modules for track matching, lyrics, or song facts. */
@Immutable
data class ExternalTrackQuery(
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long? = null,
    val isrc: String? = null,
    val videoId: String? = null,
)

/** A track returned by direct external catalog search. */
@Immutable
data class ExternalCatalogTrack(
    val moduleId: String,
    val moduleName: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long? = null,
    val artworkUrl: String? = null,
    val qualityLabel: String = "",
    val isHiRes: Boolean = false,
    val isDolbyAtmos: Boolean = false,
    val directStreamUrl: String? = null,
    val isrc: String? = null,
) {
    /** Canonical external-source mediaId routed to [ExternalSourceRouter.resolvePinned]. */
    fun toExternalMediaId(): String = "extsrc:$moduleId:$trackId"

    /** Builds a playable Media3 [androidx.media3.common.MediaItem] for direct external playback. */
    fun toExternalMediaItem(): androidx.media3.common.MediaItem {
        val mediaId = toExternalMediaId()
        val metadata =
            androidx.media3.common.MediaMetadata
                .Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .build()
        return androidx.media3.common.MediaItem
            .Builder()
            .setMediaId(mediaId)
            .setUri(directStreamUrl ?: "https://vibra.local/$mediaId")
            .setMediaMetadata(metadata)
            .build()
    }

    /** Builds a single-track [moe.rukamori.archivetune.playback.queues.ListQueue] for this external catalog item. */
    fun toExternalPlayQueue(): moe.rukamori.archivetune.playback.queues.ListQueue =
        moe.rukamori.archivetune.playback.queues.ListQueue(
            title = moduleName,
            items = listOf(toExternalMediaItem()),
        )
}

enum class ExternalStreamFormat {
    PROGRESSIVE,
    HLS,
    DASH,
}

sealed interface ExternalStreamDrm {
    class Widevine(
        val acquireLicense: (ByteArray) -> ByteArray,
        val initData: List<ByteArray> = emptyList(),
    ) : ExternalStreamDrm
}

/** Playable audio stream resolved by an external module. */
data class ExternalAudioStream(
    val url: String,
    val format: ExternalStreamFormat,
    val headers: Map<String, String> = emptyMap(),
    val drm: ExternalStreamDrm? = null,
    val sourceId: String,
    val sourceLabel: String,
    val qualityLabel: String,
    val codec: String? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val bitrateKbps: Int? = null,
    val isDolbyAtmos: Boolean = false,
    val allowsDownload: Boolean = true,
    val requiresLosslessOutput: Boolean = false,
    val matchedTitle: String = "",
    val matchedArtist: String = "",
    val matchedDurationMs: Long? = null,
    val confidence: Float = 0f,
)

sealed interface ExternalResolveResult {
    data class Found(val stream: ExternalAudioStream) : ExternalResolveResult
    data class NotFound(val reason: String) : ExternalResolveResult
    data class Unavailable(val reason: String) : ExternalResolveResult
    data object BitChordAuthRequired : ExternalResolveResult
}

@Immutable
data class ModuleOption(
    val id: String,
    val label: String,
    val description: String = "",
)

@Immutable
data class ModuleChoice(
    val id: String,
    val label: String,
    val options: List<ModuleOption>,
)

enum class FieldKind {
    TEXT,
    SELECT,
    TOGGLE,
    SLIDER,
}

@Immutable
data class FieldRange(
    val start: Float,
    val end: Float,
    val step: Float? = null,
)

@Immutable
data class ModuleField(
    val id: String,
    val label: String,
    val kind: FieldKind,
    val options: List<ModuleOption> = emptyList(),
    val default: String = "",
    val hint: String = "",
    val description: String = "",
    val range: FieldRange? = null,
)

@Immutable
data class ModuleDiagnosticStep(
    val name: String,
    val ok: Boolean?,
    val detail: String,
)

@Immutable
data class ModuleSignInSpec(
    val startUrl: String,
    val origins: List<String>,
    val sessionOrigins: Set<String>,
    val desktopSite: Boolean,
    val title: String,
    val subtitle: String,
)

@Immutable
data class ModuleServer(
    val url: String,
    val name: String,
    val builtIn: Boolean,
)

enum class ServerAddProblem {
    NOT_A_LINK,
    UNREACHABLE,
    NOT_A_SERVER,
    ALREADY_ADDED,
}

@Immutable
data class ModuleItem(
    val id: String,
    val name: String,
    val detail: String,
    val icon: String? = null,
    val working: Boolean? = null,
)

enum class ItemAddProblem {
    NOT_A_ZIP,
    NOT_A_LINK,
    UNREACHABLE,
    NOTHING_FOUND,
    BROKEN,
    TOO_BIG,
}

sealed interface ItemsAddResult {
    data class Added(val names: List<String>) : ItemsAddResult
    data class Problem(val problem: ItemAddProblem) : ItemsAddResult
}

@Immutable
data class ExternalTrackMetadata(
    val album: String? = null,
    val releaseDate: String? = null,
    val genres: List<String> = emptyList(),
    val writers: List<String> = emptyList(),
    val producers: List<String> = emptyList(),
    val label: String? = null,
    val about: String? = null,
    val coverUrl: String? = null,
    val isrc: String? = null,
)

/** Common metadata for every external module runtime. */
@Immutable
data class ExternalModuleInfo(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val ecosystem: ModuleEcosystem,
    val author: String? = null,
    val sourceUrl: String? = null,
    val iconUrl: String? = null,
    val bannerUrl: String? = null,
)

/** Base runtime contract implemented by all 3 module adapters. */
interface ExternalModule {
    val info: ExternalModuleInfo
    val capabilities: Set<ModuleCapability>
    val choices: List<ModuleChoice> get() = emptyList()
    val fields: List<ModuleField> get() = emptyList()

    fun onFieldsChanged(values: Map<String, String>) {}
    fun health(): ModuleHealth
    suspend fun verifyHealth(): ModuleHealth = health()
    fun close() {}
}

interface AudioSourceCapability {
    suspend fun resolve(
        track: ExternalTrackQuery,
        picks: Map<String, String>,
        isMetered: Boolean = false,
    ): ExternalResolveResult

    suspend fun resolveById(
        trackId: String,
        picks: Map<String, String>,
        directStreamUrl: String? = null,
        isMetered: Boolean = false,
        stereoOnly: Boolean = false,
    ): ExternalResolveResult
}

interface CatalogSearchCapability {
    suspend fun searchCatalog(
        query: String,
        picks: Map<String, String>,
        limit: Int = 25,
    ): List<ExternalCatalogTrack>
}

interface LyricsCapability {
    suspend fun lyrics(track: ExternalTrackQuery): String?
}

interface MetadataCapability {
    suspend fun metadata(track: ExternalTrackQuery): ExternalTrackMetadata?
}

interface SignInCapability {
    val signInSpec: ModuleSignInSpec?
    fun onSignInHeader(name: String, value: String, url: String): Boolean
    suspend fun verifyAccount(): ModuleHealth
    fun signOut()
}

interface ServerListCapability {
    val servers: List<ModuleServer>
    suspend fun addServer(link: String): ServerAddProblem?
    fun removeServer(url: String)
}

interface ItemListCapability {
    val itemsLabel: String
    val itemsAbout: String
    val items: List<ModuleItem>
    suspend fun addZip(fileName: String, bytes: ByteArray): ItemsAddResult
    suspend fun addLink(link: String): ItemsAddResult
    fun removeItem(id: String)
}

interface DiagnosticsCapability {
    suspend fun diagnose(
        track: ExternalTrackQuery,
        picks: Map<String, String>,
        report: (ModuleDiagnosticStep) -> Unit,
    ): ExternalResolveResult
}
