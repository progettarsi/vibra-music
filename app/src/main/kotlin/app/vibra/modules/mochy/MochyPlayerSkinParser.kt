/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy

import app.vibra.modules.mochy.skin.MochySkinLimits
import app.vibra.ui.player.MiniPlayerArtworkStyle
import app.vibra.ui.player.PlayerPlayButtonStyle
import app.vibra.ui.player.PlayerSeekBarStyle
import app.vibra.ui.player.PlayerStyleSpec
import app.vibra.ui.player.PlayerTransportButtonStyle
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Clean-room, pure-Kotlin declarative parser translating safe Mochy `manifest.json` player/look
 * fields into Vibra's immutable 120 Hz [PlayerStyleSpec] contract.
 *
 * Security & 120 Hz invariants:
 * - Pure data parsing only (zero DEX execution, zero `SurfaceBridge`, zero AGSL shaders, zero fonts).
 * - Rejects any player entry containing a `{"type": "surface"}` framebuffer block.
 * - Enforces hard bounds on raw JSON size, skin count, block nesting depth, and visited JSON nodes.
 * - Sanitizes all IDs, display labels, and hex colors before exposing them to Compose UI.
 */
object MochyPlayerSkinParser {
    const val MAX_MANIFEST_BYTES = MochySkinLimits.MAX_MANIFEST_BYTES
    const val MAX_SKINS_PER_MODULE = MochySkinLimits.MAX_SKINS_PER_MODULE
    const val MAX_BLOCK_DEPTH = MochySkinLimits.MAX_BLOCK_DEPTH
    const val MAX_VISITED_NODES = MochySkinLimits.MAX_TOTAL_NODES
    private const val MAX_ID_LENGTH = 64
    private const val MAX_NAME_LENGTH = 40
    private const val MAX_SUBTITLE_LENGTH = 80

    private val SAFE_ID_REGEX = Regex("""[^a-zA-Z0-9._-]""")
    private val HEX_6_REGEX = Regex("""^[0-9a-fA-F]{6}$""")
    private val HEX_8_REGEX = Regex("""^[0-9a-fA-F]{8}$""")

    /** Top-level Mochy UI/global keys intentionally ignored to protect Noir Moderno & 120 Hz. */
    private val IGNORED_TOP_LEVEL_KEYS =
        setOf(
            "pages",
            "appBackground",
            "background",
            "bar",
            "floating",
            "glass",
            "sheet",
            "actions",
        )

    data class ParseResult(
        val skins: List<PlayerStyleSpec>,
        val ignoredFeatures: Set<String>,
        val rejectedSurfaceCount: Int,
    ) {
        val hasValidSkins: Boolean get() = skins.isNotEmpty()
    }

