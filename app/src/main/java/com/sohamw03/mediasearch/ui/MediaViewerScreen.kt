package com.sohamw03.mediasearch.ui

import android.graphics.Bitmap
import android.text.format.Formatter
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.IconToggleButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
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
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.sources.PRIMARY_VOLUME_ID
import com.sohamw03.mediasearch.sources.splitFolderKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val VIEWER_MAX_SCALE = 6f
private const val VIEWER_ZOOMED_THRESHOLD = 1.01f
private const val VIEWER_FULL_IMAGE_DIMENSION = 2048
private const val VIEWER_PRELOAD_DIMENSION = 1024

private val VIEWER_ZOOM_SPEC =
  spring<Float>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
private val VIEWER_PAN_SPEC =
  spring<Offset>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
private val DETAILS_DIALOG_SHAPE = RoundedCornerShape(22.dp)
private val PLAY_PAUSE_SHAPES_PAUSED = CircleShape
private val PLAY_PAUSE_SHAPES_PLAYING = RoundedCornerShape(24.dp)
private val PLAY_PAUSE_SHAPES_PRESSED = RoundedCornerShape(18.dp)
private val SKIP_PRESSED_SHAPE = RoundedCornerShape(18.dp)
private val SKIP_CONTAINER_COLOR = Color(0xFF2A2F3D)
private val SKIP_CONTENT_COLOR = Color(0xFFE8EDF7)

sealed interface PreviewItem {
  val id: String

  data class Media(val asset: PhotoAsset) : PreviewItem {
    override val id: String get() = asset.id
  }

  data class TextDoc(val document: DocumentAsset) : PreviewItem {
    override val id: String get() = document.id
  }
}

