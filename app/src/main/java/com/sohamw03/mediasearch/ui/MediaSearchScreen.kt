package com.sohamw03.mediasearch.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.expandVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sohamw03.mediasearch.common.findActivity
import com.sohamw03.mediasearch.common.openAppDetailsSettings
import com.sohamw03.mediasearch.data.AppPreferences
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.indexing.IndexingDisplayState
import com.sohamw03.mediasearch.indexing.IndexingPhase
import com.sohamw03.mediasearch.indexing.IndexingPreviewItem
import com.sohamw03.mediasearch.indexing.IndexingPreviewKind
import com.sohamw03.mediasearch.indexing.MediaIndexingCoordinator
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.search.MAX_SEARCH_ATTACHMENTS
import com.sohamw03.mediasearch.search.SearchAttachment
import com.sohamw03.mediasearch.search.SearchAttachmentKind
import com.sohamw03.mediasearch.search.SearchAttachmentPreviews
import com.sohamw03.mediasearch.sources.PRIMARY_VOLUME_ID
import com.sohamw03.mediasearch.sources.splitFolderKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HEADER_STATUS_LINGER_MS = 5_000L

private const val QUERY_LABEL_MAX_CHARS = 24

private fun shortQueryLabel(query: String): String {
  val trimmed = query.trim()
  if (trimmed.length <= QUERY_LABEL_MAX_CHARS) return trimmed
  var cut = QUERY_LABEL_MAX_CHARS
  if (Character.isLowSurrogate(trimmed[cut])) cut--
  return trimmed.take(cut).trimEnd() + "…"
}

/** Roughly one character of the header status text, kept clear of the app bar's right edge. */
private val HEADER_STATUS_END_GAP = 6.dp

/**
 * Search-bar action target. Back to the platform's 48 dp minimum so the ripple and hit area
 * match the glyph weight; zero gap keeps the cluster tight.
 */
private val SEARCH_BAR_ACTION_SIZE = 48.dp

/** Glyph size for the search, camera, attach and mic actions inside the 64 dp bar. */
private val SEARCH_BAR_ICON_SIZE = 26.dp

private val SEARCH_BAR_CORNER_RADIUS = 32.dp
private val SEARCH_BAR_CORNER_SHAPE = RoundedCornerShape(SEARCH_BAR_CORNER_RADIUS)
private val CAMERA_SHEET_CORNER_SHAPE = RoundedCornerShape(26.dp)
private val LANDSCAPE_CAMERA_SHAPE = RoundedCornerShape(24.dp)
private val CAMERA_OPEN_SPRING =
  spring<Float>(dampingRatio = 0.86f, stiffness = 420f, visibilityThreshold = 0.005f)
private val CAMERA_CLOSE_SPRING =
  spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = 500f,
    visibilityThreshold = 0.005f,
  )
private val NOOP_SELECT: (String) -> Unit = {}

/**
 * Nominal portrait keyboard height used to ease the floating search bar's bottom gap from 32 dp
 * at rest to 8 dp above the IME. The value only shapes the transition; both endpoints clamp.
 */
private val NOMINAL_KEYBOARD_HEIGHT = 300.dp

/** File-type filters shown as chips above the grids; the selection is persisted across launches. */
enum class MediaTypeFilter(val label: String, val icon: ImageVector) {
  All("All", Icons.Default.Apps),
  Photos("Photos", Icons.Default.Photo),
  Videos("Videos", Icons.Default.PlayCircle),
  Audio("Audio", Icons.Rounded.MusicNote),
  Documents("Documents", Icons.Default.Description);

  val chipLabel: String
    get() = if (this == Documents) "Docs" else label

  val emptyMessage: String
    get() =
      when (this) {
        All -> "Nothing here yet."
        Photos -> "No photos found."
        Videos -> "No videos found."
        Audio -> "No audio files found."
        Documents -> "No documents found."
      }

  fun matches(item: LibraryGridItem): Boolean =
    when (this) {
      All -> true
      Documents -> item is DocumentGridItem
      Photos -> item is MediaGridItem && !item.asset.isVideo && !item.asset.isAudio
      Videos -> item is MediaGridItem && item.asset.isVideo
      Audio -> item is MediaGridItem && item.asset.isAudio
    }
}

private fun Set<MediaTypeFilter>.matches(item: LibraryGridItem): Boolean =
  isEmpty() || any { it.matches(item) }

/** Empty-state copy for the current selection. */
private fun Set<MediaTypeFilter>.emptyMessage(): String =
  when {
    isEmpty() -> "Nothing here yet."
    size == 1 -> first().emptyMessage
    else -> "No matching items in the selected types."
  }

private fun LibraryGridItem.isFileItem(): Boolean =
  this is DocumentGridItem || (this is MediaGridItem && asset.isAudio)

private fun homeCountLabel(count: Int, singular: String, plural: String = "${singular}s"): String =
  if (count == 1) "1 $singular" else "$count $plural"

private fun folderDisplayPath(folderKey: String?): String {
  if (folderKey.isNullOrBlank()) return ""
  val (volumeId, relative) = splitFolderKey(folderKey) ?: return ""
  return when {
    volumeId == PRIMARY_VOLUME_ID -> relative
    relative.isBlank() -> volumeId
    else -> "$volumeId:$relative"
  }
}

private fun fileRowTitle(item: LibraryGridItem): String =
  when (item) {
    is DocumentGridItem -> item.document.displayName
    is MediaGridItem -> item.asset.displayName
  }

private fun fileRowSubtitle(item: LibraryGridItem): String =
  when (item) {
    is DocumentGridItem -> {
      val folder = folderDisplayPath(item.document.sourceUri)
      if (folder.isBlank()) item.document.subtitle else "$folder · ${item.document.subtitle}"
    }
    is MediaGridItem -> {
      val folder = folderDisplayPath(item.asset.folderKey)
      val meta = item.asset.durationMs?.takeIf { it > 0L }?.let(::formatDuration) ?: "Audio"
      if (folder.isBlank()) meta else "$folder · $meta"
    }
  }

private fun fileRowIcon(item: LibraryGridItem): ImageVector =
  when (item) {
    is DocumentGridItem -> documentKindIcon(item.document.kind)
    is MediaGridItem -> Icons.Rounded.MusicNote
  }

private fun List<LibraryGridItem>.fileGroupTitle(): String =
  if (all { it is DocumentGridItem }) "Documents"
  else if (none { it is DocumentGridItem }) "Audio"
  else "Documents & Audio"

private fun List<LibraryGridItem>.fileFilters(): Set<MediaTypeFilter> =
  buildSet {
    if (this@fileFilters.any { it is DocumentGridItem }) add(MediaTypeFilter.Documents)
    if (this@fileFilters.any { it is MediaGridItem && it.asset.isAudio }) add(MediaTypeFilter.Audio)
  }

/**
 * Radio-style file-type chips: a tap selects exactly one type, while a long-press adds a type to
 * the current selection. "All" is the reset and has no long-press behaviour.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaTypeFilterRow(
  selected: Set<MediaTypeFilter>,
  onSelect: (MediaTypeFilter) -> Unit,
  onAdd: (MediaTypeFilter) -> Unit,
  modifier: Modifier = Modifier,
) {
  val haptics = LocalHapticFeedback.current
  val scrollState = rememberScrollState()
  LaunchedEffect(selected) {
    val activeIndex =
      if (selected.isEmpty()) 0 else MediaTypeFilter.entries.indexOf(selected.first())
    val target =
      when {
        activeIndex <= 1 -> 0
        activeIndex >= 3 -> scrollState.maxValue
        else -> scrollState.maxValue / 2
      }
    scrollState.animateScrollTo(target)
  }
  val fadeWidthPx = with(LocalDensity.current) { 24.dp.toPx() }
  val startFade by
    animateFloatAsState(
      if (scrollState.canScrollBackward) 1f else 0f,
      tween(150),
      label = "filterStartFade",
    )
  val endFade by
    animateFloatAsState(
      if (scrollState.canScrollForward) 1f else 0f,
      tween(150),
      label = "filterEndFade",
    )
  Box(
    modifier =
      modifier.fillMaxWidth()
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
          drawContent()
          if ((startFade > 0f || endFade > 0f) && size.width > 0f) {
            val startStop = (fadeWidthPx / size.width).coerceIn(0f, 0.2f)
            val endStop = (1f - fadeWidthPx / size.width).coerceIn(0.8f, 1f)
            drawRect(
              brush =
                Brush.horizontalGradient(
                  colorStops =
                    arrayOf(
                      0f to Color.Black.copy(alpha = 1f - startFade),
                      startStop to Color.Black,
                      endStop to Color.Black,
                      1f to Color.Black.copy(alpha = 1f - endFade),
                    ),
                  startX = 0f,
                  endX = size.width,
                ),
              blendMode = BlendMode.DstIn,
            )
          }
        }
  ) {
    CompositionLocalProvider(LocalOverscrollFactory provides null) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
      MediaTypeFilter.entries.forEach { option ->
        val isSelected =
          if (option == MediaTypeFilter.All) selected.isEmpty() else option in selected
        val containerColor by
          animateColorAsState(
            if (isSelected) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
            tween(150),
            label = "filterChipBg",
          )
        val contentColor by
          animateColorAsState(
            if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            tween(150),
            label = "filterChipFg",
          )
        val interactionSource = remember { MutableInteractionSource() }
        Surface(
          shape = CircleShape,
          color = containerColor,
          contentColor = contentColor,
          border =
            if (isSelected) null
            else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier =
            Modifier.height(34.dp)
              .clip(CircleShape)
              .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(),
                role = if (option == MediaTypeFilter.All) Role.Button else Role.Checkbox,
                onClickLabel = "Show only ${option.label}",
                onLongClickLabel =
                  if (option == MediaTypeFilter.All) null else "Add ${option.label}",
                onLongClick =
                  if (option == MediaTypeFilter.All) {
                    null
                  } else {
                    {
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      onAdd(option)
                    }
                  },
                onClick = { onSelect(option) },
              )
              .semantics {
                contentDescription = option.label
                this.selected = isSelected
              },
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(start = 10.dp, end = 12.dp),
          ) {
            Icon(
              imageVector = option.icon,
              contentDescription = null,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = option.chipLabel,
              style = MaterialTheme.typography.labelLarge,
              maxLines = 1,
            )
          }
        }
      }
    }
    }
  }
}

private fun LazyGridScope.sectionHeader(
  key: String,
  title: String,
  trailing: String? = null,
) {
  item(key = key, span = { GridItemSpan(maxLineSpan) }) {
    SplitSectionHeader(title, trailing)
  }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private val NO_BOUNCE_DRAWER_MOTION: MotionScheme =
  object : MotionScheme by MotionScheme.standard() {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
      spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 700f)

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
      spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 1400f)

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
      spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 300f)
  }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WithMotionScheme(motionScheme: MotionScheme, content: @Composable () -> Unit) =
  MaterialExpressiveTheme(
    colorScheme = MaterialTheme.colorScheme,
    shapes = MaterialTheme.shapes,
    typography = MaterialTheme.typography,
    motionScheme = motionScheme,
    content = content,
  )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NoBounceMotionDrawer(
  drawerState: androidx.compose.material3.DrawerState,
  gesturesEnabled: Boolean,
  drawerContent: @Composable () -> Unit,
  content: @Composable () -> Unit,
) {
  val appMotionScheme = MaterialTheme.motionScheme
  WithMotionScheme(NO_BOUNCE_DRAWER_MOTION) {
    ModalNavigationDrawer(
      drawerState = drawerState,
      gesturesEnabled = gesturesEnabled,
      drawerContent = { WithMotionScheme(appMotionScheme, drawerContent) },
    ) {
      WithMotionScheme(appMotionScheme, content)
    }
  }
}

private fun stepMediaTypeFilter(current: Set<MediaTypeFilter>, delta: Int): MediaTypeFilter {
  val entries = MediaTypeFilter.entries
  val currentIndex =
    if (current.isEmpty()) 0 else entries.indexOf(current.first()).coerceAtLeast(0)
  return entries[(currentIndex + delta).coerceIn(0, entries.lastIndex)]
}

@Composable
private fun Modifier.filterSwipeSwitch(
  enabled: Boolean,
  canStepRight: Boolean,
  onStep: (Int) -> Unit,
): Modifier {
  val latestEnabled by rememberUpdatedState(enabled)
  val latestOnStep by rememberUpdatedState(onStep)
  val latestCanStepRight by rememberUpdatedState(canStepRight)
  return pointerInput(Unit) {
    val slop = viewConfiguration.touchSlop
    val thresholdPx = 64.dp.toPx()
    val edgeGuardPx = 28.dp.toPx()
    val longPressMs = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
      val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
      if (!latestEnabled) return@awaitEachGesture
      if (down.position.x < edgeGuardPx || down.position.x > size.width - edgeGuardPx) {
        return@awaitEachGesture
      }
      val start = down.position
      var dx = 0f
      var dy = 0f
      var multiTouch = false
      var lockedHorizontal = false
      while (true) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        if (!latestEnabled) return@awaitEachGesture
        if (event.changes.size > 1) multiTouch = true
        val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
        dx = change.position.x - start.x
        dy = change.position.y - start.y
        if (!lockedHorizontal && !multiTouch) {
          if (change.uptimeMillis - down.uptimeMillis >= longPressMs) return@awaitEachGesture
          if (abs(dy) >= slop && abs(dy) > abs(dx) * 1.2f) return@awaitEachGesture
          if (abs(dx) >= slop && abs(dx) > abs(dy) * 1.4f) {
            if (dx > 0f && !latestCanStepRight) return@awaitEachGesture
            lockedHorizontal = true
          }
        }
        if (lockedHorizontal) change.consume()
        if (!change.pressed) break
      }
      if (!multiTouch && lockedHorizontal && latestEnabled &&
        abs(dx) >= thresholdPx && abs(dx) > abs(dy) * 1.4f
      ) {
        latestOnStep(if (dx < 0f) 1 else -1)
      }
    }
  }
}

private class SearchDisplayLayout(
  val fileResults: List<LibraryGridItem>,
  val isSplit: Boolean,
  val fileFirst: Boolean,
  val heroCount: Int,
  val shownFiles: List<LibraryGridItem>,
  val topVisuals: List<LibraryGridItem>,
  val moreVisuals: List<LibraryGridItem>,
  val orderedItems: List<LibraryGridItem>,
)

private fun buildSearchDisplayLayout(
  shownResults: List<LibraryGridItem>,
  baseCols: Int,
): SearchDisplayLayout {
  val (fileResults, visualResults) = shownResults.partition { it.isFileItem() }
  val isSplit = visualResults.isNotEmpty() && fileResults.isNotEmpty()
  val fileFirst = isSplit && shownResults.first().isFileItem()
  val heroCount = if (visualResults.size >= 2) 2 else 0
  val topVisualLimit = if (isSplit && !fileFirst) heroCount + baseCols else visualResults.size
  val topVisuals = visualResults.take(topVisualLimit)
  val moreVisuals = visualResults.drop(topVisualLimit)
  val shownFiles = if (isSplit) fileResults.take(3) else fileResults
  val orderedItems =
    buildList(shownFiles.size + topVisuals.size + moreVisuals.size) {
      if (isSplit && fileFirst) addAll(shownFiles)
      addAll(topVisuals)
      if (!(isSplit && fileFirst)) addAll(shownFiles)
      addAll(moreVisuals)
    }
  return SearchDisplayLayout(
    fileResults = fileResults,
    isSplit = isSplit,
    fileFirst = fileFirst,
    heroCount = heroCount,
    shownFiles = shownFiles,
    topVisuals = topVisuals,
    moreVisuals = moreVisuals,
    orderedItems = orderedItems,
  )
}

private fun LazyGridScope.groupedFileItems(
  items: List<LibraryGridItem>,
  viewModel: MediaSearchViewModel,
  selectedIds: Set<String>,
  isSelectionMode: Boolean,
  openItem: (LibraryGridItem) -> Unit,
  enterSelection: (String) -> Unit,
  showSimilarity: Boolean,
  footerLabel: String? = null,
  onFooterClick: (() -> Unit)? = null,
  dimCheck: (String) -> Boolean = { false },
) {
  val hasFooter = footerLabel != null && onFooterClick != null
  val totalCount = if (hasFooter) items.size + 1 else items.size
  itemsIndexed(
    items = items,
    key = { _, item -> item.id },
    span = { _, _ -> GridItemSpan(maxLineSpan) },
    contentType = { _, item -> if (item is MediaGridItem) 4 else 2 },
  ) { index, item ->
    val audioAsset = (item as? MediaGridItem)?.asset
    GroupedFileRow(
      title = fileRowTitle(item),
      subtitle = fileRowSubtitle(item),
      icon = fileRowIcon(item),
      position = groupedRowPosition(index, totalCount),
      isSelected = item.id in selectedIds,
      asset = audioAsset,
      photoLibraryService = if (audioAsset != null) viewModel.photoLibraryService else null,
      similarity = if (showSimilarity) item.similarity else null,
      isDimmed = dimCheck(item.id),
      modifier = Modifier.trackTileBounds(item.id, if (totalCount <= 1) 20.dp else 14.dp),
      onClick = { if (isSelectionMode) viewModel.toggleItemSelection(item.id) else openItem(item) },
      onLongClick = { enterSelection(item.id) },
    )
  }
  if (footerLabel != null && onFooterClick != null) {
    item(key = "footer:search_files_more", span = { GridItemSpan(maxLineSpan) }) {
      GroupedSeeAllRow(label = footerLabel, onClick = onFooterClick)
    }
  }
}

private fun LazyGridScope.mediaGridItems(
  items: List<LibraryGridItem>,
  viewModel: MediaSearchViewModel,
  selectedIds: Set<String>,
  isSelectionMode: Boolean,
  openItem: (LibraryGridItem) -> Unit,
  enterSelection: (String) -> Unit,
  heroCount: Int = 0,
  totalSpans: Int = 0,
  showSimilarity: Boolean = false,
  dimCheck: (String) -> Boolean = { false },
) {
  itemsIndexed(
    items = items,
    key = { _, item -> item.id },
    span = { idx, _ -> GridItemSpan(if (idx < heroCount) totalSpans / 2 else 2) },
    contentType = { idx, _ -> if (idx < heroCount) 3 else 0 },
  ) { idx, item ->
    val media = item as MediaGridItem
    val isHero = idx < heroCount
    val cornerRadius = if (isHero) 20.dp else 14.dp
    MediaGridTile(
      asset = media.asset,
      photoLibraryService = viewModel.photoLibraryService,
      isSelected = media.asset.id in selectedIds,
      similarity = if (showSimilarity) media.similarity else null,
      isDimmed = dimCheck(media.asset.id),
      cornerRadius = cornerRadius,
      aspectRatio = if (isHero) 1.08f else 1f,
      modifier = Modifier.padding(vertical = 1.dp).trackTileBounds(media.asset.id, cornerRadius),
      onClick = {
        if (isSelectionMode) viewModel.toggleItemSelection(media.asset.id) else openItem(media)
      },
      onLongClick = { enterSelection(media.asset.id) },
    )
  }
}

/** Root of the app: model download gate, then the search experience. */
@Composable
fun MediaSearchApp(viewModel: MediaSearchViewModel = viewModel()) {
  val modelStatus by viewModel.modelStatus.collectAsState()
  val isReady = modelStatus is ModelStore.Status.Ready

  // Hold on to the last setup status so the download screen keeps its content while it fades out.
  var setupStatus by remember { mutableStateOf(modelStatus) }
  LaunchedEffect(modelStatus) {
    if (modelStatus !is ModelStore.Status.Ready) {
      setupStatus = modelStatus
    }
  }

  Crossfade(targetState = isReady, animationSpec = tween(durationMillis = 420), label = "root") {
    ready ->
    if (ready) {
      MediaSearchMainScreen(viewModel)
    } else {
      ModelDownloadScreen(
        status = setupStatus,
        accelerator = viewModel.defaultAccelerator,
        onDownload = viewModel::downloadModel,
        onDelete = viewModel::deleteModel,
      )
    }
  }
}

