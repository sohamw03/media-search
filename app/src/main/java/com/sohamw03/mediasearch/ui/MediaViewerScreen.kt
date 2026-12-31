package com.sohamw03.mediasearch.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val VIEWER_MAX_SCALE = 6f
private const val VIEWER_ZOOMED_THRESHOLD = 1.01f
private const val VIEWER_FULL_IMAGE_DIMENSION = 2048

/** Neighbour preload size; full size stays reserved for the page being viewed. */
private const val VIEWER_PRELOAD_DIMENSION = 1024

private val VIEWER_ZOOM_SPEC =
  spring<Float>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
private val VIEWER_PAN_SPEC =
  spring<Offset>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)

/**
 * Fullscreen media viewer: swipes horizontally through [assets] like a carousel, pinch-zooms or
 * double-tap-zooms photos, and plays videos in place. The list it is given is usually the current
 * grid contents (search results or the whole library), starting at [startAssetId].
 */
@Composable
fun MediaViewerScreen(
  assets: List<PhotoAsset>,
  startAssetId: String,
  photoLibraryService: PhotoLibraryService,
  onDismiss: () -> Unit,
  onFindSimilar: ((PhotoAsset) -> Unit)? = null,
  onCurrentAssetChanged: ((String) -> Unit)? = null,
  loadEmbedding: (suspend (String) -> SemanticRetrievalResult?)? = null,
) {
  if (assets.isEmpty()) return
  val context = LocalContext.current

  val pagerState =
    rememberPagerState(
      initialPage = remember(assets, startAssetId) {
        assets.indexOfFirst { it.id == startAssetId }.coerceAtLeast(0)
      }
    ) {
      assets.size
    }

  var chromeVisible by remember { mutableStateOf(true) }
  var infoRecordId by remember { mutableStateOf<String?>(null) }
  val currentAsset = assets.getOrNull(pagerState.currentPage)
  LaunchedEffect(currentAsset?.id) {
    currentAsset?.id?.let { onCurrentAssetChanged?.invoke(it) }
  }

  // While the overlay fades out, replace the pager/player with a plain image. It has no pointer
  // input, so the grid underneath becomes usable immediately instead of waiting for the fade.
  if (LocalOverlayDismissing.current) {
    DismissPreview(
      asset = currentAsset ?: assets.first(),
      photoLibraryService = photoLibraryService,
    )
    return
  }

  // Warm neighbouring photos only; videos and audio load their poster/artwork on arrival.
  LaunchedEffect(pagerState.settledPage, assets) {
    val current = pagerState.settledPage
    for (index in (current - 1)..(current + 1)) {
      if (index == current) continue
      val asset = assets.getOrNull(index) ?: continue
      if (asset.isVideo || asset.isAudio) continue
      launch {
        try {
          photoLibraryService.loadBitmap(asset, targetDimension = VIEWER_PRELOAD_DIMENSION)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Throwable) {
          // A failed neighbour preload must not close the viewer.
        }
      }
    }
  }

  // A single player is reused for every video and audio file in the carousel.
  val player = remember { ExoPlayer.Builder(context).build() }
  DisposableEffect(Unit) {
    player.setAudioAttributes(
      AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build(),
      /* handleAudioFocus = */ true,
    )
    player.setHandleAudioBecomingNoisy(true)
    onDispose { player.release() }
  }

  // Pause when the app leaves the foreground so nothing keeps sounding in the background.
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) {
          player.pause()
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(pagerState.currentPage) {
    val asset = assets.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
    if (asset.isVideo || asset.isAudio) {
      player.setMediaItem(MediaItem.fromUri(asset.contentUri))
      player.prepare()
      player.playWhenReady = true
    } else {
      player.stop()
      player.clearMediaItems()
    }
  }

  Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    // Keep photos inside the safe area (below the status bar, above the gesture area): a
    // screen-ratio screenshot would otherwise fill the display edge to edge and sit right under
    // the system bars. The bars stay visible, so back remains a single swipe.
    HorizontalPager(
      state = pagerState,
      // Keep the stock 0.5 slow-release threshold.
      modifier =
        Modifier.fillMaxSize()
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
    ) { page ->
      val asset = assets[page]
      when {
        asset.isAudio ->
          AudioPage(
            asset = asset,
            player = player,
            isCurrentPage = page == pagerState.currentPage,
            photoLibraryService = photoLibraryService,
            bottomInsetPx = 0,
          )
        asset.isVideo ->
          VideoPage(
            asset = asset,
            player = player,
            isCurrentPage = page == pagerState.currentPage,
            photoLibraryService = photoLibraryService,
            bottomInsetPx = 0,
          )
        else ->
          ImagePage(
            asset = asset,
            photoLibraryService = photoLibraryService,
            onTap = { chromeVisible = !chromeVisible },
          )
      }
    }

    if (chromeVisible) {
      ViewerTopChrome(
        asset = currentAsset,
        position = pagerState.currentPage + 1,
        count = assets.size,
        onClose = onDismiss,
        onFindSimilar = onFindSimilar,
        onShowInfo =
          if (currentAsset != null && loadEmbedding != null) {
            { infoRecordId = currentAsset.id }
          } else null,
        modifier = Modifier.align(Alignment.TopCenter),
      )
    }
  }

  val recordId = infoRecordId
  if (recordId != null && loadEmbedding != null) {
    EmbeddingInfoDialog(
      recordId = recordId,
      similarity = null,
      mediaPath = assets.firstOrNull { it.id == recordId }?.filePath,
      loadRecord = loadEmbedding,
      onDismiss = { infoRecordId = null },
    )
  }
}

