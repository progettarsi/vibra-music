/*
 * Vibra (2026) — tests for reading releases and comparing versions (VibraRelease.kt). GPL-3.0.
 */

package app.vibra.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibraReleasesTest {
    private fun release(
        tag: String = "v1.2",
        assets: String = apk("VIBRA-1.2-release.apk"),
        extra: String = "",
    ) = """{"tag_name":"$tag","name":"VIBRA 1.2","draft":false,"prerelease":false,$extra"assets":[$assets]}"""

    private fun apk(
        name: String,
        digest: String? = "sha256:ABCDEF",
    ) = """{"name":"$name","size":34284518,""" +
        (digest?.let { "\"digest\":\"$it\"," } ?: "") +
        """"browser_download_url":"https://github.com/o/r/releases/download/v1.2/$name"}"""

    @Test
    fun parsesVersionApkSizeAndDigest() {
        val parsed = VibraReleases.parseLatest(release())!!
        assertEquals("1.2", parsed.versionName)
        assertEquals("https://github.com/o/r/releases/download/v1.2/VIBRA-1.2-release.apk", parsed.apkUrl)
        assertEquals(34284518L, parsed.apkSize)
        assertEquals("abcdef", parsed.sha256)
    }

    @Test
    fun prefersTheReleaseApk() {
        val parsed = VibraReleases.parseLatest(release(assets = apk("VIBRA-1.2-debug.apk") + "," + apk("VIBRA-1.2-release.apk")))!!
        assertTrue(parsed.apkUrl.endsWith("VIBRA-1.2-release.apk"))
    }

    @Test
    fun noDigestMeansNoChecksum() {
        assertNull(VibraReleases.parseLatest(release(assets = apk("VIBRA-1.2-release.apk", digest = null)))!!.sha256)
    }

    @Test
    fun skipsDraftsPreReleasesAndReleasesWithoutApk() {
        assertNull(VibraReleases.parseLatest(release(assets = apk("notes.txt"))))
        assertNull(VibraReleases.parseLatest(release(tag = "latest")))
        assertNull(VibraReleases.parseLatest(release().replace("\"prerelease\":false", "\"prerelease\":true")))
        assertNull(VibraReleases.parseLatest(release().replace("\"draft\":false", "\"draft\":true")))
        assertNull(VibraReleases.parseLatest("""{"message":"Not Found"}"""))
        assertNull(VibraReleases.parseLatest("not json"))
    }

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(VibraReleases.isNewer("1.1", "1.0.8"))
        assertTrue(VibraReleases.isNewer("v1.10", "1.9"))
        assertTrue(VibraReleases.isNewer("2.0", "1.9.9"))
        assertFalse(VibraReleases.isNewer("1.1", "1.1"))
        assertFalse(VibraReleases.isNewer("1.1.0", "1.1"))
        assertFalse(VibraReleases.isNewer("1.0.8", "1.1"))
        assertFalse(VibraReleases.isNewer("nightly", "1.1"))
    }

    @Test
    fun readsPatchNotesFromTheBody() {
        assertEquals("Patch Notes v1.2", VibraReleases.notesOf(release(extra = "\"body\":\"  Patch Notes v1.2\\n\",")))
        assertNull(VibraReleases.notesOf(release(extra = "\"body\":\"   \",")))
        assertNull(VibraReleases.notesOf(release()))
        assertNull(VibraReleases.notesOf("not json"))
    }

    @Test
    fun matchesVersionsNumericallyForEquality() {
        assertTrue(VibraReleases.isSameVersion("v2.1", "2.1.0"))
        assertTrue(VibraReleases.isSameVersion("2.0.1", "v2.0.1"))
        assertTrue(VibraReleases.isSameVersion("v2.1", "2.1.0-beta"))
        assertFalse(VibraReleases.isSameVersion("v2.1", "2.0.1"))
        assertFalse(VibraReleases.isSameVersion("nightly", "2.1.0"))
    }

    @Test
    fun findsPatchNotesAcrossTagFormatsInReleasesList() {
        val list =
            "[" +
                release(tag = "v2.1", extra = "\"body\":\"  Notes 2.1\\n\",").replace("\"draft\":false", "\"draft\":true") +
                "," +
                release(tag = "v2.1", extra = "\"body\":\"  Published 2.1\\n\",") +
                "," +
                release(tag = "2.0.1", extra = "\"body\":\"Hotfix 2.0.1\",") +
                "," +
                release(tag = "v2.0.0", extra = "\"body\":\"   \",") +
                "]"

        assertEquals("Published 2.1", VibraReleases.notesForVersion(list, "2.1.0"))
        assertEquals("Published 2.1", VibraReleases.notesForVersion(list, "2.1.0-beta"))
        assertEquals("Hotfix 2.0.1", VibraReleases.notesForVersion(list, "2.0.1"))
        assertNull(VibraReleases.notesForVersion(list, "2.0.0"))
        assertNull(VibraReleases.notesForVersion(list, "1.9.0"))
        assertNull(VibraReleases.notesForVersion("not json", "2.1.0"))
    }

    @Test
    fun detectsPrereleaseSuffixes() {
        assertTrue(VibraReleases.isPrerelease("2.1.0-beta"))
        assertTrue(VibraReleases.isPrerelease("v2.1.0-rc.1"))
        assertFalse(VibraReleases.isPrerelease("2.1.0"))
        assertFalse(VibraReleases.isPrerelease("v2.1"))
        assertFalse(VibraReleases.isPrerelease("nightly"))
    }

    @Test
    fun prefersNonPrereleaseForStableAndSkipsEmptyBodies() {
        val prereleaseFirst =
            "[" +
                release(tag = "v2.1.0-rc1", extra = "\"body\":\"RC1 notes\",")
                    .replace("\"prerelease\":false", "\"prerelease\":true") +
                "," +
                release(tag = "v2.1.0", extra = "\"body\":\"   \",") +
                "," +
                release(tag = "v2.1", extra = "\"body\":\"Stable 2.1 notes\",") +
                "]"

        assertEquals("Stable 2.1 notes", VibraReleases.notesForVersion(prereleaseFirst, "2.1.0"))
        assertEquals("RC1 notes", VibraReleases.notesForVersion(prereleaseFirst, "2.1.0-rc1"))

        val onlyPrereleaseHasNotes =
            "[" +
                release(tag = "v2.2.0", extra = "\"body\":\"   \",") +
                "," +
                release(tag = "v2.2.0-beta", extra = "\"body\":\"Beta 2.2 notes\",")
                    .replace("\"prerelease\":false", "\"prerelease\":true") +
                "]"
        assertEquals("Beta 2.2 notes", VibraReleases.notesForVersion(onlyPrereleaseHasNotes, "2.2.0"))
    }
}
