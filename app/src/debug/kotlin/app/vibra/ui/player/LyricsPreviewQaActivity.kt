/*
 * Vibra (2026) — an independent music client built on the ArchiveTune engine.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.ui.player

import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vibra.ui.RoundingQaTheme
import app.vibra.ui.theme.VibraDimens
import app.vibra.ui.theme.VibraIcons
import app.vibra.ui.theme.VibraTextStyles
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.lyrics.LyricsUtils

/**
 * Debug-only emulator harness exercising the real [LiveLyricsPreviewSlot] and
 * [LyricsUtils.isValidLyricsForTrack] across all four lyrics scenarios.
 */
class LyricsPreviewQaActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent { RoundingQaTheme(darkTheme = true) { LyricsPreviewQaScreen() } }
  }
}

private data class QaScenario(
  val badge: String,
  val title: String,
  val artist: String,
  val accent: Color,
  val bgTop: Color,
  val bgBottom: Color,
)

@Composable
private fun LyricsPreviewQaScreen() {
  val context = LocalContext.current
  val coverBitmap =
    remember(context) {
      runCatching {
          context.assets
            .open("player-flight-cover.png")
            .use(BitmapFactory::decodeStream)
            ?.asImageBitmap()
        }
        .getOrNull()
    }
  val unsyncedLabel = stringResource(R.string.vibra_show_lyrics)

  val scenarios = remember {
    listOf(
      QaScenario(
        badge = "1/4 · Testo sincronizzato",
        title = "Blinding Lights",
        artist = "The Weeknd",
        accent = Color(0xFFFF6B4A),
        bgTop = Color(0xFF421A14),
        bgBottom = Color(0xFF140A0A),
      ),
      QaScenario(
        badge = "2/4 · Solo testo non sincronizzato",
        title = "Instant Crush",
        artist = "Daft Punk, Julian Casablancas",
        accent = Color(0xFF6BA6FF),
        bgTop = Color(0xFF162540),
        bgBottom = Color(0xFF0A0F18),
      ),
      QaScenario(
        badge = "3/4 · Testo non disponibile",
        title = "Midnight Instrumental",
        artist = "Vibra Studio",
        accent = Color(0xFFB388FF),
        bgTop = Color(0xFF281A3D),
        bgBottom = Color(0xFF0E0A16),
      ),
      QaScenario(
        badge = "4/4 · Testo cinese errato scartato",
        title = "Starboy",
        artist = "The Weeknd",
        accent = Color(0xFFFF5E7E),
        bgTop = Color(0xFF3E1624),
        bgBottom = Color(0xFF12090D),
      ),
    )
  }

  var scenarioIdx by remember { mutableIntStateOf(0) }
  var statusText by remember { mutableStateOf("Caricamento testo…") }
  var previewVisible by remember { mutableStateOf(false) }
  var previewLine by remember { mutableStateOf("") }
  var previewSynced by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    while (true) {
      // Case 1: Loading -> Synced lyrics arrive -> verses advance
      scenarioIdx = 0
      previewVisible = false
      previewSynced = false
      statusText = "Caricamento testo…"
      delay(1300)
      statusText = "Testo sincronizzato disponibile"
      previewSynced = true
      previewLine = "I've been tryna call"
      previewVisible = true
      delay(1600)
      previewLine = "I've been on my own for long enough"
      delay(1500)
      previewLine = "Maybe you can show me how to love, maybe"
      delay(1500)

      // Case 2: Loading -> Unsynced lyrics arrive -> "Mostra testo" button
      scenarioIdx = 1
      previewVisible = false
      statusText = "Caricamento testo…"
      delay(1300)
      statusText = "Solo testo non sincronizzato"
      previewSynced = false
      previewLine = unsyncedLabel
      previewVisible = true
      delay(2200)

      // Case 3: Loading -> Unavailable -> stays hidden
      scenarioIdx = 2
      previewVisible = false
      statusText = "Caricamento testo…"
      delay(1200)
      statusText = "Testo non disponibile (resta nascosto)"
      previewVisible = false
      delay(2000)

      // Case 4: Loading -> Bogus Chinese lyrics rejected by real LyricsUtils validator
      scenarioIdx = 3
      previewVisible = false
      statusText = "Caricamento testo…"
      delay(1200)
      val bogusChinese = "[00:10.00] 夜空中最亮的星\n[00:15.00] 能否听清\n[00:20.00] 那仰望的人"
      val accepted = LyricsUtils.isValidLyricsForTrack(bogusChinese, "Starboy", "The Weeknd", null)
      statusText =
        if (!accepted) {
          "Testo cinese scartato (resta nascosto)"
        } else {
          "ERRORE: non scartato"
        }
      previewVisible = accepted
      delay(2200)
    }
  }

  val current = scenarios[scenarioIdx]

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(
          Brush.verticalGradient(listOf(current.bgTop, current.bgBottom, Color(0xFF0A0A0A)))
        )
  ) {
    // Full-bleed cover with bottom melt
    Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
      if (coverBitmap != null) {
        Image(
          bitmap = coverBitmap,
          contentDescription = null,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      }
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(
              Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.25f),
                0.55f to Color.Transparent,
                1f to current.bgBottom,
              )
            )
      )
    }

    // Top scenario status badge
    Column(
      modifier =
        Modifier.align(Alignment.TopCenter)
          .statusBarsPadding()
          .padding(top = 12.dp, start = 20.dp, end = 20.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Box(
        modifier =
          Modifier.clip(CircleShape)
            .background(Color(0xFF171717).copy(alpha = 0.78f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 14.dp, vertical = 7.dp)
      ) {
        Text(
          text = current.badge,
          color = Color.White,
          fontSize = 13.sp,
          fontWeight = FontWeight.SemiBold,
        )
      }
      Text(
        text = statusText,
        color = Color.White.copy(alpha = 0.82f),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
      )
    }

    // Bottom player controls column — exact portrait layout structure as VibraPlayer
    Column(
      modifier =
        Modifier.align(Alignment.BottomCenter)
          .fillMaxWidth()
          .navigationBarsPadding()
          .padding(horizontal = VibraDimens.Gutter)
    ) {
      // Title + Artist (moves up smoothly when LiveLyricsPreviewSlot expands)
      Column(modifier = Modifier.fillMaxWidth()) {
        Text(
          text = current.title,
          style = VibraTextStyles.PlayerTitle,
          color = Color.White,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = current.artist,
          style = VibraTextStyles.PlayerArtist,
          color = Color.White.copy(alpha = 0.68f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }

      // Real production LiveLyricsPreviewSlot
      LiveLyricsPreviewSlot(
        visible = previewVisible,
        displayLine = previewLine,
        isSynced = previewSynced,
        onClick = {},
        topSpacing = 6.dp,
      )

      // Scrubber + Transport mock (stationary anchor below)
      Spacer(Modifier.height(14.dp))
      Box(
        modifier =
          Modifier.fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.22f))
      ) {
        Box(
          modifier =
            Modifier.fillMaxWidth(0.36f).height(4.dp).clip(CircleShape).background(current.accent)
        )
      }
      Spacer(Modifier.height(6.dp))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("1:12", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
        Text("3:20", color = Color.White.copy(alpha = 0.56f), fontSize = 12.sp)
      }
      Spacer(Modifier.height(18.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier =
            Modifier.size(52.dp)
              .clip(CircleShape)
              .background(Color(0xFF171717).copy(alpha = 0.58f))
              .border(1.dp, Color.White.copy(alpha = 0.11f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_solar_rewind_back_bold),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(22.dp),
          )
        }
        Box(
          modifier =
            Modifier.size(68.dp).clip(RoundedCornerShape(24.dp)).background(current.accent),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(VibraIcons.Pause),
            contentDescription = null,
            tint = Color(0xFF111111),
            modifier = Modifier.size(28.dp),
          )
        }
        Box(
          modifier =
            Modifier.size(52.dp)
              .clip(CircleShape)
              .background(Color(0xFF171717).copy(alpha = 0.58f))
              .border(1.dp, Color.White.copy(alpha = 0.11f), CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = painterResource(R.drawable.ic_solar_rewind_forward_bold),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(22.dp),
          )
        }
      }
      Spacer(Modifier.height(48.dp))
    }
  }
}