// -----------------------------------------------------------------------------------------------
// Chrome
// -----------------------------------------------------------------------------------------------

/** One-line text that ellipsizes from the start, so the deepest folder stays visible. */
@Composable
private fun StartEllipsisText(
  text: String,
  style: TextStyle,
  color: Color,
  modifier: Modifier = Modifier,
) {
  val measurer = rememberTextMeasurer()
  BoxWithConstraints(modifier) {
    val maxWidth = constraints.maxWidth
    val display =
      remember(text, maxWidth, style) {
        if (maxWidth == Constraints.Infinity) {
          text
        } else {
          val full = measurer.measure(text, style, maxLines = 1, softWrap = false)
          if (full.size.width <= maxWidth) {
            text
          } else {
            var low = 0
            var high = text.length
            while (low < high) {
              val mid = (low + high + 1) / 2
              val candidate = "…" + text.takeLast(mid)
              val width =
                measurer.measure(candidate, style, maxLines = 1, softWrap = false).size.width
              if (width <= maxWidth) low = mid else high = mid - 1
            }
            "…" + text.takeLast(low)
          }
        }
      }
    Text(text = display, style = style, color = color, maxLines = 1, overflow = TextOverflow.Clip)
  }
}

@Composable
private fun ViewerTopChrome(
  asset: PhotoAsset?,
  position: Int,
  count: Int,
  onClose: () -> Unit,
  onFindSimilar: ((PhotoAsset) -> Unit)?,
  onShowInfo: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  // The scrim is dark, but the light theme's content color is near-black: the default ripple would
  // be black on black. Force a white interaction color for every chrome button.
  val buttonColors = IconButtonDefaults.iconButtonColors(contentColor = Color.White)
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .background(Color.Black.copy(alpha = 0.45f))
        .statusBarsPadding()
        .padding(horizontal = 6.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(onClick = onClose, colors = buttonColors) {
      Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
    }
    if (asset != null) {
      val directory = remember(asset.filePath) { asset.filePath.substringBeforeLast('/', "") }
      Column(modifier = Modifier.weight(1f).padding(start = 4.dp, end = 8.dp)) {
        Text(
          text = asset.displayName.ifBlank { if (asset.isVideo) "Video" else "Photo" },
          color = Color.White,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (directory.isNotBlank()) {
          StartEllipsisText(
            text = directory,
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelSmall,
          )
        }
        Text(
          text = "$position of $count",
          color = Color.White.copy(alpha = 0.7f),
          style = MaterialTheme.typography.labelSmall,
        )
      }
    } else {
      Spacer(modifier = Modifier.weight(1f))
    }
    if (asset != null && onFindSimilar != null) {
      IconButton(onClick = { onFindSimilar(asset) }, colors = buttonColors) {
        Icon(Icons.Default.Search, contentDescription = "Find similar", tint = Color.White)
      }
    }
    if (asset != null) {
      IconButton(onClick = { ShareUtils.shareAsset(context, asset) }, colors = buttonColors) {
        Icon(Icons.Default.Share, contentDescription = "Share", tint = Color.White)
      }
      IconButton(onClick = { ShareUtils.openWith(context, asset) }, colors = buttonColors) {
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open with", tint = Color.White)
      }
    }
    if (onShowInfo != null) {
      IconButton(onClick = onShowInfo, colors = buttonColors) {
        Icon(Icons.Default.Info, contentDescription = "Media details", tint = Color.White)
      }
    }
  }
}

// -----------------------------------------------------------------------------------------------
// Pages
// -----------------------------------------------------------------------------------------------

/**
 * Non-interactive stand-in shown during a fullscreen preview's dismissal fade. It uses the
 * already-loaded full-size bitmap when available, so the first frame of the fade is the photo the
 * user was just looking at rather than a black frame.
 */
@Composable
private fun DismissPreview(asset: PhotoAsset, photoLibraryService: PhotoLibraryService) {
  val initialBitmap =
    remember(asset.id) {
      photoLibraryService.getCachedBitmap(asset, VIEWER_FULL_IMAGE_DIMENSION)
        ?: photoLibraryService.getCachedBitmap(asset, 1024)
        ?: photoLibraryService.getCachedBitmap(asset, 512)
        ?: photoLibraryService.getCachedBitmap(asset, 256)
    }
  val bitmap by
    produceState<Bitmap?>(initialValue = initialBitmap, key1 = asset.id) {
      if (value == null) {
        value = photoLibraryService.loadBitmap(asset, targetDimension = 1024)
      }
    }
  Box(
    modifier = Modifier.fillMaxSize().background(Color.Black),
    contentAlignment = Alignment.Center,
  ) {
    bitmap?.let { loaded ->
      val imageBitmap = remember(loaded) { loaded.asImageBitmap() }
      Image(
        bitmap = imageBitmap,
        contentDescription = asset.displayName,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
      )
    }
  }
}

@Composable
private fun ImagePage(
  asset: PhotoAsset,
  photoLibraryService: PhotoLibraryService,
  onTap: () -> Unit,
) {
  val initialBitmap =
    remember(asset.id) {
      photoLibraryService.getCachedBitmap(asset, VIEWER_FULL_IMAGE_DIMENSION)
        ?: photoLibraryService.getCachedBitmap(asset, VIEWER_PRELOAD_DIMENSION)
    }
  var bitmap by remember(asset.id) { mutableStateOf<Bitmap?>(initialBitmap) }
  LaunchedEffect(asset.id) {
    bitmap =
      photoLibraryService.getCachedBitmap(asset, VIEWER_FULL_IMAGE_DIMENSION)
        ?: photoLibraryService.loadBitmap(asset, VIEWER_FULL_IMAGE_DIMENSION)
        ?: bitmap
  }
  val loaded = bitmap
  if (loaded == null) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      CircularProgressIndicator(color = Color.White)
    }
  } else {
    ZoomableImage(bitmap = loaded, assetId = asset.id, onTap = onTap)
  }
}

