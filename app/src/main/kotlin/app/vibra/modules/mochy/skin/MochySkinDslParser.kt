/*
 * Vibra (2026) — Pure-Kotlin sandboxed parser translating Mochy manifest.json into immutable DSL IR.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy.skin

import app.vibra.modules.mochy.MochyPlayerSkinParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Pure JVM-testable parser for full Mochy player DSL manifests aligned 1:1 with Mochy-Music's
 * `SkinPlayerParser`, `SkinAnimationParser`, `SkinLyricsParser`, and `SkinExtrasParser`.
 *
 * Enforces fail-closed rejection on `{"type":"surface"}` framebuffer blocks and shared
 * [MochySkinLimits] caps on JSON size, nesting depth, visited nodes, and SVG path length.
 */
object MochySkinDslParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val HEX_6_REGEX = Regex("""^[0-9a-fA-F]{6}$""")
    private val HEX_8_REGEX = Regex("""^[0-9a-fA-F]{8}$""")
    private val SAFE_SVG_PATH_REGEX = Regex("""^[MmLlHhVvCcSsQqTtAaZz0-9.,eE+\-\s]+$""")
    private val SVG_CMD_REGEX = Regex("""[MmLlHhVvCcSsQqTtAaZz]""")
    private val SAFE_REL_PATH_REGEX = Regex("""^[a-zA-Z0-9._/\-]+$""")
    private val SAFE_PAGE_ID_REGEX = Regex("""^[a-z0-9_-]{1,40}$""")
    private val MOCHY_FULL_STYLES = setOf("mochy", "page", "full")

    private val IGNORED_GLOBAL_KEYS =
        setOf(
            "pages",
            "appBackground",
            "background",
            "bar",
            "floating",
            "glass",
            "sheet",
            "actions",
            "audio",
        )

    fun normalizeKindKey(raw: String?): String =
        raw?.trim()?.lowercase()?.replace("_", "")?.replace("-", "").orEmpty()

    /** Resolves all 58 Mochy-Music `ButtonKind` names and aliases (`SkinPlayerParser.kt:822-887`). */
    fun resolveButtonKind(raw: String?): MochyButtonKind? =
        when (normalizeKindKey(raw)) {
            "playpause", "play" -> MochyButtonKind.PlayPause
            "forceplay", "resume" -> MochyButtonKind.Play
            "pause" -> MochyButtonKind.Pause
            "previous", "prev", "skipprevious" -> MochyButtonKind.Previous
            "next", "skip", "skipnext" -> MochyButtonKind.Next
            "like", "heart", "favorite", "favourite", "star" -> MochyButtonKind.Like
            "shuffle" -> MochyButtonKind.Shuffle
            "repeat", "repeatmode", "repeatall", "repeatone" -> MochyButtonKind.Repeat
            "lyrics" -> MochyButtonKind.Lyrics
            "queue" -> MochyButtonKind.Queue
            "forward", "forward10", "seekforward" -> MochyButtonKind.Forward
            "rewind", "back10", "replay10", "seekback" -> MochyButtonKind.Rewind
            "forward30", "seekforward30" -> MochyButtonKind.Forward30
            "rewind30", "back30", "seekback30" -> MochyButtonKind.Rewind30
            "restart", "replay", "seekstart" -> MochyButtonKind.Restart
            "othermenu", "more", "playermenu" -> MochyButtonKind.OtherMenu
            "artist" -> MochyButtonKind.Artist
            "album" -> MochyButtonKind.Album
            "menu", "chevron", "bubblemenu" -> MochyButtonKind.Menu
            "customise", "customize" -> MochyButtonKind.Customise
            "close", "collapse", "dismiss" -> MochyButtonKind.Close
            "editor", "edit" -> MochyButtonKind.Editor
            "equalizer", "eq" -> MochyButtonKind.Equalizer
            "audiolab" -> MochyButtonKind.AudioLab
            "floatinglyrics", "floating", "pill" -> MochyButtonKind.FloatingLyrics
            "library", "addtolibrary" -> MochyButtonKind.Library
            "download", "offline" -> MochyButtonKind.Download
            "pin", "speeddial", "pintospeeddial" -> MochyButtonKind.Pin
            "radio", "startradio", "mix", "songmix", "startmix" -> MochyButtonKind.Radio
            "share" -> MochyButtonKind.Share
            "sleeptimer", "sleep", "timer" -> MochyButtonKind.SleepTimer
            "output", "device", "audiooutput", "sound" -> MochyButtonKind.Output
            "speed", "playbackspeed", "tempo" -> MochyButtonKind.Speed
            "songdetails", "details", "about", "songinfo", "info" -> MochyButtonKind.SongDetails
            "streaminfo", "stream", "codec" -> MochyButtonKind.StreamInfo
            "addtoplaylist", "addplaylist", "playlist" -> MochyButtonKind.AddToPlaylist
            "createplaylist", "newplaylist" -> MochyButtonKind.CreatePlaylist
            "lyricsprovider", "lyricssource" -> MochyButtonKind.LyricsProvider
            "lyricsoffset" -> MochyButtonKind.LyricsOffset
            "lyricstranslation", "translate", "translation" -> MochyButtonKind.LyricsTranslation
            "lyricseditor", "editlyrics" -> MochyButtonKind.LyricsEditor
            "songedit", "editsong" -> MochyButtonKind.SongEdit
            "videoquality" -> MochyButtonKind.VideoQuality
            "canvasquality" -> MochyButtonKind.CanvasQuality
            "videopicker", "pickvideo" -> MochyButtonKind.VideoPicker
            "devices", "deviceintegration", "connect", "cast", "airplay" -> MochyButtonKind.Devices
            "editplayer", "studio", "playerstudio" -> MochyButtonKind.EditPlayer
            "volumeup", "volup" -> MochyButtonKind.VolumeUp
            "volumedown", "voldown" -> MochyButtonKind.VolumeDown
            "mute", "togglemute" -> MochyButtonKind.Mute
            "openplayer", "expandplayer", "nowplaying" -> MochyButtonKind.OpenPlayer
            "rotate", "turn" -> MochyButtonKind.Rotate
            "fullvideo", "video" -> MochyButtonKind.FullVideo
            "settings" -> MochyButtonKind.Settings
            "search" -> MochyButtonKind.Search
            "home" -> MochyButtonKind.Home
            "back", "navigateup" -> MochyButtonKind.Back
            "unlock", "dismisslock", "exitlock", "lockclose" -> MochyButtonKind.Unlock
            else -> null
        }

    /** Resolves all 24 Mochy-Music `SheetKind` names and aliases (`SkinExtrasParser.kt:18-45`). */
    fun resolveSheetKind(raw: String?): MochySheetKind? =
        when (normalizeKindKey(raw)) {
            "playermenu", "actionmenu", "more", "actions", "othermenu" -> MochySheetKind.PlayerMenu
            "sleeptimer", "sleep", "timer" -> MochySheetKind.SleepTimer
            "output", "device", "deviceoutput", "audiooutput", "sound" -> MochySheetKind.Output
            "speed", "playbackspeed", "tempo", "pitch" -> MochySheetKind.Speed
            "songdetails", "details", "about", "aboutsong", "info", "songinfo" -> MochySheetKind.SongDetails
            "streaminfo", "stream", "codec", "qualityinfo" -> MochySheetKind.StreamInfo
            "share", "sharesong" -> MochySheetKind.Share
            "addtoplaylist", "addplaylist", "playlistadd", "playlist" -> MochySheetKind.AddToPlaylist
            "lyricsprovider", "lyricssource", "lyricsproviders" -> MochySheetKind.LyricsProvider
            "lyricsoffset", "offset", "lyricssync" -> MochySheetKind.LyricsOffset
            "lyricstranslation", "translate", "translation" -> MochySheetKind.LyricsTranslation
            "lyricseditor", "editlyrics" -> MochySheetKind.LyricsEditor
            "customise", "customize", "skincustomise" -> MochySheetKind.Customise
            "createplaylist", "newplaylist" -> MochySheetKind.CreatePlaylist
            "songmenu" -> MochySheetKind.SongMenu
            "playlistmenu" -> MochySheetKind.PlaylistMenu
            "artistmenu" -> MochySheetKind.ArtistMenu
            "songedit", "editsong" -> MochySheetKind.SongEdit
            "videoquality" -> MochySheetKind.VideoQuality
            "canvasquality" -> MochySheetKind.CanvasQuality
            "videopicker", "pickvideo", "choosevideo" -> MochySheetKind.VideoPicker
            "devices", "deviceintegration", "cast", "connect" -> MochySheetKind.Devices
            "editplayer", "playerstudio", "studio", "styleselector" -> MochySheetKind.EditPlayer
            "modulepage" -> MochySheetKind.ModulePage
            else -> {
                val trimmed = raw?.trim()?.lowercase().orEmpty()
                if (trimmed.startsWith("page:") && SAFE_PAGE_ID_REGEX.matches(trimmed.removePrefix("page:"))) {
                    MochySheetKind.ModulePage
                } else {
                    null
                }
            }
        }

    fun parseJson(
        moduleId: String,
        manifestJson: String,
        bundleDirPath: String? = null,
    ): MochySkinDocument? {
        val rawBytes = manifestJson.toByteArray(Charsets.UTF_8).size
        if (rawBytes > MochySkinLimits.MAX_MANIFEST_BYTES) return null
        val root = runCatching { json.parseToJsonElement(manifestJson) as? JsonObject }.getOrNull() ?: return null
        return parse(
            moduleId = moduleId,
            root = root,
            bundleDirPath = bundleDirPath,
            rawByteSize = rawBytes,
        )
    }

    fun parse(
        moduleId: String,
        root: JsonObject,
        bundleDirPath: String? = null,
        rawByteSize: Int? = null,
    ): MochySkinDocument? {
        if (rawByteSize != null && rawByteSize > MochySkinLimits.MAX_MANIFEST_BYTES) return null

        val safeModId = MochyPlayerSkinParser.sanitizeId(moduleId).ifEmpty { "mochy-skin" }
        val modName =
            MochyPlayerSkinParser
                .sanitizeText(root.str("name").orEmpty().ifBlank { safeModId }, 40)
                .ifEmpty { safeModId }
        val version = MochyPlayerSkinParser.sanitizeText(root.str("version").orEmpty().ifBlank { "1.0" }, 24).ifEmpty { "1.0" }
        val author = root.str("author")?.let { MochyPlayerSkinParser.sanitizeText(it, 40) }?.takeIf { it.isNotEmpty() }

        val ignored = linkedSetOf<String>()
        for (key in IGNORED_GLOBAL_KEYS) {
            if (isNonEmpty(root[key])) ignored += key
        }

        val fontObj = root["font"] as? JsonObject
        val fontRegularPath = sanitizeRelativeAssetPath(fontObj?.str("regular") ?: fontObj?.str("normal") ?: fontObj?.str("file"))
        val fontBoldPath = sanitizeRelativeAssetPath(fontObj?.str("bold") ?: fontObj?.str("semibold"))

        val settings = parseSettings(root["settings"] as? JsonArray)
        val rootRawStyles = parseRawStyles(root["styles"] as? JsonObject)
        val rootKeyframes = parseKeyframes(root["keyframes"] as? JsonObject)
        val totalBudget = NodeBudget(MochySkinLimits.MAX_TOTAL_NODES)
        val players = mutableListOf<MochySkinPlayer>()
        val seenSkinIds = hashSetOf<String>()
        var rejectedSurface = 0

        fun addUnique(player: MochySkinPlayer) {
            if (players.size >= MochySkinLimits.MAX_SKINS_PER_MODULE) return
            var candidate = player
            if (candidate.skinId in seenSkinIds) {
                var suffix = 2
                while ("${player.skinId}-$suffix" in seenSkinIds && suffix <= MochySkinLimits.MAX_SKINS_PER_MODULE + 2) {
                    suffix++
                }
                candidate = player.copy(skinId = "${player.skinId}-$suffix")
            }
            if (seenSkinIds.add(candidate.skinId)) {
                players += candidate
            }
        }

        fun mergeVariantRawJson(
            base: JsonObject,
            variant: JsonObject,
        ): JsonObject {
            val merged = LinkedHashMap<String, JsonElement>()
            for ((k, v) in base) {
                if (k != "variants" && k != "substyles" && k != "id" && k != "name") {
                    merged[k] = v
                }
            }
            for ((k, v) in variant) {
                if (k != "variants" && k != "substyles") {
                    merged[k] = v
                }
            }
            for (mergeKey in listOf("styles", "keyframes", "values")) {
                val baseObj = base[mergeKey] as? JsonObject
                val ownObj = variant[mergeKey] as? JsonObject
                if (baseObj != null && ownObj != null) {
                    merged[mergeKey] = JsonObject(baseObj + ownObj)
                }
            }
            return JsonObject(merged)
        }

        fun parseVariantsFor(
            parentObj: JsonObject,
            parentName: String,
        ) {
            val variantsArray = (parentObj["variants"] as? JsonArray) ?: (parentObj["substyles"] as? JsonArray) ?: return
            for ((vIdx, elem) in variantsArray.withIndex()) {
                if (players.size >= MochySkinLimits.MAX_SKINS_PER_MODULE || totalBudget.exhausted) break
                val vObj = elem as? JsonObject ?: continue
                // 1:1 Mochy-Music raw JSON merge so overridden `styles`/`keyframes` re-cascade into inherited `blocks`,
                // while preserving the variant's own `id` and `name` for skinId parity with MochyPlayerSkinParser.
                val mergedVariantObj = mergeVariantRawJson(parentObj, vObj)
                when (
                    val vRes =
                        parsePlayer(
                            safeModId = safeModId,
                            fallbackName = "$parentName ${vIdx + 2}",
                            fallbackSkinKey = "variant_${vIdx + 1}",
                            playerObj = mergedVariantObj,
                            baseInherited = null,
                            baseRawStyles = rootRawStyles,
                            rootKeyframes = rootKeyframes,
                            ignored = ignored,
                            totalBudget = totalBudget,
                        )
                ) {
                    is PlayerResult.Ok -> addUnique(vRes.player)
                    PlayerResult.RejectedSurface -> {
                        rejectedSurface++
                        ignored += "surface"
                    }
                    PlayerResult.Empty -> Unit
                }
            }
        }

        // 1. Single `player: { ... }` + `player.variants: [...]` first (1:1 SkinPlayerParser.kt:19).
        val singlePlayer = root["player"] as? JsonObject
        if (singlePlayer != null && players.size < MochySkinLimits.MAX_SKINS_PER_MODULE && !totalBudget.exhausted) {
            val baseResult =
                parsePlayer(
                    safeModId = safeModId,
                    fallbackName = modName,
                    fallbackSkinKey = "default",
                    playerObj = singlePlayer,
                    baseInherited = null,
                    baseRawStyles = rootRawStyles,
                    rootKeyframes = rootKeyframes,
                    ignored = ignored,
                    totalBudget = totalBudget,
                )
            var baseRejectedSurface = false
            val baseInherited: MochySkinPlayer? =
                when (baseResult) {
                    is PlayerResult.Ok -> {
                        addUnique(baseResult.player)
                        baseResult.player
                    }
                    PlayerResult.RejectedSurface -> {
                        baseRejectedSurface = true
                        rejectedSurface++
                        ignored += "surface"
                        null
                    }
                    PlayerResult.Empty -> null
                }

            if (!baseRejectedSurface) {
                parseVariantsFor(
                    parentObj = singlePlayer,
                    parentName = baseInherited?.name ?: modName,
                )
            }
        }

        // 2. Multi-player array (`players: [...]`) + nested `players[i].variants: [...]`.
        val playersArray = root["players"] as? JsonArray
        if (playersArray != null) {
            for ((idx, elem) in playersArray.withIndex()) {
                if (players.size >= MochySkinLimits.MAX_SKINS_PER_MODULE || totalBudget.exhausted) break
                val pObj = elem as? JsonObject ?: continue
                val fallbackName = if (playersArray.size == 1) modName else "$modName ${idx + 1}"
                var parentRejectedSurface = false
                val parentInherited: MochySkinPlayer? =
                    when (
                        val res =
                            parsePlayer(
                                safeModId = safeModId,
                                fallbackName = fallbackName,
                                fallbackSkinKey = "player_${idx + 1}",
                                playerObj = pObj,
                                baseInherited = null,
                                baseRawStyles = rootRawStyles,
                                rootKeyframes = rootKeyframes,
                                ignored = ignored,
                                totalBudget = totalBudget,
                            )
                    ) {
                        is PlayerResult.Ok -> {
                            addUnique(res.player)
                            res.player
                        }
                        PlayerResult.RejectedSurface -> {
                            parentRejectedSurface = true
                            rejectedSurface++
                            ignored += "surface"
                            null
                        }
                        PlayerResult.Empty -> null
                    }
                if (!parentRejectedSurface) {
                    parseVariantsFor(
                        parentObj = pObj,
                        parentName = parentInherited?.name ?: fallbackName,
                    )
                }
            }
        }

        // 3. Module-defined custom sheets (`sheets: { "sound": { ... } }`, opened via `openSheet`).
        val customSheets = linkedMapOf<String, MochyCustomSheet>()
        val sheetsObj = root["sheets"] as? JsonObject
        if (sheetsObj != null && !totalBudget.exhausted) {
            for ((rawId, elem) in sheetsObj) {
                if (customSheets.size >= MochySkinLimits.MAX_SHEETS || totalBudget.exhausted) break
                val id = rawId.trim().lowercase()
                if (!SAFE_PAGE_ID_REGEX.matches(id)) continue
                val sObj = elem as? JsonObject ?: continue
                val sheetBudget = NodeBudget(MochySkinLimits.MAX_NODES_PER_PLAYER)
                val sheetFlags = TreeFlags()
                val sheetSubPage =
                    parseSubPage(
                        pageObj = sObj,
                        fallbackDesignWidth = null,
                        fallbackBackground = MochyBackground(),
                        fallbackScale = 1f,
                        fallbackScaleSettingKey = null,
                        parentRawStyles = rootRawStyles,
                        parentKeyframes = rootKeyframes,
                        defaultPadding = 20f,
                        flags = sheetFlags,
                        playerBudget = sheetBudget,
                        totalBudget = totalBudget,
                    )
                if (sheetFlags.hasSurface) {
                    rejectedSurface++
                    ignored += "surface"
                    continue
                }
                if (sheetSubPage != null) {
                    val look = (sObj.str("look") ?: sObj.str("style"))?.trim()?.lowercase()
                    customSheets[id] =
                        MochyCustomSheet(
                            id = id,
                            ownLook = look == "own",
                            heightFraction = sObj.flt("height")?.coerceIn(0.2f, 1f),
                            corner = (sObj.flt("corner") ?: 28f).coerceIn(0f, 60f),
                            dim = (sObj.flt("veil") ?: 0.45f).coerceIn(0f, 0.9f),
                            handle = sObj.bool("handle") ?: true,
                            layout = sheetSubPage,
                        )
                }
            }
        }

        return MochySkinDocument(
            moduleId = safeModId,
            name = modName,
            version = version,
            author = author,
            bundleDirPath = bundleDirPath,
            fontRegularPath = fontRegularPath,
            fontBoldPath = fontBoldPath,
            settings = settings,
            players = players,
            ignoredFeatures = ignored,
            rejectedSurfaceCount = rejectedSurface,
            sheets = customSheets,
        )
    }

    private sealed interface PlayerResult {
        data class Ok(val player: MochySkinPlayer) : PlayerResult
        data object RejectedSurface : PlayerResult
        data object Empty : PlayerResult
    }

    private class NodeBudget(private var remaining: Int) {
        val exhausted: Boolean get() = remaining <= 0
        fun take(): Boolean {
            if (remaining <= 0) return false
            remaining--
            return true
        }
    }

    private class TreeFlags {
        var hasSurface = false
        var truncated = false
        var usesLyricsTokens = false
        var usesVolumeOrDevice = false
        var usesUpcomingCovers = false
    }

    private fun parsePlayer(
        safeModId: String,
        fallbackName: String,
        fallbackSkinKey: String,
        playerObj: JsonObject,
        baseInherited: MochySkinPlayer?,
        baseRawStyles: Map<String, JsonObject>,
        rootKeyframes: Map<String, MochyKeyframeSpec>,
        ignored: MutableSet<String>,
        totalBudget: NodeBudget,
    ): PlayerResult {
        if (!totalBudget.take()) return PlayerResult.Empty

        val blocksArr = playerObj["blocks"] as? JsonArray
        val hasOwnBlocks = blocksArr != null && blocksArr.isNotEmpty()
        if (!hasOwnBlocks && baseInherited == null) return PlayerResult.Empty

        val inheritedStyles = baseInherited?.styles.orEmpty()
        val localStyles = parseStyles(playerObj["styles"] as? JsonObject)
        val mergedStyles = if (localStyles.isEmpty()) inheritedStyles else inheritedStyles + localStyles

        val localRawStyles = parseRawStyles(playerObj["styles"] as? JsonObject)
        val mergedRawStyles = mergeRawStyles(baseRawStyles, localRawStyles)

        val inheritedKeyframes =
            if (baseInherited != null) {
                baseInherited.keyframes
            } else {
                rootKeyframes
            }
        val localKeyframes = parseKeyframes(playerObj["keyframes"] as? JsonObject)
        val mergedKeyframes = if (localKeyframes.isEmpty()) inheritedKeyframes else inheritedKeyframes + localKeyframes

        // Nullable designWidth matching SkinSize.kt:13-35 (null => fit = 1f).
        val effectiveDesignWidth: Float? =
            (playerObj.flt("designWidth") ?: playerObj.flt("fit"))?.coerceIn(200f, 1600f)
                ?: baseInherited?.designWidth
        val (effectiveScale, effectiveScaleSettingKey) =
            parseScaleField(
                rawElem = playerObj["scale"],
                fallbackScale = baseInherited?.scale ?: 1f,
                fallbackSettingKey = baseInherited?.scaleSettingKey,
            )
        val background =
            parseBackgroundElement(playerObj["background"])
                ?: baseInherited?.background
                ?: MochyBackground()

        val playerBudget = NodeBudget(MochySkinLimits.MAX_NODES_PER_PLAYER)
        val flags = TreeFlags()
        val parsedHeader =
            when (val hdr = playerObj["header"]) {
                is JsonObject -> listOfNotNull(parseSingleBlock(hdr, 0, mergedRawStyles, mergedKeyframes, flags, playerBudget, totalBudget))
                is JsonArray -> parseBlocks(hdr, 0, mergedRawStyles, mergedKeyframes, flags, playerBudget, totalBudget)
                else -> baseInherited?.headerBlocks.orEmpty()
            }
        val parsedBlocks =
            if (hasOwnBlocks) {
                parseBlocks(blocksArr, 0, mergedRawStyles, mergedKeyframes, flags, playerBudget, totalBudget)
            } else {
                baseInherited?.blocks.orEmpty()
            }

        if (flags.hasSurface) return PlayerResult.RejectedSurface
        if (flags.truncated) {
            ignored += "truncated"
            return PlayerResult.Empty
        }

        val parsedLyricsPage =
            parseSubPage(
                pageObj = playerObj["lyricsPage"] as? JsonObject,
                fallbackDesignWidth = effectiveDesignWidth,
                fallbackBackground = background,
                fallbackScale = effectiveScale,
                fallbackScaleSettingKey = effectiveScaleSettingKey,
                parentRawStyles = mergedRawStyles,
                parentKeyframes = mergedKeyframes,
                defaultPadding = 24f,
                flags = flags,
                playerBudget = playerBudget,
                totalBudget = totalBudget,
            )
        if (flags.hasSurface) return PlayerResult.RejectedSurface
        if (flags.truncated) {
            ignored += "truncated"
            return PlayerResult.Empty
        }

        val parsedQueuePage =
            parseSubPage(
                pageObj = playerObj["queuePage"] as? JsonObject,
                fallbackDesignWidth = effectiveDesignWidth,
                fallbackBackground = background,
                fallbackScale = effectiveScale,
                fallbackScaleSettingKey = effectiveScaleSettingKey,
                parentRawStyles = mergedRawStyles,
                parentKeyframes = mergedKeyframes,
                defaultPadding = 24f,
                flags = flags,
                playerBudget = playerBudget,
                totalBudget = totalBudget,
            )
        if (flags.hasSurface) return PlayerResult.RejectedSurface
        if (flags.truncated) {
            ignored += "truncated"
            return PlayerResult.Empty
        }
        if (parsedBlocks.isEmpty()) return PlayerResult.Empty

        val resolvedLyricsPage = parsedLyricsPage ?: baseInherited?.lyricsPage
        val resolvedQueuePage = parsedQueuePage ?: baseInherited?.queuePage
        if (resolvedLyricsPage != null) flags.usesLyricsTokens = true
        val inheritsAnySubPage =
            (parsedLyricsPage == null && baseInherited?.lyricsPage != null) ||
                (parsedQueuePage == null && baseInherited?.queuePage != null)

        val rawName = playerObj.str("name")?.takeIf { it.isNotBlank() } ?: fallbackName
        val displayName = MochyPlayerSkinParser.sanitizeText(rawName, 40).ifEmpty { fallbackName }
        val rawId = playerObj.str("id")?.takeIf { it.isNotBlank() } ?: rawName
        val safeSkinKey = MochyPlayerSkinParser.sanitizeId(rawId).ifEmpty { fallbackSkinKey }
        val fullSkinId = "${app.vibra.ui.player.PlayerStyleSpec.MOCHY_PREFIX}$safeModId:$safeSkinKey"

        val customise =
            playerObj["customise"]?.let(::parseCustomiseElement)
                ?: baseInherited?.customise

        val menuStyle =
            ((playerObj["menuStyle"] ?: playerObj["menuLook"] ?: playerObj["bubbleMenu"]) as? JsonObject)?.let(::parseMenuStyle)
                ?: baseInherited?.menuStyle

        val menu =
            (playerObj["menu"] as? JsonArray)?.let(::parseMenu)
                ?: baseInherited?.menu.orEmpty()

        val menuButtonSpec =
            playerObj["menuButton"]?.let(::parseMenuButtonSpec)
                ?: baseInherited?.menuButtonSpec
                ?: MochyMenuButtonSpec()
        val menuButtonLegacy =
            if (menuButtonSpec.side == "hidden") "hidden" else menuButtonSpec.side

        val localOverrides = parseSettingOverrides(playerObj["values"] as? JsonObject)
        val mergedOverrides =
            if (localOverrides.isEmpty()) {
                baseInherited?.defaultSettingOverrides.orEmpty()
            } else {
                baseInherited?.defaultSettingOverrides.orEmpty() + localOverrides
            }

        return PlayerResult.Ok(
            MochySkinPlayer(
                skinId = fullSkinId,
                id = safeSkinKey,
                name = displayName,
                designWidth = effectiveDesignWidth,
                padding = (playerObj.flt("padding") ?: baseInherited?.padding ?: 24f).coerceIn(0f, 64f),
                align = playerObj.str("align") ?: baseInherited?.align ?: "center",
                scrollable = playerObj.bool("scroll") ?: baseInherited?.scrollable ?: false,
                handle = playerObj.bool("handle") ?: baseInherited?.handle ?: true,
                menuButton = menuButtonLegacy,
                menuButtonSpec = menuButtonSpec,
                dim = (playerObj.flt("dim") ?: baseInherited?.dim ?: 0f).coerceIn(0f, 0.9f),
                background = background,
                styles = mergedStyles,
                keyframes = mergedKeyframes,
                customise = customise,
                menuStyle = menuStyle,
                menu = menu,
                headerBlocks = parsedHeader,
                blocks = parsedBlocks,
                lyricsPage = resolvedLyricsPage,
                queuePage = resolvedQueuePage,
                usesLyricsTokens = flags.usesLyricsTokens || (!hasOwnBlocks && baseInherited?.usesLyricsTokens == true),
                usesVolumeOrDevice = flags.usesVolumeOrDevice || ((!hasOwnBlocks || inheritsAnySubPage) && baseInherited?.usesVolumeOrDevice == true),
                usesUpcomingCovers = flags.usesUpcomingCovers || ((!hasOwnBlocks || inheritsAnySubPage) && baseInherited?.usesUpcomingCovers == true),
                gap = (playerObj.flt("gap") ?: baseInherited?.gap ?: 0f).coerceIn(0f, 120f),
                scale = effectiveScale,
                scaleSettingKey = effectiveScaleSettingKey,
                defaultSettingOverrides = mergedOverrides,
            ),
        )
    }

    private fun parseSubPage(
        pageObj: JsonObject?,
        fallbackDesignWidth: Float?,
        fallbackBackground: MochyBackground,
        fallbackScale: Float,
        fallbackScaleSettingKey: String?,
        parentRawStyles: Map<String, JsonObject>,
        parentKeyframes: Map<String, MochyKeyframeSpec>,
        defaultPadding: Float,
        flags: TreeFlags,
        playerBudget: NodeBudget,
        totalBudget: NodeBudget,
    ): MochySubPage? {
        if (pageObj == null) return null
        if (!playerBudget.take() || !totalBudget.take()) {
            flags.truncated = true
            return null
        }

        // Merge styles and keyframes by key from parent player (matches SkinPlayerParser.kt:132-138).
        val mergedRawStyles = mergeRawStyles(parentRawStyles, parseRawStyles(pageObj["styles"] as? JsonObject))
        val localKeyframes = parseKeyframes(pageObj["keyframes"] as? JsonObject)
        val mergedKeyframes = if (localKeyframes.isEmpty()) parentKeyframes else parentKeyframes + localKeyframes

        // Fail-closed scan in case a manifest attempts to hide a `surface` block under `header`.
        val parsedHeaderBlocks =
            when (val hdr = pageObj["header"]) {
                is JsonObject -> listOfNotNull(parseSingleBlock(hdr, 0, mergedRawStyles, mergedKeyframes, flags, playerBudget, totalBudget))
                is JsonArray -> parseBlocks(hdr, 0, mergedRawStyles, mergedKeyframes, flags, playerBudget, totalBudget)
                else -> emptyList()
            }
        if (flags.hasSurface || flags.truncated) return null

        val blocksArr = pageObj["blocks"] as? JsonArray ?: return null
        if (blocksArr.isEmpty()) return null

        val parsedBlocks = parseBlocks(blocksArr, 0, mergedRawStyles, mergedKeyframes, flags, playerBudget, totalBudget)
        if (flags.hasSurface || flags.truncated || parsedBlocks.isEmpty()) return null

        val (subScale, subScaleKey) =
            parseScaleField(
                rawElem = pageObj["scale"],
                fallbackScale = fallbackScale,
                fallbackSettingKey = fallbackScaleSettingKey,
            )

        return MochySubPage(
            designWidth = (pageObj.flt("designWidth") ?: pageObj.flt("fit"))?.coerceIn(200f, 1600f) ?: fallbackDesignWidth,
            padding = (pageObj.flt("padding") ?: defaultPadding).coerceIn(0f, 64f),
            align = pageObj.str("align")?.trim()?.lowercase() ?: "center",
            dim = (pageObj.flt("dim") ?: 0f).coerceIn(0f, 0.9f),
            showHeader = pageObj.bool("header") ?: true,
            background = parseBackgroundElement(pageObj["background"]) ?: fallbackBackground,
            blocks = parsedBlocks,
            gap = (pageObj.flt("gap") ?: 0f).coerceIn(0f, 120f),
            scale = subScale,
            scaleSettingKey = subScaleKey,
            headerBlocks = parsedHeaderBlocks,
            scrollable = pageObj.bool("scroll") ?: false,
            keyframes = mergedKeyframes,
        )
    }

    private fun parseBlocks(
        arr: JsonArray,
        depth: Int,
        rawStyles: Map<String, JsonObject>,
        keyframes: Map<String, MochyKeyframeSpec>,
        flags: TreeFlags,
        playerBudget: NodeBudget,
        totalBudget: NodeBudget,
    ): List<MochyBlock> {
        if (depth > MochySkinLimits.MAX_BLOCK_DEPTH) {
            flags.truncated = true
            return emptyList()
        }
        val out = ArrayList<MochyBlock>(arr.size)
        for (elem in arr) {
            if (!playerBudget.take() || !totalBudget.take()) {
                flags.truncated = true
                return emptyList()
            }
            val obj = elem as? JsonObject ?: continue
            val block = parseSingleBlock(obj, depth, rawStyles, keyframes, flags, playerBudget, totalBudget)
            if (flags.hasSurface || flags.truncated) return emptyList()
            if (block != null) out += block
        }
        return out
    }

    private fun cascadeStyles(
        rawObj: JsonObject,
        rawStyles: Map<String, JsonObject>,
    ): JsonObject {
        if (rawStyles.isEmpty()) return rawObj
        val typeKey = rawObj.str("type")?.trim()?.lowercase().orEmpty()
        val classList =
            rawObj
                .str("class")
                ?.split(' ', ',')
                ?.mapNotNull { token ->
                    val cleaned = token.trim().removePrefix(".").lowercase()
                    cleaned.takeIf { it.isNotEmpty() }?.let { ".$it" }
                }
                ?.take(MochySkinLimits.MAX_CLASSES_PER_BLOCK)
                .orEmpty()
        val matchingRules =
            buildList(1 + classList.size) {
                if (typeKey.isNotEmpty()) rawStyles[typeKey]?.let(::add)
                for (cls in classList) rawStyles[cls]?.let(::add)
            }
        if (matchingRules.isEmpty()) return rawObj
        val merged = LinkedHashMap<String, JsonElement>()
        for (rule in matchingRules) {
            for ((k, v) in rule) {
                if (k != "type" && k != "blocks") merged[k] = v
            }
        }
        for ((k, v) in rawObj) {
            merged[k] = v
        }
        return JsonObject(merged)
    }

    private fun parseSingleBlock(
        rawObj: JsonObject,
        depth: Int,
        rawStyles: Map<String, JsonObject>,
        keyframes: Map<String, MochyKeyframeSpec>,
        flags: TreeFlags,
        playerBudget: NodeBudget,
        totalBudget: NodeBudget,
    ): MochyBlock? {
        val rawType = rawObj.str("type")?.trim()?.lowercase().orEmpty()
        if (rawType == "surface") {
            flags.hasSurface = true
            return null
        }

        val obj = cascadeStyles(rawObj, rawStyles)
        val type = rawType
        val ownsBlur =
            type == "blur" ||
                type == "cover" ||
                type == "artwork" ||
                type == "image" ||
                (type == "lyrics" && obj.str("style")?.trim()?.lowercase() in setOf("flow", "flowing", "terminal"))
        val common = parseCommon(obj, keyframes, ownsBlur, flags)

        fun children(): List<MochyBlock> {
            val nested = rawObj["blocks"] as? JsonArray ?: return emptyList()
            return parseBlocks(nested, depth + 1, rawStyles, keyframes, flags, playerBudget, totalBudget)
        }

        return when (type) {
            "stack" -> MochyBlock.StackBlock(common = common, blocks = children())
            "column" ->
                MochyBlock.ColumnBlock(
                    common = common,
                    gap = (obj.flt("gap") ?: 12f).coerceIn(0f, 80f),
                    blocks = children(),
                    padding = 0f,
                )
            "row" ->
                MochyBlock.RowBlock(
                    common = common,
                    gap = (obj.flt("gap") ?: 12f).coerceIn(0f, 80f),
                    blocks = children(),
                    padding = 0f,
                )
            "box", "group", "panel", "card" -> {
                val rawGradientStrings =
                    (obj["colors"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        ?.take(6)
                        .orEmpty()
                val gradientColors = rawGradientStrings.mapNotNull(::parseColorArgb)
                val gradientTokens = rawGradientStrings.map { parseColorToken(it) ?: it }
                val rawFill = obj.str("fill") ?: obj.str("color")
                val rawStrokeColor = obj.str("strokeColor")
                val strokeColorArgb = parseColorArgb(rawStrokeColor)
                // 1:1 SkinPlayerParser.kt:550 — never infer a stroke unless explicitly specified.
                val effectiveStroke = (obj.flt("stroke") ?: 0f).coerceIn(0f, 20f)
                // Numeric-only height matching SkinPlayerParser.kt:552 ("100%" -> null, never fillMaxHeight).
                val boxHeight = obj.flt("height")?.coerceIn(8f, 800f)
                MochyBlock.BoxBlock(
                    common = common.copy(height = boxHeight, fillHeight = false),
                    direction = (obj.str("direction") ?: obj.str("layout"))?.trim()?.lowercase() ?: "column",
                    padding = (obj.flt("padding") ?: 16f).coerceIn(0f, 80f),
                    gap = (obj.flt("gap") ?: 8f).coerceIn(0f, 80f),
                    corner = (obj.flt("corner") ?: 22f).coerceIn(0f, 300f),
                    fillArgb = parseColorArgb(rawFill),
                    gradientDirection = obj.str("gradient")?.trim()?.lowercase(),
                    gradientColorsArgb = gradientColors,
                    gradientColorTokens = gradientTokens,
                    stroke = effectiveStroke,
                    strokeColorArgb = strokeColorArgb ?: if (effectiveStroke > 0f) 0x2EFFFFFFL else null,
                    strokeColorToken = parseColorToken(rawStrokeColor),
                    blocks = children(),
                    fillToken = parseColorToken(rawFill),
                    glass = parseGlass(obj["glass"]),
                    shadow = obj.bool("shadow") ?: false,
                )
            }
            "scroll", "scroller" ->
                MochyBlock.ScrollBlock(
                    common = common.copy(height = obj.flt("height")?.coerceIn(40f, 1200f), fillHeight = false),
                    direction = obj.str("direction")?.trim()?.lowercase() ?: "column",
                    gap = (obj.flt("gap") ?: 12f).coerceIn(0f, 80f),
                    blocks = children(),
                )
            "space" ->
                MochyBlock.SpaceBlock(
                    common = common,
                    size = (obj.flt("size") ?: obj.flt("height") ?: obj.flt("width") ?: 16f).coerceIn(0f, 600f),
                )
            "cover", "artwork" -> {
                val mediaList = parseMediaList(obj["media"])
                MochyBlock.CoverBlock(
                    common = common,
                    corner = (obj.flt("corner") ?: 18f).coerceIn(0f, 200f),
                    shape = obj.str("shape")?.trim()?.lowercase() ?: "rounded",
                    fit = obj.str("fit")?.trim()?.lowercase() ?: "crop",
                    media = mediaList,
                    shadow = obj.bool("shadow") ?: false,
                    size = obj.flt("size")?.coerceIn(0.05f, 2000f),
                    aspect = parseAspectRatio(obj["aspect"]),
                    blur = (obj.flt("blur") ?: 0f).coerceIn(0f, 80f),
                    spin = obj.bool("spin") ?: false,
                    spinSpeed = (obj.flt("spinSpeed") ?: 1f).coerceIn(0.1f, 4f),
                    bleed = obj.bool("bleed") ?: obj.bool("fadeBottom") ?: false,
                )
            }
            "text", "title", "artist", "album" -> {
                val rawText =
                    when (type) {
                        "title" -> obj.str("text") ?: "{title}"
                        "artist" -> obj.str("text") ?: "{artist}"
                        "album" -> obj.str("text") ?: "{album}"
                        else -> obj.str("text").orEmpty()
                    }
                val safeText = sanitizeDisplayText(rawText)
                if (MochyConditionEvaluator.containsLyricsToken(safeText)) flags.usesLyricsTokens = true
                if (MochyConditionEvaluator.containsVolumeOrDeviceToken(safeText)) flags.usesVolumeOrDevice = true
                val rawColor = obj.str("color")
                val defaultSize =
                    when (type) {
                        "title" -> 24f
                        "artist" -> 16f
                        "album" -> 14f
                        else -> 14f
                    }
                val defaultWeight =
                    when (type) {
                        "title" -> "bold"
                        else -> "medium"
                    }
                val defaultColorArgb =
                    when (type) {
                        "title" -> 0xFFFFFFFFL
                        "artist", "album" -> 0xB3FFFFFFL
                        else -> 0xFFD8D8D8L
                    }
                MochyBlock.TextBlock(
                    common = common,
                    text = safeText,
                    sizeSp = (obj.flt("size") ?: defaultSize).coerceIn(6f, 120f),
                    weight = obj.str("weight")?.trim()?.lowercase() ?: defaultWeight,
                    colorArgb = parseColorArgb(rawColor) ?: defaultColorArgb,
                    lines = (obj.int("lines") ?: 1).coerceIn(1, 16),
                    letterSpacingEm = (obj.flt("spacing") ?: 0f).coerceIn(-0.2f, 0.5f),
                    lineHeightEm = obj.flt("lineHeight")?.coerceIn(0.9f, 2.5f) ?: 0f,
                    textAlign = obj.str("align")?.trim()?.lowercase(),
                    uppercase = obj.bool("upper") ?: false,
                    wrap = obj.bool("wrap") ?: false,
                    colorToken = parseColorToken(rawColor) ?: if (rawColor == null) (if (type == "title") "ink" else "inksoft") else null,
                )
            }
            "time" -> {
                val rawColor = obj.str("color")
                val showKind =
                    when (obj.str("show")?.trim()?.lowercase()) {
                        "remaining", "left" -> "remaining"
                        "length", "total", "duration" -> "length"
                        else -> "elapsed"
                    }
                MochyBlock.TimeBlock(
                    common = common,
                    show = showKind,
                    sizeSp = (obj.flt("size") ?: 13f).coerceIn(6f, 72f),
                    weight = obj.str("weight")?.trim()?.lowercase() ?: "semibold",
                    colorArgb = parseColorArgb(rawColor) ?: 0xB3FFFFFFL,
                    lines = (obj.int("lines") ?: 1).coerceIn(1, 4),
                    letterSpacingEm = (obj.flt("spacing") ?: 0f).coerceIn(-0.2f, 0.5f),
                    lineHeightEm = obj.flt("lineHeight")?.coerceIn(0.9f, 2.5f) ?: 0f,
                    textAlign = obj.str("align")?.trim()?.lowercase(),
                    uppercase = obj.bool("upper") ?: false,
                    wrap = obj.bool("wrap") ?: false,
                    colorToken = parseColorToken(rawColor) ?: if (rawColor == null) "inksoft" else null,
                )
            }
            "blur" -> {
                val rawColorStrings =
                    (obj["colors"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        ?: listOfNotNull((obj.str("tint") ?: obj.str("color"))?.trim()?.takeIf { it.isNotEmpty() })
                MochyBlock.BlurBlock(
                    common = common.copy(height = (obj.flt("height") ?: 96f).coerceIn(8f, 800f), fillHeight = false),
                    radius = (obj.flt("radius") ?: obj.flt("blur") ?: 24f).coerceIn(1f, 60f),
                    direction = parseBlurDirection(obj.str("direction") ?: obj.str("progressive")),
                    ramp = (obj.flt("ramp") ?: 1f).coerceIn(0.1f, 1f),
                    colorsArgb = rawColorStrings.mapNotNull(::parseColorArgb),
                    colorTokens = rawColorStrings.map { parseColorToken(it) ?: it },
                    corner = (obj.flt("corner") ?: 0f).coerceIn(0f, 300f),
                    bleed = obj.bool("bleed") ?: true,
                    steps = (obj.int("steps") ?: 5).coerceIn(2, 8),
                )
            }
            "progress", "seek", "seekbar", "slider" -> {
                val rawColor = obj.str("color")
                val rawTrack = obj.str("track")
                val rawStyle = obj.str("style")?.trim()?.lowercase()
                val normalizedStyle =
                    when (rawStyle) {
                        "thick" -> "thick"
                        "pill" -> "pill"
                        "thin", "capsule", "interactive" -> "thin"
                        "wavy", "wave" -> "wavy"
                        else -> "line"
                    }
                MochyBlock.ProgressBlock(
                    common = common,
                    style = normalizedStyle,
                    colorArgb = parseColorArgb(rawColor) ?: 0xFFFFFFFFL,
                    trackArgb = parseColorArgb(rawTrack) ?: 0x38FFFFFFL,
                    showTimes = obj.bool("times") ?: true,
                    seekable = obj.bool("seek") ?: true,
                    colorToken = parseColorToken(rawColor),
                    trackToken = parseColorToken(rawTrack),
                    showThumb = false,
                )
            }
            "volume" -> {
                flags.usesVolumeOrDevice = true
                val rawColor = obj.str("color")
                val rawTrack = obj.str("track")
                val rawStyle = obj.str("style")?.trim()?.lowercase()
                val normalizedStyle =
                    when (rawStyle) {
                        "thick" -> "thick"
                        "pill" -> "pill"
                        "thin", "capsule", "interactive" -> "thin"
                        else -> "line"
                    }
                MochyBlock.VolumeBlock(
                    common = common,
                    style = normalizedStyle,
                    colorArgb = parseColorArgb(rawColor) ?: 0xFFFFFFFFL,
                    trackArgb = parseColorArgb(rawTrack) ?: 0x38FFFFFFL,
                    showIcons = obj.bool("icons") ?: true,
                    colorToken = parseColorToken(rawColor),
                    trackToken = parseColorToken(rawTrack),
                )
            }
            "shape" -> {
                val rawColors =
                    (obj["colors"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        ?.take(6)
                        .orEmpty()
                val rawFill = obj.str("color") ?: obj.str("fill")
                val rawStrokeColor = obj.str("strokeColor")
                val strokeColorArgb = parseColorArgb(rawStrokeColor)
                // 1:1 SkinPlayerParser.kt:527 — never infer a stroke when `stroke` is omitted.
                val effectiveStroke = (obj.flt("stroke") ?: 0f).coerceIn(0f, 40f)
                val shapeKind = obj.str("shape")?.trim()?.lowercase() ?: "rect"
                val shapeSizeFallback = if (shapeKind == "circle" || shapeKind == "oval") obj.flt("size") ?: obj.flt("width") else null
                val shapeHeight = (obj.flt("height") ?: shapeSizeFallback ?: 2f).coerceIn(1f, 600f)
                val shapeWidth = (common.width ?: if (shapeKind == "circle" || shapeKind == "oval") obj.flt("size") else null)?.coerceIn(1f, 600f)
                MochyBlock.ShapeBlock(
                    common = common.copy(width = shapeWidth, height = shapeHeight),
                    shape = shapeKind,
                    colorArgb = parseColorArgb(rawFill) ?: 0x38FFFFFFL,
                    colorsArgb = rawColors.mapNotNull(::parseColorArgb),
                    colorTokens = rawColors.map { parseColorToken(it) ?: it },
                    corner = (obj.flt("corner") ?: 0f).coerceIn(0f, 300f),
                    stroke = effectiveStroke,
                    strokeColorArgb = strokeColorArgb,
                    strokeColorToken = parseColorToken(rawStrokeColor),
                    fillToken = parseColorToken(rawFill) ?: if (rawFill == null && rawColors.isEmpty()) "chip" else null,
                    glass = parseGlass(obj["glass"]),
                )
            }
            "path", "vector", "svg" -> {
                val pathData = sanitizeSvgPath(obj.str("d")) ?: return null
                val (vbMinX, vbMinY, vbW, vbH) = parseViewBox(obj.str("viewBox"))
                val explicitSize = obj.flt("size")
                val parsedStroke = (obj.flt("stroke") ?: 0f).coerceIn(0f, 40f)
                val parsedFill = parseColorArgb(obj.str("fill") ?: obj.str("color"))
                val parsedStrokeColor = parseColorArgb(obj.str("strokeColor"))
                val effectiveFill = if (parsedFill == null && parsedStroke <= 0f) 0xFFFFFFFFL else parsedFill
                val effectiveStrokeColor =
                    if (parsedStroke > 0f && parsedStrokeColor == null) {
                        parsedFill ?: 0xFFFFFFFFL
                    } else {
                        parsedStrokeColor
                    }
                MochyBlock.PathBlock(
                    common = common,
                    pathData = pathData,
                    size = (explicitSize ?: obj.flt("height") ?: obj.flt("width") ?: 48f).coerceIn(4f, 600f),
                    fillArgb = effectiveFill,
                    stroke = parsedStroke,
                    strokeColorArgb = effectiveStrokeColor,
                    viewBoxMinX = vbMinX,
                    viewBoxMinY = vbMinY,
                    viewBoxWidth = vbW,
                    viewBoxHeight = vbH,
                    hasExplicitSize = explicitSize != null,
                )
            }
            "image" -> {
                val ref = obj.str("image")?.trim().orEmpty()
                if (ref.isEmpty()) return null
                val safeRef =
                    if (ref.startsWith("{") && ref.endsWith("}")) {
                        flags.usesUpcomingCovers = true
                        ref
                    } else {
                        sanitizeRelativeAssetPath(ref) ?: return null
                    }
                val rawTint = obj.str("tint")
                MochyBlock.ImageBlock(
                    common = common,
                    imageRef = safeRef,
                    corner = (obj.flt("corner") ?: 12f).coerceIn(0f, 200f),
                    fit = obj.str("fit")?.trim()?.lowercase() ?: "crop",
                    tintArgb = parseColorArgb(rawTint),
                    tintToken = parseColorToken(rawTint),
                    blur = (obj.flt("blur") ?: 0f).coerceIn(0f, 80f),
                )
            }
            "shader" -> {
                val shaderPath = sanitizeRelativeAssetPath(obj.str("shader") ?: obj.str("file")) ?: return null
                val uniformsMap = linkedMapOf<String, Float>()
                val colorUniformsMap = linkedMapOf<String, Long>()
                val colorUniformTokensMap = linkedMapOf<String, String>()
                (obj["uniforms"] as? JsonObject)?.forEach { (k, v) ->
                    val prim = v as? JsonPrimitive ?: return@forEach
                    val f = prim.floatOrNull
                    if (f != null && f.isFinite()) {
                        uniformsMap[k] = f
                    } else {
                        val s = prim.contentOrNull
                        parseColorToken(s)?.let { colorUniformTokensMap[k] = it }
                        parseColorArgb(s)?.let { colorUniformsMap[k] = it }
                    }
                }
                MochyBlock.ShaderBlock(
                    common = common,
                    shaderPath = shaderPath,
                    uniforms = uniformsMap,
                    colorUniforms = colorUniformsMap,
                    colorUniformTokens = colorUniformTokensMap,
                    corner = (obj.flt("corner") ?: 0f).coerceIn(0f, 300f),
                    fallbackColorArgb = parseColorArgb(obj.str("fallback")) ?: 0x00000000L,
                )
            }
            "button" -> {
                val rawFill = obj.str("fill")
                val rawColor = obj.str("color") ?: obj.str("iconColor")
                val rawTint = obj.str("tint")
                MochyBlock.ButtonBlock(
                    common = common,
                    size = (obj.flt("size") ?: obj.flt("width") ?: obj.flt("height") ?: 44f).coerceIn(20f, 140f),
                    corner = obj.flt("corner")?.coerceIn(0f, 140f),
                    fillArgb = parseColorArgb(rawFill),
                    colorArgb = parseColorArgb(rawColor),
                    imageRef = sanitizeRelativeAssetPath(obj.str("image") ?: obj.str("icon")),
                    imageOnRef = sanitizeRelativeAssetPath(obj.str("imageOn") ?: obj.str("iconOn")),
                    label = (obj.str("label") ?: obj.str("text"))?.let(::sanitizeDisplayText)?.takeIf { it.isNotBlank() },
                    padding = 0f,
                    fillToken = parseColorToken(rawFill),
                    colorToken = parseColorToken(rawColor),
                    tintArgb = parseColorArgb(rawTint),
                    tintToken = parseColorToken(rawTint),
                )
            }
            "lyrics" -> {
                flags.usesLyricsTokens = true
                val style = obj.str("style")?.trim()?.lowercase() ?: "default"
                val isMochyFull = style in MOCHY_FULL_STYLES
                val isCustom = style == "custom"
                val isTerminal = style == "terminal"
                val isFlow = isTerminal || style == "flow" || style == "flowing"
                val contentScale = (obj.flt("scale") ?: 1f).coerceIn(0.5f, 2f)
                val rawColor = obj.str("color")
                val rawSung = obj.str("sung") ?: obj.str("sungColor") ?: obj.str("active")
                val parsedColor = parseColorArgb(rawColor)
                val singleColorMode = rawSung == null && parsedColor != null && !isCustom && !isFlow
                val effectiveSungArgb =
                    if (singleColorMode) {
                        parsedColor
                    } else {
                        parseColorArgb(rawSung) ?: 0xFFFFFFFFL
                    }
                val effectiveSungToken =
                    if (singleColorMode) {
                        parseColorToken(rawColor)
                    } else {
                        parseColorToken(rawSung)
                    }
                val isOpaqueSingleColor = singleColorMode && (((parsedColor ushr 24) and 0xFFL) >= 0xE0L)
                val effectiveUnsungArgb =
                    if (isOpaqueSingleColor) {
                        (parsedColor and 0x00FFFFFFL) or 0x6B000000L
                    } else {
                        parsedColor ?: if (isCustom) 0xB3FFFFFFL else 0x73FFFFFFL
                    }
                val effectiveColorToken = if (isOpaqueSingleColor) null else parseColorToken(rawColor)

                // Match SkinPlayerParser.kt:507 heights: mochy=null(fillsColumn), custom=260, flow=72, terminal=360.
                val explicitHeight = obj.flt("height")?.coerceIn(if (isFlow) 16f else 40f, 1200f)
                val resolvedHeight: Float? =
                    when {
                        isMochyFull -> explicitHeight
                        isTerminal -> explicitHeight ?: 360f
                        isFlow -> explicitHeight ?: 72f
                        isCustom -> explicitHeight ?: 260f
                        else -> explicitHeight
                    }
                val defaultSize =
                    when {
                        isFlow -> 14f
                        isCustom -> 26f
                        else -> 18f
                    }
                val defaultGap =
                    when {
                        isCustom -> 14f
                        isFlow -> 6f
                        else -> 8f
                    }
                val pastObj = obj["past"] as? JsonObject
                val nextObj = obj["next"] as? JsonObject
                val currentObj = obj["current"] as? JsonObject
                val currentPose = currentObj?.let(::parsePoseMap).orEmpty()
                val pastPose = pastObj?.let(::parsePoseMap) ?: MochyBlock.LyricsBlock.DEFAULT_PAST_POSE
                val nextPose = nextObj?.let(::parsePoseMap) ?: MochyBlock.LyricsBlock.DEFAULT_NEXT_POSE
                val lyricTransition = parseTransition(obj["transition"]) ?: MochyBlock.LyricsBlock.DEFAULT_LYRIC_TRANSITION
                val lineEnter =
                    (obj["lineEnter"] as? JsonObject)?.let {
                        parseSingleAnimation(it, keyframes, defaultRepeat = "once", defaultDurationMs = 500)?.copy(clock = "time")
                    }
                val rawActiveFill = obj.str("activeFill")
                val rawActiveInk = obj.str("activeInk")
                MochyBlock.LyricsBlock(
                    common = common.copy(scale = 1f, height = resolvedHeight, fillHeight = false),
                    sizeSp = (obj.flt("size") ?: defaultSize).coerceIn(8f, 72f),
                    weight = obj.str("weight")?.trim()?.lowercase() ?: if (isFlow) "medium" else "bold",
                    colorArgb = effectiveUnsungArgb,
                    sungColorArgb = effectiveSungArgb,
                    lines = (obj.int("lines") ?: 3).coerceIn(1, 7),
                    gap = (obj.flt("gap") ?: defaultGap).coerceIn(0f, 80f),
                    textAlign = obj.str("align")?.trim()?.lowercase() ?: if (isTerminal) "start" else null,
                    wrap = obj.bool("wrap") ?: true,
                    style = style,
                    showHeader = obj.bool("header") ?: false,
                    scale = contentScale,
                    colorToken = effectiveColorToken,
                    sungColorToken = effectiveSungToken,
                    textScaleSettingKey = parseSettingRef(obj.str("textScale")),
                    anchor = (obj.flt("anchor") ?: 0.3f).coerceIn(0f, 1f),
                    activeScale = (obj.flt("activeScale") ?: if (isTerminal) 1f else 1.06f).coerceIn(0.85f, 1.5f),
                    pastOpacity = (obj.flt("pastOpacity") ?: pastObj?.flt("opacity") ?: 0.35f).coerceIn(0.05f, 1f),
                    nextOpacity = (obj.flt("nextOpacity") ?: nextObj?.flt("opacity") ?: 0.6f).coerceIn(0.05f, 1f),
                    edgeFade = obj.bool("edgeFade") ?: !isTerminal,
                    seekable = obj.bool("seek") ?: (isTerminal || isMochyFull),
                    sweep = obj.bool("sweep") ?: !isFlow,
                    prefix = obj.str("prefix")?.take(8) ?: if (isTerminal) "> " else "",
                    linesAbove = (obj.int("linesAbove") ?: if (isTerminal) 3 else 1).coerceIn(0, 8),
                    translation = obj.bool("translation") ?: obj.bool("readings") ?: false,
                    timestamps = obj.bool("timestamps") ?: isTerminal,
                    cursor = obj.bool("cursor") ?: isTerminal,
                    activeFillArgb = parseColorArgb(rawActiveFill),
                    activeFillToken = parseColorToken(rawActiveFill),
                    activeInkArgb = parseColorArgb(rawActiveInk),
                    activeInkToken = parseColorToken(rawActiveInk),
                    currentPose = currentPose,
                    pastPose = pastPose,
                    nextPose = nextPose,
                    lyricTransition = lyricTransition,
                    lineEnter = lineEnter,
                )
            }
            "queue", "upnext" -> {
                val contentScale = (obj.flt("scale") ?: 1f).coerceIn(0.5f, 2f)
                val style = obj.str("style")?.trim()?.lowercase() ?: "default"
                val explicitHeight = obj.flt("height")?.coerceIn(40f, 1200f)
                MochyBlock.QueueBlock(
                    common = common.copy(scale = 1f, height = explicitHeight, fillHeight = false),
                    style = style,
                    limit = (obj.int("limit") ?: 0).coerceIn(0, 200),
                    scale = contentScale,
                    colorArgb = parseColorArgb(obj.str("color")) ?: 0xFFFFFFFFL,
                    accentArgb = parseColorArgb(obj.str("accent") ?: obj.str("activeColor") ?: obj.str("active")),
                    rowFillArgb = parseColorArgb(obj.str("rowFill") ?: obj.str("fill")),
                    corner = (obj.flt("corner") ?: 12f).coerceIn(0f, 36f),
                    showHeader = obj.bool("header") ?: false,
                )
            }
            "visualizer" -> {
                val numericFill = obj.flt("fill")
                val colorRaw = obj.str("color") ?: if (numericFill == null) obj.str("fill") else null
                MochyBlock.VisualizerBlock(
                    common = common,
                    style = obj.str("style")?.trim()?.lowercase() ?: "bars",
                    count = (obj.int("count") ?: 24).coerceIn(4, 64),
                    colorArgb = parseColorArgb(colorRaw) ?: 0xFFFFFFFFL,
                    round = obj.bool("round") ?: true,
                    fillRatio = (numericFill ?: 0.6f).coerceIn(0.1f, 1f),
                )
            }
            "bottombar", "deck" -> {
                val rawStyle = obj.str("style")?.trim()?.lowercase()
                val normalized =
                    when (rawStyle) {
                        "pills", "pill", "buttons" -> "pills"
                        "volume" -> "volume"
                        else -> "cards"
                    }
                val defaultHeight = if (normalized == "pills") 48f else 76f
                MochyBlock.BottomBarBlock(
                    common = common.copy(height = obj.flt("height")?.coerceIn(36f, 160f) ?: defaultHeight),
                    style = normalized,
                    fillArgb = parseColorArgb(obj.str("fill")) ?: 0x26FFFFFFL,
                    colorArgb = parseColorArgb(obj.str("color")) ?: 0xFFFFFFFFL,
                    corner = (obj.flt("corner") ?: 22f).coerceIn(0f, 80f),
                    gap = (obj.flt("gap") ?: 10f).coerceIn(0f, 40f),
                )
            }
            "play", "playpause" ->
                MochyBlock.PlayBlock(
                    common = common,
                    shape = (obj.str("shape") ?: obj.str("style"))?.trim()?.lowercase() ?: "circle",
                    colorArgb = parseColorArgb(obj.str("color") ?: obj.str("fill")),
                    size = (obj.flt("size") ?: 64f).coerceIn(28f, 160f),
                )
            "controls", "transport" -> {
                val rawFill = obj.str("color")
                val rawIcon = obj.str("icon")
                MochyBlock.ControlsBlock(
                    common = common,
                    style = obj.str("style")?.trim()?.lowercase() ?: "glass",
                    size = (obj.flt("size") ?: 48f).coerceIn(28f, 140f),
                    colorArgb = parseColorArgb(rawFill),
                    colorToken = parseColorToken(rawFill),
                    iconColorArgb = parseColorArgb(rawIcon),
                    iconColorToken = parseColorToken(rawIcon),
                )
            }
            else -> {
                // Always traverse unknown containers so `surface` cannot hide inside them.
                val nested = rawObj["blocks"] as? JsonArray
                if (nested != null) {
                    parseBlocks(nested, depth + 1, rawStyles, keyframes, flags, playerBudget, totalBudget)
                }
                null
            }
        }
    }

    private fun parseCommon(
        obj: JsonObject,
        keyframes: Map<String, MochyKeyframeSpec>,
        ownsBlur: Boolean,
        flags: TreeFlags,
    ): MochyBlockCommon {
        val whenExpr = obj.str("when")?.trim()?.takeIf { it.isNotEmpty() }
        if (whenExpr != null && ("@lyrics" in whenExpr.lowercase() || "@singing" in whenExpr.lowercase())) {
            flags.usesLyricsTokens = true
        }
        val statesList = parseStates(obj["states"])
        val transition = parseTransition(obj["transition"]) ?: if (statesList.isNotEmpty()) MochyTransitionSpec() else null
        val onList = parseTriggers(obj["on"] as? JsonObject, keyframes)
        val offList = parseTriggers(obj["off"] as? JsonObject, keyframes)
        val (animationsList, motionsList) = parseAnimateField(obj["animate"], keyframes)
        val enterSpec = parseEnter(obj["enter"], keyframes)

        val originWords = obj.str("origin")?.trim()?.lowercase().orEmpty()
        val originX =
            (
                obj.flt("originX") ?: when {
                    "left" in originWords || "start" in originWords -> 0f
                    "right" in originWords || "end" in originWords -> 1f
                    else -> 0.5f
                }
            ).coerceIn(-1f, 2f)
        val originY =
            (
                obj.flt("originY") ?: when {
                    "top" in originWords -> 0f
                    "bottom" in originWords -> 1f
                    else -> 0.5f
                }
            ).coerceIn(-1f, 2f)

        val rawWidthStr = obj.str("width")?.trim()
        val fillWidth = rawWidthStr == "100%"
        val setObj = obj["set"] as? JsonObject
        val setKey = setObj?.str("key")?.trim()?.takeIf { it.isNotEmpty() }
        val setVal = setObj?.str("value")?.trim()

        val rawPage = (obj.str("page") ?: obj.str("sheetPage"))?.trim()?.lowercase()?.takeIf { SAFE_PAGE_ID_REGEX.matches(it) }
        val rawOpenSheet = obj.str("openSheet")?.trim()?.lowercase()?.takeIf { SAFE_PAGE_ID_REGEX.matches(it) }
        val rawSheet = obj.str("sheet")?.trim()?.takeIf { it.isNotEmpty() }

        val commonBlur = if (ownsBlur) 0f else (obj.flt("blur") ?: 0f).coerceIn(0f, 60f)

        return MochyBlockCommon(
            whenExpr = whenExpr,
            width = if (fillWidth) null else obj.flt("width")?.coerceIn(0f, 2000f),
            height = obj.flt("height")?.coerceIn(0f, 2000f),
            x = (obj.flt("x") ?: 0f).coerceIn(-1200f, 1200f),
            y = (obj.flt("y") ?: 0f).coerceIn(-1200f, 1200f),
            grow = obj.bool("grow") ?: false,
            align = obj.str("align")?.trim()?.lowercase(),
            rotate = (obj.flt("rotate") ?: 0f).coerceIn(-360f, 360f),
            scale = (obj.flt("scale") ?: 1f).coerceIn(0f, 8f),
            opacity = (obj.flt("opacity") ?: 1f).coerceIn(0f, 1f),
            blur = commonBlur,
            originX = originX,
            originY = originY,
            action = obj.str("action")?.trim()?.takeIf { it.isNotEmpty() },
            sheet = rawSheet,
            page = rawPage,
            openSheet = rawOpenSheet,
            toggleSetting = (obj.str("toggle") ?: obj.str("toggleSetting"))?.trim()?.takeIf { it.isNotEmpty() },
            setFieldKey = setKey,
            setFieldValue = setVal,
            states = statesList,
            transition = transition,
            onTriggers = onList,
            animate = animationsList.firstOrNull(),
            fillWidth = fillWidth,
            fillHeight = false,
            offTriggers = offList,
            animations = animationsList,
            motions = motionsList,
            enter = enterSpec,
        )
    }

    private fun parsePoseMap(o: JsonObject): Map<MochyPoseProp, Float> {
        val out = linkedMapOf<MochyPoseProp, Float>()
        o.flt("x")?.let { out[MochyPoseProp.X] = it.coerceIn(-800f, 800f) }
        o.flt("y")?.let { out[MochyPoseProp.Y] = it.coerceIn(-800f, 800f) }
        o.flt("scale")?.let { out[MochyPoseProp.Scale] = it.coerceIn(0f, 5f) }
        o.flt("scaleX")?.let { out[MochyPoseProp.ScaleX] = it.coerceIn(0f, 5f) }
        o.flt("scaleY")?.let { out[MochyPoseProp.ScaleY] = it.coerceIn(0f, 5f) }
        (o.flt("rotate") ?: o.flt("rotation"))?.let { out[MochyPoseProp.Rotate] = it.coerceIn(-3600f, 3600f) }
        o.flt("rotateX")?.let { out[MochyPoseProp.RotateX] = it.coerceIn(-360f, 360f) }
        o.flt("rotateY")?.let { out[MochyPoseProp.RotateY] = it.coerceIn(-360f, 360f) }
        (o.flt("opacity") ?: o.flt("alpha"))?.let { out[MochyPoseProp.Opacity] = it.coerceIn(0f, 1f) }
        o.flt("blur")?.let { out[MochyPoseProp.Blur] = it.coerceIn(0f, 60f) }
        return out
    }

    private fun parseStates(elem: JsonElement?): List<MochyStateOverride> =
        when (elem) {
            is JsonObject ->
                elem.mapNotNull { (cond, value) ->
                    val stateObj = value as? JsonObject ?: return@mapNotNull null
                    parseStateOverride(cond.trim(), stateObj)
                }
            is JsonArray ->
                elem.mapNotNull { item ->
                    val stateObj = item as? JsonObject ?: return@mapNotNull null
                    val cond = stateObj.str("when")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    parseStateOverride(cond, stateObj)
                }
            else -> emptyList()
        }.take(16)

    private fun parseStateOverride(
        condition: String,
        stateObj: JsonObject,
    ): MochyStateOverride =
        MochyStateOverride(
            condition = condition,
            opacity = (stateObj.flt("opacity") ?: stateObj.flt("alpha"))?.coerceIn(0f, 1f),
            scale = stateObj.flt("scale")?.coerceIn(0f, 5f),
            scaleX = stateObj.flt("scaleX")?.coerceIn(0f, 5f),
            scaleY = stateObj.flt("scaleY")?.coerceIn(0f, 5f),
            x = stateObj.flt("x")?.coerceIn(-1200f, 1200f),
            y = stateObj.flt("y")?.coerceIn(-1200f, 1200f),
            rotate = (stateObj.flt("rotate") ?: stateObj.flt("rotation"))?.coerceIn(-3600f, 3600f),
            rotateX = stateObj.flt("rotateX")?.coerceIn(-360f, 360f),
            rotateY = stateObj.flt("rotateY")?.coerceIn(-360f, 360f),
            blur = stateObj.flt("blur")?.coerceIn(0f, 60f),
            fillArgb = parseColorArgb(stateObj.str("fill")),
            colorArgb = parseColorArgb(stateObj.str("color")),
            strokeColorArgb = parseColorArgb(stateObj.str("strokeColor")),
        )

    private fun parseTransition(elem: JsonElement?): MochyTransitionSpec? =
        when (elem) {
            is JsonPrimitive -> {
                val text = elem.contentOrNull?.trim()?.lowercase() ?: return null
                if (text == "spring") {
                    MochyTransitionSpec(durationMs = 350, easing = "smooth", spring = true)
                } else {
                    text.toFloatOrNull()?.takeIf { it.isFinite() }?.let {
                        MochyTransitionSpec(durationMs = it.coerceIn(0f, 10_000f).toInt(), easing = "smooth", spring = false)
                    }
                }
            }
            is JsonObject -> {
                val rawEasing = elem.str("easing")?.trim()?.lowercase()
                val isSpring =
                    elem.str("type")?.trim()?.lowercase() == "spring" ||
                        elem.bool("spring") == true ||
                        rawEasing == "spring"
                MochyTransitionSpec(
                    durationMs = (elem.flt("duration") ?: 350f).coerceIn(0f, 10_000f).toInt(),
                    easing = if (rawEasing == "spring") "smooth" else (rawEasing ?: "smooth"),
                    spring = isSpring,
                )
            }
            else -> null
        }

    private fun parseEnter(
        elem: JsonElement?,
        keyframes: Map<String, MochyKeyframeSpec>,
    ): MochyEnterSpec? {
        val o = elem as? JsonObject
        if (o != null && "keyframes" in o) {
            val anim = parseSingleAnimation(o, keyframes, defaultRepeat = "once", defaultDurationMs = 600) ?: return null
            return MochyEnterSpec(
                kind = "keyframes",
                delayMs = anim.delayMs.coerceAtMost(3_000),
                durationMs = anim.durationMs.coerceIn(100, 5_000),
                eachSong = o.str("on")?.trim()?.lowercase() == "song",
                keyframesName = anim.keyframesName,
                inlineKeyframes = anim.inlineKeyframes,
            )
        }
        val rawName = (elem as? JsonPrimitive)?.contentOrNull ?: o?.str("type") ?: return null
        val kind =
            when (rawName.trim().lowercase()) {
                "fade" -> "fade"
                "rise", "up" -> "rise"
                "drop", "down" -> "drop"
                "zoom", "pop" -> "zoom"
                "slidestart", "slideleft" -> "slidestart"
                "slideend", "slideright" -> "slideend"
                else -> return null
            }
        return MochyEnterSpec(
            kind = kind,
            delayMs = (o?.flt("delay") ?: 0f).coerceIn(0f, 3_000f).toInt(),
            durationMs = (o?.flt("duration") ?: 450f).coerceIn(100f, 3_000f).toInt(),
            eachSong = o?.str("on")?.trim()?.lowercase() == "song",
        )
    }

    private fun parseTriggers(
        obj: JsonObject?,
        keyframes: Map<String, MochyKeyframeSpec>,
    ): List<MochyOnTriggerSpec> {
        if (obj == null) return emptyList()
        return obj.mapNotNull { (rawEvent, value) ->
            val event = normalizeTriggerEvent(rawEvent) ?: return@mapNotNull null
            when (value) {
                is JsonObject -> {
                    val anim = parseSingleAnimation(value, keyframes, defaultRepeat = "once", defaultDurationMs = 600)
                        ?: return@mapNotNull null
                    MochyOnTriggerSpec(
                        event = event,
                        keyframesName = anim.keyframesName,
                        durationMs = anim.durationMs.coerceIn(50, 120_000),
                        delayMs = anim.delayMs,
                        repeat = anim.repeat,
                        easing = anim.easing,
                        inlineKeyframes = anim.inlineKeyframes,
                    )
                }
                is JsonPrimitive -> {
                    val kf = value.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    MochyOnTriggerSpec(
                        event = event,
                        keyframesName = kf.lowercase(),
                        durationMs = 600,
                    )
                }
                else -> null
            }
        }.take(12)
    }

    private fun normalizeTriggerEvent(raw: String): String? =
        when (raw.trim().lowercase()) {
            "song", "track", "change", "next" -> "song"
            "play", "playing", "resume" -> "play"
            "pause", "paused" -> "pause"
            "like", "liked", "favorite" -> "like"
            "unlike" -> "unlike"
            "open", "show" -> "open"
            "beat", "kick" -> "beat"
            "line", "lyric" -> "line"
            "queue" -> "queue"
            "tap", "click", "press" -> "tap"
            "shuffle" -> "shuffle"
            "repeat" -> "repeat"
            else -> null
        }

    private fun parseMotionPreset(elem: JsonElement?): MochyMotionSpec? {
        val o = elem as? JsonObject
        if (o != null && ("keyframes" in o || "from" in o || "to" in o)) return null
        val name = (elem as? JsonPrimitive)?.contentOrNull ?: o?.str("type") ?: return null
        val kind =
            when (name.trim().lowercase()) {
                "float", "sway", "breathe", "pulse", "spin", "beat", "drift", "zoom", "shake" -> name.trim().lowercase()
                else -> return null
            }
        return MochyMotionSpec(
            kind = kind,
            speed = (o?.flt("speed") ?: 1f).coerceIn(0.1f, 6f),
            amount = (o?.flt("amount") ?: 1f).coerceIn(0.1f, 4f),
        )
    }

    private fun parseAnimateField(
        elem: JsonElement?,
        keyframes: Map<String, MochyKeyframeSpec>,
    ): Pair<List<MochyAnimateSpec>, List<MochyMotionSpec>> {
        val items =
            when (elem) {
                is JsonArray -> elem.toList()
                null -> emptyList()
                else -> listOf(elem)
            }.take(8)
        val anims = mutableListOf<MochyAnimateSpec>()
        val motions = mutableListOf<MochyMotionSpec>()
        for (item in items) {
            val strName = (item as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
            if (!strName.isNullOrEmpty() && strName in keyframes) {
                anims += MochyAnimateSpec(keyframesName = strName)
                continue
            }
            val motion = parseMotionPreset(item)
            if (motion != null) {
                motions += motion
                continue
            }
            when (item) {
                is JsonObject -> parseSingleAnimation(item, keyframes)?.let { anims += it }
                is JsonPrimitive -> {
                    val kf = item.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    if (kf != null) anims += MochyAnimateSpec(keyframesName = kf.lowercase())
                }
                else -> Unit
            }
        }
        return anims to motions
    }

    private fun parseSingleAnimation(
        animObj: JsonObject,
        keyframes: Map<String, MochyKeyframeSpec>,
        defaultRepeat: String = "loop",
        defaultDurationMs: Int = 2_000,
    ): MochyAnimateSpec? {
        val kfElem = animObj["keyframes"]
        var kfName: String? = null
        var inlineKf: MochyKeyframeSpec? = null
        when (kfElem) {
            is JsonPrimitive -> kfName = kfElem.contentOrNull?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            is JsonArray, is JsonObject -> inlineKf = parseSingleKeyframeSpec("__inline__", kfElem)
            else -> {
                val fromObj = animObj["from"] as? JsonObject
                val toObj = animObj["to"] as? JsonObject
                if (fromObj != null || toObj != null) {
                    val mapEntries = linkedMapOf<String, JsonElement>()
                    if (fromObj != null) mapEntries["from"] = fromObj
                    if (toObj != null) mapEntries["to"] = toObj
                    inlineKf = parseSingleKeyframeSpec("__inline__", JsonObject(mapEntries))
                }
            }
        }
        if (kfName == null && inlineKf == null) return null
        val rawClock = animObj.str("clock")?.trim()?.lowercase()
        val clock =
            when (rawClock) {
                "progress", "song" -> "progress"
                "level", "loudness", "volume" -> "level"
                "bass", "low" -> "bass"
                "mid", "middle" -> "mid"
                "treble", "high" -> "treble"
                "line", "lyric", "lyrics" -> "line"
                "word" -> "word"
                else -> "time"
            }
        val repeatElem = animObj["repeat"] as? JsonPrimitive
        val repeat =
            when {
                repeatElem?.booleanOrNull == true -> "loop"
                repeatElem?.booleanOrNull == false -> "once"
                else ->
                    when (repeatElem?.contentOrNull?.trim()?.lowercase()) {
                        "once", "1", "none" -> "once"
                        "loop", "infinite", "forever" -> "loop"
                        "pingpong", "alternate", "yoyo", "bounce" -> "pingpong"
                        else -> defaultRepeat
                    }
            }
        val defaultEasing = if (clock == "time") "smooth" else "linear"
        val runAlways = animObj.str("run")?.trim()?.lowercase() == "always" || animObj.bool("always") == true
        return MochyAnimateSpec(
            keyframesName = kfName ?: "__inline__",
            clock = clock,
            durationMs = (animObj.flt("duration") ?: defaultDurationMs.toFloat()).coerceIn(50f, 300_000f).toInt(),
            delayMs = (animObj.flt("delay") ?: 0f).coerceIn(0f, 20_000f).toInt(),
            repeat = repeat,
            easing = animObj.str("easing")?.trim()?.lowercase() ?: defaultEasing,
            run = if (runAlways) "always" else "playing",
            inlineKeyframes = inlineKf,
        )
    }

    private fun parseKeyframeStop(
        fraction: Float,
        stopObj: JsonObject,
    ): MochyKeyframeStop =
        MochyKeyframeStop(
            fraction = fraction.coerceIn(0f, 1f),
            x = stopObj.flt("x")?.coerceIn(-800f, 800f),
            y = stopObj.flt("y")?.coerceIn(-800f, 800f),
            scale = stopObj.flt("scale")?.coerceIn(0f, 5f),
            scaleX = stopObj.flt("scaleX")?.coerceIn(0f, 5f),
            scaleY = stopObj.flt("scaleY")?.coerceIn(0f, 5f),
            rotate = (stopObj.flt("rotate") ?: stopObj.flt("rotation"))?.coerceIn(-3600f, 3600f),
            rotateX = stopObj.flt("rotateX")?.coerceIn(-360f, 360f),
            rotateY = stopObj.flt("rotateY")?.coerceIn(-360f, 360f),
            opacity = (stopObj.flt("opacity") ?: stopObj.flt("alpha"))?.coerceIn(0f, 1f),
            blur = stopObj.flt("blur")?.coerceIn(0f, 60f),
            easing = stopObj.str("easing")?.trim()?.lowercase(),
        )

    private fun parseKeyframeAt(elem: JsonElement?): Float? {
        val raw = (elem as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() ?: return null
        val num =
            when (raw) {
                "from", "start" -> 0f
                "to", "end" -> 1f
                else ->
                    if (raw.endsWith("%")) {
                        raw.dropLast(1).toFloatOrNull()?.div(100f)
                    } else {
                        raw.toFloatOrNull()?.let { if (it > 1f) it / 100f else it }
                    }
            }
        return num?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    }

    internal fun parseSingleKeyframeSpec(
        name: String,
        elem: JsonElement?,
    ): MochyKeyframeSpec? {
        val rawFrames: List<Pair<Float, JsonObject>> =
            when (elem) {
                is JsonArray ->
                    elem.mapNotNull { item ->
                        val o = item as? JsonObject ?: return@mapNotNull null
                        val f = parseKeyframeAt(o["at"]) ?: return@mapNotNull null
                        f to o
                    }
                is JsonObject -> {
                    val usePercentScale =
                        elem.keys.any { k ->
                            val cleaned = k.trim().lowercase()
                            cleaned != "from" &&
                                cleaned != "start" &&
                                cleaned != "to" &&
                                cleaned != "end" &&
                                !cleaned.endsWith("%") &&
                                (cleaned.toFloatOrNull()?.let { it > 1f } == true)
                        }
                    elem.entries.mapNotNull { (k, v) ->
                        val o = v as? JsonObject ?: return@mapNotNull null
                        val cleaned = k.trim().lowercase()
                        val f =
                            when (cleaned) {
                                "from", "start" -> 0f
                                "to", "end" -> 1f
                                else -> {
                                    val hasPct = cleaned.endsWith("%")
                                    val n = cleaned.removeSuffix("%").toFloatOrNull()
                                    when {
                                        n == null || !n.isFinite() -> null
                                        hasPct || usePercentScale -> (n / 100f).coerceIn(0f, 1f)
                                        else -> n.coerceIn(0f, 1f)
                                    }
                                }
                            } ?: return@mapNotNull null
                        f to o
                    }
                }
                else -> return null
            }.sortedBy { it.first }.take(24)

        if (rawFrames.isEmpty()) return null
        val stops = rawFrames.map { (f, o) -> parseKeyframeStop(f, o) }
        val tracks =
            MochyPoseProp.entries.mapNotNull { prop ->
                val pts =
                    stops.mapNotNull { st ->
                        val v =
                            when (prop) {
                                MochyPoseProp.X -> st.x
                                MochyPoseProp.Y -> st.y
                                MochyPoseProp.Scale -> st.scale
                                MochyPoseProp.ScaleX -> st.scaleX
                                MochyPoseProp.ScaleY -> st.scaleY
                                MochyPoseProp.Rotate -> st.rotate
                                MochyPoseProp.RotateX -> st.rotateX
                                MochyPoseProp.RotateY -> st.rotateY
                                MochyPoseProp.Opacity -> st.opacity
                                MochyPoseProp.Blur -> st.blur
                            } ?: return@mapNotNull null
                        Triple(st.fraction, v, st.easing)
                    }
                if (pts.isEmpty()) return@mapNotNull null
                val full =
                    buildList(pts.size + 2) {
                        if (pts.first().first > 0f) add(Triple(0f, prop.neutral, null))
                        addAll(pts)
                        if (pts.last().first < 1f) add(Triple(1f, prop.neutral, null))
                    }
                MochyKeyframeTrack(
                    prop = prop,
                    fractions = full.map { it.first },
                    values = full.map { it.second },
                    easings = full.map { it.third },
                )
            }
        return MochyKeyframeSpec(name = name, stops = stops, tracks = tracks)
    }

    private fun parseBackgroundElement(elem: JsonElement?): MochyBackground? =
        when (elem) {
            is JsonObject -> {
                val layer = parseBackgroundLayer(elem)
                MochyBackground(
                    type = layer.type,
                    colorArgb = layer.colorArgb,
                    colorsArgb = layer.colorsArgb,
                    gradientDirection = layer.gradientDirection,
                    shaderPath = layer.shaderPath,
                    blurRadius = layer.blurRadius,
                    dim = layer.dim,
                    layers = listOf(layer),
                )
            }
            is JsonArray -> {
                val layers = elem.mapNotNull { (it as? JsonObject)?.let(::parseBackgroundLayer) }.take(6)
                val first = layers.firstOrNull() ?: return null
                MochyBackground(
                    type = first.type,
                    colorArgb = first.colorArgb,
                    colorsArgb = first.colorsArgb,
                    gradientDirection = first.gradientDirection,
                    shaderPath = first.shaderPath,
                    blurRadius = first.blurRadius,
                    dim = first.dim,
                    layers = layers,
                )
            }
            else -> null
        }

    private fun parseBackgroundLayer(obj: JsonObject): MochyBackgroundLayer {
        val type = obj.str("type")?.trim()?.lowercase() ?: "color"
        val rawColorStrings =
            (obj["colors"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .orEmpty()
        val colors = rawColorStrings.mapNotNull(::parseColorArgb)
        val colorTokens = rawColorStrings.map { parseColorToken(it) ?: it }
        val uniformsMap = linkedMapOf<String, Float>()
        val colorUniformsMap = linkedMapOf<String, Long>()
        val colorUniformTokensMap = linkedMapOf<String, String>()
        (obj["uniforms"] as? JsonObject)?.forEach { (k, v) ->
            val prim = v as? JsonPrimitive ?: return@forEach
            val f = prim.floatOrNull
            if (f != null && f.isFinite()) {
                uniformsMap[k] = f
            } else {
                val raw = prim.contentOrNull
                parseColorArgb(raw)?.let { colorUniformsMap[k] = it }
                parseColorToken(raw)?.let { colorUniformTokensMap[k] = it }
            }
        }
        val driftSpeed =
            (obj["animate"] as? JsonObject)?.let { anim ->
                if (anim.str("type")?.trim()?.lowercase() == "drift") {
                    (anim.flt("speed") ?: 0.5f).coerceIn(0f, 4f)
                } else {
                    0f
                }
            } ?: obj.flt("drift")?.coerceIn(0f, 4f) ?: 0f
        val fallbackObj = obj["fallback"] as? JsonObject
        val fallbackType = fallbackObj?.str("type")?.trim()?.lowercase()
        val fallbackColorStrings =
            (fallbackObj?.get("colors") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .orEmpty()
        return MochyBackgroundLayer(
            type = type,
            colorArgb = parseColorArgb(obj.str("color")) ?: 0xFF141414L,
            colorsArgb = colors,
            colorTokens = colorTokens,
            gradientDirection = obj.str("direction")?.trim()?.lowercase() ?: "vertical",
            imageRef = sanitizeRelativeAssetPath(obj.str("image")),
            opacity = (obj.flt("opacity") ?: 1f).coerceIn(0f, 1f),
            driftSpeed = driftSpeed,
            shaderPath = sanitizeRelativeAssetPath(obj.str("shader") ?: obj.str("file")),
            uniforms = uniformsMap,
            colorUniforms = colorUniformsMap,
            colorUniformTokens = colorUniformTokensMap,
            blurRadius = (obj.flt("blur") ?: obj.flt("radius") ?: 0f).coerceIn(0f, 80f),
            dim = (obj.flt("dim") ?: 0f).coerceIn(0f, 0.9f),
            media = parseMediaList(obj["media"]),
            fallbackType = fallbackType,
            fallbackBlurRadius = (fallbackObj?.flt("blur") ?: fallbackObj?.flt("radius") ?: 0f).coerceIn(0f, 80f),
            fallbackDim = (fallbackObj?.flt("dim") ?: 0f).coerceIn(0f, 0.9f),
            fallbackColorArgb = parseColorArgb(fallbackObj?.str("color")),
            fallbackColorsArgb = fallbackColorStrings.mapNotNull(::parseColorArgb),
            fallbackColorTokens = fallbackColorStrings.map { parseColorToken(it) ?: it },
            fallbackShaderPath = sanitizeRelativeAssetPath(fallbackObj?.str("shader") ?: fallbackObj?.str("file")),
        )
    }

    private fun mergeRawStyles(
        base: Map<String, JsonObject>,
        overlay: Map<String, JsonObject>,
    ): Map<String, JsonObject> =
        when {
            base.isEmpty() -> overlay
            overlay.isEmpty() -> base
            else -> (base + overlay).entries.take(MochySkinLimits.MAX_STYLES).associate { it.key to it.value }
        }

    private fun parseRawStyles(obj: JsonObject?): Map<String, JsonObject> {
        if (obj == null) return emptyMap()
        val out = linkedMapOf<String, JsonObject>()
        for ((key, elem) in obj) {
            if (out.size >= MochySkinLimits.MAX_STYLES) break
            val sObj = elem as? JsonObject ?: continue
            val cleanKey = key.trim().lowercase()
            if (cleanKey.isEmpty()) continue
            val sanitized = JsonObject(sObj - "type" - "blocks")
            out[cleanKey] = sanitized
        }
        return out
    }

    private fun parseStyles(obj: JsonObject?): Map<String, MochyStyleClass> {
        if (obj == null) return emptyMap()
        val out = linkedMapOf<String, MochyStyleClass>()
        for ((key, elem) in obj) {
            if (out.size >= MochySkinLimits.MAX_STYLES) break
            val sObj = elem as? JsonObject ?: continue
            val cleanKey = key.trim().removePrefix(".")
            if (cleanKey.isEmpty()) continue
            out[cleanKey] =
                MochyStyleClass(
                    padding = sObj.flt("padding")?.coerceIn(0f, 120f),
                    gap = sObj.flt("gap")?.coerceIn(0f, 120f),
                    corner = sObj.flt("corner")?.coerceIn(0f, 200f),
                    fillArgb = parseColorArgb(sObj.str("fill")),
                    stroke = sObj.flt("stroke")?.coerceIn(0f, 12f),
                    strokeColorArgb = parseColorArgb(sObj.str("strokeColor")),
                    colorArgb = parseColorArgb(sObj.str("color")),
                )
        }
        return out
    }

    private fun parseKeyframes(obj: JsonObject?): Map<String, MochyKeyframeSpec> {
        if (obj == null) return emptyMap()
        val out = linkedMapOf<String, MochyKeyframeSpec>()
        for ((name, elem) in obj) {
            val cleanName = name.trim().lowercase()
            if (cleanName.isEmpty()) continue
            val spec = parseSingleKeyframeSpec(cleanName, elem) ?: continue
            out[cleanName] = spec
        }
        return out
    }

    private fun parseSettings(arr: JsonArray?): List<MochySkinSetting> {
        if (arr == null) return emptyList()
        val byKey = linkedMapOf<String, MochySkinSetting>()
        for (elem in arr) {
            val obj = elem as? JsonObject ?: continue
            val key = obj.str("key")?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val label = MochyPlayerSkinParser.sanitizeText(obj.str("label").orEmpty().ifBlank { key }, 64).ifEmpty { key }
            val description = MochyPlayerSkinParser.sanitizeText(obj.str("description").orEmpty(), 160)
            val rawType = obj.str("type")?.trim()?.lowercase() ?: "select"
            val kind =
                when (rawType) {
                    "toggle", "bool", "boolean", "switch" -> MochySkinSettingKind.TOGGLE
                    "slider", "range", "number" -> MochySkinSettingKind.SLIDER
                    "color", "colour" -> MochySkinSettingKind.COLOR
                    "text", "string", "input" -> MochySkinSettingKind.TEXT
                    else -> MochySkinSettingKind.SELECT
                }
            val defaultVal = (obj["default"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val options =
                (obj["options"] as? JsonArray)?.mapNotNull { optElem ->
                    when (optElem) {
                        is JsonObject -> {
                            val v = (optElem["value"] as? JsonPrimitive)?.contentOrNull?.trim() ?: return@mapNotNull null
                            val l = MochyPlayerSkinParser.sanitizeText(optElem.str("label").orEmpty().ifBlank { v }, 64).ifEmpty { v }
                            MochySkinSettingOption(value = v, label = l)
                        }
                        is JsonPrimitive -> {
                            val v = optElem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                            val l = MochyPlayerSkinParser.sanitizeText(v, 64).ifEmpty { v }
                            MochySkinSettingOption(value = v, label = l)
                        }
                        else -> null
                    }
                }.orEmpty()
            val rawMin = obj.flt("min")
            val rawMax = obj.flt("max")
            val rawStep = obj.flt("step")?.takeIf { it > 0f }
            val (safeMin, safeMax) =
                if (kind == MochySkinSettingKind.SLIDER) {
                    val lo = (rawMin ?: 0f).coerceIn(-1_000_000f, 1_000_000f)
                    val hiCandidate = (rawMax ?: maxOf(100f, lo + 1f)).coerceIn(-1_000_000f, 1_000_000f)
                    val hi = if (hiCandidate > lo && (hiCandidate - lo).isFinite()) hiCandidate else lo + 1f
                    lo to hi
                } else {
                    rawMin to rawMax
                }
            val safeDefault =
                if (kind == MochySkinSettingKind.SLIDER) {
                    val parsed = defaultVal.toFloatOrNull()?.takeIf { it.isFinite() }
                    if (parsed != null) defaultVal else (safeMin ?: 0f).toString()
                } else {
                    defaultVal.ifEmpty { options.firstOrNull()?.value ?: if (kind == MochySkinSettingKind.TOGGLE) "false" else "" }
                }
            byKey[key] =
                MochySkinSetting(
                    key = key,
                    label = label,
                    description = description,
                    kind = kind,
                    defaultValue = safeDefault,
                    options = options,
                    minValue = safeMin,
                    maxValue = safeMax,
                    step = rawStep,
                    rawType = rawType,
                )
        }
        return byKey.values.toList()
    }

    private fun parseCustomiseElement(elem: JsonElement): MochyCustomiseSpec? =
        when (elem) {
            is JsonArray -> {
                val keys =
                    elem
                        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        .distinct()
                if (keys.isEmpty()) null else MochyCustomiseSpec(title = "", settingKeys = keys)
            }
            is JsonObject -> {
                val title = MochyPlayerSkinParser.sanitizeText(elem.str("title").orEmpty(), 40)
                val keys =
                    (elem["settings"] as? JsonArray)
                        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        .orEmpty()
                MochyCustomiseSpec(title = title, settingKeys = keys)
            }
            else -> null
        }

    private fun parseMenuButtonSpec(elem: JsonElement): MochyMenuButtonSpec {
        val o = elem as? JsonObject
        val raw = (elem as? JsonPrimitive)?.contentOrNull ?: o?.str("side")
        val side =
            when (raw?.trim()?.lowercase()) {
                "start", "left" -> "start"
                "hidden", "none", "false", "off" -> "hidden"
                else -> "end"
            }
        val image = sanitizeRelativeAssetPath(o?.str("image") ?: o?.str("icon"))
        val imageOpen = sanitizeRelativeAssetPath(o?.str("imageOpen") ?: o?.str("iconOpen"))
        val rawColor = o?.str("color")
        val rawFill = o?.str("fill")
        val rawStrokeColor = o?.str("strokeColor")
        return MochyMenuButtonSpec(
            side = side,
            size = o?.flt("size")?.coerceIn(24f, 56f),
            corner = o?.flt("corner")?.coerceIn(0f, 28f),
            colorArgb = parseColorArgb(rawColor),
            colorToken = parseColorToken(rawColor),
            fillArgb = parseColorArgb(rawFill),
            fillToken = parseColorToken(rawFill),
            imagePath = image,
            imageOpenPath = imageOpen,
            imageScale = (o?.flt("imageScale") ?: 0.5f).coerceIn(0.2f, 1f),
            turns = o?.bool("turn") ?: (image == null),
            stroke = o?.flt("stroke")?.coerceIn(0f, 4f),
            strokeColorArgb = parseColorArgb(rawStrokeColor),
            strokeColorToken = parseColorToken(rawStrokeColor),
        )
    }

    private fun parseMenuStyle(obj: JsonObject): MochyMenuStyle {
        val rawLayout = (obj.str("layout") ?: obj.str("style"))?.trim()?.lowercase()
        val layout =
            when (rawLayout) {
                "pill", "pills", "bubble", "bubbles" -> "pill"
                "card", "panel", "sheet", "box" -> "card"
                "grid", "tiles" -> "grid"
                else -> "stack"
            }
        val rawFillStrings =
            when (val fillElem = obj["colors"] ?: obj["fill"] ?: obj["color"]) {
                is JsonArray -> fillElem.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }.take(6)
                is JsonPrimitive -> listOfNotNull(fillElem.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() })
                else -> emptyList()
            }
        val fillColors = rawFillStrings.mapNotNull(::parseColorArgb)
        val fillTokens = rawFillStrings.map { parseColorToken(it) ?: it }
        val rawActiveFill = obj.str("activeFill") ?: obj.str("active")
        val rawInk = obj.str("ink") ?: obj.str("iconColor")
        val rawLabelColor = obj.str("labelColor") ?: obj.str("textColor")
        val rawLabelFill = obj.str("labelFill")
        val rawStrokeColor = obj.str("strokeColor")
        return MochyMenuStyle(
            layout = layout,
            fillArgb = fillColors.firstOrNull(),
            fillColorsArgb = fillColors,
            fillTokens = fillTokens,
            activeFillArgb = parseColorArgb(rawActiveFill),
            activeFillToken = parseColorToken(rawActiveFill),
            inkArgb = parseColorArgb(rawInk),
            inkToken = parseColorToken(rawInk),
            labelColorArgb = parseColorArgb(rawLabelColor),
            labelColorToken = parseColorToken(rawLabelColor),
            labelFillArgb = parseColorArgb(rawLabelFill),
            labelFillToken = parseColorToken(rawLabelFill),
            stroke = obj.flt("stroke")?.coerceIn(0f, 6f),
            strokeColorArgb = parseColorArgb(rawStrokeColor),
            strokeColorToken = parseColorToken(rawStrokeColor),
            corner = obj.flt("corner")?.coerceIn(0f, 60f),
            itemSize = obj.flt("size")?.coerceIn(28f, 64f),
            gap = (obj.flt("gap") ?: 10f).coerceIn(0f, 28f),
            dim = (obj.flt("dim") ?: 0.72f).coerceIn(0f, 0.92f),
            showDefaults = obj.bool("showDefaults") ?: obj.bool("defaults") ?: true,
            atBottom = obj.bool("atBottom") ?: (obj.str("position")?.trim()?.lowercase() == "bottom"),
            columns = (obj.int("columns") ?: 2).coerceIn(2, 3),
            backdropBlur = (obj.flt("backdropBlur") ?: obj.flt("blur") ?: 0f).coerceIn(0f, 60f),
            glass =
                when (val g = obj["glass"]) {
                    is JsonPrimitive ->
                        when {
                            g.contentOrNull.equals("true", ignoreCase = true) -> 24f
                            else -> g.contentOrNull?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 60f) ?: 0f
                        }
                    is JsonObject -> (g.flt("blur") ?: 24f).coerceIn(0f, 60f)
                    else -> 0f
                },
            triggerIconPath = sanitizeRelativeAssetPath(obj.str("triggerIcon") ?: obj.str("icon")),
        )
    }

    private fun parseMenu(arr: JsonArray): List<MochyMenuItem> =
        arr
            .mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val title = MochyPlayerSkinParser.sanitizeText(obj.str("title").orEmpty(), 48)
                if (title.isEmpty()) return@mapNotNull null
                val setObj = obj["set"] as? JsonObject
                val rawAccent = obj.str("accent") ?: obj.str("color")
                MochyMenuItem(
                    title = title,
                    action = obj.str("action")?.trim()?.takeIf { it.isNotEmpty() },
                    sheet = obj.str("sheet")?.trim()?.takeIf { it.isNotEmpty() },
                    whenExpr = obj.str("when")?.trim()?.takeIf { it.isNotEmpty() },
                    iconPath = sanitizeRelativeAssetPath(obj.str("icon") ?: obj.str("image")),
                    accentArgb = parseColorArgb(rawAccent),
                    accentToken = parseColorToken(rawAccent),
                    page = (obj.str("page") ?: obj.str("sheetPage"))?.trim()?.lowercase()?.takeIf { SAFE_PAGE_ID_REGEX.matches(it) },
                    openSheet = obj.str("openSheet")?.trim()?.lowercase()?.takeIf { SAFE_PAGE_ID_REGEX.matches(it) },
                    toggleSetting = (obj.str("toggle") ?: obj.str("toggleSetting"))?.trim()?.takeIf { it.isNotEmpty() },
                    setFieldKey = setObj?.str("key")?.trim()?.takeIf { it.isNotEmpty() },
                    setFieldValue = setObj?.str("value")?.trim(),
                )
            }.take(MochySkinLimits.MAX_MENU_ITEMS)

    private fun parseBlurDirection(raw: String?): String? =
        when (normalizeKindKey(raw)) {
            "toptobottom", "down", "bottom", "fadein" -> "topToBottom"
            "bottomtotop", "up", "top", "fadeout" -> "bottomToTop"
            "radial", "center", "centre", "round" -> "radial"
            else -> null
        }

    private fun parseAspectRatio(elem: JsonElement?): Float? {
        val raw = (elem as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
        val sides = raw.split(':', '/')
        val ratio =
            if (sides.size == 2) {
                val w = sides[0].trim().toFloatOrNull()
                val h = sides[1].trim().toFloatOrNull()
                if (w != null && h != null && h > 0f) w / h else null
            } else {
                raw.toFloatOrNull()
            }
        return ratio?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.25f, 4f)
    }

    internal fun parseColorArgb(raw: String?): Long? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        val candidate = if (trimmed.startsWith("$") && '|' in trimmed) trimmed.substringAfter('|').trim() else trimmed
        when (candidate.lowercase()) {
            "ink", "white", "accent" -> return 0xFFFFFFFFL
            "inksoft", "muted" -> return 0xB3FFFFFFL
            "black" -> return 0xFF000000L
            "transparent", "none" -> return 0x00000000L
            "cover" -> return 0x33FFFFFFL
            "played" -> return 0x4DFFFFFFL
            "remaining" -> return 0x24FFFFFFL
            "chip" -> return 0x26FFFFFFL
        }
        val cleaned = candidate.removePrefix("#")
        return when {
            HEX_6_REGEX.matches(cleaned) -> {
                val rgb = cleaned.toLongOrNull(16) ?: return null
                0xFF000000L or rgb
            }
            HEX_8_REGEX.matches(cleaned) -> cleaned.toLongOrNull(16)
            else -> null
        }
    }

    internal fun parseColorToken(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("$")) return trimmed
        return when (trimmed.lowercase()) {
            "accent", "cover", "played", "remaining", "chip", "ink", "inksoft", "muted" -> trimmed.lowercase()
            else -> null
        }
    }

    private fun parseSettingRef(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (!trimmed.startsWith("$")) return null
        val key = trimmed.substring(1).substringBefore('|').trim()
        return key.takeIf { it.isNotEmpty() }
    }

    private fun parseScaleField(
        rawElem: JsonElement?,
        fallbackScale: Float,
        fallbackSettingKey: String?,
    ): Pair<Float, String?> =
        when (rawElem) {
            is JsonPrimitive -> {
                val num = rawElem.floatOrNull
                if (num != null && num.isFinite()) {
                    num.coerceIn(MochySkinLimits.MIN_SCALE, MochySkinLimits.MAX_SCALE) to null
                } else {
                    val ref = parseSettingRef(rawElem.contentOrNull)
                    if (ref != null) {
                        fallbackScale to ref
                    } else {
                        fallbackScale to fallbackSettingKey
                    }
                }
            }
            is JsonObject -> {
                val value = (rawElem.flt("value") ?: fallbackScale).coerceIn(MochySkinLimits.MIN_SCALE, MochySkinLimits.MAX_SCALE)
                val key = rawElem.str("setting")?.trim()?.takeIf { it.isNotEmpty() }
                value to key
            }
            else -> fallbackScale to fallbackSettingKey
        }

    private fun parseSettingOverrides(obj: JsonObject?): Map<String, String> {
        if (obj == null || obj.isEmpty()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for ((k, v) in obj) {
            val key = k.trim()
            val value = (v as? JsonPrimitive)?.contentOrNull?.trim() ?: continue
            if (key.isNotEmpty()) out[key] = value
        }
        return out
    }

    private fun parseGlass(elem: JsonElement?): MochyGlassSpec? =
        when (elem) {
            is JsonPrimitive -> {
                val blur =
                    elem.booleanOrNull?.let { if (it) 24f else null }
                        ?: elem.floatOrNull?.takeIf { it.isFinite() && it > 0f }
                        ?: return null
                // 1:1 SkinExtrasParser.kt:100 — primitive glass has `outline = false`.
                MochyGlassSpec(blur = blur.coerceIn(0f, 80f), outline = false)
            }
            is JsonObject -> {
                val blur = (elem.flt("blur") ?: elem.flt("radius") ?: 0f).coerceIn(0f, 80f)
                val tintArgb = parseColorArgb(elem.str("tint") ?: elem.str("color"))
                // 1:1 SkinExtrasParser.kt:112 — object glass defaults `outline = false`.
                val outline = elem.bool("outline") ?: false
                val bleed = elem.bool("bleed") ?: true
                val shaderPath = sanitizeRelativeAssetPath(elem.str("shader"))
                val dir = parseBlurDirection(elem.str("progressive") ?: elem.str("direction"))
                val ramp = (elem.flt("ramp") ?: 1f).coerceIn(0.1f, 1f)
                if (blur == 0f && tintArgb == null && !outline && shaderPath == null && dir == null) {
                    null
                } else {
                    MochyGlassSpec(
                        blur = blur,
                        tintArgb = tintArgb,
                        outline = outline,
                        bleed = bleed,
                        shaderPath = shaderPath,
                        direction = dir,
                        ramp = ramp,
                    )
                }
            }
            else -> null
        }

    private fun parseMediaList(elem: JsonElement?): List<String> =
        when (elem) {
            is JsonArray ->
                elem.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()?.takeIf { s -> s.isNotEmpty() } }
            is JsonPrimitive ->
                listOfNotNull(elem.contentOrNull?.trim()?.lowercase()?.takeIf { it.isNotEmpty() })
            else -> emptyList()
        }

    internal data class ViewBoxBounds(
        val minX: Float,
        val minY: Float,
        val width: Float,
        val height: Float,
    )

    internal fun parseViewBox(raw: String?): ViewBoxBounds {
        val defaultBounds = ViewBoxBounds(0f, 0f, 24f, 24f)
        val trimmed = raw?.trim() ?: return defaultBounds
        if (trimmed.isEmpty()) return defaultBounds
        val parts = trimmed.split(Regex("""[\s,]+""")).mapNotNull { it.toFloatOrNull() }.filter { it.isFinite() }
        return when (parts.size) {
            2 -> {
                val w = parts[0].takeIf { it > 0f } ?: return defaultBounds
                val h = parts[1].takeIf { it > 0f } ?: return defaultBounds
                ViewBoxBounds(0f, 0f, w.coerceIn(1f, 4096f), h.coerceIn(1f, 4096f))
            }
            4 -> {
                val w = parts[2].takeIf { it > 0f } ?: return defaultBounds
                val h = parts[3].takeIf { it > 0f } ?: return defaultBounds
                ViewBoxBounds(
                    parts[0].coerceIn(-2048f, 2048f),
                    parts[1].coerceIn(-2048f, 2048f),
                    w.coerceIn(1f, 4096f),
                    h.coerceIn(1f, 4096f),
                )
            }
            else -> defaultBounds
        }
    }

    internal fun sanitizeSvgPath(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        if (trimmed.isEmpty() || trimmed.length > MochySkinLimits.MAX_PATH_LENGTH) return null
        if (!SAFE_SVG_PATH_REGEX.matches(trimmed)) return null
        val cmdCount = SVG_CMD_REGEX.findAll(trimmed).count()
        if (cmdCount == 0 || cmdCount > MochySkinLimits.MAX_PATH_COMMANDS) return null
        return trimmed
    }

    internal fun sanitizeRelativeAssetPath(raw: String?): String? {
        val trimmed = raw?.trim()?.trimStart('/') ?: return null
        if (trimmed.isEmpty() || '\\' in trimmed || '\u0000' in trimmed) return null
        if (!SAFE_REL_PATH_REGEX.matches(trimmed)) return null
        val segments = trimmed.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it.startsWith("._") }) return null
        return segments.joinToString("/")
    }

    private fun sanitizeDisplayText(raw: String): String {
        val sb = StringBuilder(minOf(raw.length, MochySkinLimits.MAX_TEXT_LENGTH))
        for (ch in raw) {
            if (sb.length >= MochySkinLimits.MAX_TEXT_LENGTH) break
            val type = Character.getType(ch)
            val isBidiOrSep =
                type == Character.FORMAT.toInt() ||
                    type == Character.LINE_SEPARATOR.toInt() ||
                    type == Character.PARAGRAPH_SEPARATOR.toInt()
            if (ch.isISOControl() || isBidiOrSep) continue
            sb.append(ch)
        }
        return sb.toString()
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.flt(key: String): Float? =
        (this[key] as? JsonPrimitive)?.floatOrNull?.takeIf { it.isFinite() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.bool(key: String): Boolean? {
        val p = this[key] as? JsonPrimitive ?: return null
        p.booleanOrNull?.let { return it }
        return when (p.contentOrNull?.trim()?.lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
    }

    private fun isNonEmpty(element: JsonElement?): Boolean =
        when (element) {
            null -> false
            is JsonObject -> element.isNotEmpty()
            is JsonArray -> element.isNotEmpty()
            else -> element.toString() != "null" && element.toString() != "\"\""
        }
}
