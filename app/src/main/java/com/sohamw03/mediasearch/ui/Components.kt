package com.sohamw03.mediasearch.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.sohamw03.mediasearch.documents.DocumentKind
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalResult
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val DESATURATED_COLOR_FILTER =
  ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

private val FROSTED_PILL_COLOR = Color(0xC2111318)

private val TILE_SCRIM =
  Brush.verticalGradient(0.68f to Color.Transparent, 1.0f to Color.Black.copy(alpha = 0.42f))

private val CAMERA_RESULT_SCRIM =
  Brush.verticalGradient(0.45f to Color.Transparent, 1.0f to Color.Black.copy(alpha = 0.8f))

private val PRESS_SCALE_SPEC =
  spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMedium,
    visibilityThreshold = 0.001f,
  )

private const val PRESS_SCALE_DELAY_MS = 45L

private val SOLO_ROW_SHAPE = RoundedCornerShape(20.dp)
private val FIRST_ROW_SHAPE = RoundedCornerShape(22.dp, 22.dp, 6.dp, 6.dp)
private val MIDDLE_ROW_SHAPE = RoundedCornerShape(6.dp)
private val LAST_ROW_SHAPE = RoundedCornerShape(6.dp, 6.dp, 22.dp, 22.dp)
internal val FILE_THUMB_SHAPE = RoundedCornerShape(12.dp)
internal val TOOL_START_SHAPE = RoundedCornerShape(22.dp, 6.dp, 6.dp, 22.dp)
internal val TOOL_MIDDLE_SHAPE = MIDDLE_ROW_SHAPE
internal val TOOL_END_SHAPE = RoundedCornerShape(6.dp, 22.dp, 22.dp, 6.dp)

private val DARK_DANGER_CONTAINER = Color(0xFF2B1A1F)
private val DARK_DANGER_CONTENT = Color(0xFFF2A7A2)

private val CORNER_OPEN_SPEC = tween<Dp>(durationMillis = 200, easing = FastOutSlowInEasing)
private val CORNER_CLOSE_SPEC =
  tween<Dp>(durationMillis = 180, delayMillis = 60, easing = FastOutSlowInEasing)

enum class GroupedRowPosition { Solo, First, Middle, Last }

internal fun groupedRowPosition(index: Int, count: Int): GroupedRowPosition =
  when {
    count <= 1 -> GroupedRowPosition.Solo
    index == 0 -> GroupedRowPosition.First
    index == count - 1 -> GroupedRowPosition.Last
    else -> GroupedRowPosition.Middle
  }

internal fun groupedRowShape(position: GroupedRowPosition): RoundedCornerShape =
  when (position) {
    GroupedRowPosition.Solo -> SOLO_ROW_SHAPE
    GroupedRowPosition.First -> FIRST_ROW_SHAPE
    GroupedRowPosition.Middle -> MIDDLE_ROW_SHAPE
    GroupedRowPosition.Last -> LAST_ROW_SHAPE
  }

internal data class AnimatedCorners(val top: State<Dp>, val bottom: State<Dp>)

private class FixedDpState(override val value: Dp) : State<Dp>

private val SOLO_CORNERS = AnimatedCorners(FixedDpState(20.dp), FixedDpState(20.dp))
private val FIRST_CORNERS = AnimatedCorners(FixedDpState(22.dp), FixedDpState(6.dp))
private val MIDDLE_CORNERS = AnimatedCorners(FixedDpState(6.dp), FixedDpState(6.dp))
private val LAST_CORNERS = AnimatedCorners(FixedDpState(6.dp), FixedDpState(22.dp))

internal fun staticGroupedCorners(position: GroupedRowPosition): AnimatedCorners =
  when (position) {
    GroupedRowPosition.Solo -> SOLO_CORNERS
    GroupedRowPosition.First -> FIRST_CORNERS
    GroupedRowPosition.Middle -> MIDDLE_CORNERS
    GroupedRowPosition.Last -> LAST_CORNERS
  }