    fun parse(
        moduleId: String,
        moduleName: String,
        author: String?,
        root: JsonObject?,
        rawByteSize: Int? = null,
    ): ParseResult {
        if (root == null) return ParseResult(emptyList(), emptySet(), 0)
        if (rawByteSize != null && rawByteSize > MAX_MANIFEST_BYTES) {
            return ParseResult(emptyList(), setOf("oversized"), 0)
        }

        val safeModId = sanitizeId(moduleId).ifEmpty { "mochy-skin" }
        val safeModName = sanitizeText(moduleName, MAX_NAME_LENGTH).ifEmpty { safeModId }
        val safeAuthor = author?.let { sanitizeText(it, MAX_NAME_LENGTH) }?.takeIf { it.isNotEmpty() }

        val ignored = linkedSetOf<String>()
        for (key in IGNORED_TOP_LEVEL_KEYS) {
            if (isNonEmpty(root[key])) ignored += key
        }
        if (isNonEmpty(root["audio"])) ignored += "audio"

        val lookObj = root["look"] as? JsonObject
        val miniObj = root["mini"] as? JsonObject
        val globalAccentArgb = parseSanitizedAccentArgb(lookObj?.string("accentColor") ?: lookObj?.string("accent_color"))
        val globalLookStyle = lookObj?.string("playerStyle") ?: lookObj?.string("player_style")
        val globalSliderStyle = lookObj?.string("sliderStyle") ?: lookObj?.string("progressStyle")
        val miniTraits = miniObj?.let(::inspectMini)

        val skins = mutableListOf<PlayerStyleSpec>()
        val seenSkinIds = hashSetOf<String>()
        var rejectedSurface = 0
        val budget = NodeBudget(MAX_VISITED_NODES)

        fun addUniqueSkin(spec: PlayerStyleSpec) {
            if (skins.size >= MAX_SKINS_PER_MODULE) return
            var candidate = spec
            if (candidate.id in seenSkinIds) {
                var suffix = 2
                while ("${spec.id}-$suffix" in seenSkinIds && suffix <= MAX_SKINS_PER_MODULE + 2) {
                    suffix++
                }
                candidate = spec.copy(id = "${spec.id}-$suffix")
            }
            if (seenSkinIds.add(candidate.id)) {
                skins += candidate
            }
        }

        // 1. Parse single `player: { ... }` object (and any `player.variants`/`substyles`) first (1:1 SkinPlayerParser.kt:19).
        val singlePlayer = root["player"] as? JsonObject
        if (singlePlayer != null && skins.size < MAX_SKINS_PER_MODULE && !budget.exhausted) {
            var baseHasDslLayout = false
            var baseDisplayName = safeModName
            var baseRejectedSurface = false
            when (
                val outcome =
                    parsePlayerObject(
                        safeModId = safeModId,
                        fallbackName = safeModName,
                        author = safeAuthor,
                        playerObj = singlePlayer,
                        fallbackSkinId = "default",
                        globalAccentArgb = globalAccentArgb,
                        globalLookStyle = globalLookStyle,
                        globalSliderStyle = globalSliderStyle,
                        miniTraits = miniTraits,
                        ignored = ignored,
                        budget = budget,
                    )
            ) {
                is PlayerParseOutcome.Skin -> {
                    baseHasDslLayout = outcome.spec.hasDslLayout
                    baseDisplayName = outcome.spec.displayName
                    addUniqueSkin(outcome.spec)
                }
                PlayerParseOutcome.RejectedSurface -> {
                    baseRejectedSurface = true
                    rejectedSurface++
                    ignored += "surface"
                }
                PlayerParseOutcome.Empty -> Unit
            }

            val variantsArray = (singlePlayer["variants"] as? JsonArray) ?: (singlePlayer["substyles"] as? JsonArray)
            if (variantsArray != null && !baseRejectedSurface) {
                val baseAccent =
                    parseSanitizedAccentArgb(
                        singlePlayer.string("accentColor") ?: singlePlayer.string("accent_color"),
                    ) ?: globalAccentArgb
                for ((index, elem) in variantsArray.withIndex()) {
                    if (skins.size >= MAX_SKINS_PER_MODULE || budget.exhausted) break
                    val variantObj = elem as? JsonObject ?: continue
                    when (
                        val vOutcome =
                            parsePlayerObject(
                                safeModId = safeModId,
                                fallbackName = "$baseDisplayName ${index + 2}",
                                author = safeAuthor,
                                playerObj = variantObj,
                                fallbackSkinId = "variant_${index + 1}",
                                globalAccentArgb = baseAccent,
                                globalLookStyle = globalLookStyle,
                                globalSliderStyle = globalSliderStyle,
                                miniTraits = miniTraits,
                                ignored = ignored,
                                budget = budget,
                                inheritedHasDslLayout = baseHasDslLayout,
                            )
                    ) {
                        is PlayerParseOutcome.Skin -> addUniqueSkin(vOutcome.spec)
                        PlayerParseOutcome.RejectedSurface -> {
                            rejectedSurface++
                            ignored += "surface"
                        }
                        PlayerParseOutcome.Empty -> Unit
                    }
                }
            }
        }

        // 2. Parse multi-player array (`players: [...]`) + any nested `players[i].variants`/`substyles`.
        val playersArray = root["players"] as? JsonArray
        if (playersArray != null) {
            for ((index, elem) in playersArray.withIndex()) {
                if (skins.size >= MAX_SKINS_PER_MODULE || budget.exhausted) break
                val playerObj = elem as? JsonObject ?: continue
                val fallbackParentName = if (playersArray.size == 1) safeModName else "$safeModName ${index + 1}"
                var parentHasDslLayout = false
                var parentDisplayName = fallbackParentName
                var parentRejectedSurface = false
                when (
                    val outcome =
                        parsePlayerObject(
                            safeModId = safeModId,
                            fallbackName = fallbackParentName,
                            author = safeAuthor,
                            playerObj = playerObj,
                            fallbackSkinId = "player_${index + 1}",
                            globalAccentArgb = globalAccentArgb,
                            globalLookStyle = globalLookStyle,
                            globalSliderStyle = globalSliderStyle,
                            miniTraits = miniTraits,
                            ignored = ignored,
                            budget = budget,
                        )
                ) {
                    is PlayerParseOutcome.Skin -> {
                        parentHasDslLayout = outcome.spec.hasDslLayout
                        parentDisplayName = outcome.spec.displayName
                        addUniqueSkin(outcome.spec)
                    }
                    PlayerParseOutcome.RejectedSurface -> {
                        parentRejectedSurface = true
                        rejectedSurface++
                        ignored += "surface"
                    }
                    PlayerParseOutcome.Empty -> Unit
                }

                val nestedVariants = (playerObj["variants"] as? JsonArray) ?: (playerObj["substyles"] as? JsonArray)
                if (nestedVariants != null && !parentRejectedSurface) {
                    val parentAccent =
                        parseSanitizedAccentArgb(
                            playerObj.string("accentColor") ?: playerObj.string("accent_color"),
                        ) ?: globalAccentArgb
                    for ((vIdx, vElem) in nestedVariants.withIndex()) {
                        if (skins.size >= MAX_SKINS_PER_MODULE || budget.exhausted) break
                        val variantObj = vElem as? JsonObject ?: continue
                        when (
                            val vOutcome =
                                parsePlayerObject(
                                    safeModId = safeModId,
                                    fallbackName = "$parentDisplayName ${vIdx + 2}",
                                    author = safeAuthor,
                                    playerObj = variantObj,
                                    fallbackSkinId = "variant_${vIdx + 1}",
                                    globalAccentArgb = parentAccent,
                                    globalLookStyle = globalLookStyle,
                                    globalSliderStyle = globalSliderStyle,
                                    miniTraits = miniTraits,
                                    ignored = ignored,
                                    budget = budget,
                                    inheritedHasDslLayout = parentHasDslLayout,
                                )
                        ) {
                            is PlayerParseOutcome.Skin -> addUniqueSkin(vOutcome.spec)
                            PlayerParseOutcome.RejectedSurface -> {
                                rejectedSurface++
                                ignored += "surface"
                            }
                            PlayerParseOutcome.Empty -> Unit
                        }
                    }
                }
            }
        }

        // Fail-closed security scan of module-defined `sheets` for hidden `surface` blocks.
        val sheetsObj = root["sheets"] as? JsonObject
        if (sheetsObj != null && !budget.exhausted) {
            for ((_, sheetElem) in sheetsObj) {
                if (budget.exhausted) break
                val sheetSignals = BlockSignals()
                scanSubPageSecurity(sheetElem, sheetSignals, ignored, budget)
                if (sheetSignals.hasSurfaceBlock) {
                    rejectedSurface++
                    ignored += "surface"
                }
                if (sheetSignals.truncatedByCap) {
                    ignored += "truncated"
                }
            }
        }

        // 3. Fallback: look-only manifest specifying player/slider/accent traits (fail-closed on surface or truncation).
        if (skins.isEmpty() && rejectedSurface == 0 && "truncated" !in ignored && lookObj != null) {
            val hasPlayerHint =
                !globalLookStyle.isNullOrBlank() ||
                    !globalSliderStyle.isNullOrBlank() ||
                    globalAccentArgb != null
            if (hasPlayerHint) {
                val base = mapLookPresetHint(globalLookStyle)
                val seekBar = mapSeekBarStyle(globalSliderStyle) ?: base.seekBarStyle
                val playButton =
                    when {
                        globalAccentArgb != null && base.playButtonStyle == PlayerPlayButtonStyle.CIRCLE_CONTRAST ->
                            PlayerPlayButtonStyle.CIRCLE_ACCENT
                        else -> base.playButtonStyle
                    }
                val miniStyle = miniTraits?.miniStyle ?: base.miniPlayerArtworkStyle
                val skinId = "${PlayerStyleSpec.MOCHY_PREFIX}$safeModId:look"
                val subtitle = safeAuthor.orEmpty()
                addUniqueSkin(
                    PlayerStyleSpec(
                        id = skinId,
                        seekBarStyle = seekBar,
                        playButtonStyle = playButton,
                        miniPlayerArtworkStyle = miniStyle,
                        morphPlayPauseIcon = true,
                        transportButtonStyle = base.transportButtonStyle,
                        fixedAccentColorArgb = globalAccentArgb,
                        displayName = safeModName,
                        subtitle = subtitle,
                        sourceModuleId = safeModId,
                    ),
                )
            }
        }

        return ParseResult(
            skins = skins,
            ignoredFeatures = ignored,
            rejectedSurfaceCount = rejectedSurface,
        )
    }

