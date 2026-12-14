/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.home

import androidx.compose.ui.text.TextStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeBackdropTitleFitTest {
    private val base = TextStyle.Default

    @Test
    fun `name that fits one line at the floor stays on one line at the fitted size`() {
        val fit = resolveHomeBackdropTitleFit(rawSingleLineSp = 51f, baseStyle = base, fitsInTwoLines = { true })
        assertEquals(1, fit.maxLines)
        assertEquals(51f, fit.style.fontSize.value, 0.001f)
    }

    @Test
    fun `very short names are capped at the maximum size`() {
        val fit = resolveHomeBackdropTitleFit(rawSingleLineSp = 140f, baseStyle = base, fitsInTwoLines = { true })
        assertEquals(1, fit.maxLines)
        assertEquals(HomeBackdropTitleMaxSp, fit.style.fontSize.value, 0.001f)
    }

    @Test
    fun `long name wraps on two lines instead of being clipped at the single line floor`() {
        // Raw fitted size 22 sp < 32 sp floor: the old code forced 32 sp on one line and cut the tail.
        val fit = resolveHomeBackdropTitleFit(rawSingleLineSp = 22f, baseStyle = base, fitsInTwoLines = { sp -> sp <= 30f })
        assertEquals(2, fit.maxLines)
        assertEquals(30f, fit.style.fontSize.value, 0.001f)
    }

    @Test
    fun `name too long even for two lines falls back to the wrapped minimum`() {
        val fit = resolveHomeBackdropTitleFit(rawSingleLineSp = 8f, baseStyle = base, fitsInTwoLines = { false })
        assertEquals(2, fit.maxLines)
        assertEquals(18f, fit.style.fontSize.value, 0.001f)
    }
}
