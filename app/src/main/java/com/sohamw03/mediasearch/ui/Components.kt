package com.sohamw03.mediasearch.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentKind
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

private val DESATURATED_COLOR_FILTER =
  ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

private val TILE_CORNER = RoundedCornerShape(8.dp)

private val TILE_SCRIM =
  Brush.verticalGradient(0.55f to Color.Transparent, 1.0f to Color.Black.copy(alpha = 0.65f))

internal fun formatDuration(durationMs: Long): String {
  val totalSeconds = durationMs / 1000
  val minutes = totalSeconds / 60
  val seconds = totalSeconds % 60
  return "$minutes:" + seconds.toString().padStart(2, '0')
}

internal fun formatDate(dateTakenMs: Long): String =
  SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()).format(Date(dateTakenMs))

/**
 * Tiny corner badge for an item still waiting to be indexed. Dimming alone disappears on tiles
 * with no thumbnail (audio, documents), so the hourglass carries the pending state on its own.
 */
@Composable
private fun PendingIndexBadge(modifier: Modifier = Modifier) {
  Surface(
    shape = CircleShape,
    color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f),
    modifier = modifier.size(20.dp),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Icon(
        imageVector = Icons.Rounded.HourglassEmpty,
        contentDescription = "Not indexed yet",
        tint = Color.White,
        modifier = Modifier.size(12.dp),
      )
    }
  }
}