    private sealed interface PlayerParseOutcome {
        data class Skin(val spec: PlayerStyleSpec) : PlayerParseOutcome
        data object RejectedSurface : PlayerParseOutcome
        data object Empty : PlayerParseOutcome
    }

    private class NodeBudget(private var remaining: Int) {
        val exhausted: Boolean get() = remaining <= 0
        fun take(): Boolean {
            if (remaining <= 0) return false
            remaining--
            return true
        }
    }

    private data class MiniTraits(
        val miniStyle: MiniPlayerArtworkStyle?,
    )

    private class BlockSignals {
        var hasKnownPlayerBlock = false
        var hasSurfaceBlock = false
        var truncatedByCap = false
        var seekBarStyle: PlayerSeekBarStyle? = null
        var playButtonStyle: PlayerPlayButtonStyle? = null
        var transportButtonStyle: PlayerTransportButtonStyle? = null
        var miniStyle: MiniPlayerArtworkStyle? = null
        var accentArgb: Long? = null
    }

    private fun parsePlayerObject(
        safeModId: String,
        fallbackName: String,
        author: String?,
        playerObj: JsonObject,
        fallbackSkinId: String,
        globalAccentArgb: Long?,
        globalLookStyle: String?,
        globalSliderStyle: String?,
        miniTraits: MiniTraits?,
        ignored: MutableSet<String>,
        budget: NodeBudget,
        inheritedHasDslLayout: Boolean = false,
    ): PlayerParseOutcome {
        if (!budget.take()) return PlayerParseOutcome.Empty

        inspectBackgroundForIgnored(playerObj["background"], ignored, depth = 0, budget = budget)

        val signals = BlockSignals()
        signals.accentArgb =
            parseSanitizedAccentArgb(
                playerObj.string("accentColor") ?: playerObj.string("accent_color"),
            )

        val headerSignals = BlockSignals()
        scanBlockContainer(playerObj["header"], headerSignals, ignored, budget)
        if (headerSignals.hasSurfaceBlock) signals.hasSurfaceBlock = true
        if (headerSignals.truncatedByCap) signals.truncatedByCap = true

        val blocks = playerObj["blocks"] as? JsonArray
        val hasDslBlocks = blocks != null && blocks.isNotEmpty()
        if (blocks != null && !signals.hasSurfaceBlock && !signals.truncatedByCap) {
            walkBlocks(blocks, depth = 0, signals = signals, ignored = ignored, budget = budget)
        }
        if (!signals.hasSurfaceBlock && !signals.truncatedByCap) {
            scanSubPageSecurity(playerObj["lyricsPage"], signals, ignored, budget)
        }
        if (!signals.hasSurfaceBlock && !signals.truncatedByCap) {
            scanSubPageSecurity(playerObj["queuePage"], signals, ignored, budget)
        }

        if (signals.hasSurfaceBlock) {
            return PlayerParseOutcome.RejectedSurface
        }
        // Fail-closed: never emit a skin from a partially traversed block tree (a trailing
        // `{"type":"surface"}` block past the depth/node cap must not bypass rejection).
        if (signals.truncatedByCap) {
            ignored += "truncated"
            return PlayerParseOutcome.Empty
        }

        val playerStyleHint = playerObj.string("style") ?: playerObj.string("playerStyle") ?: globalLookStyle
        val sliderHint = playerObj.string("progressStyle") ?: playerObj.string("sliderStyle") ?: globalSliderStyle
        val effectiveAccent = signals.accentArgb ?: globalAccentArgb
        val hasDirectHint =
            signals.hasKnownPlayerBlock ||
                inheritedHasDslLayout ||
                !playerStyleHint.isNullOrBlank() ||
                !sliderHint.isNullOrBlank() ||
                effectiveAccent != null

        if (!hasDirectHint) {
            return PlayerParseOutcome.Empty
        }

        val base = mapLookPresetHint(playerStyleHint)
        val seekBar = signals.seekBarStyle ?: mapSeekBarStyle(sliderHint) ?: base.seekBarStyle
        val transport = signals.transportButtonStyle ?: base.transportButtonStyle
        val playButton =
            signals.playButtonStyle
                ?: when {
                    transport == PlayerTransportButtonStyle.PLAIN_GLYPH -> PlayerPlayButtonStyle.PLAIN_GLYPH
                    effectiveAccent != null && base.playButtonStyle == PlayerPlayButtonStyle.CIRCLE_CONTRAST ->
                        PlayerPlayButtonStyle.CIRCLE_ACCENT
                    else -> base.playButtonStyle
                }
        val miniStyle =
            miniTraits?.miniStyle
                ?: signals.miniStyle
                ?: if (playButton == PlayerPlayButtonStyle.COOKIE_ACCENT) {
                    MiniPlayerArtworkStyle.COOKIE_SPINNING
                } else {
                    MiniPlayerArtworkStyle.CIRCLE_STATIC
                }

        val rawName = playerObj.string("name")?.takeIf { it.isNotBlank() } ?: fallbackName
        val displayName = sanitizeText(rawName, MAX_NAME_LENGTH).ifEmpty { fallbackName }
        val rawSkinId = playerObj.string("id")?.takeIf { it.isNotBlank() } ?: rawName
        val safeSkinId = sanitizeId(rawSkinId).ifEmpty { fallbackSkinId }
        val fullId = "${PlayerStyleSpec.MOCHY_PREFIX}$safeModId:$safeSkinId"
        val subtitle = author.orEmpty()

        return PlayerParseOutcome.Skin(
            PlayerStyleSpec(
                id = fullId,
                seekBarStyle = seekBar,
                playButtonStyle = playButton,
                miniPlayerArtworkStyle = miniStyle,
                morphPlayPauseIcon = true,
                transportButtonStyle = transport,
                fixedAccentColorArgb = effectiveAccent,
                displayName = displayName,
                subtitle = subtitle,
                sourceModuleId = safeModId,
                hasDslLayout = hasDslBlocks || inheritedHasDslLayout,
            ),
        )
    }