/**
 * Page host for the library and the live camera.
 *
 * The camera is a real page, not an overlay: once it is fully in, the library leaves composition
 * so nothing behind it can receive touches or keep decoding thumbnails. The grid state and the
 * WorkManager observer live here so returning from the camera restores the library position and a
 * run that finished meanwhile is still folded into the index.
 */
@Composable
fun MediaSearchMainScreen(viewModel: MediaSearchViewModel) {
  val isCameraActive by viewModel.isLiveCameraSearchActive.collectAsState()
  val gridState = rememberLazyGridState()
  val indexingState by viewModel.indexingUiState.collectAsState()

  // Visibility tracking and the "pause when backgrounded" behavior live at the page-host level so
  // they still apply while the camera page has replaced the library.
  val lifecycleOwner = LocalLifecycleOwner.current
  val backgroundIndexingEnabled by viewModel.backgroundIndexingEnabled.collectAsState()
  val latestBackgroundIndexingEnabled by rememberUpdatedState(backgroundIndexingEnabled)
  val latestIsIndexingRunning by rememberUpdatedState(indexingState.isRunning)
  var backgroundPausedIndexing by remember { mutableStateOf(false) }
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_RESUME -> {
            MediaIndexingCoordinator.isScreenVisible = true
            if (backgroundPausedIndexing) {
              backgroundPausedIndexing = false
              // A background pause is not a user pause. Never override a pause the user set.
              if (!viewModel.indexingPaused.value) {
                viewModel.resumeIndexing()
              }
            }
          }
          Lifecycle.Event.ON_PAUSE -> {
            MediaIndexingCoordinator.isScreenVisible = false
            if (!latestBackgroundIndexingEnabled && latestIsIndexingRunning) {
              backgroundPausedIndexing = true
              viewModel.pauseIndexingForBackground()
            }
          }
          else -> {}
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    // The observer can miss an ON_RESUME that happened before composition, so seed the state from
    // the lifecycle's current position.
    MediaIndexingCoordinator.isScreenVisible =
      lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      MediaIndexingCoordinator.isScreenVisible =
        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    }
  }

  val tileBounds = remember { TileBoundsRegistry() }

  MediaSearchHomeContent(
    viewModel = viewModel,
    gridState = gridState,
    indexingState = indexingState,
    isCameraActive = isCameraActive,
    tileBounds = tileBounds,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaSearchHomeContent(
  viewModel: MediaSearchViewModel,
  gridState: LazyGridState,
  indexingState: IndexingDisplayState,
  isCameraActive: Boolean,
  tileBounds: TileBoundsRegistry,
) {
  val context = LocalContext.current
  val focusManager = LocalFocusManager.current

  var hasRecordAudioPermission by
    remember {
      mutableStateOf(
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED
      )
    }
  var micPermanentlyDenied by remember { mutableStateOf(false) }
  var showMicSettingsDialog by remember { mutableStateOf(false) }
  val recordAudioPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasRecordAudioPermission = granted
      if (granted) {
        micPermanentlyDenied = false
      } else {
        val activity = context.findActivity()
        val permanent =
          activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
              activity,
              Manifest.permission.RECORD_AUDIO,
            )
        micPermanentlyDenied = permanent
        if (permanent) showMicSettingsDialog = true
      }
    }

  var showNotificationRationale by remember { mutableStateOf(false) }
  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

  // -------------------------------------------------------------------------------------------
  // All files access
  // -------------------------------------------------------------------------------------------
  // The folder browser reads real directories, so All files access is the only gate the app asks
  // for. Settings is a separate activity, so the grant is re-read on every foreground return.
  val canReadMedia by viewModel.allFilesGranted.collectAsState()
  val requestAccess: () -> Unit = { openAllFilesAccessSettings(context) }

  val pickSearchFilesLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
      viewModel.addSearchAttachments(uris)
    }

  // -------------------------------------------------------------------------------------------
  // Observed state
  // -------------------------------------------------------------------------------------------
  val allAssets by viewModel.allAssets.collectAsState()
  val allDocuments by viewModel.allDocuments.collectAsState()
  val isLoadingDocuments by viewModel.isLoadingDocuments.collectAsState()
  val isDocumentLibraryLoaded by viewModel.isDocumentLibraryLoaded.collectAsState()
  val indexedIds by viewModel.indexedIds.collectAsState()
  val isLoadingAssets by viewModel.isLoadingAssets.collectAsState()
  val searchText by viewModel.searchText.collectAsState()
  val searchState by viewModel.searchState.collectAsState()
  val isSearching by viewModel.isSearching.collectAsState()
  val searchAttachments by viewModel.searchAttachments.collectAsState()
  val isRecording by viewModel.isRecording.collectAsState()
  val selectedIds by viewModel.selectedIds.collectAsState()
  val isSelectionMode by viewModel.isSelectionModeActive.collectAsState()
  val unavailableIds by viewModel.unavailableIds.collectAsState()
  val unavailableReasons by viewModel.unavailableReasons.collectAsState()
  val skippedDocumentIds by viewModel.skippedDocumentIds.collectAsState()
  val hiddenIds by viewModel.hiddenIds.collectAsState()
  val searchRevision by viewModel.searchRevision.collectAsState()
  val indexStoreFallback by viewModel.indexStoreFallback.collectAsState()
  val isIndexCorrupt by viewModel.isIndexCorrupt.collectAsState()
  val isMemoryIndexCapped by viewModel.isMemoryIndexCapped.collectAsState()
  val isIndexReady by viewModel.isIndexReady.collectAsState()
  val backgroundIndexingEnabled by viewModel.backgroundIndexingEnabled.collectAsState()
  val isCameraPaused by viewModel.isCameraSearchPaused.collectAsState()

  var useFrontCamera by rememberSaveable { mutableStateOf(false) }
  var searchOverlayHeightPx by remember { mutableStateOf(0) }
  val configuration = LocalConfiguration.current
  val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
  val screenWidthDp = configuration.screenWidthDp
  val screenHeightDp = configuration.screenHeightDp
  val portraitSheetHeightDp = (screenHeightDp * 0.56f).dp.coerceIn(360.dp, 500.dp)
  val landscapeSheetWidthDp = (screenWidthDp * 0.44f).dp.coerceIn(260.dp, 380.dp)

  var viewerOrigin by remember { mutableStateOf<TileOrigin?>(null) }
  var viewerActiveId by remember { mutableStateOf<String?>(null) }
  var viewerAssetId by rememberSaveable { mutableStateOf<String?>(null) }
  var viewerContentId by rememberSaveable { mutableStateOf<String?>(null) }

  val openItem: (LibraryGridItem) -> Unit = { item ->
    focusManager.clearFocus()
    when (item) {
      is MediaGridItem -> {
        viewerOrigin = tileBounds.originFor(item.asset.id)
        viewerActiveId = item.asset.id
        viewerContentId = item.asset.id
        viewerAssetId = item.asset.id
      }
      is DocumentGridItem -> {
        if (item.document.isTextPreviewable()) {
          viewerOrigin = tileBounds.originFor(item.document.id)
          viewerActiveId = item.document.id
          viewerContentId = item.document.id
          viewerAssetId = item.document.id
        } else {
          viewModel.openDocument(item.document)
        }
      }
    }
  }
  val enterSelection: (String) -> Unit = { id ->
    focusManager.clearFocus()
    viewModel.enterSelectionMode(id)
  }

  var showIndexes by rememberSaveable { mutableStateOf(false) }
  var showMediaSources by rememberSaveable { mutableStateOf(false) }
  var showAiModel by rememberSaveable { mutableStateOf(false) }
  var showAbout by rememberSaveable { mutableStateOf(false) }
  var showUnavailableDetails by rememberSaveable { mutableStateOf(false) }
  var searchBarFocused by remember { mutableStateOf(false) }

  // The navigation drawer hosts the maintenance actions and the indexing toggle.
  val drawerState = rememberDrawerState(DrawerValue.Closed)
  val drawerScope = rememberCoroutineScope()

  // Only one page overlay is ever open, so the drawer can switch between pages freely.
  fun closeAllPages() {
    showIndexes = false
    showMediaSources = false
    showAiModel = false
    showAbout = false
  }

  fun goHome() {
    closeAllPages()
    viewerAssetId = null
    if (isCameraActive) viewModel.closeLiveCameraSearch()
    if (isSelectionMode) viewModel.exitSelectionMode()
    viewModel.clearSearch()
  }

  val importStatus by viewModel.indexImportStatus.collectAsState()
  val exportStatus by viewModel.indexExportStatus.collectAsState()
  val exportIndexLauncher =
    rememberLauncherForActivityResult(
      ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
      if (uri != null) viewModel.exportIndexToUri(uri)
    }
  val exportIndexFileName = remember {
    "media-search-index-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".db"
  }

  val cameraOverlayCovering =
    drawerState.isOpen ||
      viewerAssetId != null ||
      showIndexes ||
      showMediaSources ||
      showAiModel ||
      showAbout ||
      showUnavailableDetails

  val anyOverlayOpen = isCameraActive || cameraOverlayCovering

  var isScrollingLiveGrid by remember { mutableStateOf(false) }
  LaunchedEffect(gridState, isCameraActive) {
    if (!isCameraActive) {
      isScrollingLiveGrid = false
      return@LaunchedEffect
    }
    snapshotFlow { gridState.isScrollInProgress }.collectLatest { scrolling ->
      if (scrolling) {
        isScrollingLiveGrid = true
      } else {
        delay(CAMERA_BROWSE_HOLD_MS)
        isScrollingLiveGrid = false
      }
    }
  }
  val liveHeld = isScrollingLiveGrid || cameraOverlayCovering

  var displayedCameraResults by remember { mutableStateOf<List<LibraryGridItem>>(emptyList()) }
  var pendingCameraResults by remember { mutableStateOf<List<LibraryGridItem>>(emptyList()) }
  val latestLiveHeld by rememberUpdatedState(liveHeld)
  LaunchedEffect(viewModel, isCameraActive) {
    if (!isCameraActive) {
      displayedCameraResults = emptyList()
      pendingCameraResults = emptyList()
      return@LaunchedEffect
    }
    viewModel.cameraSearchResults.collect { latest ->
      pendingCameraResults = latest
      if (!latestLiveHeld) displayedCameraResults = latest
    }
  }
  LaunchedEffect(liveHeld, isCameraActive) {
    if (isCameraActive && !liveHeld) {
      displayedCameraResults = pendingCameraResults
    }
  }

  val cameraMorphProgress = remember { Animatable(if (isCameraActive) 1f else 0f) }
  var cameraReadyToBind by remember { mutableStateOf(false) }

  LaunchedEffect(isCameraActive) {
    if (isCameraActive) {
      if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) {
        gridState.scrollToItem(0)
      }
      cameraMorphProgress.animateTo(1f, animationSpec = CAMERA_OPEN_SPRING)
      cameraReadyToBind = true
    } else {
      cameraReadyToBind = false
      cameraMorphProgress.animateTo(0f, animationSpec = CAMERA_CLOSE_SPRING)
    }
  }

  BackHandler(enabled = drawerState.isOpen) {
    drawerScope.launch { drawerState.close() }
  }

  val cameraBackScope = rememberCoroutineScope()
  PredictiveBackHandler(enabled = isCameraActive && !cameraOverlayCovering) { events ->
    try {
      events.collect { event ->
        cameraMorphProgress.snapTo((1f - event.progress.coerceIn(0f, 1f)))
      }
      viewModel.closeLiveCameraSearch()
    } catch (cancelled: CancellationException) {
      cameraBackScope.launch {
        cameraMorphProgress.animateTo(1f, animationSpec = CAMERA_OPEN_SPRING)
      }
      throw cancelled
    }
  }

  // Back steps back through the home UI before it closes the app: first drop search focus (which
  // also dismisses the keyboard), then leave selection mode/recording, then clear the query.
  BackHandler(
    enabled =
      !anyOverlayOpen &&
        (searchBarFocused ||
          isSelectionMode ||
          searchText.isNotEmpty() ||
          searchAttachments.isNotEmpty() ||
          isRecording)
  ) {
    when {
      searchBarFocused -> focusManager.clearFocus()
      isSelectionMode -> viewModel.exitSelectionMode()
      isRecording -> viewModel.cancelVoiceSearch()
      else -> viewModel.clearSearch()
    }
  }

  // -------------------------------------------------------------------------------------------
  // Bootstrap: load assets, create the retrieval service, keep the index in sync
  // -------------------------------------------------------------------------------------------
  LaunchedEffect(Unit) {
    viewModel.ensureRetrievalService()
    viewModel.refreshUnavailableIds()
    viewModel.refreshHiddenIds()
  }
  LaunchedEffect(canReadMedia) {
    if (canReadMedia) {
      viewModel.refreshAssetsIfStale()
      // Documents are only enumerable through the grant, so the first one (or a re-grant) is when
      // the document library becomes readable.
      viewModel.refreshDocumentLibrary()
    }
  }

  // Kick off (or resume) background indexing once the media library, document folders, and the
  // existing index are known. Stays quiet when everything readable is already indexed, so list
  // changes like removals don't flash the indexing card, and a file that cannot be read no longer
  // starts a run on every launch.
  LaunchedEffect(canReadMedia, isIndexReady, isDocumentLibraryLoaded, allAssets.size, allDocuments.size) {
    viewModel.startIndexingIfNeeded()
  }

  // Pick up rows written by the indexing worker. Folding the worker's recent IDs into the index
  // set is cheap; full re-reads of the index are throttled and forced when a run finishes. The
  // observer itself lives in the page host so a run that finishes while the camera is open is
  // still folded in.

  // Refresh the library when the app comes back to the foreground (photos taken or deleted while
  // away must appear and get indexed without a process restart). Visibility and background-pause
  // handling live in the page host so they also apply while the camera page is open.
  val lifecycleOwner = LocalLifecycleOwner.current
  val latestCanReadMedia by rememberUpdatedState(canReadMedia)
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_START) {
          viewModel.refreshAllFilesAccess()
          val audioGranted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
              PackageManager.PERMISSION_GRANTED
          hasRecordAudioPermission = audioGranted
          if (audioGranted) micPermanentlyDenied = false
          if (latestCanReadMedia) {
            viewModel.refreshAssetsIfStale()
          }
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(indexingState.isRunning) {
    if (
      indexingState.isRunning &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED &&
        !AppPreferences.notificationPermissionAsked(context)
    ) {
      showNotificationRationale = true
    }
  }

  // Pause embedding inference while the grid is scrolling, and put the keyboard away while the
  // user browses photos.
  LaunchedEffect(gridState) {
    snapshotFlow { gridState.isScrollInProgress }.collect {
      MediaIndexingCoordinator.isScrollInProgress = it
      if (it) focusManager.clearFocus()
    }
  }
  // The camera page removes the grid from composition. Do not leave the worker believing a
  // scroll is still in progress, or it would wait forever for a fling that no longer exists.
  DisposableEffect(gridState) {
    onDispose { MediaIndexingCoordinator.isScrollInProgress = false }
  }

  // Jump back to the top whenever the result set changes (new search, cleared search).
  LaunchedEffect(searchRevision) {
    runCatching { gridState.scrollToItem(0) }
  }

  val libraryTotal = allAssets.size + allDocuments.size
  val indexedCount =
    remember(allAssets, allDocuments, indexedIds) {
      allAssets.count { it.id in indexedIds } + allDocuments.count { it.id in indexedIds }
    }
  val unavailableCount =
    remember(allAssets, allDocuments, indexedIds, unavailableIds) {
      allAssets.count { it.id !in indexedIds && it.id in unavailableIds } +
        allDocuments.count { it.id !in indexedIds && it.id in unavailableIds }
    }
  val skippedCount =
    remember(allDocuments, indexedIds, unavailableIds, skippedDocumentIds) {
      allDocuments.count {
        it.id !in indexedIds && it.id !in unavailableIds && it.id in skippedDocumentIds
      }
    }
  val pendingCount =
    (libraryTotal - indexedCount - unavailableCount - skippedCount).coerceAtLeast(0)
  val displayTotal = indexingState.total
  val displayDone = indexingState.processed
  val displayUnavailable = indexingState.failed
  val indexedPercent = indexingState.percent
  val indexingSummary =
    if (libraryTotal == 0) "On-device photo and document search"
    else "$indexedPercent% indexed ($displayDone of $displayTotal)"
  // The home header carries its status on the right: the indexing summary over the accelerator.
  // Once everything is indexed that status has done its job, so it lingers for a few seconds and
  // then fades out; adding media brings it straight back.
  val completeIndex =
    displayTotal > 0 &&
      displayDone >= displayTotal &&
      !indexingState.isRunning &&
      !indexingState.isMaintenance
  val headerStatusSummary = if (libraryTotal > 0) indexingSummary else "Nothing indexed yet"
  var showHeaderStatus by remember { mutableStateOf(true) }
  LaunchedEffect(completeIndex) {
    if (completeIndex) {
      delay(HEADER_STATUS_LINGER_MS)
      showHeaderStatus = false
    } else {
      showHeaderStatus = true
    }
  }
  // Fade in place so the status keeps its baseline with the title while it disappears.
  val headerStatusAlpha by
    animateFloatAsState(
      targetValue = if (showHeaderStatus) 1f else 0f,
      animationSpec = tween(durationMillis = 240),
      label = "headerStatusAlpha",
    )
  val assetById = remember(allAssets) { allAssets.associateBy { it.id } }
  val canExpandIndexingCard =
    indexingState.previewItems.isNotEmpty() || indexingState.currentFolderLabel != null
  var indexingCardExpanded by remember { mutableStateOf(false) }
  LaunchedEffect(indexingState.phase, canExpandIndexingCard) {
    if (indexingState.phase == IndexingPhase.IDLE && !canExpandIndexingCard) {
      indexingCardExpanded = false
    }
  }
  val showIndexingCard =
    libraryTotal > 0 &&
      (indexingState.isRunning ||
        indexingState.isMaintenance ||
        pendingCount > 0 ||
        displayUnavailable > 0)

  val currentResults = (searchState as? SearchUiState.Results)?.matches
  val searchError = searchState as? SearchUiState.Error

  val selectedFilters by viewModel.mediaTypeFilters.collectAsState()
  LaunchedEffect(selectedFilters) {
    if (isCameraActive) {
      isScrollingLiveGrid = false
      displayedCameraResults = pendingCameraResults
    }
    runCatching { gridState.scrollToItem(0) }
  }
  val filterEmptyMessage = remember(selectedFilters) { selectedFilters.emptyMessage() }
  val libraryItems =
    remember(allAssets, allDocuments) {
      (allAssets.map { MediaGridItem(it) } + allDocuments.map { DocumentGridItem(it) })
        .sortedByDescending { it.dateMillis }
    }
  val activeResults = if (isCameraActive) displayedCameraResults else currentResults
  val visibleResults =
    remember(activeResults, selectedFilters) {
      activeResults?.filter { selectedFilters.matches(it) }
    }
  val effectiveGridWidthDp =
    if (isLandscape && isCameraActive) {
      (screenWidthDp - landscapeSheetWidthDp.value.toInt()).coerceAtLeast(220)
    } else {
      screenWidthDp
    }
  val baseCols =
    (effectiveGridWidthDp / 114).coerceAtLeast(if (isLandscape && isCameraActive) 2 else 3)
  val totalSpans = baseCols * 2
  val visibleItems =
    remember(libraryItems, selectedFilters) {
      libraryItems.filter { selectedFilters.matches(it) }
    }
  val (browseFiles, browseVisuals) =
    remember(visibleItems) { visibleItems.partition { it.isFileItem() } }
  val showBrowseEntryCard =
    selectedFilters.isEmpty() && browseVisuals.isNotEmpty() && browseFiles.isNotEmpty()
  val searchLayout =
    remember(activeResults, visibleResults, baseCols) {
      if (activeResults != null) buildSearchDisplayLayout(visibleResults.orEmpty(), baseCols)
      else null
    }
  val orderedDisplayItems =
    remember(searchLayout, showBrowseEntryCard, browseFiles, browseVisuals) {
      searchLayout?.orderedItems
        ?: if (showBrowseEntryCard) browseVisuals else browseFiles + browseVisuals
    }
  val orderedDisplayKeys =
    remember(orderedDisplayItems) { orderedDisplayItems.map { it.id } }
  val viewerItems =
    remember(orderedDisplayItems) {
      orderedDisplayItems.mapNotNull { item ->
        when (item) {
          is MediaGridItem -> PreviewItem.Media(item.asset)
          is DocumentGridItem ->
            if (item.document.isTextPreviewable()) PreviewItem.TextDoc(item.document) else null
        }
      }
    }
  val selectedMediaForShare =
    remember(selectedIds, allAssets, currentResults) {
      val searchAssets = currentResults.orEmpty().filterIsInstance<MediaGridItem>().map { it.asset }
      (allAssets + searchAssets).filter { it.id in selectedIds }.distinctBy { it.id }
    }
  val selectedDocumentsForShare =
    remember(selectedIds, allDocuments, currentResults) {
      val searchDocuments =
        currentResults.orEmpty().filterIsInstance<DocumentGridItem>().map { it.document }
      (allDocuments + searchDocuments).filter { it.id in selectedIds }.distinctBy { it.id }
    }

  CompositionLocalProvider(LocalTileBoundsRegistry provides tileBounds) {
    NoBounceMotionDrawer(
      drawerState = drawerState,
    // Never steal the edge swipe while a fullscreen viewer, a management page, or slide-select
    // owns the screen. Dragging vertically in a page opened from the drawer used to arm the drawer
    // instead of scrolling its list, so pages also turn the gesture off entirely.
    gesturesEnabled =
      viewerAssetId == null &&
        !isSelectionMode &&
        !showIndexes &&
        !showMediaSources &&
        !showAiModel &&
        !showAbout &&
        !showUnavailableDetails,
    drawerContent = {
      val drawerScrollState = rememberScrollState()
      ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        drawerContentColor = MaterialTheme.colorScheme.onSurface,
        drawerTonalElevation = 0.dp,
        modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(0.86f),
      ) {
        Column(
          modifier =
            Modifier.weight(1f)
              .minusculeScrollbar(drawerScrollState)
              .verticalScroll(drawerScrollState)
              .padding(horizontal = 12.dp),
        ) {
          Spacer(modifier = Modifier.height(10.dp))
          Row(
            modifier =
              Modifier.fillMaxWidth()
                .clip(CircleShape)
                .clickable {
                  drawerScope.launch { drawerState.close() }
                  goHome()
                }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Media Search",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
          Spacer(modifier = Modifier.height(6.dp))
          if (showIndexingCard) {
            IndexingProgressCard(
              indexingState = indexingState,
              pendingCount = pendingCount,
              expanded = indexingCardExpanded,
              onToggleExpanded = {
                if (canExpandIndexingCard) indexingCardExpanded = !indexingCardExpanded
              },
              assetById = assetById,
              photoLibraryService = viewModel.photoLibraryService,
              onPause = viewModel::pauseIndexing,
              onResume = viewModel::resumeIndexing,
              onRetryUnavailable = viewModel::retryUnavailableAssets,
              onShowUnavailable = { showUnavailableDetails = true },
            )
            Spacer(modifier = Modifier.height(10.dp))
          }

          Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            DrawerItem(Icons.Default.History, "Index", position = GroupedRowPosition.First) {
              closeAllPages()
              showIndexes = true
            }
            DrawerItem(Icons.Default.FolderOpen, "Media sources", position = GroupedRowPosition.Middle) {
              closeAllPages()
              showMediaSources = true
            }
            DrawerItem(Icons.Outlined.Memory, "AI Model", position = GroupedRowPosition.Last) {
              closeAllPages()
              showAiModel = true
            }
          }

          Spacer(modifier = Modifier.height(10.dp))

          Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val hasHidden = hiddenIds.isNotEmpty()
            DrawerSwitchItem(
              icon = Icons.Default.Sync,
              label = "Background indexing",
              supporting =
                if (backgroundIndexingEnabled) "Runs in background"
                else "Only while open",
              checked = backgroundIndexingEnabled,
              position = if (hasHidden) GroupedRowPosition.First else GroupedRowPosition.Solo,
              onCheckedChange = viewModel::setBackgroundIndexingEnabled,
            )
            if (hasHidden) {
              DrawerItem(
                icon = Icons.Default.Restore,
                label = "Index hidden files again",
                position = GroupedRowPosition.Last,
              ) {
                drawerScope.launch { drawerState.close() }
                closeAllPages()
                viewModel.indexRemovedMediaAgain()
              }
            }
          }

          Spacer(modifier = Modifier.height(12.dp))
        }
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
          DrawerItem(Icons.Outlined.Info, "About", position = GroupedRowPosition.Solo) {
            closeAllPages()
            showAbout = true
          }
        }
      }
    },
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      Scaffold(
      // Keep the floating search bar above the keyboard: the bottom content inset is whichever
      // is taller, the navigation bar or the IME.
      contentWindowInsets =
        WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime),
      topBar = {
        TopAppBar(
          expandedHeight = 52.dp,
          navigationIcon = {
            IconButton(onClick = { drawerScope.launch { drawerState.open() } }) {
              Icon(Icons.Default.Menu, contentDescription = "Open navigation menu")
            }
          },
          title = {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                "Media Search",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.alignByBaseline(),
              )
              Spacer(modifier = Modifier.weight(1f))
              AnimatedContent(
                targetState = isCameraActive,
                transitionSpec = {
                  (fadeIn(tween(180)) + scaleIn(initialScale = 0.92f, animationSpec = tween(180))) togetherWith
                    (fadeOut(tween(140)) + scaleOut(targetScale = 0.92f, animationSpec = tween(140)))
                },
                label = "topBarStatusSwap",
                modifier = Modifier.padding(start = 12.dp, end = HEADER_STATUS_END_GAP),
              ) { cameraOpen ->
                if (cameraOpen) {
                  LiveStatusBadge(
                    isPaused = isCameraPaused,
                    isPulsing = !isCameraPaused && !liveHeld,
                    onClick = viewModel::toggleCameraSearchPause,
                  )
                } else {
                  Text(
                    text = headerStatusSummary,
                    modifier =
                      Modifier.graphicsLayer { alpha = headerStatusAlpha }
                        .then(
                          if (showHeaderStatus && showIndexingCard) {
                            Modifier.clickable(
                              interactionSource = remember { MutableInteractionSource() },
                              indication = null,
                            ) {
                              if (canExpandIndexingCard) indexingCardExpanded = true
                              drawerScope.launch { drawerState.open() }
                            }
                          } else {
                            Modifier
                          }
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                  )
                }
              }
            }
          },
        )
      },
    ) { padding ->
      BoxWithConstraints(modifier = Modifier.padding(padding).fillMaxSize()) {
        val clampedPortraitSheetHeight =
          portraitSheetHeightDp.coerceAtMost((maxHeight * 0.64f).coerceAtLeast(240.dp))
        val restingBottomPadding =
          with(LocalDensity.current) { searchOverlayHeightPx.toDp() }.coerceAtLeast(88.dp) + 8.dp
        val gridBottomPadding =
          when {
            isCameraActive && isLandscape -> 16.dp
            isCameraActive -> clampedPortraitSheetHeight + 20.dp
            else -> restingBottomPadding
          }

        val isCameraFeedPaused = isCameraPaused || cameraOverlayCovering
        val isCameraAnalysisPaused = isCameraPaused || liveHeld
        val toggleCamera = remember { { useFrontCamera = !useFrontCamera } }

        Row(modifier = Modifier.fillMaxSize()) {
          Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
          if (indexStoreFallback) {
            IndexStoreFallbackBanner()
          }
          if (isIndexCorrupt) {
            CorruptIndexBanner(onOpenIndexes = { showIndexes = true })
          }
          if (isMemoryIndexCapped) {
            MemoryIndexCappedBanner()
          }

          if (canReadMedia) {
            MediaTypeFilterRow(
              selected = selectedFilters,
              onSelect = viewModel::selectMediaTypeFilter,
              onAdd = viewModel::addMediaTypeFilter,
            )
          }

        Column(
          modifier =
            Modifier.weight(1f)
              .fillMaxWidth()
              .filterSwipeSwitch(
                enabled = canReadMedia && !isSelectionMode,
                canStepRight = selectedFilters.isNotEmpty(),
                onStep = { delta ->
                  val next = stepMediaTypeFilter(selectedFilters, delta)
                  if (selectedFilters.isNotEmpty() || next != MediaTypeFilter.All) {
                    viewModel.selectMediaTypeFilter(next)
                  }
                },
              )
        ) {
          when {
          !canReadMedia -> PermissionRequestContent(onOpenSettings = requestAccess)

          !isCameraActive && searchState is SearchUiState.Loading -> {
            Box(
              modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator()
            }
          }

          !isCameraActive && searchError != null -> {
            Box(
              modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
              contentAlignment = Alignment.Center,
            ) {
              Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                  "Search failed",
                  style = MaterialTheme.typography.titleMedium,
                  fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                  text = searchError.message,
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(10.dp))
                TextButton(onClick = viewModel::retrySearch) { Text("Retry") }
              }
            }
          }

          activeResults != null -> {
            val shownResults = visibleResults.orEmpty()
            val effectiveSelectionMode = isSelectionMode && !isCameraActive
            val activeEnterSelection = if (isCameraActive) NOOP_SELECT else enterSelection
            if (!isCameraActive) {
              val seedAttachments =
                remember(searchAttachments) {
                  searchAttachments.filter { it.seedAssetId != null }
                }
              val seedLabel =
                remember(seedAttachments, searchText) {
                  val first = seedAttachments.firstOrNull()?.shortLabel
                  if (first == null) {
                    null
                  } else {
                    val others = (seedAttachments.size - 1).coerceAtLeast(0)
                    val othersText = if (others == 1) "1 other" else "$others others"
                    val query = searchText.trim()
                    when {
                      query.isBlank() && others > 0 -> "Similar to $first and $othersText"
                      query.isBlank() -> "Similar to $first"
                      others > 0 ->
                        "Similar to \"${shortQueryLabel(query)}\", $first and $othersText"
                      else -> "Similar to \"${shortQueryLabel(query)}\", $first"
                    }
                  }
                }
              Row(
                modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text =
                    seedLabel
                      ?: if (searchText.isBlank()) {
                        if (shownResults.size == 1) "1 result" else "${shownResults.size} results"
                      } else {
                        "${shownResults.size} results for \"${searchText.trim()}\""
                      },
                  style = MaterialTheme.typography.labelLarge,
                  maxLines = 2,
                  overflow = TextOverflow.Ellipsis,
                  modifier = Modifier.weight(1f),
                )
                if (isSearching) {
                  CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                  Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                  text = "Clear",
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.primary,
                  modifier =
                    Modifier.clip(RoundedCornerShape(50))
                      .clickable(onClick = viewModel::clearSearch)
                      .padding(horizontal = 10.dp, vertical = 6.dp),
                )
              }
            }

            if (shownResults.isEmpty() && (isCameraActive || !isSearching)) {
              Box(
                modifier =
                  Modifier.fillMaxSize()
                    .padding(
                      start = 24.dp,
                      end = 24.dp,
                      bottom = if (isCameraActive && !isLandscape) gridBottomPadding else 80.dp,
                    ),
                contentAlignment = Alignment.Center,
              ) {
                if (isCameraActive && displayedCameraResults.isEmpty()) {
                  Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                  ) {
                    if (!isCameraPaused) {
                      CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp,
                      )
                    }
                    Text(
                      text = if (isCameraPaused) "Paused" else "Point the camera at something",
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      textAlign = TextAlign.Center,
                    )
                  }
                } else {
                  Text(
                    text = if (isCameraActive) filterEmptyMessage else "No matches. Try different words.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                  )
                }
              }
            } else if (searchLayout != null) {
              val isSplit = searchLayout.isSplit
              val fileFirst = searchLayout.fileFirst
              val fileResults = searchLayout.fileResults
              val shownFiles = searchLayout.shownFiles
              val topVisuals = searchLayout.topVisuals
              val moreVisuals = searchLayout.moreVisuals
              val heroCount = searchLayout.heroCount
              val fileFooterLabel =
                if (isSplit && fileResults.size > shownFiles.size) "See all ${fileResults.size}"
                else null
              val openAllFiles = { viewModel.setMediaTypeFilters(fileResults.fileFilters()) }
              Box(modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                  state = gridState,
                  columns = GridCells.Fixed(totalSpans),
                  contentPadding =
                    PaddingValues(start = 12.dp, top = 2.dp, end = 12.dp, bottom = gridBottomPadding),
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                  modifier =
                    Modifier.fillMaxSize().minusculeScrollbar(gridState).gridSlideSelect(
                      gridState = gridState,
                      selectionMode = effectiveSelectionMode,
                      selectedIds = selectedIds,
                      itemKeys = orderedDisplayKeys,
                      onSetSelected = viewModel::setItemsSelected,
                    ),
                ) {
                  fun emitSearchFiles() =
                    groupedFileItems(
                      shownFiles, viewModel, selectedIds, effectiveSelectionMode, openItem, activeEnterSelection,
                      showSimilarity = true,
                      footerLabel = fileFooterLabel,
                      onFooterClick = openAllFiles,
                    )
                  if (isSplit && fileFirst) emitSearchFiles()
                  if (topVisuals.isNotEmpty()) {
                    if (isSplit && fileFirst) {
                      sectionHeader("header:search_visuals", "Photos & Video")
                    }
                    mediaGridItems(
                      topVisuals, viewModel, selectedIds, effectiveSelectionMode, openItem, activeEnterSelection,
                      heroCount = heroCount, totalSpans = totalSpans, showSimilarity = true,
                    )
                  }
                  if (shownFiles.isNotEmpty() && !(isSplit && fileFirst)) {
                    if (isSplit) {
                      sectionHeader("header:search_files", fileResults.fileGroupTitle())
                    }
                    emitSearchFiles()
                  }
                  if (moreVisuals.isNotEmpty()) {
                    sectionHeader("header:search_more_visuals", "More visual matches")
                    mediaGridItems(
                      moreVisuals, viewModel, selectedIds, effectiveSelectionMode, openItem, activeEnterSelection,
                      showSimilarity = true,
                    )
                  }
                }
              }
            }
          }
          (isLoadingAssets || isLoadingDocuments) && libraryItems.isEmpty() -> {
            Box(
              modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator()
            }
          }

          libraryItems.isEmpty() -> {
            Box(
              modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "No photos, videos, audio, or documents found on this device.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
              )
            }
          }

          visibleItems.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              Text(
                text = filterEmptyMessage,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            }
          }

          else -> {
            val dimCheck: (String) -> Boolean = { id ->
              pendingCount > 0 && id !in indexedIds && id !in unavailableIds
            }
            Box(modifier = Modifier.fillMaxSize()) {
              LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Fixed(totalSpans),
                contentPadding =
                  PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = gridBottomPadding),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier =
                  Modifier.fillMaxSize().minusculeScrollbar(gridState).gridSlideSelect(
                    gridState = gridState,
                    selectionMode = isSelectionMode,
                    selectedIds = selectedIds,
                    itemKeys = orderedDisplayKeys,
                    onSetSelected = viewModel::setItemsSelected,
                  ),
              ) {
                if (showBrowseEntryCard) {
                  val docs = browseFiles.count { it is DocumentGridItem }
                  val audio = browseFiles.size - docs
                  item(key = "header:browse_files_entry", span = { GridItemSpan(maxLineSpan) }) {
                    DocumentEntryCard(
                      title =
                        when {
                          docs > 0 && audio > 0 ->
                            "Documents & Audio · ${homeCountLabel(browseFiles.size, "file")}"
                          docs > 0 -> "Documents · ${homeCountLabel(docs, "file")}"
                          else -> "Audio · ${homeCountLabel(audio, "file")}"
                        },
                      subtitle =
                        when {
                          docs > 0 && audio > 0 -> "$docs documents · $audio audio"
                          docs > 0 -> "PDF, Markdown, TXT, JSON"
                          else -> "Indexed audio clips"
                        },
                      onClick = { viewModel.setMediaTypeFilters(browseFiles.fileFilters()) },
                      hasPending = browseFiles.any { dimCheck(it.id) },
                      modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                    )
                  }
                } else if (browseFiles.isNotEmpty()) {
                  if (selectedFilters.size != 1) {
                    sectionHeader(
                      "header:browse_files",
                      browseFiles.fileGroupTitle(),
                      trailing = homeCountLabel(browseFiles.size, "item"),
                    )
                  }
                  groupedFileItems(
                    browseFiles, viewModel, selectedIds, isSelectionMode, openItem, enterSelection,
                    showSimilarity = false,
                    dimCheck = dimCheck,
                  )
                }
                if (browseVisuals.isNotEmpty()) {
                  if (selectedFilters.size != 1) {
                    sectionHeader(
                      "header:browse_visuals",
                      if (selectedFilters.isEmpty()) "Recent library" else "Photos & Video",
                      trailing = homeCountLabel(browseVisuals.size, "item"),
                    )
                  }
                  mediaGridItems(
                    browseVisuals, viewModel, selectedIds, isSelectionMode, openItem, enterSelection,
                    dimCheck = dimCheck,
                  )
                }
              }
            }
          }
        }
        }
        }

          if (isLandscape) {
            val showLandscapeCamera by remember {
              derivedStateOf { cameraMorphProgress.value > 0.001f }
            }
            if (isCameraActive || showLandscapeCamera) {
              Box(
                modifier =
                  Modifier.width(landscapeSheetWidthDp)
                    .fillMaxHeight()
                    .padding(top = 4.dp, end = 8.dp, bottom = 8.dp)
                    .graphicsLayer {
                      val p = cameraMorphProgress.value.coerceIn(0f, 1f)
                      alpha = p
                      translationX = (1f - p) * size.width * 0.25f
                      shape = LANDSCAPE_CAMERA_SHAPE
                      clip = true
                    },
              ) {
                LiveCameraSheetContent(
                  viewModel = viewModel,
                  bindCamera = isCameraActive && cameraReadyToBind,
                  isUserPaused = isCameraPaused,
                  isFeedPaused = isCameraFeedPaused,
                  isAnalysisPaused = isCameraAnalysisPaused,
                  useFrontCamera = useFrontCamera,
                  onToggleCamera = toggleCamera,
                  onClose = viewModel::closeLiveCameraSearch,
                  showGrabHandle = false,
                )
              }
            }
          }
        }

      AnimatedVisibility(
        visible = !isSelectionMode && !(isLandscape && isCameraActive),
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
      ) {
        MorphingSearchCameraDock(
          isCameraActive = isCameraActive && !isLandscape,
          morphProgress = cameraMorphProgress,
          targetSheetHeight = clampedPortraitSheetHeight,
          searchBarFocused = searchBarFocused,
          onDismissCamera = viewModel::closeLiveCameraSearch,
          onMeasuredRestingHeight = { searchOverlayHeightPx = it },
          searchBarContent = {
            FloatingSearchBar(
              searchText = searchText,
              searchAttachments = searchAttachments,
              isRecording = isRecording,
              recordingElapsedMsFlow = viewModel.recordingElapsedMs,
              canReadMedia = canReadMedia,
              canSearchMedia = canReadMedia,
              interactive = !isCameraActive,
              onSearchTextChanged = { viewModel.onSearchTextChanged(it) },
              onSearchFocusChanged = { searchBarFocused = it },
              onRemoveSearchAttachment = viewModel::removeSearchAttachment,
              onCameraSearch = {
                focusManager.clearFocus()
                viewModel.openLiveCameraSearch()
              },
              onPickFiles = {
                focusManager.clearFocus()
                pickSearchFilesLauncher.launch(arrayOf("*/*"))
              },
              onStartVoiceSearch = {
                if (!hasRecordAudioPermission) {
                  if (micPermanentlyDenied) {
                    showMicSettingsDialog = true
                  } else {
                    recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                  }
                  false
                } else {
                  viewModel.startVoiceSearch()
                }
              },
              onStopVoiceSearch = viewModel::stopVoiceSearchAndSearch,
              onCancelVoiceSearch = viewModel::cancelVoiceSearch,
              onSearchNow = { viewModel.onSearchTextChanged(searchText, immediate = true) },
            )
          },
          cameraSheetContent = {
            LiveCameraSheetContent(
              viewModel = viewModel,
              bindCamera = isCameraActive && !isLandscape && cameraReadyToBind,
              isUserPaused = isCameraPaused,
              isFeedPaused = isCameraFeedPaused,
              isAnalysisPaused = isCameraAnalysisPaused,
              useFrontCamera = useFrontCamera,
              onToggleCamera = toggleCamera,
              onClose = viewModel::closeLiveCameraSearch,
              showGrabHandle = true,
            )
          },
        )
      }

      // The selection bar swaps in where the search stack lives. Both are overlays inside this
      // box, so toggling selection mode never resizes the content underneath - no layout shift
      // of the grid or the search bar, just one sliding out while the other slides in.
      AnimatedVisibility(
        visible = isSelectionMode,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
      ) {
        SelectionBottomBar(
          selectedCount = selectedIds.size,
          onCancel = viewModel::exitSelectionMode,
          onFindSimilar =
            if (selectedMediaForShare.isNotEmpty() || selectedDocumentsForShare.isNotEmpty()) {
              { viewModel.searchSimilarSelection(selectedIds) }
            } else null,
          shareEnabled = selectedMediaForShare.isNotEmpty() || selectedDocumentsForShare.isNotEmpty(),
          onShare = {
            ShareUtils.shareItems(context, selectedMediaForShare, selectedDocumentsForShare)
          },
          onRemove = viewModel::removeSelectedItems,
        )
      }
    }
  }
  }

  // -----------------------------------------------------------------------------------------
  // Overlays
  // -----------------------------------------------------------------------------------------

  val openViewerId = viewerAssetId
  val activeViewerId = viewerActiveId ?: viewerContentId
  val flyingAsset =
    remember(viewerItems, activeViewerId) {
      val item = activeViewerId?.let { id -> viewerItems.firstOrNull { it.id == id } }
      (item as? PreviewItem.Media)?.asset?.takeIf { !it.isAudio }
    }
  PredictiveBackOverlay(
    visible = openViewerId != null && viewerItems.any { it.id == openViewerId },
    motion = OverlayMotion.FadeThrough,
    onDismiss = { viewerAssetId = null },
    dismissImmediately = true,
    blockBackgroundTouches = false,
    originBounds = viewerOrigin,
    flyingImageKey = flyingAsset?.id,
    resolveFlyingBitmap =
      flyingAsset?.let { asset ->
        { viewModel.photoLibraryService.bestCachedViewerBitmap(asset) }
      },
    loadFlyingBitmap =
      flyingAsset?.let { asset ->
        suspend { viewModel.photoLibraryService.loadBitmap(asset, targetDimension = 1024) }
      },
  ) {
    val contentId = viewerContentId
    if (contentId != null && viewerItems.any { it.id == contentId }) {
      key(contentId) {
        MediaViewerScreen(
          items = viewerItems,
          startItemId = contentId,
          photoLibraryService = viewModel.photoLibraryService,
          indexedIds = indexedIds,
          onDismiss = { viewerAssetId = null },
          onCurrentItemChanged = { id ->
            viewerActiveId = id
            viewerOrigin = tileBounds.originFor(id)
          },
          onFindSimilarMedia = { asset ->
            viewerAssetId = null
            if (isCameraActive) viewModel.closeLiveCameraSearch()
            viewModel.searchSimilarImages(asset)
          },
          onFindSimilarDocument = { document ->
            if (viewModel.searchSimilarDocument(document)) {
              viewerAssetId = null
              if (isCameraActive) viewModel.closeLiveCameraSearch()
            }
          },
          onOpenWithDocument = { document ->
            viewModel.openDocumentExternally(document, useChooser = true)
          },
          loadTextPreview = viewModel::loadTextPreview,
        )
      }
    }
  }

  if (openViewerId != null && viewerItems.none { it.id == openViewerId }) {
    LaunchedEffect(openViewerId) { viewerAssetId = null }
  }

    val status = importStatus
    if (status != null) {
      AlertDialog(
        onDismissRequest = viewModel::clearIndexImportStatus,
        title = {
          Text(if (status is IndexImportStatus.Success) "Index imported" else "Import failed")
        },
        text = {
          Text(
            when (status) {
              is IndexImportStatus.Success ->
                buildString {
                  if (status.parkedCount > 0) {
                    append("Imported ${status.activeCount} active · ${status.parkedCount} parked. ")
                    append("Turn on those folders in Media sources to activate them.")
                  } else {
                    append("Imported ${status.activeCount} items. ")
                    append("Indexing continues in the background for anything it doesn't cover.")
                  }
                  if (status.removedMissingCount > 0) {
                    append(
                      " ${status.removedMissingCount} items whose files aren't on this device " +
                        "were removed."
                    )
                  }
                }
              is IndexImportStatus.Failure -> status.message
            }
          )
        },
        confirmButton = {
          TextButton(onClick = viewModel::clearIndexImportStatus) { Text("OK") }
        },
      )
    }

    val exported = exportStatus
    if (exported != null) {
      AlertDialog(
        onDismissRequest = viewModel::clearIndexExportStatus,
        title = {
          Text(if (exported is IndexExportStatus.Success) "Index exported" else "Export failed")
        },
        text = {
          Text(
            when (exported) {
              is IndexExportStatus.Success ->
                "The index file is ready (${Formatter.formatShortFileSize(context, exported.sizeBytes)})."
              is IndexExportStatus.Failure -> exported.message
            }
          )
        },
        confirmButton = {
          TextButton(onClick = viewModel::clearIndexExportStatus) { Text("OK") }
        },
      )
    }

    if (showNotificationRationale && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      AlertDialog(
        onDismissRequest = {
          AppPreferences.setNotificationPermissionAsked(context, true)
          showNotificationRationale = false
        },
        title = { Text("Show indexing notifications?") },
        text = {
          Text(
            "Notifications show background indexing progress and let you tap back into the app. " +
              "In-app progress still works if you skip."
          )
        },
        confirmButton = {
          TextButton(
            onClick = {
              AppPreferences.setNotificationPermissionAsked(context, true)
              showNotificationRationale = false
              notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
          ) {
            Text("Allow")
          }
        },
        dismissButton = {
          TextButton(
            onClick = {
              AppPreferences.setNotificationPermissionAsked(context, true)
              showNotificationRationale = false
            }
          ) {
            Text("Not now")
          }
        },
      )
    }

    if (showMicSettingsDialog) {
      AlertDialog(
        onDismissRequest = { showMicSettingsDialog = false },
        title = { Text("Microphone permission needed") },
        text = {
          Text(
            "Microphone access was denied. Enable it in Settings to use voice search."
          )
        },
        confirmButton = {
          TextButton(
            onClick = {
              showMicSettingsDialog = false
              openAppDetailsSettings(context)
            }
          ) {
            Text("Open settings")
          }
        },
        dismissButton = {
          TextButton(onClick = { showMicSettingsDialog = false }) { Text("Cancel") }
        },
      )
    }

    if (showUnavailableDetails) {
      // Only items that are still unindexed are listed, so the list shrinks again after a
      // successful retry or after hiding one of them.
      val failures =
        remember(
          allAssets,
          allDocuments,
          indexedIds,
          unavailableIds,
          unavailableReasons,
          skippedDocumentIds,
        ) {
          buildList {
            allAssets
              .filter { it.id !in indexedIds && it.id in unavailableIds }
              .forEach { asset ->
                add(
                  UnavailableItem(
                    id = asset.id,
                    name = asset.displayName.ifBlank { "Item ${asset.id}" },
                    reason = unavailableReasons[asset.id],
                    location = asset.filePath.ifBlank { asset.contentUri.toString() },
                    asset = asset,
                  )
                )
              }
            allDocuments
              .filter {
                it.id !in indexedIds && (it.id in unavailableIds || it.id in skippedDocumentIds)
              }
              .forEach { document ->
                add(
                  UnavailableItem(
                    id = document.id,
                    name = document.displayName.ifBlank { "Item ${document.id}" },
                    reason =
                      unavailableReasons[document.id]
                        ?: if (document.id in skippedDocumentIds) "Password-protected or skipped" else null,
                    location = document.uri.path ?: document.uri.toString(),
                    document = document,
                  )
                )
              }
          }
        }
      AlertDialog(
        onDismissRequest = { showUnavailableDetails = false },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text("Couldn't be read") },
        text = {
          Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              "These items are skipped by automatic indexing. Retry to try again, or hide to " +
                "remove them from this list.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (failures.isEmpty()) {
              Text("Everything readable is indexed.", style = MaterialTheme.typography.bodyMedium)
            }
            for (item in failures) {
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable {
                      val asset = item.asset
                      val document = item.document
                      try {
                        when {
                          asset != null -> ShareUtils.openWith(context, asset)
                          document != null -> {
                            showUnavailableDetails = false
                            viewModel.openDocument(document)
                          }
                        }
                      } catch (e: Exception) {
                        Toast.makeText(context, "Could not open file", Toast.LENGTH_SHORT).show()
                      }
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                  Text(
                    item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                  Text(
                    item.reason ?: "Couldn't be read",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                  )
                  val parentFolder = item.location.substringBeforeLast('/', missingDelimiterValue = "")
                  if (parentFolder.isNotBlank()) {
                    Text(
                      parentFolder,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                      maxLines = 1,
                      overflow = TextOverflow.StartEllipsis,
                    )
                  }
                }
                TextButton(
                  onClick = { viewModel.hideIds(setOf(item.id)) },
                  contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                  Text("Hide")
                }
              }
            }
          }
        },
        dismissButton = {
          if (failures.isNotEmpty()) {
            TextButton(
              onClick = {
                showUnavailableDetails = false
                viewModel.retryUnavailableAssets()
              }
            ) {
              Text("Retry")
            }
          }
        },
        confirmButton = {
          TextButton(onClick = { showUnavailableDetails = false }) { Text("Close") }
        },
      )
    }
    }
  }

  // Management pages are emitted after the drawer call so they are drawn above it. The drawer
  // stays open underneath, which is what makes backing out of a page land on the open drawer with
  // no close/reopen animation in between.
  PredictiveBackOverlay(
    visible = showIndexes,
    motion = OverlayMotion.FadeThrough,
    onDismiss = { showIndexes = false },
  ) {
    IndexesScreen(
      viewModel = viewModel,
      onDismiss = { showIndexes = false },
      onExport = { exportIndexLauncher.launch(exportIndexFileName) },
    )
  }

  PredictiveBackOverlay(
    visible = showMediaSources,
    motion = OverlayMotion.FadeThrough,
    onDismiss = { showMediaSources = false },
  ) {
    MediaSourcesScreen(
      viewModel = viewModel,
      onDismiss = { showMediaSources = false },
    )
  }

  PredictiveBackOverlay(
    visible = showAiModel,
    motion = OverlayMotion.FadeThrough,
    onDismiss = { showAiModel = false },
  ) {
    AiModelScreen(
      viewModel = viewModel,
      indexedCount = indexedCount,
      onDismiss = { showAiModel = false },
    )
  }

  PredictiveBackOverlay(
    visible = showAbout,
    motion = OverlayMotion.FadeThrough,
    onDismiss = { showAbout = false },
  ) {
    AboutScreen(onDismiss = { showAbout = false })
  }
}