/** A square grid tile for a library or search-result asset. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaGridTile(
  asset: PhotoAsset,
  photoLibraryService: PhotoLibraryService,
  isSelected: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
  similarity: Float? = null,
  isDimmed: Boolean = false,
) {
  val initialBitmap =
    remember(asset.id) { photoLibraryService.getCachedBitmap(asset, targetDimension = 256) }
  val bitmap by
    produceState<Bitmap?>(initialValue = initialBitmap, key1 = asset.id) {
      if (value == null) {
        value = photoLibraryService.loadBitmap(asset, targetDimension = 256)
      }
    }

  val interactionSource = rememberEagerInteractionSource()
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressScale by
    animateFloatAsState(
      targetValue = if (isPressed) 0.975f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessHigh),
      label = "mediaTilePressScale",
    )

  Box(
    modifier =
      modifier
        .aspectRatio(1f)
        .graphicsLayer {
          scaleX = pressScale
          scaleY = pressScale
        }
        .clip(TILE_CORNER)
        .then(
          if (isSelected) {
            Modifier.border(
              width = 2.5.dp,
              color = MaterialTheme.colorScheme.primary,
              shape = TILE_CORNER,
            )
          } else {
            Modifier
          }
        )
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .semantics { selected = isSelected }
        .eagerPress(interactionSource)
        .combinedClickable(
          interactionSource = interactionSource,
          indication = LocalIndication.current,
          onClickLabel = if (isSelected) "Deselect" else "Open",
          onLongClickLabel = "Select",
          onClick = onClick,
          onLongClick = onLongClick,
        )
  ) {
    bitmap?.let { loaded ->
      val imageBitmap = remember(loaded) { loaded.asImageBitmap() }
      Image(
        bitmap = imageBitmap,
        contentDescription = asset.displayName,
        contentScale = ContentScale.Crop,
        colorFilter = if (isDimmed) DESATURATED_COLOR_FILTER else null,
        modifier =
          Modifier.fillMaxSize()
            .then(
              when {
                isDimmed -> Modifier.alpha(0.75f)
                isSelected -> Modifier.alpha(0.85f)
                else -> Modifier
              }
            ),
      )
    }

    if (bitmap == null && asset.isAudio) {
      Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
          imageVector = Icons.Rounded.MusicNote,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
          modifier = Modifier.size(32.dp),
        )
      }
    }

    // Fade out to black at the bottom of the photo.
    Box(modifier = Modifier.fillMaxSize().background(TILE_SCRIM))

    if (isDimmed) {
      PendingIndexBadge(modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
    }

    if (isSelected) {
      Box(
        modifier =
          Modifier.align(Alignment.TopStart)
            .padding(6.dp)
            .size(20.dp)
            .background(MaterialTheme.colorScheme.primary, shape = CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Check,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimary,
          modifier = Modifier.size(14.dp),
        )
      }
    }

    if (asset.isVideo || asset.isAudio) {
      Surface(
        shape = RoundedCornerShape(4.dp),
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f),
        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
          Icon(
            imageVector =
              if (asset.isVideo) Icons.Default.PlayArrow else Icons.Rounded.MusicNote,
            contentDescription = if (asset.isVideo) "Video" else "Audio",
            tint = Color.White,
            modifier = Modifier.size(12.dp),
          )
          val durationMs = asset.durationMs
          if (durationMs != null && durationMs > 0L) {
            Spacer(modifier = Modifier.width(2.dp))
            Text(
              text = formatDuration(durationMs),
              style = MaterialTheme.typography.labelSmall,
              color = Color.White,
              fontSize = 10.sp,
            )
          }
        }
      }
    }

    if (similarity != null) {
      Text(
        text = String.format(Locale.US, "%.2f", similarity),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        fontSize = 11.sp,
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 4.dp),
      )
    }
  }
}

/** A lazy, font-free document tile: type icon plus filename, never a thumbnail. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DocumentGridTile(
  document: DocumentAsset,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
  similarity: Float? = null,
  isDimmed: Boolean = false,
  isSelected: Boolean = false,
) {
  val icon =
    when (document.kind) {
      DocumentKind.PDF -> Icons.Default.PictureAsPdf
      DocumentKind.XLSX -> Icons.Default.TableChart
      DocumentKind.DOCX,
      DocumentKind.TEXT,
      DocumentKind.MARKDOWN,
      DocumentKind.JSON -> Icons.Default.Description
    }
  val interactionSource = rememberEagerInteractionSource()
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressScale by
    animateFloatAsState(
      targetValue = if (isPressed) 0.975f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessHigh),
      label = "docTilePressScale",
    )
  Box(
    modifier =
      modifier
        .aspectRatio(1f)
        .graphicsLayer {
          scaleX = pressScale
          scaleY = pressScale
        }
        .clip(TILE_CORNER)
        .then(
          if (isSelected) {
            Modifier.border(
              width = 2.5.dp,
              color = MaterialTheme.colorScheme.primary,
              shape = TILE_CORNER,
            )
          } else {
            Modifier
          }
        )
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .semantics { selected = isSelected }
        .eagerPress(interactionSource)
        .combinedClickable(
          interactionSource = interactionSource,
          indication = LocalIndication.current,
          onClickLabel = if (isSelected) "Deselect" else "Open",
          onLongClickLabel = "Select",
          onClick = onClick,
          onLongClick = onLongClick,
        )
  ) {
    Column(
      modifier =
        Modifier.fillMaxSize()
          .padding(horizontal = 8.dp, vertical = 10.dp)
          .then(if (isDimmed) Modifier.alpha(0.6f) else Modifier),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = document.kind.label,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(38.dp),
      )
      Spacer(modifier = Modifier.height(6.dp))
      Text(
        text = document.displayName,
        style = MaterialTheme.typography.labelMedium,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }

    if (isDimmed) {
      PendingIndexBadge(modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
    }

    if (isSelected) {
      Box(
        modifier =
          Modifier.align(Alignment.TopStart)
            .padding(6.dp)
            .size(20.dp)
            .background(MaterialTheme.colorScheme.primary, shape = CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Rounded.Check,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onPrimary,
          modifier = Modifier.size(14.dp),
        )
      }
    }

    Surface(
      shape = RoundedCornerShape(4.dp),
      color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f),
      modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
    ) {
      Text(
        text = document.subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        fontSize = 10.sp,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
      )
    }

    if (similarity != null) {
      Text(
        text = String.format(Locale.US, "%.2f", similarity),
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        fontSize = 11.sp,
        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 4.dp),
      )
    }
  }
}

/**
 * Fullscreen image viewer with double-tap zoom, pinch zoom, pan, and swipe-down-to-dismiss.
 */
