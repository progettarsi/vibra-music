/*
 * Vibra (2026) — deterministic JVM unit tests for VibraPlayerSkinRegistry lifecycle and isolation.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules

import app.vibra.modules.core.DeclaredUiExtension
import app.vibra.modules.core.VibraPlayerSkinRegistry
import app.vibra.ui.player.MiniPlayerArtworkStyle
import app.vibra.ui.player.PlayerPlayButtonStyle
import app.vibra.ui.player.PlayerSeekBarStyle
import app.vibra.ui.player.PlayerStyleSpec
import app.vibra.ui.player.PlayerTransportButtonStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraPlayerSkinRegistryTest {
    private fun skin(
        moduleId: String,
        skinKey: String,
        name: String,
    ): PlayerStyleSpec =
        PlayerStyleSpec(
            id = "${PlayerStyleSpec.MOCHY_PREFIX}$moduleId:$skinKey",
            seekBarStyle = PlayerSeekBarStyle.SLIM_LINE,
            playButtonStyle = PlayerPlayButtonStyle.CIRCLE_ACCENT,
            miniPlayerArtworkStyle = MiniPlayerArtworkStyle.CIRCLE_STATIC,
            morphPlayPauseIcon = true,
            transportButtonStyle = PlayerTransportButtonStyle.GLASS_CIRCLE,
            fixedAccentColorArgb = 0xFF1DB954L,
            displayName = name,
            subtitle = "Test skin",
            sourceModuleId = moduleId,
        )

    private fun ext(vararg specs: PlayerStyleSpec): DeclaredUiExtension =
        DeclaredUiExtension(
            hasLook = false,
            hasSkinManifest = true,
            hasSurfaceBridge = false,
            playerSkins = specs.toList(),
        )

    @Test
    fun `registers, toggles enable state, replaces, and unregisters module skins cleanly`() {
        val registry = VibraPlayerSkinRegistry.inMemoryForTest()
        assertTrue(registry.isEnabled)
        assertTrue(registry.skins.value.isEmpty())

        val s1 = skin("modA", "clean", "Clean")
        val s2 = skin("modB", "minimal", "Minimal")
        registry.register("modA", ext(s1))
        registry.register("modB", ext(s2))
        assertEquals(listOf(s1, s2), registry.skins.value)
        assertEquals(listOf(s1), registry.skinsForModule("modA"))

        // Disabling modA hides its skins from active list while preserving module metadata.
        registry.setModuleEnabled("modA", false)
        assertEquals(listOf(s2), registry.skins.value)
        assertEquals(listOf(s1), registry.skinsForModule("modA"))

        // Atomic registration with enabled = false exposes zero transient flash in active skins.
        val s1v2 = skin("modA", "clean", "Clean v2")
        registry.register("modA", ext(s1v2), enabled = false)
        assertEquals(listOf(s2), registry.skins.value)

        // Re-enabling exposes the updated skin.
        registry.setModuleEnabled("modA", true)
        assertEquals(listOf(s1v2, s2), registry.skins.value)

        // Reconciling active module IDs prunes stale cached modules.
        registry.reconcileModules(setOf("modB"))
        assertEquals(listOf(s2), registry.skins.value)
        assertTrue(registry.skinsForModule("modA").isEmpty())

        // Unregister removes remaining module cleanly.
        registry.unregister("modB")
        assertTrue(registry.skins.value.isEmpty())
        assertTrue(registry.skinsForModule("modB").isEmpty())
    }

    @Test
    fun `registering an extension without declarative skins unregisters prior skins for that module`() {
        val registry = VibraPlayerSkinRegistry.inMemoryForTest()
        val s1 = skin("modA", "clean", "Clean")
        registry.register("modA", ext(s1))
        assertEquals(1, registry.skins.value.size)

        registry.register("modA", DeclaredUiExtension(hasLook = true, hasSkinManifest = false, hasSurfaceBridge = false))
        assertTrue(registry.skins.value.isEmpty())
    }

    @Test
    fun `cache roundtrip preserves specs and never overwrites newer live mutations`() {
        val writer = VibraPlayerSkinRegistry.inMemoryForTest()
        val s1 = skin("modA", "clean", "Clean")
        val s2 = skin("modB", "minimal", "Minimal")
        writer.register("modA", ext(s1))
        writer.register("modB", ext(s2))
        writer.setModuleEnabled("modB", false)
        val cachedJson = writer.encodeCacheForTest()

        // Simulate cold-start hydration racing with a live unregister on modA.
        val reader = VibraPlayerSkinRegistry.inMemoryForTest()
        reader.unregister("modA")
        reader.hydrateFromCacheJsonForTest(cachedJson)
        assertTrue("Stale cache must not resurrect unregistered modA", reader.skinsForModule("modA").isEmpty())
        assertEquals(listOf(s2), reader.skinsForModule("modB"))
        assertTrue("Disabled modB must stay hidden from active skins", reader.skins.value.isEmpty())

        // Clean hydration restores enabled modA cleanly.
        val freshReader = VibraPlayerSkinRegistry.inMemoryForTest()
        freshReader.hydrateFromCacheJsonForTest(cachedJson)
        assertEquals(listOf(s1), freshReader.skins.value)
    }

    @Test
    fun `beta flag off stays fail-closed across hydration and registration with zero flash`() {
        val writer = VibraPlayerSkinRegistry.inMemoryForTest(betaEnabled = true)
        val s1 = skin("modA", "clean", "Clean")
        writer.register("modA", ext(s1), enabled = true)
        val cachedJson = writer.encodeCacheForTest()

        // Cold-start registry with beta OFF must expose zero skins both before and after hydration/registration.
        val gated = VibraPlayerSkinRegistry.inMemoryForTest(betaEnabled = false)
        gated.hydrateFromCacheJsonForTest(cachedJson)
        assertTrue("Hydration with beta OFF must expose zero skins", gated.skins.value.isEmpty())
        assertEquals(null, gated.peekDslDocument("modA"))

        val s2 = skin("modB", "neon", "Neon")
        gated.register("modB", ext(s2), enabled = true)
        assertTrue("Registering skins while beta OFF must still expose zero skins", gated.skins.value.isEmpty())

        // Enabling beta exposes active skins; turning beta OFF clears them immediately.
        gated.setBetaEnabled(true)
        assertEquals(listOf(s1, s2), gated.skins.value)

        gated.setBetaEnabled(false)
        assertTrue("Disabling beta must immediately hide all skins", gated.skins.value.isEmpty())
    }
}