@Composable
private fun VideoPage(
  asset: PhotoAsset,
  player: ExoPlayer,
  isCurrentPage: Boolean,
  photoLibraryService: PhotoLibraryService,
  bottomInsetPx: Int,
) {
  var failed by remember(asset.id) { mutableStateOf(false) }

  LaunchedEffect(isCurrentPage, asset.id) {
    if (isCurrentPage) failed = false
  }
  if (isCurrentPage) {
    DisposableEffect(player, asset.id) {
      val listener =
        object : Player.Listener {
          override fun onPlayerError(error: PlaybackException) {
            if (player.currentMediaItem?.localConfiguration?.uri == asset.contentUri) {
              failed = true
            }
          }

          override fun onPlaybackStateChanged(playbackState: Int) {
            // A retry that starts playing again should clear the message.
            if (playbackState == Player.STATE_READY) failed = false
          }
        }
      player.addListener(listener)
      onDispose { player.removeListener(listener) }
    }
  }

  Box(
    modifier =
      Modifier.fillMaxSize().padding(bottom = with(LocalDensity.current) { bottomInsetPx.toDp() }),
    contentAlignment = Alignment.Center,
  ) {
    if (isCurrentPage) {
      AndroidView(
        factory = { ctx ->
          PlayerView(ctx).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setPlayer(player)
          }
        },
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      // Off-screen pages show the video's poster frame until they become current.
      VideoPoster(asset = asset, photoLibraryService = photoLibraryService)
    }
    if (failed) {
      // PlayerView only shows its own error text when a provider is installed; match the audio
      // controls instead and leave "Open with" in the top chrome as the escape hatch.
      Text(
        text = "This file can't be played.",
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .padding(start = 16.dp, end = 16.dp, bottom = 72.dp)
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
      )
    }
  }
}