@Composable
fun ZoomableImageViewer(
  asset: PhotoAsset,
  photoLibraryService: PhotoLibraryService,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val pageBitmap by
    produceState<Bitmap?>(initialValue = null, key1 = asset.id) {
      value = photoLibraryService.loadBitmap(asset, targetDimension = 1024)
    }

  var scale by remember(asset.id) { mutableFloatStateOf(1f) }
  var offset by remember(asset.id) { mutableStateOf(Offset.Zero) }

  Box(
    modifier =
      modifier
        .fillMaxSize()
        .background(Color.Black)
        .clipToBounds()
        .pointerInput(asset.id) {
          detectTapGestures(
            onDoubleTap = { tapOffset ->
              if (scale > 1f) {
                scale = 1f
                offset = Offset.Zero
              } else {
                scale = 2.5f
                val centerX = size.width / 2f
                val centerY = size.height / 2f
                offset =
                  Offset(
                    (centerX - tapOffset.x) * (2.5f - 1f),
                    (centerY - tapOffset.y) * (2.5f - 1f),
                  )
              }
            },
            onTap = { onDismiss() },
          )
        }
        .then(
          if (scale > 1f) {
            Modifier.pointerInput(asset.id) {
              detectTransformGestures { _, pan, zoom, _ ->
                val newScale = (scale * zoom).coerceIn(1f, 5f)
                if (newScale > 1f) {
                  val maxOffsetX = (size.width * (newScale - 1f)) / 2f
                  val maxOffsetY = (size.height * (newScale - 1f)) / 2f
                  val newOffset = offset + pan
                  offset =
                    Offset(
                      x = newOffset.x.coerceIn(-maxOffsetX, maxOffsetX),
                      y = newOffset.y.coerceIn(-maxOffsetY, maxOffsetY),
                    )
                } else {
                  offset = Offset.Zero
                }
                scale = newScale
              }
            }
          } else {
            Modifier.pointerInput(asset.id) {
              awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var totalY = 0f
                var totalX = 0f
                var isVerticalSwipe = false

                while (true) {
                  val event = awaitPointerEvent()
                  val change = event.changes.firstOrNull() ?: break
                  if (!change.pressed) break

                  val delta = change.positionChange()
                  totalY += delta.y
                  totalX += delta.x

                  if (
                    !isVerticalSwipe && totalY > 30f && abs(totalY) > abs(totalX) * 1.5f
                  ) {
                    isVerticalSwipe = true
                  }

                  if (isVerticalSwipe && totalY > 160f) {
                    change.consume()
                    onDismiss()
                    break
                  }
                }
              }
            }
          }
        ),
    contentAlignment = Alignment.Center,
  ) {
    val bitmap = pageBitmap
    if (bitmap != null) {
      Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = asset.displayName,
        contentScale = ContentScale.Fit,
        modifier =
          Modifier.fillMaxSize()
            .graphicsLayer(
              scaleX = scale,
              scaleY = scale,
              translationX = offset.x,
              translationY = offset.y,
            ),
      )
    } else {
      CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
  }
}

/** Detail dialog for a tapped asset with actions to find similar photos or inspect vectors. */
@Composable
fun PhotoDetailDialog(
  match: MatchedAssetResult,
  photoLibraryService: PhotoLibraryService,
  onDismiss: () -> Unit,
  onFindSimilar: () -> Unit,
  onShowVectorDetails: () -> Unit,
  onOpenFullscreen: () -> Unit,
) {
  val asset = match.asset
  val initialBitmap =
    remember(asset.id) { photoLibraryService.getCachedBitmap(asset, targetDimension = 512) }
  val bitmap by
    produceState<Bitmap?>(initialValue = initialBitmap, key1 = asset.id) {
      if (value == null) {
        value = photoLibraryService.loadBitmap(asset, targetDimension = 512)
      }
    }

  Dialog(onDismissRequest = onDismiss) {
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 4.dp) {
      Column(modifier = Modifier.fillMaxWidth()) {
        Box(
          modifier =
            Modifier.fillMaxWidth()
              .height(300.dp)
              .background(MaterialTheme.colorScheme.surfaceVariant)
              .clickable { onOpenFullscreen() },
          contentAlignment = Alignment.Center,
        ) {
          val bmp = bitmap
          if (bmp != null) {
            Image(
              bitmap = bmp.asImageBitmap(),
              contentDescription = asset.displayName,
              contentScale = ContentScale.Fit,
              modifier = Modifier.fillMaxSize(),
            )
          } else {
            CircularProgressIndicator()
          }
        }

        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
          Text(
            text =
              asset.displayName.ifBlank {
                if (asset.isVideo) "Video" else if (asset.isAudio) "Audio" else "Photo"
              },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Spacer(modifier = Modifier.height(8.dp))
          InfoRow(
            "Type",
            when {
              asset.isVideo ->
                "Video" + (asset.durationMs?.let { " · ${formatDuration(it)}" } ?: "")
              asset.isAudio ->
                "Audio" + (asset.durationMs?.let { " · ${formatDuration(it)}" } ?: "")
              else -> "Photo"
            },
          )
          InfoRow("Captured", formatDate(asset.dateTaken))
          if (match.similarity != null) {
            InfoRow("Similarity", String.format(Locale.US, "%.3f", match.similarity))
          }
          InfoRow("ID", asset.id)
          Spacer(modifier = Modifier.height(10.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            TextButton(onClick = onShowVectorDetails) { Text("Vector details") }
            Spacer(modifier = Modifier.width(4.dp))
            Button(onClick = onFindSimilar) { Text("Find similar") }
          }
        }
      }
    }
  }
}

