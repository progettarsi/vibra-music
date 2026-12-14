/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.theme

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Anti-regression guardrail ensuring the entire app uses Solar Icons consistently:
 * 1. No Kotlin file imports or references `androidx.compose.material.icons`.
 * 2. `VibraIcons.kt`, `app.vibra.*`, and `moe.rukamori.archivetune.*` only reference `ic_solar_*`
 *    drawables (aside from explicitly allowlisted brand marks, covers, and illustrations).
 * 3. All `ic_solar_*.xml` drawables are 24dp vectors with no hardcoded `strokeAlpha`/`fillAlpha`.
 */
class VibraSolarIconsGuardTest {
    private val brandAndIllustrationAllowlist =
        setOf(
            "ic_vibra_wave_logo",
            "ic_vibra_logo",
            "ic_vibra_foreground",
            "ic_vibra_monochrome",
            "small_icon",
            "app_icon_small",
            "ic_spotify_mark",
            "spotify_icon",
            "vibra_liked_songs_cover",
            "vibra_onboarding_nature",
            "vibra_about_wave_01_chrome",
            "vibra_about_wave_02_lime",
            "vibra_about_wave_03_thermal",
            "vibra_about_wave_04_coral",
            "vibra_about_wave_05_pink",
            "discord",
            "github",
            "telegram",
            "anime_blank",
            "ic_music_placeholder",
        )

    private fun mainRoot(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main from workingDir=${File(".").absolutePath}")
    }

    private fun allKotlinFiles(): List<File> =
        File(mainRoot(), "kotlin")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    @Test
    fun noMaterialIconsImportsOrUsages() {
        val violations = mutableListOf<String>()
        for (file in allKotlinFiles()) {
            val text = file.readText()
            if (text.contains("androidx.compose.material.icons")) {
                violations += file.path
            }
        }
        assertTrue(
            "Found forbidden androidx.compose.material.icons references in: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun noNonSolarDrawablesInKotlin() {
        val regex = Regex("""R\.drawable\.([a-zA-Z0-9_]+)""")
        val violations = mutableListOf<String>()
        for (file in allKotlinFiles()) {
            val text = file.readText()
            for (match in regex.findAll(text)) {
                val name = match.groupValues[1]
                if (!name.startsWith("ic_solar_") && name !in brandAndIllustrationAllowlist) {
                    violations += "${file.name}:$name"
                }
            }
        }
        assertTrue(
            "Found non-Solar drawable references in Kotlin: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun solarVectorDrawablesAreNormalized() {
        val drawableDir = File(mainRoot(), "res/drawable")
        val solarFiles =
            drawableDir
                .listFiles { f -> f.isFile && f.name.startsWith("ic_solar_") && f.extension == "xml" }
                ?.toList()
                .orEmpty()
        assertTrue("Expected Solar drawable XMLs in ${drawableDir.path}", solarFiles.isNotEmpty())

        val violations = mutableListOf<String>()
        for (file in solarFiles) {
            val text = file.readText()
            if (!text.contains("""android:width="24dp"""") || !text.contains("""android:height="24dp"""")) {
                violations += "${file.name}: missing 24dp size"
            }
            if (text.contains("android:strokeAlpha") || text.contains("android:fillAlpha")) {
                violations += "${file.name}: hardcoded strokeAlpha/fillAlpha"
            }
        }
        assertTrue(
            "Found non-normalized ic_solar_* drawables: $violations",
            violations.isEmpty(),
        )
    }
}
