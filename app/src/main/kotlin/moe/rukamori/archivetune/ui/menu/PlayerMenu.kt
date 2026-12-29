/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package moe.rukamori.archivetune.ui.menu

import android.content.Intent
import android.net.Uri
import android.media.audiofx.AudioEffect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadService
import androidx.navigation.NavController
import app.vibra.hybrid.isHybridTrackId
import app.vibra.playback.ExternalAwareMediaSourceFactory
import app.vibra.ui.components.*
import app.vibra.ui.components.VibraLoadingIndicator
import app.vibra.ui.player.PlayerVisualMode
import app.vibra.ui.player.PlayerVisualPreference
import app.vibra.ui.player.PlayerVisualState
import app.vibra.ui.theme.VibraIcons
import coil3.compose.AsyncImage
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalDownloadUtil
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.PlayerDesignStyle
import moe.rukamori.archivetune.constants.PlayerDesignStyleKey
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.ExoDownloadService
import moe.rukamori.archivetune.playback.songShareUrl
import moe.rukamori.archivetune.playback.startSongDownload
import moe.rukamori.archivetune.ui.component.BottomSheetState
import moe.rukamori.archivetune.ui.component.ListDialog
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.isLocalMediaId
import moe.rukamori.archivetune.utils.rememberEnumPreference
import moe.rukamori.archivetune.utils.rememberLowDataModeActive
import moe.rukamori.archivetune.utils.shareLocalAudio

/** Legacy entry point for the bottom-sheet player; forwards to the callback-based menu. */
@Composable
fun PlayerMenu(
  mediaMetadata: MediaMetadata?,
  navController: NavController,
  playerBottomSheetState: BottomSheetState,
  isQueueTrigger: Boolean? = false,
  onPlayNextFromQueue: (() -> Unit)? = null,
  onRemoveFromQueue: (() -> Unit)? = null,
  onShowDetailsDialog: () -> Unit,
  onDismiss: () -> Unit,
) =
  PlayerMenu(
    mediaMetadata = mediaMetadata,
    navController = navController,
    onCollapsePlayer = playerBottomSheetState::collapseSoft,
    isQueueTrigger = isQueueTrigger,
    onPlayNextFromQueue = onPlayNextFromQueue,
    onRemoveFromQueue = onRemoveFromQueue,
    onShowDetailsDialog = onShowDetailsDialog,
    onDismiss = onDismiss,
  )

/**
 * Player overflow menu. [onCollapsePlayer] is invoked before navigating away from the player (e.g.
 * "Go to artist") so the destination is visible. Vibra passes its own player-sheet collapse here.
 */
@Composable
fun PlayerMenu(
  mediaMetadata: MediaMetadata?,
  navController: NavController,
  onCollapsePlayer: () -> Unit,
  isQueueTrigger: Boolean? = false,
  onPlayNextFromQueue: (() -> Unit)? = null,
  onRemoveFromQueue: (() -> Unit)? = null,
  onShowDetailsDialog: () -> Unit,
  onDismiss: () -> Unit,
  visualState: PlayerVisualState? = null,
  onSelectVisualPreference: ((PlayerVisualPreference) -> Unit)? = null,
) {
  mediaMetadata ?: return
  val context = LocalContext.current
  val database = LocalDatabase.current
  val downloadUtil = LocalDownloadUtil.current
  val playerConnection = LocalPlayerConnection.current ?: return
  val activityResultLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
  val librarySong by
    remember(database, mediaMetadata.id) { database.song(mediaMetadata.id) }
      .collectAsStateWithLifecycle(initialValue = null)
  val coroutineScope = rememberCoroutineScope()

  val download by
    remember(downloadUtil, mediaMetadata.id) { downloadUtil.getDownload(mediaMetadata.id) }
      .collectAsStateWithLifecycle(initialValue = null)

  val isLocalMedia =
    remember(librarySong?.song?.isLocal, mediaMetadata.id) {
      librarySong?.song?.isLocal == true || mediaMetadata.id.isLocalMediaId()
    }
  val castPlayerMenuAction = rememberCastPlayerMenuAction()

  // Vibra: resolve missing artist/album IDs from librarySong or YouTube queue metadata
  // so Go to Artist / Go to Album stay available for partial or fallback queue items.
  var fetchedMetadata by remember(mediaMetadata.id) { mutableStateOf<MediaMetadata?>(null) }
  var attemptedRemoteId by remember(mediaMetadata.id) { mutableStateOf<String?>(null) }
  val initialNavTargets =
    remember(mediaMetadata, librarySong, isLocalMedia) {
      resolvePlayerMenuNavigationTargets(
        mediaMetadata = mediaMetadata,
        librarySong = librarySong,
        fetchedMetadata = null,
        isLocalMedia = isLocalMedia,
      )
    }
  val needsRemoteMetadata =
    remember(mediaMetadata, initialNavTargets, isLocalMedia) {
      needsRemotePlayerMenuMetadata(
        mediaMetadata = mediaMetadata,
        targets = initialNavTargets,
        isLocalMedia = isLocalMedia,
      )
    }
  LaunchedEffect(mediaMetadata.id, needsRemoteMetadata) {
    if (!needsRemoteMetadata || attemptedRemoteId == mediaMetadata.id) return@LaunchedEffect
    val resolved =
      withContext(Dispatchers.IO) {
        YouTube.queue(listOf(mediaMetadata.id)).getOrNull()?.firstOrNull()?.toMediaMetadata()
      }
    attemptedRemoteId = mediaMetadata.id
    if (resolved != null) {
      fetchedMetadata = resolved
    }
  }
  val navTargets =
    remember(mediaMetadata, librarySong, fetchedMetadata, isLocalMedia) {
      resolvePlayerMenuNavigationTargets(
        mediaMetadata = mediaMetadata,
        librarySong = librarySong,
        fetchedMetadata = fetchedMetadata,
        isLocalMedia = isLocalMedia,
      )
    }
  val artists = navTargets.artists
  val resolvedAlbumId = navTargets.albumId

  // Artist separators for splitting artist names
  val artistSeparators = ",;/&"
  val playerDesignStyle by
    rememberEnumPreference(PlayerDesignStyleKey, defaultValue = PlayerDesignStyle.V4)
  val lowDataModeActive = rememberLowDataModeActive()

  // Split artists by configured separators
  data class SplitArtist(val name: String, val originalArtist: MediaMetadata.Artist?)

  val splitArtists =
    remember(artists, artistSeparators) {
      if (artistSeparators.isEmpty()) {
        artists.map { SplitArtist(it.name, it) }
      } else {
        val separatorRegex = "[${Regex.escape(artistSeparators)}]".toRegex()
        artists.flatMap { artist ->
          val parts = artist.name.split(separatorRegex).map { it.trim() }.filter { it.isNotEmpty() }
          if (parts.size > 1) {
            parts.mapIndexed { index, name -> SplitArtist(name, if (index == 0) artist else null) }
          } else {
            listOf(SplitArtist(artist.name, artist))
          }
        }
      }
    }

  var showSelectArtistDialog by rememberSaveable { mutableStateOf(false) }
  var showLocalFileMatchDialog by rememberSaveable { mutableStateOf(false) }

  if (showLocalFileMatchDialog && !isLocalMedia) {
    app.vibra.ui.player.LocalFileMatchDialog(
      mediaId = mediaMetadata.id,
      trackTitle = mediaMetadata.title,
      trackArtists = mediaMetadata.artists.map { it.name },
      thumbnailUrl = mediaMetadata.thumbnailUrl,
      onDismiss = { showLocalFileMatchDialog = false },
    )
  }

  if (showSelectArtistDialog) {
    ListDialog(onDismiss = { showSelectArtistDialog = false }) {
      items(items = splitArtists.distinctBy { it.name }, key = { it.name }) { splitArtist ->
        ListItem(
          headlineContent = {
            Text(text = splitArtist.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
          },
          leadingContent = {
            val thumbUrl = splitArtist.originalArtist?.thumbnailUrl
            if (thumbUrl.isNullOrBlank()) {
              Box(
                modifier =
                  Modifier.size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  painter = painterResource(R.drawable.ic_solar_music_note),
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
              }
            } else {
              AsyncImage(
                model = thumbUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(40.dp).clip(CircleShape),
              )
            }
          },
          modifier =
            Modifier.fillMaxWidth().clickable {
              splitArtist.originalArtist?.let { artist ->
                navController.navigateToArtist(artist.id)
                showSelectArtistDialog = false
                onCollapsePlayer()
                onDismiss()
              }
            },
          colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
      }
    }
  }

  var showPitchTempoDialog by rememberSaveable { mutableStateOf(false) }

  if (showPitchTempoDialog) {
    TempoPitchDialog(onDismiss = { showPitchTempoDialog = false })
  }

  var showEqualizerDialog by rememberSaveable { mutableStateOf(false) }

  if (showEqualizerDialog) {
    val openSystemEq =
      rememberSystemEqualizerAction(playerConnection.localPlayer.audioSessionId) { intent ->
        activityResultLauncher.launch(intent)
      }
    EqualizerDialog(
      onDismiss = { showEqualizerDialog = false },
      openSystemEqualizer = openSystemEq,
    )
  }

  val nowPlayingTitle =
    remember(mediaMetadata.title) {
      mediaMetadata.title.ifBlank { context.getString(R.string.no_title) }
    }

  val nowPlayingSubtitle =
    remember(mediaMetadata.artists) {
      mediaMetadata.artists.joinToString(separator = " • ") { it.name }
    }

  Column(
    Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(VibraDialogTokens.SectionGap),
  ) {
    MediaMenuHeader(
      nowPlayingTitle,
      nowPlayingSubtitle,
      mediaMetadata.thumbnailUrl,
      MediaMenuLayout.Compact,
      onPlay = null,
    )
    val menuScroll = rememberScrollState()
    MenuCard(modifier = Modifier.weight(1f, fill = false)) {
      Column(
        Modifier
          .fillMaxWidth()
          .vibraScrollEdgeFade(
            canScrollBackward = menuScroll.canScrollBackward,
            canScrollForward = menuScroll.canScrollForward,
          )
          .verticalScroll(menuScroll)
          .padding(vertical = 4.dp),
      ) {
        castPlayerMenuAction?.let { MediaMenuActionRows(listOf(it)) }

        if (visualState != null && visualState.hasToggleableMotion && onSelectVisualPreference != null) {
          val (toggleLabelRes, toggleIconRes, nextPreference) =
            when (visualState.desiredMode) {
              PlayerVisualMode.COVER ->
                if (visualState.canShowVideo) {
                  Triple(R.string.vibra_visual_switch_to_video, VibraIcons.Play, PlayerVisualPreference.VIDEO)
                } else {
                  Triple(R.string.vibra_visual_switch_to_canvas, VibraIcons.PaletteOutline, PlayerVisualPreference.CANVAS)
                }
              PlayerVisualMode.CANVAS ->
                if (visualState.canShowVideo) {
                  Triple(R.string.vibra_visual_switch_to_video, VibraIcons.Play, PlayerVisualPreference.VIDEO)
                } else {
                  Triple(R.string.vibra_visual_switch_to_cover, VibraIcons.GalleryEdit, PlayerVisualPreference.COVER)
                }
              PlayerVisualMode.VIDEO ->
                Triple(R.string.vibra_visual_switch_to_cover, VibraIcons.GalleryEdit, PlayerVisualPreference.COVER)
            }
          MediaMenuRow(
            headlineContent = { Text(text = stringResource(toggleLabelRes)) },
            leadingContent = {
              Icon(
                painter = painterResource(toggleIconRes),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
              )
            },
            modifier =
              Modifier.clickable {
                onSelectVisualPreference(nextPreference)
                onDismiss()
              },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
          )
        }

        if (mediaMetadata.isPodcast) {
          // Vibra: fall back to librarySong album/artist IDs when queue metadata lacks the MPSP show ID.
          val podcastBrowseId = resolvePodcastBrowseId(mediaMetadata, librarySong)
          if (podcastBrowseId != null) {
            MediaMenuRow(
              headlineContent = { Text(text = stringResource(R.string.vibra_podcast_go_to_show)) },
              leadingContent = {
                Icon(
                  painter = painterResource(VibraIcons.Mic),
                  contentDescription = null,
                  modifier = Modifier.size(22.dp),
                )
              },
              modifier =
                Modifier.clickable {
                  onDismiss()
                  onCollapsePlayer()
                  navController.navigate("podcast/${Uri.encode(podcastBrowseId)}")
                },
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
          }
        } else if (splitArtists.isNotEmpty() || resolvedAlbumId != null) {
          // Vibra: render Go to row whenever either artist or album is available (not only when artists is non-empty).
          MediaMenuNavigationRow(
            onArtist =
              if (splitArtists.isNotEmpty()) {
                {
                  if (splitArtists.size == 1 && splitArtists[0].originalArtist != null) {
                    onDismiss()
                    onCollapsePlayer()
                    navController.navigateToArtist(splitArtists[0].originalArtist!!.id)
                  } else {
                    showSelectArtistDialog = true
                  }
                }
              } else null,
            onAlbum =
              if (resolvedAlbumId != null) {
                {
                  onDismiss()
                  onCollapsePlayer()
                  navController.navigateToAlbum(resolvedAlbumId)
                }
              } else null,
          )
        }
        if (!isLocalMedia) {

          when (download?.state) {
            Download.STATE_COMPLETED -> {
              MediaMenuRow(
                headlineContent = {
                  Text(
                    text = stringResource(R.string.remove_download),
                    color = MaterialTheme.colorScheme.error,
                  )
                },
                leadingContent = {
                  Icon(
                    painter = painterResource(R.drawable.ic_solar_offline),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                  )
                },
                modifier =
                  Modifier.clickable {
                    DownloadService.sendRemoveDownload(
                      context,
                      ExoDownloadService::class.java,
                      mediaMetadata.id,
                      false,
                    )
                  },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
              )
            }

            Download.STATE_QUEUED,
            Download.STATE_DOWNLOADING -> {
              MediaMenuRow(
                headlineContent = { Text(text = stringResource(R.string.downloading)) },
                leadingContent = { VibraLoadingIndicator(modifier = Modifier.size(24.dp)) },
                modifier =
                  Modifier.clickable {
                    DownloadService.sendRemoveDownload(
                      context,
                      ExoDownloadService::class.java,
                      mediaMetadata.id,
                      false,
                    )
                  },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
              )
            }

            else -> {
              MediaMenuRow(
                headlineContent = { Text(text = stringResource(R.string.action_download)) },
                leadingContent = {
                  Icon(painter = painterResource(R.drawable.ic_solar_download), contentDescription = null)
                },
                modifier =
                  Modifier.clickable { startSongDownload(context, database, mediaMetadata) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
              )
            }
          }
        }

        Column {
          if (isQueueTrigger == true && onPlayNextFromQueue != null) {
            MediaMenuRow(
              headlineContent = { Text(text = stringResource(R.string.play_next)) },
              leadingContent = {
                Icon(painter = painterResource(R.drawable.ic_solar_playlist_play), contentDescription = null)
              },
              modifier =
                Modifier.clickable {
                  onPlayNextFromQueue()
                  onDismiss()
                },
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
          }

          if (isQueueTrigger == true && onRemoveFromQueue != null) {
            MediaMenuRow(
              headlineContent = {
                Text(
                  text = stringResource(R.string.remove_from_queue),
                  color = MaterialTheme.colorScheme.error,
                )
              },
              leadingContent = {
                Icon(
                  painter = painterResource(R.drawable.ic_solar_trash),
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.error,
                )
              },
              modifier =
                Modifier.clickable {
                  onRemoveFromQueue()
                  onDismiss()
                },
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
          }

          if (!isLocalMedia) {
            val localMatchStatus = app.vibra.ui.player.rememberLocalMatchStatusSummary(mediaMetadata.id)
            MediaMenuRow(
              headlineContent = { Text(text = stringResource(R.string.vibra_local_match_title)) },
              supportingContent = {
                Text(
                  text = localMatchStatus,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              },
              leadingContent = {
                Icon(
                  painter = painterResource(VibraIcons.Folder),
                  contentDescription = null,
                )
              },
              modifier = Modifier.clickable { showLocalFileMatchDialog = true },
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
          }

          MediaMenuRow(
            headlineContent = { Text(text = stringResource(R.string.details)) },
            leadingContent = {
              Icon(painter = painterResource(R.drawable.ic_solar_info_circle), contentDescription = null)
            },
            modifier =
              Modifier.clickable {
                onShowDetailsDialog()
                onDismiss()
              },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
          )

          if (isQueueTrigger != true) {

            MediaMenuRow(
              headlineContent = { Text(text = stringResource(R.string.equalizer)) },
              leadingContent = {
                Icon(painter = painterResource(R.drawable.ic_solar_soundwave), contentDescription = null)
              },
              modifier = Modifier.clickable { showEqualizerDialog = true },
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )

            MediaMenuRow(
              headlineContent = { Text(text = stringResource(R.string.vibra_menu_tempo_pitch)) },
              leadingContent = {
                Icon(painter = painterResource(R.drawable.ic_solar_speedometer), contentDescription = null)
              },
              supportingContent = {
                val playbackParameters by playerConnection.playbackParameters.collectAsStateWithLifecycle()
                Text(
                  text =
                    "x${formatMultiplier(
                                        playbackParameters.speed
                                    )} • x${formatMultiplier(playbackParameters.pitch)}",
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              },
              modifier = Modifier.clickable { showPitchTempoDialog = true },
              colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
          }
        }

        MediaMenuRow(
          headlineContent = { Text(stringResource(R.string.share)) },
          leadingContent = { Icon(painterResource(R.drawable.ic_solar_share), null) },
          modifier =
            Modifier.clickable {
              if (isLocalMedia)
                shareLocalAudio(context, mediaMetadata.id, librarySong?.format?.mimeType)
              else
                context.startActivity(
                  Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                      type = "text/plain"
                      putExtra(Intent.EXTRA_TEXT, songShareUrl(mediaMetadata.id))
                    },
                    null,
                  )
                )
              onDismiss()
            },
        )
      }
    }
  }
}

@Composable
fun TempoPitchDialog(onDismiss: () -> Unit) {
  val playerConnection = LocalPlayerConnection.current ?: return
  val initialSpeed = remember { playerConnection.player.playbackParameters.speed }
  val initialPitch = remember { playerConnection.player.playbackParameters.pitch }

  var tempo by remember {
    mutableFloatStateOf(initialSpeed.safeCoerceIn(TempoMin, TempoMax, fallback = 1f))
  }

  var pitch by remember {
    mutableFloatStateOf(initialPitch.safeCoerceIn(PitchMin, PitchMax, fallback = 1f))
  }

  var pitchMode by rememberSaveable {
    mutableStateOf(if (isPitchSemitoneAligned(pitch)) PitchMode.Semitones else PitchMode.Multiplier)
  }

  val applyPlaybackParameters: (Float, Float) -> Unit = { speed, pitchMultiplier ->
    playerConnection.player.playbackParameters =
      PlaybackParameters(
        speed.coerceIn(TempoMin, TempoMax),
        pitchMultiplier.coerceIn(PitchMin, PitchMax),
      )
  }

  val metadata by playerConnection.mediaMetadata.collectAsStateWithLifecycle()
  val setTempo: (Float) -> Unit = {
    tempo = it.coerceIn(TempoMin, TempoMax).quantize(0.01f)
    if (playerConnection.player.playbackParameters.speed != tempo)
      applyPlaybackParameters(tempo, pitch)
  }
  val setPitch: (Float) -> Unit = {
    pitch = it.coerceIn(PitchMin, PitchMax)
    if (playerConnection.player.playbackParameters.pitch != pitch)
      applyPlaybackParameters(tempo, pitch)
  }
  VibraDialog(
    onDismissRequest = onDismiss,
    groupContent = false,
    contentPadding = PaddingValues(0.dp),
  ) {
    Column(
      Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      ControlSheetHeader(
        stringResource(R.string.vibra_menu_tempo_pitch),
        listOfNotNull(metadata?.title, metadata?.artists?.joinToString { it.name })
          .joinToString(" · "),
        R.drawable.ic_solar_speedometer,
      )
      MenuCard {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tempo), modifier = Modifier.weight(1f))
            Text(
              "×${formatMultiplier(tempo)}",
              color = MaterialTheme.colorScheme.primary,
              style = MaterialTheme.typography.titleLarge,
            )
          }
          Spacer(Modifier.height(6.dp))
          ControlSliderRow(
            multiplierToSlider(tempo),
            { setTempo(sliderToMultiplier(it)) },
            0f..1f,
            onDecrease = { setTempo(tempo - 0.01f) },
            onIncrease = { setTempo(tempo + 0.01f) },
            label = stringResource(R.string.tempo),
            valueLabel = "×${formatMultiplier(tempo)}",
          )
        }
      }
      MenuCard {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Text(stringResource(R.string.vibra_menu_pitch), modifier = Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
              ControlModeChoice(
                stringResource(R.string.vibra_menu_semitones),
                pitchMode == PitchMode.Semitones,
                true,
              ) {
                pitchMode = PitchMode.Semitones
              }
              ControlModeChoice("×", pitchMode == PitchMode.Multiplier, false) {
                pitchMode = PitchMode.Multiplier
              }
            }
            val semi = pitchToSemitones(pitch)
            Text(
              if (pitchMode == PitchMode.Semitones) "${if (semi > 0) "+" else ""}$semi"
              else "×${formatMultiplier(pitch)}",
              color = MaterialTheme.colorScheme.primary,
              style = MaterialTheme.typography.titleMedium,
            )
          }
          Spacer(Modifier.height(2.dp))
          if (pitchMode == PitchMode.Semitones) {
            val semi = pitchToSemitones(pitch)
            ControlSliderRow(
              semi.toFloat(),
              { setPitch(semitonesToPitch(it.roundToInt())) },
              -12f..12f,
              onDecrease = { setPitch(semitonesToPitch((semi - 1).coerceAtLeast(-12))) },
              onIncrease = { setPitch(semitonesToPitch((semi + 1).coerceAtMost(12))) },
              steps = 23,
              label = stringResource(R.string.vibra_menu_pitch),
              valueLabel = "$semi ${stringResource(R.string.vibra_menu_semitones)}",
            )
          } else
            ControlSliderRow(
              multiplierToSlider(pitch),
              { setPitch(sliderToMultiplier(it).quantize(0.01f)) },
              0f..1f,
              onDecrease = { setPitch((pitch - 0.01f).quantize(0.01f)) },
              onIncrease = { setPitch((pitch + 0.01f).quantize(0.01f)) },
              label = stringResource(R.string.vibra_menu_pitch),
              valueLabel = "×${formatMultiplier(pitch)}",
            )
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VibraDialogButton(
          onClick = {
            tempo = 1f
            pitch = 1f
            applyPlaybackParameters(tempo, pitch)
          },
          modifier = Modifier.weight(1f),
        ) {
          Text(stringResource(R.string.reset))
        }
        VibraDialogButton(onClick = onDismiss, primary = true, modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.vibra_menu_done))
        }
      }
    }
  }
}

