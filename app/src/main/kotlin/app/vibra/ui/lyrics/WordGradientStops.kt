/* Vibra (2026) — GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori). */
package app.vibra.ui.lyrics

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.util.lerp

/** The part of word [syllable] that lies on one visual row, in px. */
internal class WordSpan(val syllable: Int, val left: Float, val right: Float) {
    val feather = minOf((right - left).coerceAtLeast(1f) * 0.35f, 24f).coerceAtLeast(1f)

    fun sweep(fill: Float): Float = lerp(left - feather, right + feather, fill)

    fun contains(x: Float): Boolean = x > left && x < right
}

/** One buffer per active row. Android's LinearGradient takes a snapshot of both arrays. */
internal class WordGradientStops {
    var positions = FloatArray(0)
        private set
    var colors = IntArray(0)
        private set
    private var count = 0

    fun update(
        spans: List<WordSpan>,
        fills: FloatArray,
        width: Float,
        color: Color,
        base: Float,
        lit: Float,
    ) {
        // Most frames retain the same number of stops. Only a crossing of a word edge changes it.
        var size = 2 + spans.size * 2
        for (i in spans.indices) {
            val f = fills[i]
            if (f <= 0.001f || f >= 0.999f) continue
            val span = spans[i]
            val sweep = span.sweep(f)
            if (span.contains(sweep - span.feather)) size++
            if (span.contains(sweep + span.feather)) size++
        }
        if (positions.size != size) {
            positions = FloatArray(size)
            colors = IntArray(size)
        }
        count = 0
        val dimColor = color.copy(alpha = color.alpha * base).toArgb()
        val litColor = color.copy(alpha = color.alpha * lit).toArgb()
        add(0f, if (fills[0] >= 0.999f) litColor else dimColor)
        for (i in spans.indices) {
            val span = spans[i]
            val fill = fills[i]
            if (fill <= 0.001f || fill >= 0.999f) {
                val solid = if (fill >= 0.999f) litColor else dimColor
                add(span.left / width, solid)
                add(span.right / width, solid)
            } else {
                val sweep = span.sweep(fill)
                val start = sweep - span.feather
                val end = sweep + span.feather
                val left = lerp(lit, base, ((span.left - start) / (2f * span.feather)).coerceIn(0f, 1f))
                val right = lerp(lit, base, ((span.right - start) / (2f * span.feather)).coerceIn(0f, 1f))
                add(span.left / width, color.copy(alpha = color.alpha * left).toArgb())
                if (span.contains(start)) add(start / width, litColor)
                if (span.contains(end)) add(end / width, dimColor)
                add(span.right / width, color.copy(alpha = color.alpha * right).toArgb())
            }
        }
        add(1f, if (fills[spans.lastIndex] >= 0.999f) litColor else dimColor)
    }

    private fun add(position: Float, color: Int) {
        val previous = if (count == 0) 0f else positions[count - 1]
        positions[count] = position.coerceIn(previous, 1f)
        colors[count++] = color
    }
}