    private fun walkBlocks(
        blocks: JsonArray,
        depth: Int,
        signals: BlockSignals,
        ignored: MutableSet<String>,
        budget: NodeBudget,
    ) {
        if (depth > MAX_BLOCK_DEPTH) {
            signals.truncatedByCap = true
            return
        }
        if (budget.exhausted) {
            signals.truncatedByCap = true
            return
        }
        for (elem in blocks) {
            if (!budget.take()) {
                signals.truncatedByCap = true
                return
            }
            val obj = elem as? JsonObject ?: continue
            val type = obj.string("type")?.trim()?.lowercase().orEmpty()
            when (type) {
                "surface" -> {
                    signals.hasSurfaceBlock = true
                    return
                }
                "progress", "seek", "seekbar", "slider" -> {
                    signals.hasKnownPlayerBlock = true
                    mapSeekBarStyle(obj.string("style"))?.let { signals.seekBarStyle = it }
                        ?: run {
                            if (signals.seekBarStyle == null) signals.seekBarStyle = PlayerSeekBarStyle.APPLE_LINE
                        }
                    if (signals.accentArgb == null) {
                        signals.accentArgb = parseSanitizedAccentArgb(obj.string("color"))
                    }
                }
                "controls", "transport" -> {
                    signals.hasKnownPlayerBlock = true
                    when (obj.string("style")?.trim()?.lowercase()) {
                        "plain", "minimal", "borderless", "transparent", "glyph" -> {
                            signals.transportButtonStyle = PlayerTransportButtonStyle.PLAIN_GLYPH
                            if (signals.playButtonStyle == null) {
                                signals.playButtonStyle = PlayerPlayButtonStyle.PLAIN_GLYPH
                            }
                        }
                        "glass", "pills", "circle", "filled" -> {
                            signals.transportButtonStyle = PlayerTransportButtonStyle.GLASS_CIRCLE
                        }
                    }
                }
                "play", "playpause" -> {
                    signals.hasKnownPlayerBlock = true
                    val shape = (obj.string("shape") ?: obj.string("style"))?.trim()?.lowercase()
                    when (shape) {
                        "cookie", "scallop", "flower" -> signals.playButtonStyle = PlayerPlayButtonStyle.COOKIE_ACCENT
                        "plain", "minimal", "glyph", "none" -> signals.playButtonStyle = PlayerPlayButtonStyle.PLAIN_GLYPH
                        "circle", "round", "pill" -> {
                            val wantsAccent = obj.string("color") != null || obj.bool("accent") == true
                            signals.playButtonStyle =
                                if (wantsAccent) PlayerPlayButtonStyle.CIRCLE_ACCENT else PlayerPlayButtonStyle.CIRCLE_CONTRAST
                        }
                    }
                    if (signals.accentArgb == null) {
                        signals.accentArgb = parseSanitizedAccentArgb(obj.string("color"))
                    }
                }
                "cover", "artwork" -> {
                    signals.hasKnownPlayerBlock = true
                    val shape = obj.string("shape")?.trim()?.lowercase()
                    val spin = obj.bool("spin")
                    when {
                        shape == "cookie" -> signals.miniStyle = MiniPlayerArtworkStyle.COOKIE_SPINNING
                        shape == "circle" || spin == false -> signals.miniStyle = MiniPlayerArtworkStyle.CIRCLE_STATIC
                    }
                }
                "title", "artist", "meta", "lyrics", "bottombar", "control", "button" -> {
                    signals.hasKnownPlayerBlock = true
                    inspectActionBlock(obj, signals)
                }
                "shader", "path", "shape", "image", "volume", "queue", "time", "blur" -> {
                    signals.hasKnownPlayerBlock = true
                }
                "visualizer" -> ignored += "visualizer"
                "row", "column", "stack", "box", "group", "scroll" -> {
                    inspectActionBlock(obj, signals)
                    val nested = obj["blocks"] as? JsonArray
                    if (nested != null) {
                        walkBlocks(nested, depth + 1, signals, ignored, budget)
                        if (signals.hasSurfaceBlock || signals.truncatedByCap) return
                    }
                }
                else -> {
                    // Traverse nested blocks even on unrecognized container types so `surface` cannot hide inside them.
                    val nested = obj["blocks"] as? JsonArray
                    if (nested != null) {
                        walkBlocks(nested, depth + 1, signals, ignored, budget)
                        if (signals.hasSurfaceBlock || signals.truncatedByCap) return
                    }
                }
            }
        }
    }

    private fun scanSubPageSecurity(
        subPage: JsonElement?,
        signals: BlockSignals,
        ignored: MutableSet<String>,
        budget: NodeBudget,
    ) {
        val subSignals = BlockSignals()
        when (subPage) {
            is JsonObject -> {
                scanBlockContainer(subPage["header"], subSignals, ignored, budget)
                if (!subSignals.hasSurfaceBlock && !subSignals.truncatedByCap) {
                    scanBlockContainer(subPage["blocks"], subSignals, ignored, budget)
                }
            }
            is JsonArray -> walkBlocks(subPage, depth = 0, signals = subSignals, ignored = ignored, budget = budget)
            else -> return
        }
        if (subSignals.hasSurfaceBlock) signals.hasSurfaceBlock = true
        if (subSignals.truncatedByCap) signals.truncatedByCap = true
    }

    private fun scanBlockContainer(
        container: JsonElement?,
        signals: BlockSignals,
        ignored: MutableSet<String>,
        budget: NodeBudget,
    ) {
        when (container) {
            is JsonArray -> walkBlocks(container, depth = 0, signals = signals, ignored = ignored, budget = budget)
            is JsonObject -> walkBlocks(JsonArray(listOf(container)), depth = 0, signals = signals, ignored = ignored, budget = budget)
            else -> Unit
        }
    }

