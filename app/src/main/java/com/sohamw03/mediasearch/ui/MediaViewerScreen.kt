/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.sohamw03.mediasearch.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalResult

private const val VIEWER_MAX_SCALE = 6f
private const val VIEWER_ZOOMED_THRESHOLD = 1.01f
private const val VIEWER_FULL_IMAGE_DIMENSION = 2048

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

  // A single player is reused for every video in the carousel.
  val player = remember { ExoPlayer.Builder(context).build() }
  DisposableEffect(Unit) { onDispose { player.release() } }

  // The system bars step aside while the viewer is open so photos — especially screen-ratio
  // screenshots — use the whole display with nothing drawn over them. They come back on exit
  // (a swipe from the edge brings them back temporarily in the meantime).
  val view = LocalView.current
  DisposableEffect(view) {
    val activity = view.context.findActivity()
    val controller = activity?.let { WindowCompat.getInsetsController(it.window, view) }
    controller?.systemBarsBehavior =
      WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    controller?.hide(WindowInsetsCompat.Type.systemBars())
    onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
  }

  LaunchedEffect(pagerState.currentPage) {
    val asset = assets.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
    if (asset.isVideo) {
      player.setMediaItem(MediaItem.fromUri(asset.contentUri))
      player.prepare()
      player.playWhenReady = true
    } else {
      player.stop()
      player.clearMediaItems()
    }
  }

  Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
      val asset = assets[page]
      if (asset.isVideo) {
        VideoPage(
          asset = asset,
          player = player,
          isCurrentPage = page == pagerState.currentPage,
          photoLibraryService = photoLibraryService,
        )
      } else {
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
        onClose = onDismiss,
        onFindSimilar = onFindSimilar,
        onShowInfo =
          if (currentAsset != null && loadEmbedding != null) {
            { infoRecordId = currentAsset.id }
          } else null,
        modifier = Modifier.align(Alignment.TopCenter),
      )
      ViewerBottomChrome(
        asset = currentAsset,
        position = pagerState.currentPage + 1,
        count = assets.size,
        modifier = Modifier.align(Alignment.BottomCenter),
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

@Composable
private fun ViewerTopChrome(
  asset: PhotoAsset?,
  onClose: () -> Unit,
  onFindSimilar: ((PhotoAsset) -> Unit)?,
  onShowInfo: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .background(Color.Black.copy(alpha = 0.45f))
        .statusBarsPadding()
        .padding(horizontal = 6.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(onClick = onClose) {
      Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
    }
    Spacer(modifier = Modifier.weight(1f))
    if (asset != null && onFindSimilar != null) {
      IconButton(onClick = { onFindSimilar(asset) }) {
        Icon(Icons.Default.ImageSearch, contentDescription = "Find similar", tint = Color.White)
      }
    }
    if (asset != null) {
      IconButton(onClick = { ShareUtils.shareAsset(context, asset) }) {
        Icon(Icons.Default.Share, contentDescription = "Share", tint = Color.White)
      }
    }
    if (onShowInfo != null) {
      IconButton(onClick = onShowInfo) {
        Icon(Icons.Default.Info, contentDescription = "Media details", tint = Color.White)
      }
    }
  }
}

@Composable
private fun ViewerBottomChrome(
  asset: PhotoAsset?,
  position: Int,
  count: Int,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .background(Color.Black.copy(alpha = 0.45f))
        .navigationBarsPadding()
        .padding(horizontal = 16.dp, vertical = 10.dp),
  ) {
    if (asset != null) {
      Text(
        text = asset.displayName.ifBlank { if (asset.isVideo) "Video" else "Photo" },
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (asset.filePath.isNotBlank()) {
        Text(
          text = asset.filePath,
          color = Color.White.copy(alpha = 0.6f),
          style = MaterialTheme.typography.labelSmall,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
    Text(
      text = "$position of $count",
      color = Color.White.copy(alpha = 0.7f),
      style = MaterialTheme.typography.labelSmall,
    )
  }
}

// -----------------------------------------------------------------------------------------------
// Pages
// -----------------------------------------------------------------------------------------------

@Composable
private fun ImagePage(
  asset: PhotoAsset,
  photoLibraryService: PhotoLibraryService,
  onTap: () -> Unit,
) {
  var bitmap by remember(asset.id) { mutableStateOf<Bitmap?>(null) }
  LaunchedEffect(asset.id) {
    bitmap = photoLibraryService.loadBitmap(asset, targetDimension = VIEWER_FULL_IMAGE_DIMENSION)
  }
  val loaded = bitmap
  if (loaded == null) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      CircularProgressIndicator(color = Color.White)
    }
  } else {
    ZoomableImage(bitmap = loaded, onTap = onTap)
  }
}

@Composable
private fun VideoPage(
  asset: PhotoAsset,
  player: ExoPlayer,
  isCurrentPage: Boolean,
  photoLibraryService: PhotoLibraryService,
) {
  Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
// Zoomable photo
// -----------------------------------------------------------------------------------------------

/**
 * Photo with pinch-to-zoom, drag-to-pan while zoomed, and double-tap to toggle zoom. Single-finger
 * drags are only consumed while zoomed so the pager keeps its horizontal swipe at scale 1.
 */
@Composable
private fun ZoomableImage(bitmap: Bitmap, onTap: () -> Unit) {
  var scale by remember(bitmap) { mutableFloatStateOf(1f) }
  var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
  var containerSize by remember { mutableStateOf(IntSize.Zero) }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .onSizeChanged { containerSize = it }
        .pointerInput(bitmap) {
          awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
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
        .pointerInput(bitmap) {
          detectTapGestures(
            onTap = { onTap() },
            onDoubleTap = {
              if (scale > VIEWER_ZOOMED_THRESHOLD) {
                scale = 1f
                offset = Offset.Zero
              } else {
                scale = 2.5f
              }
            },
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

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }
