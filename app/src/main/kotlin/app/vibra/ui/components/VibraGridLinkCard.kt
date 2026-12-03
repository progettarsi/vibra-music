/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.components

import android.graphics.Bitmap
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.haptics.rememberVibraHaptics
import app.vibra.ui.motion.VibraMotion
import app.vibra.ui.motion.clickable
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraNoir
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R

private val GridLinkBloomCache = LruCache<String, Pair<Color, Color>>(16)

/**
 * Reusable 1:1 Figma `grid · link` component (Node 59499:7303):
 * Used for "Your library →", "More albums →", "Offline", "History".
 * - Frosted Noir glass container (`blur 20` + 1 dp `surface-stroke`)
 * - Two heavily blurred circular cover glows (`opacity 70%`) anchored top-right & bottom-left
 *   extracted from [artworkUrls], reproducing the exact luminous glass bloom from the Figma spec.
 * - Optional leading [icon], centered 14 sp SemiBold [label], and trailing 16 dp arrow.
 */
@Composable
fun VibraGridLinkCard(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artworkUrls: List<String?> = emptyList(),
    @DrawableRes icon: Int? = null,
    showArrow: Boolean = true,
    cornerRadius: Dp = app.vibra.ui.theme.LocalVibraRadii.current.glassCard,
    fallbackColors: Pair<Color, Color> = Color(0xFFB45B6E) to Color(0xFF428E76),
) {
    val context = LocalContext.current
    val haptics = rememberVibraHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        animationSpec = VibraMotion.press(),
        label = "gridLinkScale",
    )

    val cleanedUrls = remember(artworkUrls) { artworkUrls.filterNotNull().filter { it.isNotBlank() }.distinct().take(2) }
    val cacheKey = remember(cleanedUrls) { cleanedUrls.joinToString("|") }
    var bloomColors by remember(cacheKey) {
        mutableStateOf(
            if (cacheKey.isNotEmpty()) GridLinkBloomCache.get(cacheKey) ?: fallbackColors else fallbackColors,
        )
    }

    val appContext = context.applicationContext
    LaunchedEffect(cacheKey) {
        if (cleanedUrls.isEmpty() || GridLinkBloomCache.get(cacheKey) != null) return@LaunchedEffect
        val extracted =
            withContext(Dispatchers.IO) {
                val loader = SingletonImageLoader.get(appContext)
                val bitmaps =
                    cleanedUrls
                        .map { url ->
                            async {
                                try {
                                    val data: Any =
                                        if (isLikedSongsArtworkUrl(url)) {
                                            R.drawable.vibra_liked_songs_cover
                                        } else {
                                            url
                                        }
                                    val req =
                                        ImageRequest
                                            .Builder(appContext)
                                            .data(data)
                                            .size(96)
                                            .allowHardware(false)
                                            .build()
                                    (loader.execute(req) as? SuccessResult)?.image?.toBitmap()?.copy(Bitmap.Config.ARGB_8888, false)
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                        }.awaitAll()
                        .filterNotNull()
                if (bitmaps.isEmpty()) return@withContext null
                val c1 = sampleBloomColor(bitmaps[0], fallbackColors.first)
                val c2 = sampleBloomColor(bitmaps.getOrElse(1) { bitmaps[0] }, fallbackColors.second)
                bitmaps.forEach { it.recycle() }
                c1 to c2
            }
        if (extracted != null) {
            GridLinkBloomCache.put(cacheKey, extracted)
            bloomColors = extracted
        }
    }

    val shape = remember(cornerRadius) { androidx.compose.foundation.shape.RoundedCornerShape(cornerRadius) }

    Box(
        modifier =
            modifier
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    expansionShape = shape,
                    onClick = {
                        haptics.press()
                        onClick()
                    },
                ).graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.vibraGlassSurface(shape = shape, blurRadius = VibraBlurTokens.SurfaceBlur),
        contentAlignment = Alignment.Center,
    ) {
        // Two heavily diffused circular cover blooms matching Figma's blur-50 opacity-70 artwork layer
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val radius = (size.width * 0.72f).coerceAtLeast(1f)
                        val topRightBrush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        bloomColors.first.copy(alpha = 0.52f),
                                        bloomColors.first.copy(alpha = 0.14f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.84f, size.height * 0.08f),
                                radius = radius,
                            )
                        val bottomLeftBrush =
                            Brush.radialGradient(
                                colors =
                                    listOf(
                                        bloomColors.second.copy(alpha = 0.48f),
                                        bloomColors.second.copy(alpha = 0.12f),
                                        Color.Transparent,
                                    ),
                                center = Offset(size.width * 0.14f, size.height * 0.92f),
                                radius = radius,
                            )
                        onDrawBehind {
                            drawRect(brush = topRightBrush)
                            drawRect(brush = bottomLeftBrush)
                        }
                    },
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
            if (icon != null) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = VibraNoir.Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (showArrow) {
                Icon(
                    painter = painterResource(VibraIcons.ArrowRight),
                    contentDescription = null,
                    tint = VibraNoir.Accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

private fun sampleBloomColor(
    bitmap: Bitmap,
    fallback: Color,
): Color {
    val hsv = FloatArray(3)
    var bestScore = -1f
    var best = fallback
    val stepX = (bitmap.width / 8).coerceAtLeast(1)
    val stepY = (bitmap.height / 8).coerceAtLeast(1)
    var y = 0
    while (y < bitmap.height) {
        var x = 0
        while (x < bitmap.width) {
            android.graphics.Color.colorToHSV(bitmap.getPixel(x, y), hsv)
            val sat = hsv[1]
            val value = hsv[2]
            if (sat > 0.20f && value > 0.22f) {
                val score = sat * 1.3f + (1f - abs(value - 0.62f))
                if (score > bestScore) {
                    bestScore = score
                    hsv[1] = sat.coerceIn(0.35f, 0.78f)
                    hsv[2] = value.coerceIn(0.45f, 0.76f)
                    best = Color(android.graphics.Color.HSVToColor(hsv))
                }
            }
            x += stepX
        }
        y += stepY
    }
    return best
}