@Composable
fun MediaViewerScreen(
  items: List<PreviewItem>,
  startItemId: String,
  photoLibraryService: PhotoLibraryService,
  indexedIds: Set<String> = emptySet(),
  onDismiss: () -> Unit,
  onFindSimilarMedia: ((PhotoAsset) -> Unit)? = null,
  onFindSimilarDocument: ((DocumentAsset) -> Unit)? = null,
  onOpenWithDocument: ((DocumentAsset) -> Unit)? = null,
  loadTextPreview: (suspend (DocumentAsset) -> TextPreviewState)? = null,
  onCurrentItemChanged: ((String) -> Unit)? = null,
) {
  if (items.isEmpty()) return
  val context = LocalContext.current

  val pagerState =
    rememberPagerState(
      initialPage = remember(items, startItemId) {
        items.indexOfFirst { it.id == startItemId }.coerceAtLeast(0)
      }
    ) {
      items.size
    }

  var chromeVisible by remember { mutableStateOf(true) }
  var detailsItem by remember { mutableStateOf<PreviewItem?>(null) }
  val currentItem = items.getOrNull(pagerState.currentPage)
  LaunchedEffect(currentItem?.id) {
    currentItem?.id?.let { onCurrentItemChanged?.invoke(it) }
    chromeVisible = true
  }

  if (LocalOverlayDismissing.current) {
    DismissPreview(
      item = currentItem ?: items.first(),
      photoLibraryService = photoLibraryService,
    )
    return
  }

  LaunchedEffect(pagerState.settledPage, items) {
    val current = pagerState.settledPage
    for (index in (current - 1)..(current + 1)) {
      if (index == current) continue
      val asset = (items.getOrNull(index) as? PreviewItem.Media)?.asset ?: continue
      if (asset.isVideo || asset.isAudio) continue
      launch {
        try {
          photoLibraryService.loadBitmap(asset, targetDimension = VIEWER_PRELOAD_DIMENSION)
        } catch (e: CancellationException) {
          throw e
        } catch (_: Throwable) {
        }
      }
    }
  }

  val player = remember { ExoPlayer.Builder(context).build() }
  DisposableEffect(Unit) {
    player.setAudioAttributes(
      AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build(),
      true,
    )
    player.setHandleAudioBecomingNoisy(true)
    onDispose { player.release() }
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) player.pause()
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(currentItem?.id) {
    val asset = (currentItem as? PreviewItem.Media)?.asset
    if (asset != null && (asset.isVideo || asset.isAudio)) {
      player.setMediaItem(MediaItem.fromUri(asset.contentUri))
      player.prepare()
      player.playWhenReady = true
    } else {
      player.stop()
      player.clearMediaItems()
    }
  }

  Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    HorizontalPager(
      state = pagerState,
      modifier =
        Modifier.fillMaxSize()
          .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
    ) { page ->
      when (val item = items[page]) {
        is PreviewItem.TextDoc -> {
          if (loadTextPreview != null) {
            TextPreviewPage(
              document = item.document,
              loadTextPreview = loadTextPreview,
              onTap = { chromeVisible = !chromeVisible },
            )
          }
        }
        is PreviewItem.Media -> {
          val asset = item.asset
          when {
            asset.isAudio ->
              AudioPage(
                asset = asset,
                player = player,
                isCurrentPage = page == pagerState.currentPage,
                photoLibraryService = photoLibraryService,
                onTap = { chromeVisible = !chromeVisible },
              )
            asset.isVideo ->
              VideoPage(
                asset = asset,
                player = player,
                isCurrentPage = page == pagerState.currentPage,
                photoLibraryService = photoLibraryService,
                onControllerVisibilityChanged = { visible -> chromeVisible = visible },
              )
            else ->
              ImagePage(
                asset = asset,
                photoLibraryService = photoLibraryService,
                onTap = { chromeVisible = !chromeVisible },
              )
          }
        }
      }
    }

    AnimatedVisibility(
      visible = chromeVisible,
      enter = fadeIn(),
      exit = fadeOut(),
      modifier = Modifier.align(Alignment.TopCenter),
    ) {
      PreviewTopChrome(
        item = currentItem,
        onDismiss = onDismiss,
        onFindSimilar =
          when (currentItem) {
            is PreviewItem.Media ->
              onFindSimilarMedia?.let { callback -> { callback(currentItem.asset) } }
            is PreviewItem.TextDoc ->
              onFindSimilarDocument?.let { callback -> { callback(currentItem.document) } }
            null -> null
          },
        onShare = {
          when (currentItem) {
            is PreviewItem.Media -> ShareUtils.shareAsset(context, currentItem.asset)
            is PreviewItem.TextDoc -> ShareUtils.shareDocument(context, currentItem.document)
            null -> Unit
          }
        },
        onOpenWith =
          when (currentItem) {
            is PreviewItem.Media -> { { ShareUtils.openWith(context, currentItem.asset) } }
            is PreviewItem.TextDoc ->
              onOpenWithDocument?.let { callback -> { callback(currentItem.document) } }
            null -> null
          },
        onShowInfo = currentItem?.let { { detailsItem = it } },
      )
    }
  }

  val openDetails = detailsItem
  if (openDetails != null) {
    PreviewDetailsDialog(
      item = openDetails,
      isIndexed = openDetails.id in indexedIds,
      onDismiss = { detailsItem = null },
    )
  }
}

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
private fun PreviewTopChrome(
  item: PreviewItem?,
  onDismiss: () -> Unit,
  onFindSimilar: (() -> Unit)?,
  onShare: () -> Unit,
  onOpenWith: (() -> Unit)?,
  onShowInfo: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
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
    IconButton(onClick = onDismiss, colors = buttonColors) {
      Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
    }
    if (item != null) {
      val (title, folderPath) =
        remember(item) { previewTitleAndFolder(item) }
      Column(modifier = Modifier.weight(1f).padding(start = 4.dp, end = 8.dp)) {
        Text(
          text = title,
          color = Color.White,
          style = MaterialTheme.typography.bodyMedium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (folderPath.isNotBlank()) {
          StartEllipsisText(
            text = folderPath,
            color = Color.White.copy(alpha = 0.6f),
            style = MaterialTheme.typography.labelSmall,
          )
        }
      }
    } else {
      Spacer(modifier = Modifier.weight(1f))
    }
    if (onFindSimilar != null) {
      IconButton(onClick = onFindSimilar, colors = buttonColors) {
        Icon(Icons.Default.Search, contentDescription = "Find similar", tint = Color.White)
      }
    }
    if (item != null) {
      IconButton(onClick = onShare, colors = buttonColors) {
        Icon(Icons.Default.Share, contentDescription = "Share", tint = Color.White)
      }
    }
    if (onOpenWith != null) {
      IconButton(onClick = onOpenWith, colors = buttonColors) {
        Icon(
          Icons.AutoMirrored.Filled.OpenInNew,
          contentDescription = "Open with",
          tint = Color.White,
        )
      }
    }
    if (onShowInfo != null) {
      IconButton(onClick = onShowInfo, colors = buttonColors) {
        Icon(Icons.Default.Info, contentDescription = "Details", tint = Color.White)
      }
    }
  }
}