    private fun inspectActionBlock(
        obj: JsonObject,
        signals: BlockSignals,
    ) {
        val action = obj.string("action")?.trim()?.lowercase() ?: return
        when (action) {
            "playpause", "play" -> {
                signals.hasKnownPlayerBlock = true
                val fillArgb = parseSanitizedAccentArgb(obj.string("fill") ?: obj.string("color"))
                if (fillArgb != null) {
                    if (signals.accentArgb == null) signals.accentArgb = fillArgb
                    if (signals.playButtonStyle == null) {
                        val r = ((fillArgb shr 16) and 0xFF).toInt()
                        val g = ((fillArgb shr 8) and 0xFF).toInt()
                        val b = (fillArgb and 0xFF).toInt()
                        val nearWhite = r >= 230 && g >= 230 && b >= 230
                        signals.playButtonStyle =
                            if (nearWhite) PlayerPlayButtonStyle.CIRCLE_CONTRAST else PlayerPlayButtonStyle.CIRCLE_ACCENT
                    }
                }
            }
            "next", "previous", "like", "shuffle", "repeat" -> {
                signals.hasKnownPlayerBlock = true
            }
        }
    }

    private fun inspectMini(miniObj: JsonObject): MiniTraits {
        val shape = miniObj.string("shape")?.trim()?.lowercase()
        val spin = miniObj.bool("spin")
        val style =
            when {
                shape == "cookie" -> MiniPlayerArtworkStyle.COOKIE_SPINNING
                shape == "circle" || spin == false -> MiniPlayerArtworkStyle.CIRCLE_STATIC
                else -> null
            }
        return MiniTraits(miniStyle = style)
    }

    private fun inspectBackgroundForIgnored(
        bg: JsonElement?,
        ignored: MutableSet<String>,
        depth: Int = 0,
        budget: NodeBudget,
    ) {
        if (depth > MAX_BLOCK_DEPTH || !budget.take()) return
        when (bg) {
            is JsonObject -> {
                val type = bg.string("type")?.trim()?.lowercase()
                if (type == "image") ignored += "background"
            }
            is JsonArray -> {
                for (elem in bg) {
                    if (budget.exhausted) return
                    inspectBackgroundForIgnored(elem, ignored, depth + 1, budget)
                }
            }
            else -> Unit
        }
    }

    private fun mapSeekBarStyle(raw: String?): PlayerSeekBarStyle? =
        when (raw?.trim()?.lowercase()) {
            "wavy", "wave", "squiggly", "expressive", "m3", "vibra" -> PlayerSeekBarStyle.WAVY_VIBRA
            "pill", "apple", "capsule", "bar", "thick", "filled" -> PlayerSeekBarStyle.APPLE_LINE
            "line", "slim", "thin", "classic", "dot", "slider", "minimal", "normal" -> PlayerSeekBarStyle.SLIM_LINE
            else -> null
        }

    private fun mapLookPresetHint(raw: String?): PlayerStyleSpec =
        when (raw?.trim()?.lowercase()) {
            "minimal", "plain", "clean", "poster", "editorial" ->
                PlayerStyleSpec.Classic.copy(
                    seekBarStyle = PlayerSeekBarStyle.SLIM_LINE,
                    playButtonStyle = PlayerPlayButtonStyle.PLAIN_GLYPH,
                    transportButtonStyle = PlayerTransportButtonStyle.PLAIN_GLYPH,
                    miniPlayerArtworkStyle = MiniPlayerArtworkStyle.CIRCLE_STATIC,
                )
            "apple", "classic", "simple", "modern", "ipod", "tape", "vinyl" ->
                PlayerStyleSpec.Classic.copy(
                    seekBarStyle = PlayerSeekBarStyle.APPLE_LINE,
                    playButtonStyle = PlayerPlayButtonStyle.CIRCLE_CONTRAST,
                    miniPlayerArtworkStyle = MiniPlayerArtworkStyle.CIRCLE_STATIC,
                )
            "flagship", "vibrant", "expressive", "vibra" ->
                PlayerStyleSpec.Vibra
            else -> PlayerStyleSpec.Classic
        }