/** One row of the "couldn't be read" list: the item, its name, reason, and where it lives. */
private data class UnavailableItem(
  val id: String,
  val name: String,
  val reason: String?,
  val location: String,
  val asset: PhotoAsset? = null,
  val document: DocumentAsset? = null,
)

@Composable
private fun DrawerGroupedRow(
  icon: ImageVector,
  position: GroupedRowPosition,
  onClick: () -> Unit,
  content: @Composable RowScope.() -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .pressScale(0.975f)
        .clip(groupedRowShape(position))
        .background(MaterialTheme.colorScheme.surfaceContainer)
        .clickable(onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(11.dp),
  ) {
    Box(
      modifier =
        Modifier.size(34.dp)
          .clip(FILE_THUMB_SHAPE)
          .background(MaterialTheme.colorScheme.primaryContainer),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.size(18.dp),
      )
    }
    content()
  }
}

@Composable
private fun DrawerItem(
  icon: ImageVector,
  label: String,
  position: GroupedRowPosition = GroupedRowPosition.Solo,
  onClick: () -> Unit,
) {
  DrawerGroupedRow(icon = icon, position = position, onClick = onClick) {
    Text(
      text = label,
      style = MaterialTheme.typography.titleSmall,
      fontWeight = FontWeight.SemiBold,
      color = MaterialTheme.colorScheme.onSurface,
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Icon(
      imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(18.dp),
    )
  }
}

@Composable
private fun DrawerSwitchItem(
  icon: ImageVector,
  label: String,
  supporting: String,
  checked: Boolean,
  position: GroupedRowPosition = GroupedRowPosition.Solo,
  onCheckedChange: (Boolean) -> Unit,
) {
  DrawerGroupedRow(icon = icon, position = position, onClick = { onCheckedChange(!checked) }) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
      Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = supporting,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
private fun PermissionRequestContent(onOpenSettings: () -> Unit) {
  Box(
    modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
    contentAlignment = Alignment.Center,
  ) {
    AllFilesAccessCard(onOpenSettings = onOpenSettings)
  }
}

@Composable
private fun MemoryIndexCappedBanner() {
  Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Text(
      text = "Search covers the first 50,000 indexed vectors to stay within device memory.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
  }
}

@Composable
private fun CorruptIndexBanner(onOpenIndexes: () -> Unit) {
  Surface(color = MaterialTheme.colorScheme.errorContainer) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "The search index appears damaged and cannot be read. Rebuild it to restore search.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onOpenIndexes) {
        Text("Rebuild", color = MaterialTheme.colorScheme.onErrorContainer)
      }
    }
  }
}

