/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.canvas

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomArtistLogoStoreTest {
    @Test
    fun artistKeyIsDeterministicHexAndRejectsBlank() {
        assertNull(CustomArtistLogoStore.artistKey(""))
        assertNull(CustomArtistLogoStore.artistKey("   "))

        val keyA = CustomArtistLogoStore.artistKey("UC12345")
        val keyATrimmed = CustomArtistLogoStore.artistKey("  UC12345  ")
        val keyB = CustomArtistLogoStore.artistKey("UC67890")

        assertNotNull(keyA)
        assertEquals(64, keyA!!.length)
        assertTrue(keyA.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(keyA, keyATrimmed)
        assertNotEquals(keyA, keyB)
    }

    @Test
    fun logoFileUsesPngExtensionUnderDirectory() {
        val dir = File("custom_artist_logos")
        val key = CustomArtistLogoStore.artistKey("UC_artist_id")!!
        val file = CustomArtistLogoStore.logoFile(dir, key)
        assertEquals("$key.png", file.name)
        assertEquals(dir, file.parentFile)
    }

    @Test
    fun computeInSampleSizeScalesDownOversizedImages() {
        assertEquals(1, CustomArtistLogoStore.computeInSampleSize(800, 400, 1024))
        assertEquals(1, CustomArtistLogoStore.computeInSampleSize(2048, 1024, 1024))
        assertEquals(2, CustomArtistLogoStore.computeInSampleSize(4000, 2000, 1024))
        assertEquals(4, CustomArtistLogoStore.computeInSampleSize(8000, 3000, 1024))
        assertEquals(1, CustomArtistLogoStore.computeInSampleSize(0, 0, 1024))
    }

    @Test
    fun computeAspectClampsToHeroBounds() {
        assertEquals(2.0f, CustomArtistLogoStore.computeAspect(1000, 500), 0.001f)
        assertEquals(0.45f, CustomArtistLogoStore.computeAspect(100, 1000), 0.001f)
        assertEquals(6.0f, CustomArtistLogoStore.computeAspect(10000, 100), 0.001f)
    }

    @Test
    fun looksLikeSvgDetectsInlineAndXmlHeaderSvgs() {
        assertTrue(CustomArtistLogoStore.looksLikeSvg("<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".toByteArray()))
        assertTrue(
            CustomArtistLogoStore.looksLikeSvg(
                "<?xml version=\"1.0\"?><svg viewBox=\"0 0 10 10\"></svg>".toByteArray(),
            ),
        )
        assertFalse(CustomArtistLogoStore.looksLikeSvg(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        assertFalse(CustomArtistLogoStore.looksLikeSvg(ByteArray(0)))
    }
}