internal fun Modifier.clipAnimatedCorners(corners: AnimatedCorners): Modifier =
  graphicsLayer {
    val top = corners.top.value
    val bottom = corners.bottom.value
    shape = RoundedCornerShape(top, top, bottom, bottom)
    clip = true
  }

@Composable
internal fun Transition<Boolean>.animateExpandCorners(
  collapsedTop: Dp,
  expandedTop: Dp,
  collapsedBottom: Dp,
  expandedBottom: Dp = 6.dp,
): AnimatedCorners {
  val top =
    animateDp(transitionSpec = { CORNER_OPEN_SPEC }, label = "expandTop") {
      if (it) expandedTop else collapsedTop
    }
  val bottom =
    animateDp(
      transitionSpec = { if (targetState) CORNER_OPEN_SPEC else CORNER_CLOSE_SPEC },
      label = "expandBottom",
    ) {
      if (it) expandedBottom else collapsedBottom
    }
  return remember(top, bottom) { AnimatedCorners(top, bottom) }
}

internal data class DangerColors(val container: Color, val content: Color, val text: Color)

@Composable
internal fun isDarkSurface(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

@Composable
internal fun dangerColors(): DangerColors {
  val scheme = MaterialTheme.colorScheme
  return if (isDarkSurface()) {
    DangerColors(DARK_DANGER_CONTAINER, DARK_DANGER_CONTENT, DARK_DANGER_CONTENT)
  } else {
    DangerColors(scheme.errorContainer, scheme.onErrorContainer, scheme.error)
  }
}

@Composable
internal fun BoxScope.BottomActionScrim(
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val surfaceColor = MaterialTheme.colorScheme.surface
  val scrim =
    remember(surfaceColor) {
      Brush.verticalGradient(
        0f to surfaceColor.copy(alpha = 0f),
        0.35f to surfaceColor,
        1f to surfaceColor,
      )
    }
  Box(
    modifier =
      modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .background(scrim)
        .navigationBarsPadding()
        .padding(start = 12.dp, top = 16.dp, end = 12.dp, bottom = 12.dp),
    content = content,
  )
}

@Composable
internal fun DestructiveConfirmDialog(
  title: String,
  body: String,
  confirmLabel: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val danger = dangerColors()
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    title = { Text(title) },
    text = { Text(body) },
    confirmButton = {
      TextButton(onClick = onConfirm) { Text(confirmLabel, color = danger.text) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

internal fun formatGroupedCount(value: Int): String = NumberFormat.getInstance(Locale.US).format(value)

internal fun countLabel(
  count: Int,
  singular: String,
  plural: String = "${singular}s",
): String = "${formatGroupedCount(count)} ${if (count == 1) singular else plural}"

internal fun documentKindIcon(kind: DocumentKind) =
  when (kind) {
    DocumentKind.PDF -> Icons.Default.PictureAsPdf
    DocumentKind.XLSX -> Icons.Default.TableChart
    DocumentKind.JSON -> Icons.Default.DataObject
    DocumentKind.DOCX, DocumentKind.TEXT, DocumentKind.MARKDOWN -> Icons.Default.Description
  }

internal fun formatDuration(durationMs: Long): String {
  val totalSeconds = durationMs / 1000
  val minutes = totalSeconds / 60
  val seconds = totalSeconds % 60
  return "$minutes:" + seconds.toString().padStart(2, '0')
}

internal fun formatDate(dateTakenMs: Long): String =
  SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()).format(Date(dateTakenMs))

private suspend fun AwaitPointerEventScope.awaitReleaseOrSlop(
  pointerId: PointerId,
  start: Offset,
  slop: Float,
) {
  while (true) {
    val change =
      awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == pointerId }
    if (change == null || !change.pressed) return
    if (abs(change.position.x - start.x) > slop || abs(change.position.y - start.y) > slop) return
  }
}

@Composable
internal fun Modifier.pressScale(pressedScale: Float): Modifier {
  val scale = remember { Animatable(1f) }
  val scope = rememberCoroutineScope()
  val activeJob = remember { arrayOfNulls<Job>(1) }
  fun animateScale(target: Float) {
    activeJob[0]?.cancel()
    activeJob[0] = scope.launch { scale.animateTo(target, PRESS_SCALE_SPEC) }
  }
  return graphicsLayer {
      val s = scale.value
      scaleX = s
      scaleY = s
    }
    .pointerInput(pressedScale) {
      val slop = viewConfiguration.touchSlop
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val endedEarly =
          withTimeoutOrNull(PRESS_SCALE_DELAY_MS) {
            awaitReleaseOrSlop(down.id, down.position, slop)
            true
          } != null
        if (endedEarly) return@awaitEachGesture
        animateScale(pressedScale)
        try {
          awaitReleaseOrSlop(down.id, down.position, slop)
        } finally {
          animateScale(1f)
        }
      }
    }
}

@Composable
private fun rememberAssetBitmap(
  asset: PhotoAsset,
  photoLibraryService: PhotoLibraryService,
  targetDimension: Int = 256,
): Bitmap? {
  val cached =
    remember(asset.id, targetDimension) {
      photoLibraryService.getCachedBitmap(asset, targetDimension)
    }
  val bitmap by
    produceState(initialValue = cached, key1 = asset.id, key2 = targetDimension) {
      value = cached
      if (value == null) {
        value = photoLibraryService.loadBitmap(asset, targetDimension)
      }
    }
  return bitmap
}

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
  cornerRadius: Dp = 14.dp,
  aspectRatio: Float = 1f,
) {
  val tileShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
  val bitmap = rememberAssetBitmap(asset, photoLibraryService)

  Box(
    modifier =
      modifier
        .aspectRatio(aspectRatio)
        .pressScale(0.96f)
        .clip(tileShape)
        .then(
          if (isSelected) Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, tileShape)
          else Modifier
        )
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .semantics { selected = isSelected }
        .combinedClickable(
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
        shape = CircleShape,
        color = FROSTED_PILL_COLOR,
        modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Icon(
            imageVector =
              if (asset.isVideo) Icons.Default.PlayArrow else Icons.Rounded.MusicNote,
            contentDescription = if (asset.isVideo) "Video" else "Audio",
            tint = Color.White,
            modifier = Modifier.size(11.dp),
          )
          val durationMs = asset.durationMs
          if (durationMs != null && durationMs > 0L) {
            Spacer(modifier = Modifier.width(2.dp))
            Text(
              text = formatDuration(durationMs),
              style =
                MaterialTheme.typography.labelSmall.copy(
                  fontFeatureSettings = "tnum",
                  fontWeight = FontWeight.SemiBold,
                ),
              color = Color.White,
              fontSize = 10.sp,
            )
          }
        }
      }
    }

    if (similarity != null) {
      Surface(
        shape = CircleShape,
        color = FROSTED_PILL_COLOR,
        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
      ) {
        Text(
          text = String.format(Locale.US, "%.2f", similarity),
          style =
            MaterialTheme.typography.labelSmall.copy(
              fontFeatureSettings = "tnum",
              fontWeight = FontWeight.SemiBold,
            ),
          color = Color.White,
          fontSize = 10.sp,
          modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
      }
    }
  }
}