@Composable
private fun IndexStoreFallbackBanner() {
  Surface(color = MaterialTheme.colorScheme.errorContainer) {
    Text(
      text =
        "The search index could not be opened. This session runs in memory only, so search " +
          "results reset when the app restarts.",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onErrorContainer,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
    )
  }
}

private enum class IndexingCardAction {
  PAUSE,
  RESUME,
  RETRY,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun IndexingProgressCard(
  indexingState: IndexingDisplayState,
  pendingCount: Int,
  expanded: Boolean,
  onToggleExpanded: () -> Unit,
  assetById: Map<String, PhotoAsset>,
  photoLibraryService: PhotoLibraryService,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onRetryUnavailable: () -> Unit,
  onShowUnavailable: () -> Unit,
) {
  val indexedCount = indexingState.processed
  val totalCount = indexingState.total
  val unavailableCount = indexingState.failed
  val isRunning = indexingState.isRunning
  val isPaused = indexingState.isPaused
  val isMaintenance = indexingState.isMaintenance
  val isPreparing = indexingState.isPreparing
  val hasPending = pendingCount > 0
  val folderLabel = indexingState.currentFolderLabel
  val previewItems = indexingState.previewItems
  val isExpandable = previewItems.isNotEmpty() || folderLabel != null
  val showExpanded = expanded && isExpandable
  val hasErrorFooter = unavailableCount > 0
  val cardShape = groupedRowShape(if (hasErrorFooter) GroupedRowPosition.First else GroupedRowPosition.Solo)
  val scheme = MaterialTheme.colorScheme
  val darkSurface = isDarkSurface()
  val danger = dangerColors()
  val indicatorColor =
    when {
      !isRunning && !isMaintenance && hasErrorFooter ->
        if (darkSurface) Color(0xFFC95B5B) else scheme.error
      !isRunning && !isMaintenance && hasPending -> scheme.secondary
      else -> if (darkSurface) Color(0xFF6B8FD6) else scheme.primary
    }
  val trackColor = if (darkSurface) Color(0xFF13161D) else scheme.surfaceContainerLow
  val actionFg = if (darkSurface) Color(0xFFB4C6FF) else scheme.primary
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .clip(cardShape)
          .background(MaterialTheme.colorScheme.surfaceContainer)
          .then(if (isExpandable) Modifier.clickable(onClick = onToggleExpanded) else Modifier)
          .padding(14.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
              text =
                when {
                  isMaintenance -> "Updating index…"
                  isPreparing -> "Preparing…"
                  isRunning -> "Indexing…"
                  hasPending && isPaused -> "Indexing paused"
                  unavailableCount > 0 -> "Needs attention"
                  hasPending -> "Indexing stopped"
                  else -> "Indexing complete"
                },
              style = MaterialTheme.typography.titleSmall,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.weight(1f, fill = false),
            )
            if (isExpandable) {
              Spacer(modifier = Modifier.width(2.dp))
              Icon(
                imageVector =
                  if (showExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = if (showExpanded) "Collapse details" else "Expand details",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
              )
            }
          }
          Text(
            text =
              when {
                isPreparing && totalCount == 0 -> "Scanning library…"
                !isRunning && !isMaintenance && hasPending && !isPaused && unavailableCount == 0 ->
                  "$pendingCount ${if (pendingCount == 1) "item" else "items"} waiting"
                else -> "$indexedCount of $totalCount indexed"
              },
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        val action =
          when {
            isRunning && !isMaintenance -> IndexingCardAction.PAUSE
            !isMaintenance && hasPending -> IndexingCardAction.RESUME
            !isMaintenance && unavailableCount > 0 -> IndexingCardAction.RETRY
            else -> null
          }
        if (action != null) {
          val iconEffectsSpec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
          val iconSpatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
          Box(
            modifier =
              Modifier.size(40.dp)
                .clip(CircleShape)
                .clickable(
                  role = Role.Button,
                  onClick = {
                    when (action) {
                      IndexingCardAction.PAUSE -> onPause()
                      IndexingCardAction.RESUME -> onResume()
                      IndexingCardAction.RETRY -> onRetryUnavailable()
                    }
                  },
                ),
            contentAlignment = Alignment.Center,
          ) {
            AnimatedContent(
              targetState = action,
              transitionSpec = {
                (fadeIn(iconEffectsSpec) +
                  scaleIn(initialScale = 0.82f, animationSpec = iconSpatialSpec)) togetherWith
                  (fadeOut(iconEffectsSpec) +
                    scaleOut(targetScale = 0.82f, animationSpec = iconSpatialSpec))
              },
              label = "indexingActionIcon",
            ) { target ->
              Icon(
                imageVector =
                  when (target) {
                    IndexingCardAction.PAUSE -> Icons.Default.Pause
                    IndexingCardAction.RESUME -> Icons.Default.PlayArrow
                    IndexingCardAction.RETRY -> Icons.Default.Refresh
                  },
                contentDescription =
                  when (target) {
                    IndexingCardAction.PAUSE -> "Pause indexing"
                    IndexingCardAction.RESUME -> "Resume indexing"
                    IndexingCardAction.RETRY -> "Retry unreadable items"
                  },
                tint = actionFg,
                modifier = Modifier.size(20.dp),
              )
            }
          }
        }
      }
      Spacer(modifier = Modifier.height(10.dp))
      val barModifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
      if (isPreparing || isMaintenance) {
        LinearProgressIndicator(
          color = indicatorColor,
          trackColor = trackColor,
          modifier = barModifier,
        )
      } else {
        LinearProgressIndicator(
          progress = { indexingState.progressFraction },
          color = indicatorColor,
          trackColor = trackColor,
          modifier = barModifier,
        )
      }
      AnimatedVisibility(
        visible = showExpanded,
        enter =
          expandVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
            fadeIn(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
        exit =
          shrinkVertically(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec()) +
            fadeOut(animationSpec = MaterialTheme.motionScheme.fastEffectsSpec()),
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          Spacer(modifier = Modifier.height(10.dp))
          if (folderLabel != null) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
              )
              Text(
                text = folderLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
              )
            }
          }
          if (previewItems.isNotEmpty()) {
            if (folderLabel != null) Spacer(modifier = Modifier.height(8.dp))
            IndexingPreviewStrip(
              items = previewItems,
              assetById = assetById,
              photoLibraryService = photoLibraryService,
            )
          }
        }
      }
    }
    if (hasErrorFooter) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .pressScale(0.975f)
            .clip(groupedRowShape(GroupedRowPosition.Last))
            .background(danger.container)
            .clickable(onClick = onShowUnavailable)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.ErrorOutline,
          contentDescription = null,
          tint = danger.content,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = "$unavailableCount couldn't be read",
          style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
          color = danger.content,
          modifier = Modifier.weight(1f),
        )
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
          contentDescription = null,
          tint = danger.content,
          modifier = Modifier.size(16.dp),
        )
      }
    }
  }
}