private enum class PitchMode {
  Semitones,
  Multiplier,
}

private const val TempoMin = 0.25f
private const val TempoMax = 2f
private const val PitchMin = 0.25f
private const val PitchMax = 2f

private fun Float.safeCoerceIn(min: Float, max: Float, fallback: Float): Float {
  val safe = if (this.isFinite()) this else fallback
  return safe.coerceIn(min, max)
}

private fun Float.quantize(step: Float): Float {
  if (step <= 0f) return this
  return (round(this / step) * step).coerceAtLeast(0f)
}

private fun pitchToSemitones(pitch: Float): Int {
  val safePitch = pitch.safeCoerceIn(PitchMin, PitchMax, fallback = 1f).coerceAtLeast(0.0001f)
  return (12f * log2(safePitch)).roundToInt().coerceIn(-12, 12)
}

private fun semitonesToPitch(semitones: Int): Float =
  2f.pow(semitones.toFloat() / 12f).coerceIn(PitchMin, PitchMax)

internal fun isPitchSemitoneAligned(pitch: Float): Boolean {
  val safePitch = pitch.safeCoerceIn(PitchMin, PitchMax, fallback = 1f).coerceAtLeast(0.0001f)
  val semitones = (12f * log2(safePitch)).roundToInt()
  if (semitones !in -12..12) return false
  val reconstructed = 2f.pow(semitones.toFloat() / 12f)
  return abs(reconstructed - pitch) < 0.0015f
}

