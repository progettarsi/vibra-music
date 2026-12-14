/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.motion

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Static architecture guard tests protecting VIBRA's unified motion, haptics, and
 * `DESIGN.md §6` collapsible header invariants against future regressions.
 */
class VibraMotionArchitectureGuardTest {
    private fun mainKotlinRoot(): File {
        val candidates = listOf(File("src/main/kotlin"), File("app/src/main/kotlin"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/kotlin from ${File(".").absolutePath}")
    }

    private fun gmsKotlinRoot(): File? {
        val candidates = listOf(File("src/gms/kotlin"), File("app/src/gms/kotlin"))
        return candidates.firstOrNull { it.isDirectory }
    }

    private fun allSourceKotlinFiles(): List<File> {
        val roots = listOfNotNull(mainKotlinRoot(), gmsKotlinRoot())
        return roots
            .flatMap { root ->
                root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
            }.sortedBy { it.path }
    }

    private fun relativePath(file: File): String =
        file.path.replace('\\', '/').substringAfter("kotlin/")

    private fun stripComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            if (c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                out.append("\"\"\"")
                i += 3
                while (i < n) {
                    if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                        out.append("\"\"\"")
                        i += 3
                        break
                    }
                    out.append(source[i++])
                }
            } else if (c == '"') {
                out.append(c)
                i++
                while (i < n) {
                    val ch = source[i++]
                    out.append(ch)
                    if (ch == '\\' && i < n) {
                        out.append(source[i++])
                    } else if (ch == '"') {
                        break
                    }
                }
            } else if (c == '\'') {
                out.append(c)
                i++
                while (i < n) {
                    val ch = source[i++]
                    out.append(ch)
                    if (ch == '\\' && i < n) {
                        out.append(source[i++])
                    } else if (ch == '\'') {
                        break
                    }
                }
            } else if (c == '/' && i + 1 < n && source[i + 1] == '/') {
                i += 2
                while (i < n && source[i] != '\n') i++
            } else if (c == '/' && i + 1 < n && source[i + 1] == '*') {
                i += 2
                var depth = 1
                while (i < n && depth > 0) {
                    if (source[i] == '/' && i + 1 < n && source[i + 1] == '*') {
                        depth++
                        i += 2
                    } else if (source[i] == '*' && i + 1 < n && source[i + 1] == '/') {
                        depth--
                        i += 2
                    } else {
                        if (source[i] == '\n') out.append('\n')
                        i++
                    }
                }
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    @Test
    fun `never bypass system haptics setting with FLAG_IGNORE_GLOBAL_SETTING`() {
        val violations = mutableListOf<String>()
        for (file in allSourceKotlinFiles()) {
            val code = stripComments(file.readText())
            if (code.contains("FLAG_IGNORE_GLOBAL_SETTING")) {
                violations += relativePath(file)
            }
        }
        assertTrue(
            "FLAG_IGNORE_GLOBAL_SETTING is forbidden across the entire app module (use rememberVibraHaptics() instead). " +
                "Violations: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never use LocalHapticFeedback current directly outside VibraHaptics and MainActivity root provider`() {
        val allowed =
            setOf(
                "app/vibra/ui/haptics/VibraHaptics.kt",
                "moe/rukamori/archivetune/MainActivity.kt",
            )
        val violations = mutableListOf<String>()
        for (file in allSourceKotlinFiles()) {
            val rel = relativePath(file)
            if (rel in allowed) continue
            val code = stripComments(file.readText())
            if (code.contains("LocalHapticFeedback.current")) {
                violations += rel
            }
        }
        assertTrue(
            "UI files must use rememberVibraHaptics() instead of LocalHapticFeedback.current. " +
                "Violations: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun `never introduce legacy DampingRatioMediumBouncy springs or duplicate BlurFadeTransition`() {
        // Explicit allowlist: LyricsV2.kt uses intentional word-by-word expressive bounce with StiffnessHigh.
        val bouncyAllowlist =
            setOf(
                "moe/rukamori/archivetune/ui/component/LyricsV2.kt",
            )
        val bouncyViolations = mutableListOf<String>()
        val blurFadeViolations = mutableListOf<String>()

        for (file in allSourceKotlinFiles()) {
            val rel = relativePath(file)
            val code = stripComments(file.readText())
            if (rel !in bouncyAllowlist && code.contains("DampingRatioMediumBouncy")) {
                bouncyViolations += rel
            }
            if (code.contains("BlurFadeTransition")) {
                blurFadeViolations += rel
            }
        }

        assertTrue(
            "Legacy Spring.DampingRatioMediumBouncy is forbidden in active UI (use VibraMotion tokens). " +
                "Violations: $bouncyViolations",
            bouncyViolations.isEmpty(),
        )
        assertTrue(
            "Duplicate BlurFadeTransition is forbidden (use VibraAutoDjBlurCrossfade / VibraRevealTokens). " +
                "Violations: $blurFadeViolations",
            blurFadeViolations.isEmpty(),
        )
    }

    @Test
    fun `VibraCollapsibleHeader matches canonical DESIGN md section 6 physics and reduced motion`() {
        val headerFile = File(mainKotlinRoot(), "app/vibra/ui/components/VibraCollapsibleHeader.kt")
        val motionFile = File(mainKotlinRoot(), "app/vibra/ui/motion/VibraMotion.kt")
        assertTrue("VibraCollapsibleHeader.kt must exist", headerFile.isFile)
        assertTrue("VibraMotion.kt must exist", motionFile.isFile)

        val headerCode = stripComments(headerFile.readText())
        val motionCode = stripComments(motionFile.readText())

        assertTrue(
            "VibraCollapsibleHeader must use canonical dragResistance = 0.72f (DESIGN.md §6)",
            headerCode.contains("dragResistance: Float = 0.72f"),
        )
        assertTrue(
            "VibraCollapsibleHeader must use canonical snapThreshold = 0.34f (DESIGN.md §6)",
            headerCode.contains("snapThreshold: Float = 0.34f"),
        )
        assertTrue(
            "VibraCollapsibleHeader must respect rememberReducedMotion()",
            headerCode.contains("rememberReducedMotion()"),
        )
        assertTrue(
            "VibraCollapsibleHeader must delegate snap spring to VibraMotion.collapsibleSnapSpec(...)",
            headerCode.contains("VibraMotion.collapsibleSnapSpec("),
        )
        assertTrue(
            "VibraMotion.collapsibleSnapSpec must define canonical spring(dampingRatio = 0.90f, stiffness = 380f)",
            motionCode.contains("dampingRatio = 0.90f, stiffness = 380f"),
        )
    }
}