private const val INDEXING_PREVIEW_SLOTS = 8
private const val INDEXING_PREVIEW_THUMB_PX = 128

@Composable
private fun IndexingPreviewStrip(
  items: List<IndexingPreviewItem>,
  assetById: Map<String, PhotoAsset>,
  photoLibraryService: PhotoLibraryService,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    val visible = items.takeLast(INDEXING_PREVIEW_SLOTS)
    for (item in visible) {
      key(item.id) {
        IndexingPreviewTile(
          item = item,
          asset = assetById[item.id],
          photoLibraryService = photoLibraryService,
          modifier = Modifier.weight(1f),
        )
      }
    }
    repeat((INDEXING_PREVIEW_SLOTS - visible.size).coerceAtLeast(0)) {
      Spacer(modifier = Modifier.weight(1f))
    }
  }
}

private data class LoadedPreview(val bitmap: Bitmap?, val settled: Boolean)

@Composable
private fun IndexingPreviewTile(
  item: IndexingPreviewItem,
  asset: PhotoAsset?,
  photoLibraryService: PhotoLibraryService,
  modifier: Modifier = Modifier,
) {
  val shape = RoundedCornerShape(8.dp)
  val visualAsset =
    if (
      item.kind == IndexingPreviewKind.PHOTO ||
        item.kind == IndexingPreviewKind.VIDEO ||
        item.kind == IndexingPreviewKind.AUDIO
    ) {
      asset
    } else {
      null
    }
  val cached =
    remember(item.id, visualAsset?.id) {
      visualAsset?.let {
        photoLibraryService.getCachedBitmap(it, targetDimension = INDEXING_PREVIEW_THUMB_PX)
          ?: photoLibraryService.getCachedBitmap(it)
      }
    }
  val preview by
    produceState(
      initialValue = LoadedPreview(bitmap = cached, settled = visualAsset == null || cached != null),
      key1 = item.id,
      key2 = visualAsset?.id,
    ) {
      if (visualAsset != null && cached == null) {
        val loaded =
          withContext(Dispatchers.IO) {
            photoLibraryService.loadBitmap(
              visualAsset,
              targetDimension = INDEXING_PREVIEW_THUMB_PX,
            )
          }
        value = LoadedPreview(bitmap = loaded, settled = true)
      }
    }
  val tileAlpha by
    animateFloatAsState(
      targetValue = if (preview.settled) 1f else 0f,
      animationSpec = tween(durationMillis = 120),
      label = "indexingPreviewAlpha",
    )
  if (!preview.settled) {
    Box(modifier = modifier.aspectRatio(1f))
    return
  }
  val activeModifier =
    if (item.isActive) {
      Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
      Modifier
    }
  Box(
    modifier =
      modifier
        .aspectRatio(1f)
        .graphicsLayer { alpha = tileAlpha }
        .clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .then(activeModifier),
    contentAlignment = Alignment.Center,
  ) {
    val loadedBitmap = preview.bitmap
    if (loadedBitmap != null) {
      val imageBitmap = remember(loadedBitmap) { loadedBitmap.asImageBitmap() }
      Image(
        bitmap = imageBitmap,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
      if (item.kind == IndexingPreviewKind.VIDEO) {
        Box(
          modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(12.dp),
          )
        }
      }
    } else {
      Icon(
        imageVector =
          when (item.kind) {
            IndexingPreviewKind.PHOTO -> Icons.Default.Photo
            IndexingPreviewKind.VIDEO -> Icons.Default.PlayCircle
            IndexingPreviewKind.AUDIO -> Icons.Rounded.MusicNote
            IndexingPreviewKind.DOCUMENT -> Icons.Default.Description
          },
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(14.dp),
      )
    }
  }
}