@Composable
private fun formatMultiplier(multiplier: Float): String =
  String.format(
    androidx.compose.ui.platform.LocalResources.current.configuration.locales[0],
    "%.2f",
    multiplier,
  )

private fun sliderToMultiplier(slider: Float): Float {
  val t = slider.coerceIn(0f, 1f)
  val y = (t - 0.5f) * 2f
  val curve = 2.2f
  val absY = abs(y).pow(curve)
  val shaped =
    when {
      y > 0f -> absY
      y < 0f -> -absY
      else -> 0f
    }
  val exponent = if (y < 0f) 2f * shaped else shaped
  return 2f.pow(exponent).coerceIn(TempoMin, TempoMax)
}

private fun multiplierToSlider(multiplier: Float): Float {
  val m = multiplier.coerceIn(TempoMin, TempoMax)
  val log = log2(m)
  val curve = 2.2f
  val shaped = if (m < 1f) (log / 2f) else log
  val absShaped = abs(shaped).pow(1f / curve)
  val y =
    when {
      shaped > 0f -> absShaped
      shaped < 0f -> -absShaped
      else -> 0f
    }
  return (0.5f + y / 2f).coerceIn(0f, 1f)
}

// Vibra: resolves navigable artist and album targets for PlayerMenu, falling back to DB and fetched metadata.
internal data class PlayerMenuNavigationTargets(
  val artists: List<MediaMetadata.Artist>,
  val albumId: String?,
)