    /**
     * Parses `#RRGGBB` / `#AARRGGBB` into an opaque ARGB Long (`0xFFRRGGBB`), rejecting invalid
     * tokens and lifting ultra-dark colors slightly so they remain visible on Noir backgrounds.
     */
    internal fun parseSanitizedAccentArgb(raw: String?): Long? {
        val cleaned = raw?.trim()?.removePrefix("#") ?: return null
        val rgb =
            when {
                HEX_6_REGEX.matches(cleaned) -> cleaned.toLongOrNull(16) ?: return null
                HEX_8_REGEX.matches(cleaned) -> {
                    val argb = cleaned.toLongOrNull(16) ?: return null
                    val alpha = ((argb shr 24) and 0xFF).toInt()
                    // Ignore transparent / near-invisible hit-target fills like #00000000.
                    if (alpha < 0x40) return null
                    argb and 0x00FFFFFFL
                }
                else -> return null
            }
        val r = ((rgb shr 16) and 0xFF).toInt()
        val g = ((rgb shr 8) and 0xFF).toInt()
        val b = (rgb and 0xFF).toInt()
        // Reject near-black / invisible accents on dark Noir surfaces by gently lifting floor.
        val maxCh = maxOf(r, g, b)
        val (nr, ng, nb) =
            if (maxCh < 72) {
                val lift = 72 - maxCh
                Triple((r + lift).coerceAtMost(255), (g + lift).coerceAtMost(255), (b + lift).coerceAtMost(255))
            } else {
                Triple(r, g, b)
            }
        return 0xFF000000L or ((nr.toLong() and 0xFF) shl 16) or ((ng.toLong() and 0xFF) shl 8) or (nb.toLong() and 0xFF)
    }

    internal fun sanitizeId(raw: String): String =
        raw.trim()
            .lowercase()
            .replace(SAFE_ID_REGEX, "-")
            .trim('-', '.')
            .take(MAX_ID_LENGTH)

    internal fun sanitizeText(
        raw: String,
        maxLength: Int,
    ): String {
        val sb = StringBuilder(minOf(raw.length, maxLength))
        for (ch in raw) {
            if (sb.length >= maxLength) break
            val type = Character.getType(ch)
            val isBidiOrSeparator =
                type == Character.FORMAT.toInt() ||
                    type == Character.LINE_SEPARATOR.toInt() ||
                    type == Character.PARAGRAPH_SEPARATOR.toInt()
            val isControl = ch.isISOControl()
            if (isControl || isBidiOrSeparator) continue
            sb.append(ch)
        }
        return sb.toString().trim().replace(Regex("""\s{2,}"""), " ")
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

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