@Composable
private fun InfoRow(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(86.dp),
    )
    Text(text = value, style = MaterialTheme.typography.bodySmall)
  }
}

private sealed interface EmbeddingLoadState {
  data object Loading : EmbeddingLoadState

  data class Loaded(val record: SemanticRetrievalResult) : EmbeddingLoadState

  data object Unavailable : EmbeddingLoadState
}

/**
 * Dialog showing raw information about a stored embedding: the media file path it belongs to,
 * dimensions, statistics, the first few components, and the stored metadata.
 */
@Composable
fun EmbeddingInfoDialog(
  recordId: String,
  similarity: Float?,
  loadRecord: suspend (String) -> SemanticRetrievalResult?,
  onDismiss: () -> Unit,
  mediaPath: String? = null,
) {
  val loadState by
    produceState<EmbeddingLoadState>(initialValue = EmbeddingLoadState.Loading, key1 = recordId) {
      val fetched = loadRecord(recordId)
      value =
        if (fetched != null) EmbeddingLoadState.Loaded(fetched)
        else EmbeddingLoadState.Unavailable
    }

  Dialog(onDismissRequest = onDismiss) {
    Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 4.dp) {
      Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(20.dp),
      ) {
        Text(
          text = "Embedding vector",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(10.dp))

        val record =
          when (val state = loadState) {
            EmbeddingLoadState.Loading -> {
              Box(
                modifier = Modifier.fillMaxWidth().height(120.dp),
                contentAlignment = Alignment.Center,
              ) {
                CircularProgressIndicator()
              }
              return@Column
            }
            EmbeddingLoadState.Unavailable -> {
              Text(
                text = "This item hasn't been indexed yet, so no embedding vector is stored for it.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(modifier = Modifier.height(14.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
              ) {
                TextButton(onClick = onDismiss) { Text("Close") }
              }
              return@Column
            }
            is EmbeddingLoadState.Loaded -> state.record
          }

        val vector = record.embeddings
        val stats = remember(vector) { computeVectorStats(vector) }

        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          // Everything in the sheet is selectable, so any value (record id, path, statistics,
          // metadata) can be copied out without retyping it.
          SelectionContainer {
            Column {
              InfoRow("Record ID", record.id)
              if (!mediaPath.isNullOrBlank()) {
                InfoRow("Path", mediaPath)
              }
              if (similarity != null) {
                InfoRow("Similarity", String.format(Locale.US, "%.4f", similarity))
              }
              InfoRow("Dimensions", "${vector.size}")
              InfoRow("L2 norm", String.format(Locale.US, "%.5f", stats.norm))
              InfoRow("Mean", String.format(Locale.US, "%.5f", stats.mean))
              InfoRow("Std dev", String.format(Locale.US, "%.5f", stats.std))
              InfoRow("Min", String.format(Locale.US, "%.5f", stats.min))
              InfoRow("Max", String.format(Locale.US, "%.5f", stats.max))

              if (record.metadata.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                  text = "Metadata",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for ((key, value) in record.metadata) {
                  InfoRow(key, value)
                }
              }

              Spacer(modifier = Modifier.height(8.dp))
              Text(
                text = "First components",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(modifier = Modifier.height(4.dp))
              Text(
                text =
                  vector.take(12).joinToString(prefix = "[", postfix = ", …]") {
                    String.format(Locale.US, "%.4f", it)
                  },
                style = MaterialTheme.typography.bodySmall,
              )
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

private data class VectorStats(
  val norm: Float,
  val mean: Float,
  val std: Float,
  val min: Float,
  val max: Float,
)

private fun computeVectorStats(vector: FloatArray): VectorStats {
  if (vector.isEmpty()) return VectorStats(0f, 0f, 0f, 0f, 0f)
  var sumSq = 0.0
  var sum = 0.0
  var minV = Float.MAX_VALUE
  var maxV = -Float.MAX_VALUE
  for (v in vector) {
    sumSq += v.toDouble() * v
    sum += v
    if (v < minV) minV = v
    if (v > maxV) maxV = v
  }
  val mean = (sum / vector.size).toFloat()
  var variance = 0.0
  for (v in vector) {
    val d = (v - mean).toDouble()
    variance += d * d
  }
  val std = sqrt(variance / vector.size)
  return VectorStats(
    norm = sqrt(sumSq).toFloat(),
    mean = mean,
    std = std.toFloat(),
    min = minV,
    max = maxV,
  )
}

/** Small carousel tile used by the live camera search results strip. */
@Composable
fun CameraSearchResultTile(
  match: MatchedAssetResult,
  photoLibraryService: PhotoLibraryService,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val initialBitmap =
    remember(match.asset.id) {
      photoLibraryService.getCachedBitmap(match.asset, targetDimension = 256)
    }
  val bitmap by
    produceState<Bitmap?>(initialValue = initialBitmap, key1 = match.asset.id) {
      // The strip reuses a tile's composition for the asset in that slot. Reset the previous
      // asset's frame first; otherwise the thumbnail never changes when results reorder.
      value = initialBitmap
      if (value == null) {
        value = photoLibraryService.loadBitmap(match.asset, targetDimension = 256)
      }
    }

  // Same touch-down feedback as the library grids: eager press, a 0.975 scale and the same
  // high-stiffness spring. The eager handler never consumes the drag, so the strip still scrolls.
  val interactionSource = rememberEagerInteractionSource()
  val isPressed by interactionSource.collectIsPressedAsState()
  val pressScale by
    animateFloatAsState(
      targetValue = if (isPressed) 0.975f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessHigh),
      label = "cameraResultPressScale",
    )
  val tileShape = RoundedCornerShape(12.dp)

  Surface(
    shape = tileShape,
    modifier =
      modifier
        .size(116.dp)
        .graphicsLayer {
          scaleX = pressScale
          scaleY = pressScale
        }
        .eagerPress(interactionSource)
        // Clip before clickable so the ripple follows the rounded thumbnail instead of the square
        // layout bounds.
        .clip(tileShape)
        .clickable(
          interactionSource = interactionSource,
          indication = LocalIndication.current,
          onClick = onClick,
        ),
  ) {
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
      bitmap?.let {
        Image(
          bitmap = it.asImageBitmap(),
          contentDescription = match.asset.displayName,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      }
      // Fade out to black the bottom of the photo.
      Box(
        modifier =
          Modifier.fillMaxSize()
            .background(
              Brush.verticalGradient(
                0.45f to Color.Transparent,
                1.0f to Color.Black.copy(alpha = 0.8f),
              )
            )
      )
      if (match.asset.isVideo || match.asset.isAudio) {
        Surface(
          shape = CircleShape,
          color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f),
          modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).size(20.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector =
                if (match.asset.isVideo) Icons.Default.PlayArrow else Icons.Rounded.MusicNote,
              contentDescription = if (match.asset.isVideo) "Video" else "Audio",
              tint = Color.White,
              modifier = Modifier.size(12.dp),
            )
          }
        }
      }
      if (match.similarity != null) {
        Text(
          text = String.format(Locale.US, "%.2f", match.similarity),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          color = Color.White,
          fontSize = 11.sp,
          modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = 6.dp),
        )
      }
    }
  }
}