private fun previewTitleAndFolder(item: PreviewItem): Pair<String, String> =
  when (item) {
    is PreviewItem.Media -> {
      val asset = item.asset
      val title =
        asset.displayName.ifBlank {
          when {
            asset.isAudio -> "Audio"
            asset.isVideo -> "Video"
            else -> "Photo"
          }
        }
      val folder =
        formatFolderKey(asset.folderKey)
          ?: asset.filePath
            .substringBeforeLast('/', "")
            .removePrefix("/storage/emulated/0/")
            .ifBlank { "/" }
      title to folder
    }
    is PreviewItem.TextDoc -> {
      val document = item.document
      val title = document.displayName.ifBlank { document.kind.label }
      val folder =
        formatFolderKey(document.sourceUri)
          ?: document.uri.path?.substringBeforeLast('/', "")?.ifBlank { "/" }.orEmpty()
      title to folder
    }
  }

private fun formatFolderKey(key: String?): String? {
  val split = key?.let(::splitFolderKey) ?: return null
  val (volumeId, relative) = split
  return when {
    volumeId == PRIMARY_VOLUME_ID -> relative.ifBlank { "/" }
    relative.isBlank() -> volumeId
    else -> "$volumeId:$relative"
  }
}

@Composable
private fun PreviewDetailsDialog(
  item: PreviewItem,
  isIndexed: Boolean,
  onDismiss: () -> Unit,
) {
  val context = LocalContext.current
  val name: String
  val type: String
  val durationMs: Long?
  val sizeBytes: Long
  val modifiedMs: Long
  val path: String
  when (item) {
    is PreviewItem.Media -> {
      val asset = item.asset
      type =
        when {
          asset.isAudio -> "Audio"
          asset.isVideo -> "Video"
          else -> "Photo"
        }
      name = asset.displayName.ifBlank { type }
      durationMs = asset.durationMs?.takeIf { it > 0L && (asset.isVideo || asset.isAudio) }
      sizeBytes = asset.sizeBytes
      modifiedMs = if (asset.dateModified > 0L) asset.dateModified * 1000L else 0L
      path = asset.filePath.ifBlank { asset.contentUri.toString() }
    }
    is PreviewItem.TextDoc -> {
      val document = item.document
      type = document.subtitle
      name = document.displayName.ifBlank { document.kind.label }
      durationMs = null
      sizeBytes = document.sizeBytes
      modifiedMs = document.lastModified
      path = document.uri.path?.takeIf { it.isNotBlank() } ?: document.uri.toString()
    }
  }

  Dialog(onDismissRequest = onDismiss) {
    Surface(
      shape = DETAILS_DIALOG_SHAPE,
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      tonalElevation = 0.dp,
    ) {
      Column(modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(20.dp)) {
        Text(
          text = "Details",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          SelectionContainer {
            Column {
              DetailRow("Name", name)
              DetailRow("Type", type)
              if (durationMs != null) {
                DetailRow("Duration", formatDuration(durationMs))
              }
              DetailRow(
                "Size",
                if (sizeBytes > 0L) Formatter.formatFileSize(context, sizeBytes) else "Unknown",
              )
              DetailRow(
                "Modified",
                if (modifiedMs > 0L) formatDate(modifiedMs) else "Unknown",
              )
              DetailRow("Path", path)
              DetailRow("Indexed", if (isIndexed) "Yes" else "Not yet")
            }
          }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
          TextButton(onClick = onDismiss) { Text("Close") }
        }
      }
    }
  }
}

@Composable
private fun DetailRow(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(86.dp),
    )
    Text(
      text = value,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface,
    )
  }
}

@Composable
private fun DismissPreview(item: PreviewItem, photoLibraryService: PhotoLibraryService) {
  if (item !is PreviewItem.Media) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black))
    return
  }
  val asset = item.asset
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
  onControllerVisibilityChanged: (Boolean) -> Unit,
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
            if (playbackState == Player.STATE_READY) failed = false
          }
        }
      player.addListener(listener)
      onDispose { player.removeListener(listener) }
    }
  }

  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
    if (isCurrentPage) {
      AndroidView(
        factory = { ctx ->
          PlayerView(ctx).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setControllerVisibilityListener(
              PlayerView.ControllerVisibilityListener { visibility ->
                onControllerVisibilityChanged(visibility == View.VISIBLE)
              }
            )
            setPlayer(player)
          }
        },
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      VideoPoster(asset = asset, photoLibraryService = photoLibraryService)
    }
    if (failed) {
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
      val imageBitmap = remember(loaded) { loaded.asImageBitmap() }
      Image(
        bitmap = imageBitmap,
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

@Composable
private fun AudioPage(
  asset: PhotoAsset,
  player: ExoPlayer,
  isCurrentPage: Boolean,
  photoLibraryService: PhotoLibraryService,
  onTap: () -> Unit,
) {
  Column(
    modifier =
      Modifier.fillMaxSize()
        .pointerInput(asset.id) { detectTapGestures { onTap() } }
        .padding(horizontal = 32.dp, vertical = 24.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    AudioArtwork(asset = asset, photoLibraryService = photoLibraryService)
    Spacer(modifier = Modifier.height(40.dp))
    Box(modifier = Modifier.fillMaxWidth().height(176.dp), contentAlignment = Alignment.TopCenter) {
      if (isCurrentPage) {
        AudioTransportControls(player = player, modifier = Modifier.fillMaxWidth())
      }
    }
  }
}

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
      val imageBitmap = remember(loaded) { loaded.asImageBitmap() }
      Image(
        bitmap = imageBitmap,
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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

  LaunchedEffect(player) {
    while (true) {
      if (!dragging) positionMs = player.currentPosition.coerceAtLeast(0L)
      if (player.duration > 0) durationMs = player.duration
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
    Spacer(modifier = Modifier.height(12.dp))
    val scheme = MaterialTheme.colorScheme
    val skipShapes = remember { IconButtonShapes(CircleShape, SKIP_PRESSED_SHAPE) }
    val skipColors =
      IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = SKIP_CONTAINER_COLOR,
        contentColor = SKIP_CONTENT_COLOR,
      )
    val playPauseShapes =
      remember {
        IconToggleButtonShapes(
          shape = PLAY_PAUSE_SHAPES_PAUSED,
          pressedShape = PLAY_PAUSE_SHAPES_PRESSED,
          checkedShape = PLAY_PAUSE_SHAPES_PLAYING,
        )
      }
    val playPauseColors =
      IconButtonDefaults.filledIconToggleButtonColors(
        containerColor = scheme.primary,
        contentColor = scheme.onPrimary,
        checkedContainerColor = scheme.primary,
        checkedContentColor = scheme.onPrimary,
      )
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      FilledTonalIconButton(
        onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) },
        shapes = skipShapes,
        colors = skipColors,
        modifier = Modifier.size(60.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Replay10,
          contentDescription = "Back 10 seconds",
          modifier = Modifier.size(28.dp),
        )
      }
      FilledIconToggleButton(
        checked = isPlaying,
        onCheckedChange = { if (player.isPlaying) player.pause() else player.play() },
        shapes = playPauseShapes,
        colors = playPauseColors,
        modifier = Modifier.size(width = 88.dp, height = 74.dp),
      ) {
        AnimatedContent(
          targetState = isPlaying,
          transitionSpec = { fadeIn(tween(120)) togetherWith fadeOut(tween(90)) },
          label = "playPauseIcon",
        ) { playing ->
          Icon(
            imageVector = if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (playing) "Pause" else "Play",
            modifier = Modifier.size(38.dp),
          )
        }
      }
      FilledTonalIconButton(
        onClick = { player.seekTo(player.currentPosition + 10_000L) },
        shapes = skipShapes,
        colors = skipColors,
        modifier = Modifier.size(60.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Forward10,
          contentDescription = "Forward 10 seconds",
          modifier = Modifier.size(28.dp),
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
            animate(initialValue = scale, targetValue = 1f, animationSpec = VIEWER_ZOOM_SPEC) { v, _ ->
              scale = v
            }
          }
          animate(
            typeConverter = Offset.VectorConverter,
            initialValue = offset,
            targetValue = Offset.Zero,
            animationSpec = VIEWER_PAN_SPEC,
          ) { v, _ ->
            offset = v
          }
        } else {
          zoomed = true
          animate(initialValue = scale, targetValue = 2.5f, animationSpec = VIEWER_ZOOM_SPEC) { v, _ ->
            scale = v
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
    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
    Image(
      bitmap = imageBitmap,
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