@Composable
private fun SelectionBottomBar(
  selectedCount: Int,
  onCancel: () -> Unit,
  onFindSimilar: (() -> Unit)?,
  shareEnabled: Boolean,
  onShare: () -> Unit,
  onRemove: () -> Unit,
) {
  val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  Surface(
    shape = CircleShape,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    shadowElevation = if (isDarkSurface) 0.dp else 3.dp,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp).fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(onClick = onCancel) { Icon(Icons.Default.Close, "Cancel selection") }
      Text(
        text = "$selectedCount selected",
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.weight(1f),
      )
      if (onFindSimilar != null) {
        IconButton(onClick = onFindSimilar) { Icon(Icons.Default.Search, "Find similar") }
      }
      IconButton(onClick = onShare, enabled = shareEnabled) {
        Icon(Icons.Default.Share, "Share selection")
      }
      IconButton(onClick = onRemove, enabled = selectedCount > 0) {
        Icon(Icons.Default.Delete, "Remove selection")
      }
    }
  }
}

@Composable
private fun MorphingSearchCameraDock(
  isCameraActive: Boolean,
  morphProgress: Animatable<Float, *>,
  targetSheetHeight: Dp,
  searchBarFocused: Boolean,
  onDismissCamera: () -> Unit,
  onMeasuredRestingHeight: (Int) -> Unit,
  searchBarContent: @Composable () -> Unit,
  cameraSheetContent: @Composable () -> Unit,
  modifier: Modifier = Modifier,
) {
  val darkSurface = isDarkSurface()
  val scheme = MaterialTheme.colorScheme
  val barBgColor = scheme.surfaceContainerLow
  val barBorderColor = scheme.outlineVariant
  val imeInsets = WindowInsets.ime
  val density = LocalDensity.current
  val restingSideMarginState =
    animateDpAsState(
      targetValue = if (searchBarFocused) 12.dp else 24.dp,
      label = "searchBarSideMargin",
    )
  val targetSheetHeightPx = with(density) { targetSheetHeight.roundToPx() }
  val restingExtraPx = with(density) { (32.dp + 8.dp).roundToPx() }
  val barCornerRadiusPx = with(density) { SEARCH_BAR_CORNER_RADIUS.toPx() }
  val sheetCornerRadiusPx = with(density) { 26.dp.toPx() }
  val borderStrokePx = with(density) { 1.dp.toPx() }
  val borderStroke = remember(borderStrokePx) { Stroke(width = borderStrokePx) }

  val mountCameraLayer by remember { derivedStateOf { morphProgress.value > 0.04f } }
  val mountSearchLayer by remember { derivedStateOf { morphProgress.value < 0.85f } }
  val lastBarHeightPx = remember { IntArray(1) }

  val snapBackScope = rememberCoroutineScope()
  val snapBackJobRef = remember { arrayOfNulls<Job>(1) }
  val latestOnDismiss by rememberUpdatedState(onDismissCamera)
  val latestIsCameraActive by rememberUpdatedState(isCameraActive)

  val swipeModifier =
    if (isCameraActive) {
      Modifier.pointerInput(Unit) {
        val touchSlop = viewConfiguration.touchSlop
        val dismissDragPx = CAMERA_DISMISS_DRAG_DP.dp.toPx()
        val velocityTracker = VelocityTracker()
        fun snapSheetTo(targetProgress: Float) {
          snapBackJobRef[0]?.cancel()
          snapBackJobRef[0] = snapBackScope.launch { morphProgress.snapTo(targetProgress) }
        }
        fun snapBackSheet() {
          snapBackJobRef[0]?.cancel()
          snapBackJobRef[0] =
            snapBackScope.launch { morphProgress.animateTo(1f, CAMERA_OPEN_SPRING) }
        }
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false)
          snapBackJobRef[0]?.cancel()
          var dragged = false
          var dismissed = false
          var snapBackLaunched = false
          val barH = lastBarHeightPx[0].coerceAtLeast(64.dp.roundToPx())
          val dragRangePx = (targetSheetHeightPx - barH).coerceAtLeast(1).toFloat()
          var draggedDistancePx = (1f - morphProgress.value.coerceIn(0f, 1f)) * dragRangePx
          var totalY = 0f
          velocityTracker.resetTracking()
          velocityTracker.addPosition(down.uptimeMillis, down.position)
          try {
            while (true) {
              val event = awaitPointerEvent()
              val change = event.changes.firstOrNull { it.id == down.id } ?: break
              if (!change.pressed) {
                if (dragged) {
                  val velocityY = velocityTracker.calculateVelocity().y
                  if (draggedDistancePx > dismissDragPx || velocityY > CAMERA_DISMISS_VELOCITY_PX) {
                    dismissed = true
                    latestOnDismiss()
                  } else {
                    snapBackLaunched = true
                    snapBackSheet()
                  }
                }
                break
              }
              val dy = change.position.y - change.previousPosition.y
              val dx = change.position.x - change.previousPosition.x
              if (!dragged) {
                totalY += dy
                if (totalY > touchSlop && totalY > abs(dx) * 1.2f) {
                  dragged = true
                }
              }
              if (dragged) {
                change.consume()
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                draggedDistancePx = (draggedDistancePx + dy).coerceIn(0f, dragRangePx)
                snapSheetTo((1f - draggedDistancePx / dragRangePx).coerceIn(0f, 1f))
              }
            }
          } finally {
            if (dragged && !dismissed && !snapBackLaunched && latestIsCameraActive) {
              snapBackSheet()
            }
          }
        }
      }
    } else {
      Modifier
    }

  Box(modifier = modifier.fillMaxWidth()) {
    Layout(
      content = {
        Box(
          modifier =
            Modifier.fillMaxWidth()
              .then(swipeModifier)
              .graphicsLayer {
                val p = morphProgress.value.coerceIn(0f, 1f)
                shape =
                  when {
                    p <= 0.001f -> SEARCH_BAR_CORNER_SHAPE
                    p >= 0.999f -> CAMERA_SHEET_CORNER_SHAPE
                    else -> RoundedCornerShape(lerp(SEARCH_BAR_CORNER_RADIUS.value, 26f, p).dp)
                  }
                clip = true
                shadowElevation = if (darkSurface) 0f else lerp(4.dp.toPx(), 6.dp.toPx(), p)
              }
              .drawWithContent {
                val p = morphProgress.value.coerceIn(0f, 1f)
                drawRect(lerpColor(barBgColor, CAMERA_SHEET_BG, p))
                drawContent()
                if (p < 0.999f) {
                  val radiusPx = lerp(barCornerRadiusPx, sheetCornerRadiusPx, p)
                  val half = borderStrokePx / 2f
                  drawRoundRect(
                    color = lerpColor(barBorderColor, Color.Transparent, p),
                    topLeft = Offset(half, half),
                    size = Size(size.width - borderStrokePx, size.height - borderStrokePx),
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = borderStroke,
                  )
                }
              },
        ) {
          Layout(
            content = {
              if (mountSearchLayer) {
                Box(
                  modifier =
                    Modifier.layoutId("search")
                      .fillMaxWidth()
                      .onSizeChanged { size ->
                        if (size.height > 0) onMeasuredRestingHeight(size.height + restingExtraPx)
                      }
                      .graphicsLayer {
                        val p = morphProgress.value.coerceIn(0f, 1f)
                        alpha = (1f - p / 0.35f).coerceIn(0f, 1f)
                      },
                ) {
                  searchBarContent()
                }
              }
              if (mountCameraLayer) {
                Box(
                  modifier =
                    Modifier.layoutId("camera")
                      .pointerInput(Unit) { detectTapGestures {} }
                      .graphicsLayer {
                        val p = morphProgress.value.coerceIn(0f, 1f)
                        alpha = ((p - 0.18f) / 0.42f).coerceIn(0f, 1f)
                      },
                ) {
                  cameraSheetContent()
                }
              }
            },
          ) { measurables, constraints ->
            val p = morphProgress.value.coerceIn(0f, 1f)
            val width = constraints.maxWidth
            val searchMeasurable = measurables.firstOrNull { it.layoutId == "search" }
            val cameraMeasurable = measurables.firstOrNull { it.layoutId == "camera" }
            val searchPlaceable =
              searchMeasurable?.measure(
                Constraints(
                  minWidth = width,
                  maxWidth = width,
                  minHeight = 0,
                  maxHeight = constraints.maxHeight,
                )
              )
            if (searchPlaceable != null && searchPlaceable.height > 0) {
              lastBarHeightPx[0] = searchPlaceable.height
            }
            val barH = lastBarHeightPx[0].coerceAtLeast(64.dp.roundToPx())
            val sheetH = targetSheetHeightPx.coerceAtMost(constraints.maxHeight.coerceAtLeast(barH))
            val cardHeight = if (p <= 0.001f) barH else lerp(barH, sheetH, p)
            val cameraPlaceable = cameraMeasurable?.measure(Constraints.fixed(width, sheetH))
            layout(width, cardHeight) {
              searchPlaceable?.placeRelative(0, cardHeight - searchPlaceable.height)
              cameraPlaceable?.placeRelative(0, 0)
            }
          }
        }
      },
      modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
      val p = morphProgress.value.coerceIn(0f, 1f)
      val sideMarginPx = lerp(restingSideMarginState.value.roundToPx(), 8.dp.roundToPx(), p)
      val imeFraction =
        (imeInsets.getBottom(this) / NOMINAL_KEYBOARD_HEIGHT.toPx()).coerceIn(0f, 1f)
      val restingBottomPx = lerp(32.dp.roundToPx(), 8.dp.roundToPx(), imeFraction)
      val bottomGapPx = lerp(restingBottomPx, 8.dp.roundToPx(), p)
      val topPadPx = lerp(8.dp.roundToPx(), 0, p)

      val cardWidth = (constraints.maxWidth - sideMarginPx * 2).coerceAtLeast(0)
      val cardPlaceable =
        measurables.first().measure(
          Constraints(
            minWidth = cardWidth,
            maxWidth = cardWidth,
            minHeight = 0,
            maxHeight = (constraints.maxHeight - topPadPx - bottomGapPx).coerceAtLeast(0),
          )
        )
      layout(constraints.maxWidth, topPadPx + cardPlaceable.height + bottomGapPx) {
        cardPlaceable.placeRelative(sideMarginPx, topPadPx)
      }
    }
  }
}

