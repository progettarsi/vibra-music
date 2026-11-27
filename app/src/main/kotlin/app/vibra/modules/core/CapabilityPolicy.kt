/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Deterministic capability policy that blocks UI/skin/surface and v1 audio-FX modifications
 * while preserving inert descriptors for future extension slots.
 */
object CapabilityPolicy {

    val UI_MANIFEST_KEYS: Set<String> = setOf(
        "look",
        "player",
        "players",
        "bar",
        "mini",
        "pages",
        "font",
        "glass",
        "floating",
        "background",
        "appBackground",
        "sheet",
        "menu",
        "sheets",
        "actions",
    )

    sealed interface PolicyDecision {
        data class Allowed(
            val activeCapabilities: Set<ModuleCapability>,
            val strippedUi: DeclaredUiExtension?,
            val strippedAudioFx: DeclaredAudioFx?,
        ) : PolicyDecision

        data class BlockedUiOnly(val extension: DeclaredUiExtension) : PolicyDecision
        data class BlockedAudioFxOnly(val fx: DeclaredAudioFx) : PolicyDecision
    }

    fun inspectManifest(
        root: JsonObject?,
        declaredCapabilities: Set<ModuleCapability>,
        hasSurfaceBridge: Boolean = false,
    ): PolicyDecision {
        val uiKeys = mutableSetOf<String>()
        var hasLook = ModuleCapability.UI_MODIFICATION in declaredCapabilities
        var hasSkinManifest = false

        if (root != null) {
            for (key in UI_MANIFEST_KEYS) {
                val value = root[key] ?: continue
                if (isNonEmptyJson(value)) {
                    uiKeys += key
                    if (key == "look") hasLook = true else hasSkinManifest = true
                }
            }
            val settings = root["settings"] as? JsonArray
            settings?.forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                if (isNonEmptyJson(obj["look"]) || isNonEmptyJson(obj["glass"])) {
                    uiKeys += "settings.look"
                    hasLook = true
                }
                val options = obj["options"] as? JsonArray
                options?.forEach { opt ->
                    val optObj = opt as? JsonObject ?: return@forEach
                    if (isNonEmptyJson(optObj["look"]) || isNonEmptyJson(optObj["glass"])) {
                        uiKeys += "settings.options.look"
                        hasLook = true
                    }
                }
            }
        }

        val strippedUi = if (hasLook || hasSkinManifest || hasSurfaceBridge || uiKeys.isNotEmpty()) {
            DeclaredUiExtension(
                hasLook = hasLook,
                hasSkinManifest = hasSkinManifest,
                hasSurfaceBridge = hasSurfaceBridge,
                rawKeys = uiKeys,
            )
        } else {
            null
        }

        val audioElement = root?.get("audio")?.takeIf(::isNonEmptyJson)
        val hasAudioFx = ModuleCapability.AUDIO_PROCESSOR in declaredCapabilities || audioElement != null
        val strippedAudioFx = if (hasAudioFx) {
            DeclaredAudioFx(rawAudioJson = audioElement?.toString())
        } else {
            null
        }

        val supported = declaredCapabilities.filterTo(linkedSetOf()) {
            it == ModuleCapability.AUDIO_SOURCE ||
                it == ModuleCapability.LYRICS ||
                it == ModuleCapability.METADATA
        }

        if (supported.isEmpty()) {
            if (strippedUi != null) return PolicyDecision.BlockedUiOnly(strippedUi)
            if (strippedAudioFx != null) return PolicyDecision.BlockedAudioFxOnly(strippedAudioFx)
        }

        return PolicyDecision.Allowed(
            activeCapabilities = supported,
            strippedUi = strippedUi,
            strippedAudioFx = strippedAudioFx,
        )
    }

    private fun isNonEmptyJson(element: JsonElement?): Boolean = when (element) {
        null -> false
        is JsonObject -> element.isNotEmpty()
        is JsonArray -> element.isNotEmpty()
        else -> element.toString() != "null" && element.toString() != "\"\""
    }
}