@Composable
private fun VideoPoster(asset: PhotoAsset, photoLibraryService: PhotoLibraryService) {
  var bitmap by remember(asset.id) { mutableStateOf<Bitmap?>(null) }
  LaunchedEffect(asset.id) {
    bitmap = photoLibraryService.loadBitmap(asset, targetDimension = 1024)
  }
  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    val loaded = bitmap
    if (loaded != null) {
      Image(
        bitmap = loaded.asImageBitmap(),
        contentDescription = asset.displayName,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize(),
      )
    }
    Icon(
      imageVector = Icons.Default.PlayArrow,
      contentDescription = null,
      tint = Color.White.copy(alpha = 0.85f),
      modifier = Modifier.size(72.dp),
    )
  }
}

// -----------------------------------------------------------------------------------------------
// Audio
// -----------------------------------------------------------------------------------------------

/**
 * Page for an audio file: artwork plus transport controls, played by the carousel's shared player.
 * Controls only show on the current page, since the player only ever plays that item.
 */
@Composable
private fun AudioPage(
  asset: PhotoAsset,
  player: ExoPlayer,
  isCurrentPage: Boolean,
  photoLibraryService: PhotoLibraryService,
  bottomInsetPx: Int,
) {
  Box(
    modifier =
      Modifier.fillMaxSize().padding(bottom = with(LocalDensity.current) { bottomInsetPx.toDp() }),
  ) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      AudioArtwork(asset = asset, photoLibraryService = photoLibraryService)
    }
    if (isCurrentPage) {
      AudioTransportControls(
        player = player,
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 12.dp),
      )
    }
  }
}

/** Large artwork (or a music note stand-in) for the audio file being played. */
@Composable
private fun AudioArtwork(asset: PhotoAsset, photoLibraryService: PhotoLibraryService) {
  var bitmap by remember(asset.id) { mutableStateOf<Bitmap?>(null) }
  LaunchedEffect(asset.id) {
    bitmap = photoLibraryService.loadBitmap(asset, targetDimension = 512)
  }

  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    modifier = Modifier.size(240.dp),
  ) {
    val loaded = bitmap
    if (loaded != null) {
      Image(
        bitmap = loaded.asImageBitmap(),
        contentDescription = asset.displayName,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
          imageVector = Icons.Rounded.MusicNote,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
          modifier = Modifier.size(96.dp),
        )
      }
    }
  }
}

/** Play/pause, 10 second seek buttons, and a seek bar driven by the shared player. */
@Composable
private fun AudioTransportControls(player: ExoPlayer, modifier: Modifier = Modifier) {
  var isPlaying by remember { mutableStateOf(false) }
  var failed by remember { mutableStateOf(false) }
  var positionMs by remember { mutableLongStateOf(0L) }
  var durationMs by remember { mutableLongStateOf(0L) }
  var dragging by remember { mutableStateOf(false) }
  var dragPositionMs by remember { mutableFloatStateOf(0f) }

  DisposableEffect(player) {
    val listener =
      object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
          isPlaying = playing
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
          if (playbackState == Player.STATE_READY) {
            durationMs = player.duration.coerceAtLeast(0L)
          }
          if (playbackState == Player.STATE_ENDED) {
            player.seekTo(0)
            player.pause()
          }
        }

        override fun onPlayerError(error: PlaybackException) {
          failed = true
        }
      }
    player.addListener(listener)
    isPlaying = player.isPlaying
    onDispose { player.removeListener(listener) }
  }

  // Keep the seek bar and clock moving while playback runs.
  LaunchedEffect(player) {
    while (true) {
      if (!dragging) {
        positionMs = player.currentPosition.coerceAtLeast(0L)
      }
      if (player.duration > 0) {
        durationMs = player.duration
      }
      delay(200)
    }
  }

  Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
    val maxDuration = maxOf(durationMs, 1L).toFloat()
    val shownPosition =
      (if (dragging) dragPositionMs else positionMs.toFloat()).coerceIn(0f, maxDuration)
    Slider(
      value = shownPosition,
      valueRange = 0f..maxDuration,
      onValueChange = {
        dragging = true
        dragPositionMs = it
      },
      onValueChangeFinished = {
        player.seekTo(dragPositionMs.toLong())
        positionMs = dragPositionMs.toLong()
        dragging = false
      },
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      Text(
        text = formatDuration(shownPosition.toLong()),
        color = Color.White.copy(alpha = 0.7f),
        style = MaterialTheme.typography.labelMedium,
      )
      Text(
        text = if (durationMs > 0) formatDuration(durationMs) else "--:--",
        color = Color.White.copy(alpha = 0.7f),
        style = MaterialTheme.typography.labelMedium,
      )
    }
    Spacer(modifier = Modifier.size(8.dp))
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
      IconButton(onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) }) {
        Icon(
          imageVector = Icons.Default.Replay10,
          contentDescription = "Back 10 seconds",
          tint = Color.White,
          modifier = Modifier.size(36.dp),
        )
      }
      FilledIconButton(
        onClick = { if (player.isPlaying) player.pause() else player.play() },
        modifier = Modifier.size(72.dp),
      ) {
        Icon(
          imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
          contentDescription = if (isPlaying) "Pause" else "Play",
          modifier = Modifier.size(36.dp),
        )
      }
      IconButton(onClick = { player.seekTo(player.currentPosition + 10_000L) }) {
        Icon(
          imageVector = Icons.Default.Forward10,
          contentDescription = "Forward 10 seconds",
          tint = Color.White,
          modifier = Modifier.size(36.dp),
        )
      }
    }
    if (failed) {
      Spacer(modifier = Modifier.size(8.dp))
      Text(
        text = "This file can't be played.",
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
      )
    }
  }
}