@Composable
private fun FloatingSearchBar(
  searchText: String,
  searchAttachments: List<SearchAttachment>,
  isRecording: Boolean,
  recordingElapsedMsFlow: StateFlow<Long>,
  canReadMedia: Boolean,
  canSearchMedia: Boolean = canReadMedia,
  interactive: Boolean = true,
  onSearchTextChanged: (String) -> Unit,
  onSearchFocusChanged: (Boolean) -> Unit,
  onRemoveSearchAttachment: (Long) -> Unit,
  onCameraSearch: () -> Unit,
  onPickFiles: () -> Unit,
  onStartVoiceSearch: () -> Boolean,
  onStopVoiceSearch: () -> Unit,
  onCancelVoiceSearch: () -> Unit,
  onSearchNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val recordingElapsedMs by recordingElapsedMsFlow.collectAsState()
  var focused by remember { mutableStateOf(false) }
  var fieldValue by remember { mutableStateOf(TextFieldValue(searchText)) }
  val focusRequester = remember { FocusRequester() }
  val interactionSource = remember { MutableInteractionSource() }
  LaunchedEffect(searchText) {
    if (fieldValue.text != searchText) {
      fieldValue = TextFieldValue(searchText, selection = TextRange(searchText.length))
    }
  }
  val inputStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp)

  val stackTopPadding by
    animateDpAsState(
      targetValue = if (searchAttachments.isNotEmpty() || isRecording) 10.dp else 0.dp,
      animationSpec = tween(durationMillis = 220),
      label = "searchStackTopPadding",
    )
  val stackBottomPadding by
    animateDpAsState(
      targetValue = if (searchAttachments.isNotEmpty()) 4.dp else if (isRecording) 2.dp else 0.dp,
      animationSpec = tween(durationMillis = 220),
      label = "searchStackBottomPadding",
    )

  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .clickable(
          interactionSource = interactionSource,
          indication = null,
          enabled = canReadMedia && interactive,
        ) { focusRequester.requestFocus() }
        .padding(top = stackTopPadding, bottom = stackBottomPadding)
  ) {
      AnimatedVisibility(
        visible = isRecording,
        enter =
          expandVertically(
            expandFrom = Alignment.Bottom,
            animationSpec = tween(durationMillis = 200),
          ) + fadeIn(animationSpec = tween(durationMillis = 140)),
        exit =
          shrinkVertically(
            shrinkTowards = Alignment.Bottom,
            animationSpec = tween(durationMillis = 180),
          ) + fadeOut(animationSpec = tween(durationMillis = 120)),
      ) {
        val elapsedSeconds = recordingElapsedMs / 1_000L
        Text(
          text =
            "Recording audio · " +
              String.format(
                Locale.US,
                "%d:%02d",
                elapsedSeconds / 60,
                elapsedSeconds % 60,
              ) +
              " · release to search",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.primary,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          // 1ch indent (20 dp = standard 16 dp + 4 dp character width) for breathing room from the rounded cap.
          modifier = Modifier.padding(start = 20.dp, top = 6.dp, end = 16.dp, bottom = 0.dp),
        )
      }
      AnimatedVisibility(
        visible = searchAttachments.isNotEmpty(),
        enter =
          expandVertically(
            expandFrom = Alignment.Bottom,
            animationSpec = tween(durationMillis = 220),
          ) + fadeIn(animationSpec = tween(durationMillis = 160)),
        exit =
          shrinkVertically(
            shrinkTowards = Alignment.Bottom,
            animationSpec = tween(durationMillis = 180),
          ) + fadeOut(animationSpec = tween(durationMillis = 120)),
      ) {
        SearchAttachmentRow(
          attachments = searchAttachments,
          onRemove = onRemoveSearchAttachment,
          modifier = Modifier.padding(horizontal = ATTACHMENT_ROW_INSET),
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth().height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // M3 search: a 26 dp glyph inside a 48 dp target, 4 dp from the bar's end.
        Spacer(modifier = Modifier.width(4.dp))
        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
          Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(SEARCH_BAR_ICON_SIZE),
          )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Box(
          modifier = Modifier.weight(1f).fillMaxHeight(),
          contentAlignment = Alignment.CenterStart,
        ) {
          BasicTextField(
            value = fieldValue,
            onValueChange = { value ->
              fieldValue = value
              if (value.text != searchText) onSearchTextChanged(value.text)
            },
            modifier =
              Modifier.fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged { state ->
                  if (state.isFocused) {
                    // Selecting the whole query means the first keystroke replaces the old search
                    // instead of appending to it. This replaces the old clear (X) button.
                    fieldValue =
                      fieldValue.copy(selection = TextRange(0, fieldValue.text.length))
                  }
                  focused = state.isFocused
                  onSearchFocusChanged(state.isFocused)
                },
            enabled = canReadMedia && !isRecording && interactive,
            singleLine = true,
            textStyle = inputStyle.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearchNow() }),
            decorationBox = { innerTextField ->
              Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                if (searchText.isEmpty()) {
                  Text(
                    text =
                      when {
                        !canReadMedia -> "No media access"
                        isRecording -> "Recording"
                        searchAttachments.isNotEmpty() -> "Add a description"
                        else -> "Search your library"
                      },
                    style = inputStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
                innerTextField()
              }
            },
          )
          // Capture the first tap while the field is unfocused. Without this the field would place
          // its cursor where the finger landed, collapsing the select-all the focus handler just
          // applied. Once focused, taps reach the field again for normal cursor placement.
          if (!focused && canReadMedia && !isRecording && interactive) {
            Box(
              modifier =
                Modifier.matchParentSize().pointerInput(Unit) {
                  detectTapGestures { focusRequester.requestFocus() }
                }
            )
          }
        }
        Spacer(modifier = Modifier.width(4.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
          // While the field is active, camera/attach/mic collapse away so the query gets the
          // whole bar instead of being ellipsized. Recording keeps them out (the mic owns the
          // wave), so the group stays visible then.
          AnimatedVisibility(
            visible = !focused || isRecording,
            enter =
              fadeIn(animationSpec = tween(durationMillis = 120)) +
                expandHorizontally(
                  expandFrom = Alignment.End,
                  animationSpec = tween(durationMillis = 180),
                ),
            exit =
              fadeOut(animationSpec = tween(durationMillis = 90)) +
                shrinkHorizontally(
                  shrinkTowards = Alignment.End,
                  animationSpec = tween(durationMillis = 180),
                ),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              // Negative spacing brings the glyphs closer while each 48 dp target keeps its ripple
              // and its glyph centred on it.
              horizontalArrangement = Arrangement.spacedBy((-8).dp),
            ) {
              SearchBarIconButton(
                icon = Icons.Default.CenterFocusStrong,
                contentDescription = "Search with camera",
                onClick = onCameraSearch,
                enabled = canSearchMedia && !isRecording && interactive,
              )
              SearchBarIconButton(
                icon = Icons.Default.Add,
                contentDescription = "Attach files to search",
                onClick = onPickFiles,
                enabled =
                  canReadMedia && !isRecording && interactive && searchAttachments.size < MAX_SEARCH_ATTACHMENTS,
              )
              HoldToRecordButton(
                isRecording = isRecording,
                enabled = canReadMedia && interactive,
                onStart = onStartVoiceSearch,
                onStop = onStopVoiceSearch,
                onCancel = onCancelVoiceSearch,
              )
            }
          }
        }
        Spacer(modifier = Modifier.width(4.dp))
      }
    }
}

/** An M3 search-bar action: a 26 dp glyph in a full 48 dp target. */
@Composable
private fun SearchBarIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  enabled: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  // Big, soft ripple: it spills past the 48 dp target instead of being clipped to a tight circle.
  val indication = remember { ripple(bounded = false, radius = 32.dp) }
  val tint =
    if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
  Box(
    modifier =
      modifier
        .size(SEARCH_BAR_ACTION_SIZE)
        .clickable(
          interactionSource = interactionSource,
          indication = indication,
          enabled = enabled,
          role = Role.Button,
          onClick = onClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = tint,
      modifier = Modifier.size(SEARCH_BAR_ICON_SIZE),
    )
  }
}