internal fun resolvePodcastBrowseId(
  mediaMetadata: MediaMetadata,
  librarySong: Song?,
): String? =
  mediaMetadata.album?.id?.takeIf { it.startsWith("MPSP") }
    ?: mediaMetadata.artists.firstOrNull()?.id?.takeIf { it.startsWith("MPSP") }
    ?: librarySong?.album?.id?.takeIf { it.startsWith("MPSP") }
    ?: librarySong?.song?.albumId?.takeIf { it.startsWith("MPSP") }
    ?: librarySong?.artists?.firstOrNull { it.id.startsWith("MPSP") }?.id

internal fun needsRemotePlayerMenuMetadata(
  mediaMetadata: MediaMetadata,
  targets: PlayerMenuNavigationTargets,
  isLocalMedia: Boolean,
): Boolean {
  if (
    isLocalMedia ||
      mediaMetadata.isPodcast ||
      mediaMetadata.id.isBlank() ||
      mediaMetadata.id.isHybridTrackId() ||
      mediaMetadata.id.startsWith(ExternalAwareMediaSourceFactory.EXT_PREFIX)
  ) {
    return false
  }
  val expectedArtistCount = mediaMetadata.artists.count { it.name.isNotBlank() }
  val hasUnresolvedArtists =
    targets.artists.isEmpty() ||
      (expectedArtistCount > 0 && targets.artists.size < expectedArtistCount)
  return hasUnresolvedArtists || targets.albumId == null
}