@Composable
private fun RowScope.FileRowBody(
  title: String,
  subtitle: String,
  icon: ImageVector,
  asset: PhotoAsset? = null,
  photoLibraryService: PhotoLibraryService? = null,
  isSelected: Boolean = false,
  isDimmed: Boolean = false,
  trailing: @Composable () -> Unit = {},
) {
  val artwork =
    if (asset != null && photoLibraryService != null) {
      rememberAssetBitmap(asset, photoLibraryService)
    } else {
      null
    }
  Box(
    modifier =
      Modifier.size(36.dp)
        .clip(FILE_THUMB_SHAPE)
        .background(
          if (isSelected) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.primaryContainer
        )
        .then(if (isDimmed && !isSelected) Modifier.alpha(0.65f) else Modifier),
    contentAlignment = Alignment.Center,
  ) {
    if (!isSelected && artwork != null) {
      val imageBitmap = remember(artwork) { artwork.asImageBitmap() }
      Image(
        bitmap = imageBitmap,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        colorFilter = if (isDimmed) DESATURATED_COLOR_FILTER else null,
        modifier = Modifier.fillMaxSize(),
      )
    } else {
      Icon(
        imageVector = if (isSelected) Icons.Rounded.Check else icon,
        contentDescription = null,
        tint =
          if (isSelected) MaterialTheme.colorScheme.onPrimary
          else MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.size(18.dp),
      )
    }
  }
  Column(
    modifier = Modifier.weight(1f).then(if (isDimmed) Modifier.alpha(0.65f) else Modifier),
    verticalArrangement = Arrangement.spacedBy(1.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (subtitle.isNotBlank()) {
      Text(
        text = subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
  trailing()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupedFileRow(
  title: String,
  subtitle: String,
  icon: ImageVector,
  position: GroupedRowPosition,
  isSelected: Boolean,
  onClick: () -> Unit,
  onLongClick: () -> Unit,
  modifier: Modifier = Modifier,
  asset: PhotoAsset? = null,
  photoLibraryService: PhotoLibraryService? = null,
  similarity: Float? = null,
  isDimmed: Boolean = false,
) {
  val rowShape = groupedRowShape(position)

  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .pressScale(0.975f)
        .clip(rowShape)
        .then(
          if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, rowShape)
          else Modifier
        )
        .background(
          if (isSelected) MaterialTheme.colorScheme.surfaceContainerHigh
          else MaterialTheme.colorScheme.surfaceContainer
        )
        .semantics { selected = isSelected }
        .combinedClickable(
          onClickLabel = if (isSelected) "Deselect" else "Open",
          onLongClickLabel = "Select",
          onClick = onClick,
          onLongClick = onLongClick,
        )
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(11.dp),
  ) {
    FileRowBody(title, subtitle, icon, asset, photoLibraryService, isSelected, isDimmed) {
      if (isDimmed) PendingIndexBadge()
      if (similarity != null) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
          Text(
            text = String.format(Locale.US, "%.2f", similarity),
            style =
              MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
                fontWeight = FontWeight.SemiBold,
              ),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
      }
    }
  }
}

@Composable
fun DocumentEntryCard(
  title: String,
  subtitle: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  hasPending: Boolean = false,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(SOLO_ROW_SHAPE)
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(11.dp),
  ) {
    FileRowBody(title, subtitle, Icons.Default.FolderOpen) {
      if (hasPending) PendingIndexBadge()
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
    }
  }
}

@Composable
internal fun GroupedSeeAllRow(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .pressScale(0.975f)
        .clip(LAST_ROW_SHAPE)
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.primary,
    )
    Spacer(modifier = Modifier.width(2.dp))
    Icon(
      imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(16.dp),
    )
  }
}