// -----------------------------------------------------------------------------------------------
// Zoomable photo
// -----------------------------------------------------------------------------------------------

/**
 * Photo with pinch-to-zoom, drag-to-pan while zoomed, and double-tap to toggle zoom. Single-finger
 * drags are only consumed while zoomed so the pager keeps its horizontal swipe at scale 1.
 */
@Composable
private fun ZoomableImage(bitmap: Bitmap, assetId: String, onTap: () -> Unit) {
  var scale by remember(assetId) { mutableFloatStateOf(1f) }
  var offset by remember(assetId) { mutableStateOf(Offset.Zero) }
  var zoomed by remember(assetId) { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  var zoomAnimation by remember(assetId) { mutableStateOf<Job?>(null) }
  var containerSize by remember { mutableStateOf(IntSize.Zero) }

  fun animateZoom() {
    zoomAnimation?.cancel()
    zoomAnimation =
      scope.launch {
        if (zoomed) {
          zoomed = false
          launch {
            animate(
              initialValue = scale,
              targetValue = 1f,
              animationSpec = VIEWER_ZOOM_SPEC,
            ) { value, _ ->
              scale = value
            }
          }
          animate(
            typeConverter = Offset.VectorConverter,
            initialValue = offset,
            targetValue = Offset.Zero,
            animationSpec = VIEWER_PAN_SPEC,
          ) { value, _ ->
            offset = value
          }
        } else {
          zoomed = true
          animate(
            initialValue = scale,
            targetValue = 2.5f,
            animationSpec = VIEWER_ZOOM_SPEC,
          ) { value, _ ->
            scale = value
          }
        }
      }
  }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .onSizeChanged { containerSize = it }
        .pointerInput(assetId) {
          awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            zoomAnimation?.cancel()
            while (true) {
              val event = awaitPointerEvent()
              if (event.changes.none { it.pressed }) break
              val zoom = event.calculateZoom()
              val pan = event.calculatePan()
              val targetScale = (scale * zoom).coerceIn(1f, VIEWER_MAX_SCALE)
              val panWhileZoomed = targetScale > VIEWER_ZOOMED_THRESHOLD && pan != Offset.Zero
              if (zoom != 1f || panWhileZoomed) {
                val maxX = containerSize.width * (targetScale - 1f) / 2f
                val maxY = containerSize.height * (targetScale - 1f) / 2f
                scale = targetScale
                zoomed = targetScale > VIEWER_ZOOMED_THRESHOLD
                offset =
                  Offset(
                    x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                    y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                  )
                event.changes.forEach { if (it.positionChanged()) it.consume() }
              }
            }
          }
        }
        .pointerInput(assetId) {
          detectTapGestures(
            onTap = { onTap() },
            onDoubleTap = { animateZoom() },
          )
        }
  ) {
    Image(
      bitmap = bitmap.asImageBitmap(),
      contentDescription = null,
      contentScale = ContentScale.Fit,
      modifier =
        Modifier.fillMaxSize().graphicsLayer {
          scaleX = scale
          scaleY = scale
          translationX = offset.x
          translationY = offset.y
        },
    )
  }
}