internal fun resolvePlayerMenuNavigationTargets(
  mediaMetadata: MediaMetadata,
  librarySong: Song?,
  fetchedMetadata: MediaMetadata?,
  isLocalMedia: Boolean =
    librarySong?.song?.isLocal == true || mediaMetadata.id.isLocalMediaId(),
): PlayerMenuNavigationTargets {
  val libraryArtists =
    librarySong?.artists
      ?.filter { it.id.isNotBlank() && it.name.isNotBlank() }
      ?.map { MediaMetadata.Artist(id = it.id, name = it.name, thumbnailUrl = it.thumbnailUrl) }
      .orEmpty()
  val fetchedArtists =
    fetchedMetadata?.artists?.filter { !it.id.isNullOrBlank() && it.name.isNotBlank() }.orEmpty()

  val baseArtists = mediaMetadata.artists
  val artists =
    when {
      baseArtists.isEmpty() || baseArtists.none { !it.id.isNullOrBlank() } ->
        libraryArtists.ifEmpty { fetchedArtists }
      baseArtists.all { !it.id.isNullOrBlank() } -> baseArtists
      else -> {
        val fallbackByName =
          HashMap<String, MediaMetadata.Artist>(libraryArtists.size + fetchedArtists.size)
        fetchedArtists.forEach { artist ->
          fallbackByName.putIfAbsent(artist.name.trim().lowercase(Locale.ROOT), artist)
        }
        libraryArtists.forEach { artist ->
          fallbackByName[artist.name.trim().lowercase(Locale.ROOT)] = artist
        }
        baseArtists.mapNotNull { artist ->
          if (!artist.id.isNullOrBlank()) {
            artist
          } else {
            fallbackByName[artist.name.trim().lowercase(Locale.ROOT)]?.let { resolved ->
              artist.copy(
                id = resolved.id,
                thumbnailUrl = artist.thumbnailUrl ?: resolved.thumbnailUrl,
              )
            }
          }
        }
      }
    }

  val mediaAlbumId =
    mediaMetadata.album?.let { album ->
      album.id.takeIf { it.isNotBlank() && it != album.title }
    }
  val libraryAlbumId =
    librarySong?.album?.id?.takeIf { it.isNotBlank() }
      ?: librarySong?.song?.albumId?.takeIf { it.isNotBlank() }
  val fetchedAlbumId =
    fetchedMetadata?.album?.let { album ->
      album.id.takeIf { it.isNotBlank() && it != album.title }
    }
  val fallbackMediaAlbumId =
    if (isLocalMedia) {
      mediaMetadata.album?.id?.takeIf { it.isNotBlank() }
    } else {
      null
    }

  val albumId = mediaAlbumId ?: libraryAlbumId ?: fetchedAlbumId ?: fallbackMediaAlbumId

  return PlayerMenuNavigationTargets(artists = artists, albumId = albumId)
}