/** Horizontally scrolling attachment strip; four chips fit, then the fifth peeks in. */
@Composable
private fun SearchAttachmentRow(
  attachments: List<SearchAttachment>,
  onRemove: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val scrollState = rememberScrollState()
  val textMeasurer = rememberTextMeasurer()
  val labelStyle = MaterialTheme.typography.labelSmall
  val density = LocalDensity.current
  val fadeWidthPx = with(density) { ATTACHMENT_FADE_WIDTH.toPx() }

  // Adding a chip must not scroll the strip to its end: that hides most of the first chip and
  // slices its preview. The 30% peek already signals there is more, so the row stays at the start.
  LaunchedEffect(attachments.size) {
    if (attachments.size <= MAX_VISIBLE_ATTACHMENTS && scrollState.value > 0) {
      scrollState.animateScrollTo(0)
    }
  }

  // Soften both cut edges while the strip is scrolled. At either extreme the corresponding fade
  // is off, so the first/last chip keeps its full cap and its 4 dp breathing room.
  val startFade by
    animateFloatAsState(
      targetValue = if (scrollState.canScrollBackward) 1f else 0f,
      animationSpec = tween(durationMillis = 150),
      label = "chipStartFade",
    )
  val endFade by
    animateFloatAsState(
      targetValue = if (scrollState.canScrollForward) 1f else 0f,
      animationSpec = tween(durationMillis = 150),
      label = "chipEndFade",
    )

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val viewportPadding = ATTACHMENT_VIEWPORT_PADDING
    val contentWidth = (maxWidth - viewportPadding * 2).coerceAtLeast(0.dp)
    val overflowing = attachments.size > MAX_VISIBLE_ATTACHMENTS
    val slotWidth =
      if (overflowing) {
        // Four full chips plus a sliver of the next one, so the row reads as scrollable.
        ((contentWidth - ATTACHMENT_CHIP_GAP * (MAX_VISIBLE_ATTACHMENTS - 1)) /
          (MAX_VISIBLE_ATTACHMENTS + ATTACHMENT_CHIP_PEEK))
          .coerceAtLeast(ATTACHMENT_CHIP_MIN_WIDTH)
      } else {
        val count = attachments.size.coerceAtLeast(1)
        ((contentWidth - ATTACHMENT_CHIP_GAP * (count - 1)) / count)
          .coerceAtLeast(ATTACHMENT_CHIP_MIN_WIDTH)
      }
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .clip(
            RoundedCornerShape(
              topStart = CornerSize(ATTACHMENT_TOP_CORNER_RADIUS),
              topEnd = CornerSize(ATTACHMENT_TOP_CORNER_RADIUS),
              bottomStart = CornerSize(ATTACHMENT_BOTTOM_CORNER_RADIUS),
              bottomEnd = CornerSize(ATTACHMENT_BOTTOM_CORNER_RADIUS),
            )
          )
          .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
          .drawWithContent {
            drawContent()
            if ((startFade > 0f || endFade > 0f) && size.width > 0f) {
              val startStop = (fadeWidthPx / size.width).coerceIn(0f, 0.45f)
              val endStop = (1f - fadeWidthPx / size.width).coerceIn(0.55f, 1f)
              drawRect(
                brush =
                  Brush.horizontalGradient(
                    colorStops =
                      arrayOf(
                        0f to Color.Black.copy(alpha = 1f - startFade),
                        startStop to Color.Black,
                        endStop to Color.Black,
                        1f to Color.Black.copy(alpha = 1f - endFade),
                      ),
                    startX = 0f,
                    endX = size.width,
                  ),
                blendMode = BlendMode.DstIn,
              )
            }
          }
    ) {
      Row(
        modifier =
          Modifier.fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(
              start = viewportPadding,
              end = viewportPadding,
              top = viewportPadding,
              bottom = viewportPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(ATTACHMENT_CHIP_GAP),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        attachments.forEach { attachment ->
          val targetWidth =
            if (overflowing) {
              slotWidth
            } else {
              val labelWidth =
                with(density) {
                  textMeasurer
                    .measure(
                      text = attachment.shortLabel,
                      style = labelStyle,
                      maxLines = 1,
                      softWrap = false,
                    )
                    .size.width.toDp()
                }
              (ATTACHMENT_CHIP_BASE_WIDTH + labelWidth)
                .coerceAtMost(ATTACHMENT_CHIP_MAX_WIDTH)
                .coerceAtMost(slotWidth)
                .coerceAtLeast(ATTACHMENT_CHIP_MIN_WIDTH)
            }
          key(attachment.id) {
            SearchAttachmentChip(
              attachment = attachment,
              targetWidth = targetWidth,
              onRemove = { onRemove(attachment.id) },
            )
          }
        }
      }
    }
  }
}

private val ATTACHMENT_CHIP_GAP = 4.dp
// Fixed chip content is 72 dp (6 start + 22 preview + 6 label gap + 2 remove gap + 36 remove
// target); the extra 12 dp guarantees the filename always gets a readable sliver.
private val ATTACHMENT_CHIP_MIN_WIDTH = 84.dp
private val ATTACHMENT_CHIP_MAX_WIDTH = 200.dp
private const val MAX_VISIBLE_ATTACHMENTS = 4

/** Extra chip width shown past the fourth, so a fifth attachment peeks in from the edge. */
private const val ATTACHMENT_CHIP_PEEK = 0.30f

private val ATTACHMENT_VIEWPORT_PADDING = 4.dp

private val ATTACHMENT_ROW_INSET = 10.dp
private val ATTACHMENT_TOP_CORNER_RADIUS =
  SEARCH_BAR_CORNER_RADIUS - ATTACHMENT_ROW_INSET
private val ATTACHMENT_BOTTOM_CORNER_RADIUS = 0.dp

/** Width of the fade that softens a chip cut by the scrolling viewport. */
private val ATTACHMENT_FADE_WIDTH = 16.dp

/** Leading inset, preview, label gap, remove gap, and the 36 dp remove target. */
private val ATTACHMENT_CHIP_BASE_WIDTH = 72.dp

private val ATTACHMENT_CHIP_HEIGHT = 36.dp
private val ATTACHMENT_PREVIEW_SIZE = 22.dp

/** File chip that animates between its natural width and the slot width when space runs out. */
@Composable
private fun SearchAttachmentChip(
  attachment: SearchAttachment,
  targetWidth: Dp,
  onRemove: () -> Unit,
) {
  val width by
    animateDpAsState(
      targetValue = targetWidth,
      animationSpec = tween(durationMillis = 220),
      label = "searchAttachmentWidth",
    )
  val removeInteraction = remember { MutableInteractionSource() }
  val removeIndication = remember { ripple(bounded = false, radius = 12.dp) }
  Surface(
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.secondaryContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    modifier = Modifier.width(width).height(ATTACHMENT_CHIP_HEIGHT),
  ) {
    Row(
      modifier = Modifier.fillMaxHeight().padding(start = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AttachmentPreview(attachment)
      Spacer(modifier = Modifier.width(6.dp))
      // The filename is always composed, however narrow the slot gets; it ellipsizes instead of
      // disappearing so every chip still says which file it holds.
      Text(
        text = attachment.shortLabel,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Spacer(modifier = Modifier.width(2.dp))
      Box(
        modifier =
          // 36 x 36: the whole end cap of the chip is tappable. It is flush with the chip's
          // end, so the 20 dp glyph's centre does not move.
          Modifier.size(ATTACHMENT_CHIP_HEIGHT)
            .clip(CircleShape)
            .clickable(
              interactionSource = removeInteraction,
              indication = removeIndication,
              onClick = onRemove,
            ),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = "Remove ${attachment.displayName} from search",
          tint = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.size(20.dp),
        )
      }
    }
  }
}

/** Media thumbnail for a chip; files without a visual fall back to their kind icon. */
@Composable
private fun AttachmentPreview(attachment: SearchAttachment) {
  val context = LocalContext.current
  val preview by
    produceState<Bitmap?>(
      null,
      attachment.id,
      attachment.sourceUri,
      attachment.kind,
    ) {
      value = SearchAttachmentPreviews.load(context, attachment)
    }
  val bitmap = preview
  Box(
    modifier =
      Modifier.size(ATTACHMENT_PREVIEW_SIZE)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.12f)),
    contentAlignment = Alignment.Center,
  ) {
    if (bitmap != null) {
      Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
      if (attachment.kind == SearchAttachmentKind.Video) {
        Box(
          modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(13.dp),
          )
        }
      }
    } else {
      Icon(
        imageVector =
          when (attachment.kind) {
            SearchAttachmentKind.Image -> Icons.Default.Photo
            SearchAttachmentKind.Video -> Icons.Default.PlayCircle
            SearchAttachmentKind.Audio -> Icons.Rounded.MusicNote
            SearchAttachmentKind.Text -> Icons.Default.Description
          },
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(14.dp),
      )
    }
  }
}

/**
 * Hold-to-record mic button with an M3 Expressive recording state.
 *
 * Idle: a plain 24 dp glyph, identical in weight and spacing to the camera and attach actions.
 * Recording: no red container; an animated wavy blob in primary-container tones swells behind the
 * glyph (see [VoiceWave]).
 * When held, a generous circular threshold (72 dp radius from center) ensures thumb movement does
 * not accidentally cancel the recording unless the user deliberately drags away.
 */
@Composable
private fun HoldToRecordButton(
  isRecording: Boolean,
  enabled: Boolean,
  onStart: () -> Boolean,
  onStop: () -> Unit,
  onCancel: () -> Unit,
) {
  val latestEnabled by rememberUpdatedState(enabled)
  val latestOnStart by rememberUpdatedState(onStart)
  val latestOnStop by rememberUpdatedState(onStop)
  val latestOnCancel by rememberUpdatedState(onCancel)
  val haptics = LocalHapticFeedback.current

  val contentColor by
    animateColorAsState(
      targetValue =
        when {
          !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
          isRecording -> MaterialTheme.colorScheme.onPrimaryContainer
          else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
      label = "voiceButtonContent",
    )

  val density = LocalDensity.current
  // Once the user starts holding, allow a generous circular threshold around the button (72 dp radius)
  // so thumb movement does not immediately cancel, but sliding away cancels.
  val holdThresholdPx = with(density) { 72.dp.toPx() }

  // The glyph eases down a touch while the wave takes over, so the whole hold state feels like
  // one motion instead of two unrelated layers.
  val glyphScale by
    animateFloatAsState(
      targetValue = if (isRecording) 0.9f else 1f,
      animationSpec = tween(durationMillis = 220),
      label = "voiceGlyphScale",
    )

  Box(
    modifier =
      Modifier.size(SEARCH_BAR_ACTION_SIZE)
        .semantics(mergeDescendants = true) {
          role = Role.Button
          if (enabled) {
            onClick(label = if (isRecording) "Stop recording" else "Start recording") {
              if (isRecording) latestOnStop() else latestOnStart()
              true
            }
          }
        }
        .pointerInput(Unit) {
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!latestEnabled) return@awaitEachGesture
            val center = Offset(size.width / 2f, size.height / 2f)
            if (!latestOnStart()) return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            down.consume()
            var cancelled = false
            var ended = false
            try {
              while (true) {
                val event = awaitPointerEvent()
                val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!pointer.pressed) {
                  pointer.consume()
                  ended = true
                  if (cancelled) latestOnCancel() else latestOnStop()
                  break
                }
                val distance = (pointer.position - center).getDistance()
                if (distance > holdThresholdPx) {
                  if (!cancelled) {
                    cancelled = true
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                  }
                } else {
                  cancelled = false
                }
                pointer.consume()
              }
            } finally {
              if (!ended) latestOnCancel()
            }
          }
        },
    contentAlignment = Alignment.Center,
  ) {
    AnimatedVisibility(
      visible = isRecording,
      enter =
        scaleIn(
          initialScale = 0.35f,
          animationSpec =
            spring(
              dampingRatio = Spring.DampingRatioMediumBouncy,
              stiffness = Spring.StiffnessMediumLow,
            ),
        ) + fadeIn(animationSpec = tween(durationMillis = 120)),
      exit = scaleOut(targetScale = 0.5f, animationSpec = tween(durationMillis = 140)) + fadeOut(),
    ) {
      // requiredSize keeps the 52 dp blob intact even though the action target is 48 dp.
      VoiceWave(modifier = Modifier.requiredSize(48.dp))
    }
    Icon(
      imageVector = Icons.Default.Mic,
      contentDescription =
        if (isRecording) "Recording audio; release to search" else "Hold to search by audio",
      tint = contentColor,
      modifier =
        Modifier.size(SEARCH_BAR_ICON_SIZE).graphicsLayer {
          scaleX = glyphScale
          scaleY = glyphScale
        },
    )
  }
}

/**
 * M3 Expressive "wavy" recording indicator: a six-lobed blob whose outline drifts around the
 * glyph while it gently breathes. Few lobes, shallow amplitude, and a slow phase keep the shape
 * smooth instead of reading as a spiky star. It draws 2 dp past its 48 dp slot, so it reads as
 * larger than the button without moving any of the three trailing icons off their 48 dp centres.
 */
@Composable
private fun VoiceWave(modifier: Modifier = Modifier) {
  val transition = rememberInfiniteTransition(label = "voiceWave")
  val phase by
    transition.animateFloat(
      initialValue = 0f,
      targetValue = (2f * PI).toFloat(),
      animationSpec = infiniteRepeatable(tween(durationMillis = 2_600, easing = LinearEasing)),
      label = "voiceWavePhase",
    )
  val pulse by
    transition.animateFloat(
      initialValue = 1f,
      targetValue = 1.03f,
      animationSpec =
        infiniteRepeatable(
          tween(durationMillis = 900, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "voiceWavePulse",
    )
  val color = MaterialTheme.colorScheme.primaryContainer
  Canvas(modifier = modifier.graphicsLayer { scaleX = pulse; scaleY = pulse }) {
    val center = Offset(size.width / 2f, size.height / 2f)
    val amplitude = 1.6.dp.toPx()
    val baseRadius = size.minDimension / 2f + 2.dp.toPx() - amplitude
    val path = Path()
    val steps = 180
    for (i in 0..steps) {
      val angle = (i.toFloat() / steps) * 2f * PI.toFloat()
      val radius = baseRadius + amplitude * sin(6f * angle + phase)
      val x = center.x + radius * cos(angle)
      val y = center.y + radius * sin(angle)
      if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
  }
}
