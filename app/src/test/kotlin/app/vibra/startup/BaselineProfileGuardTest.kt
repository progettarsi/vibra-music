/*
 * Vibra (2026) — Guard test protecting Release Baseline Profile integrity (HRF syntax, LF endings,
 * and mandatory 120 Hz hot-path coverage). GPL-3.0 License.
 * Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */
package app.vibra.startup

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaselineProfileGuardTest {
    private fun baselineProfileFile(): File {
        val candidates =
            listOf(
                File("src/main/baseline-prof.txt"),
                File("app/src/main/baseline-prof.txt"),
            )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate app/src/main/baseline-prof.txt from ${File(".").absolutePath}")
    }

    private fun startupProfileFile(): File {
        val candidates =
            listOf(
                File("src/main/startup-prof.txt"),
                File("app/src/main/startup-prof.txt"),
            )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate app/src/main/startup-prof.txt from ${File(".").absolutePath}")
    }

    @Test
    fun `release baseline profile exists, uses LF endings, and has valid HRF rules`() {
        val file = baselineProfileFile()
        val raw = file.readText(Charsets.UTF_8)
        assertFalse("app/src/main/baseline-prof.txt must use LF line endings (no CRLF).", raw.contains("\r\n"))

        val rules =
            raw
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toList()
        assertTrue("Expected at least 20 HRF rules in baseline-prof.txt, found ${rules.size}.", rules.size >= 20)

        val validRuleRegex = Regex("""^[HSP]*L[A-Za-z0-9_/$*-]+;(?:->.+)?$""")
        val malformed = rules.filterNot { validRuleRegex.matches(it) }
        assertTrue("Malformed HRF rules in baseline-prof.txt: $malformed", malformed.isEmpty())
    }

    @Test
    fun `release baseline profile covers mandatory startup, playback, motion, and blur hot paths`() {
        val rules =
            baselineProfileFile()
                .readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toSet()

        val requiredAnchors =
            listOf(
                "HSPLapp/vibra/ui/**;->**(**)**",
                "HSPLapp/vibra/playback/**;->**(**)**",
                "HSPLapp/vibra/home/**;->**(**)**",
                "HSPLmoe/rukamori/archivetune/**;->**(**)**",
                "Lmoe/rukamori/archivetune/MainActivity;",
                "Lmoe/rukamori/archivetune/playback/MusicService;",
                "Lmoe/rukamori/archivetune/playback/PlayerConnection;",
            )
        val missing = requiredAnchors.filterNot { it in rules }
        assertTrue("Missing mandatory Baseline Profile anchor rules: $missing", missing.isEmpty())
    }

    @Test
    fun `release startup profile exists, uses LF endings, has valid HRF rules, and excludes benchmark setup activity`() {
        val file = startupProfileFile()
        val raw = file.readText(Charsets.UTF_8)
        assertFalse("app/src/main/startup-prof.txt must use LF line endings (no CRLF).", raw.contains("\r\n"))

        val rules =
            raw
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .toList()
        assertTrue("Expected at least 20 HRF rules in startup-prof.txt, found ${rules.size}.", rules.size >= 20)

        val validRuleRegex = Regex("""^[HSP]*L[A-Za-z0-9_/$*-]+;(?:->.+)?$""")
        val malformed = rules.filterNot { validRuleRegex.matches(it) }
        assertTrue("Malformed HRF rules in startup-prof.txt: $malformed", malformed.isEmpty())

        val benchmarkLeaks =
            rules.filter { it.contains("StartupBenchmarkSetupActivity") || it.contains("app/vibra/benchmark/") }
        assertTrue(
            "app/src/main/startup-prof.txt must not contain benchmark harness entries: $benchmarkLeaks",
            benchmarkLeaks.isEmpty(),
        )
    }
}