@Composable
internal fun SplitSectionHeader(
  title: String,
  trailingLabel: String? = null,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth().padding(start = 2.dp, top = 8.dp, end = 2.dp, bottom = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onSurface,
    )
    if (trailingLabel != null) {
      Text(
        text = trailingLabel,
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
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
    Surface(shape = SOLO_ROW_SHAPE, tonalElevation = 4.dp) {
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
  return VectorStats(
    norm = sqrt(sumSq).toFloat(),
    mean = mean,
    std = sqrt(variance / vector.size).toFloat(),
    min = minV,
    max = maxV,
  )
}

@Composable
fun CameraSearchResultTile(
  match: MatchedAssetResult,
  photoLibraryService: PhotoLibraryService,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val bitmap = rememberAssetBitmap(match.asset, photoLibraryService)

  Surface(
    shape = FILE_THUMB_SHAPE,
    modifier =
      modifier
        .size(116.dp)
        .pressScale(0.96f)
        .clip(FILE_THUMB_SHAPE)
        .clickable(onClick = onClick),
  ) {
    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
      bitmap?.let { loaded ->
        val imageBitmap = remember(loaded) { loaded.asImageBitmap() }
        Image(
          bitmap = imageBitmap,
          contentDescription = match.asset.displayName,
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
      }
      Box(modifier = Modifier.fillMaxSize().background(CAMERA_RESULT_SCRIM))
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
