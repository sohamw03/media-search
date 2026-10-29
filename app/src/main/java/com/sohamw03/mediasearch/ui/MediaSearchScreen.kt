package com.sohamw03.mediasearch.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkManager
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.indexing.MediaIndexingCoordinator
import com.sohamw03.mediasearch.indexing.MediaIndexingWorker
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.search.MAX_SEARCH_ATTACHMENTS
import com.sohamw03.mediasearch.search.SearchAttachment
import com.sohamw03.mediasearch.search.SearchAttachmentKind
import com.sohamw03.mediasearch.search.SearchAttachmentPreviews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How long the completed home-header status stays before fading away (it reappears when needed). */
private const val HEADER_STATUS_LINGER_MS = 5_000L

/** Roughly one character of the header status text, kept clear of the app bar's right edge. */
private val HEADER_STATUS_END_GAP = 6.dp

/** File-type filters shown as chips above the grids; the selection is persisted across launches. */
enum class MediaTypeFilter(val label: String, val icon: ImageVector) {
  All("All", Icons.Default.Apps),
  Photos("Photos", Icons.Default.Photo),
  Videos("Videos", Icons.Default.PlayCircle),
  Audio("Audio", Icons.Rounded.MusicNote),
  Documents("Documents", Icons.Default.Description);

  val emptyMessage: String
    get() =
      when (this) {
        All -> "Nothing here yet."
        Photos -> "No photos found."
        Videos -> "No videos found."
        Audio -> "No audio files found."
        Documents -> "No documents found."
      }

  fun matches(asset: PhotoAsset): Boolean =
    when (this) {
      All -> true
      Photos -> !asset.isVideo && !asset.isAudio
      Videos -> asset.isVideo
      Audio -> asset.isAudio
      Documents -> false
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

/** True when any selected filter matches; an empty selection means "All". */
private fun Set<MediaTypeFilter>.matches(asset: PhotoAsset): Boolean =
  isEmpty() || any { it.matches(asset) }

private fun Set<MediaTypeFilter>.matches(item: LibraryGridItem): Boolean =
  isEmpty() || any { it.matches(item) }

/** Empty-state copy for the current selection. */
private fun Set<MediaTypeFilter>.emptyMessage(): String =
  when {
    isEmpty() -> "Nothing here yet."
    size == 1 -> first().emptyMessage
    else -> "No matching items in the selected types."
  }

/** Multi-choice row of file-type chips; scrolls when it outgrows the screen. */
@Composable
private fun MediaTypeFilterRow(
  selected: Set<MediaTypeFilter>,
  onToggle: (MediaTypeFilter) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    MediaTypeFilter.entries.forEach { option ->
      // "All" is the absence of a concrete filter; selecting every type collapses back to it.
      val isSelected = if (option == MediaTypeFilter.All) selected.isEmpty() else option in selected
      FilterChip(
        selected = isSelected,
        onClick = { onToggle(option) },
        label = { Text(option.label) },
        leadingIcon = {
          Icon(
            imageVector = option.icon,
            contentDescription = null,
            modifier = Modifier.size(FilterChipDefaults.IconSize),
          )
        },
      )
    }
  }
}

private fun hasFullMediaAccess(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ==
      PackageManager.PERMISSION_GRANTED
  } else {
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
      PackageManager.PERMISSION_GRANTED
  }

private fun hasPartialMediaAccess(context: Context): Boolean =
  Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
    ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    ) == PackageManager.PERMISSION_GRANTED

private fun hasAudioMediaAccess(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) ==
      PackageManager.PERMISSION_GRANTED
  } else {
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) ==
      PackageManager.PERMISSION_GRANTED
  }

private fun mediaPermissionRequest(): Array<String> =
  when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
      arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_AUDIO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        Manifest.permission.POST_NOTIFICATIONS,
      )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
      arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_AUDIO,
        Manifest.permission.POST_NOTIFICATIONS,
      )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSearchMainScreen(viewModel: MediaSearchViewModel) {
  val context = LocalContext.current

  var hasRecordAudioPermission by
    remember {
      mutableStateOf(
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED
      )
    }
  val recordAudioPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasRecordAudioPermission = granted
    }

  // -------------------------------------------------------------------------------------------
  // Media access
  // -------------------------------------------------------------------------------------------
  var hasFullAccess by remember { mutableStateOf(hasFullMediaAccess(context)) }
  var hasPartialAccess by remember { mutableStateOf(hasPartialMediaAccess(context)) }
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
      hasFullAccess = hasFullMediaAccess(context)
      hasPartialAccess = hasPartialMediaAccess(context)
      if (hasFullAccess || hasPartialAccess) {
        viewModel.ensureRetrievalService()
        viewModel.refreshAssets()
      }
    }
  val requestAccess: () -> Unit = { permissionLauncher.launch(mediaPermissionRequest()) }
  val canReadMedia = hasFullAccess || hasPartialAccess

  // Installs that granted photos and videos before audio indexing existed never get the audio
  // permission prompt, so ask for it once per launch while it is still missing.
  LaunchedEffect(Unit) {
    if (canReadMedia && !hasAudioMediaAccess(context)) {
      permissionLauncher.launch(arrayOf(Manifest.permission.READ_MEDIA_AUDIO))
    }
  }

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
  val recordingElapsedMs by viewModel.recordingElapsedMs.collectAsState()
  val selectedIds by viewModel.selectedIds.collectAsState()
  val isSelectionMode by viewModel.isSelectionModeActive.collectAsState()
  val isCameraActive by viewModel.isLiveCameraSearchActive.collectAsState()
  val unavailableIds by viewModel.unavailableIds.collectAsState()
  val unavailableReasons by viewModel.unavailableReasons.collectAsState()
  val hiddenIds by viewModel.hiddenIds.collectAsState()
  val searchRevision by viewModel.searchRevision.collectAsState()
  val indexStoreFallback by viewModel.indexStoreFallback.collectAsState()
  val isIndexReady by viewModel.isIndexReady.collectAsState()

  val workManager = remember { WorkManager.getInstance(context) }
  // Hoisted: building this flow inside composition re-registered the WorkManager observer and
  // re-queried its database on every recomposition (including every keystroke).
  val workInfosFlow =
    remember(workManager) {
      workManager.getWorkInfosForUniqueWorkFlow(MediaIndexingWorker.UNIQUE_WORK_NAME)
    }
  val workInfos by workInfosFlow.collectAsState(initial = emptyList())
  val isIndexingRunning = workInfos.any { !it.state.isFinished }

  var viewerAssetId by remember { mutableStateOf<String?>(null) }

  // Latched separately from viewerAssetId so the viewer keeps rendering its photo while it
  // animates out, and predictive-back peeks stay stable.
  var viewerContentId by remember { mutableStateOf<String?>(null) }

  var showIndexes by remember { mutableStateOf(false) }
  var showMediaSources by remember { mutableStateOf(false) }
  var showAiModel by remember { mutableStateOf(false) }
  var showUnavailableDetails by remember { mutableStateOf(false) }

  // The navigation drawer hosts the maintenance actions and the indexing toggle.
  val drawerState = rememberDrawerState(DrawerValue.Closed)
  val drawerScope = rememberCoroutineScope()

  // Only one page overlay is ever open, so the drawer can switch between pages freely.
  fun closeAllPages() {
    showIndexes = false
    showMediaSources = false
    showAiModel = false
  }

  // "Media Search" in the drawer header: back to the plain home grid.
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

  // Back steps back through the gallery before it closes the app: first leave selection mode,
  // then clear the active search. Fullscreen overlays are composed later, so they take back
  // first (each with a predictive-back peek).
  BackHandler(
    enabled =
      isSelectionMode ||
        searchText.isNotEmpty() ||
        searchAttachments.isNotEmpty() ||
        isRecording
  ) {
    if (isSelectionMode) {
      viewModel.exitSelectionMode()
    } else if (isRecording) {
      viewModel.cancelVoiceSearch()
    } else {
      viewModel.clearSearch()
    }
  }

  // -------------------------------------------------------------------------------------------
  // Bootstrap: load assets, create the retrieval service, keep the index in sync
  // -------------------------------------------------------------------------------------------
  LaunchedEffect(Unit) {
    viewModel.ensureRetrievalService()
    viewModel.refreshDocumentLibrary()
    viewModel.refreshUnavailableIds()
    viewModel.refreshHiddenIds()
  }
  LaunchedEffect(canReadMedia) {
    if (canReadMedia) {
      viewModel.refreshAssetsIfStale()
    }
  }

  // Kick off (or resume) background indexing once the media library, document sources, and the
  // existing index are known. Stays quiet when everything readable is already indexed, so list
  // changes like removals don't flash the indexing card, and a file that cannot be read no longer
  // starts a run on every launch.
  LaunchedEffect(canReadMedia, isIndexReady, isDocumentLibraryLoaded, allAssets.size, allDocuments.size) {
    viewModel.startIndexingIfNeeded()
  }

  // Pick up rows written by the indexing worker. Folding the worker's recent IDs into the index
  // set is cheap; full re-reads of the index are throttled and forced when a run finishes.
  LaunchedEffect(workInfos) {
    val recentIds =
      workInfos.flatMap { info ->
        info.progress
          .getNullableStringArray(MediaIndexingWorker.PROGRESS_KEY_RECENT_IDS)
          ?.filterNotNull()
          .orEmpty()
      }
    viewModel.addRecentlyIndexedIds(recentIds)
    viewModel.syncIndexThrottled(force = false)
  }

  // A finished WorkInfo stays in the unique-work chain, so `any { isFinished }` was permanently
  // true and forced a full index + document reload on every per-item progress emission. React
  // only to the running -> finished transition.
  var wasIndexingRunning by remember { mutableStateOf(false) }
  LaunchedEffect(isIndexingRunning) {
    if (wasIndexingRunning && !isIndexingRunning) {
      viewModel.onIndexingRunFinished()
    }
    wasIndexingRunning = isIndexingRunning
  }

  // Let the worker know when the screen is visible so it can throttle politely, and honor the
  // "index in background" toggle: when it's off, leaving the app pauses the run and coming back
  // resumes it.
  val lifecycleOwner = LocalLifecycleOwner.current
  val backgroundIndexingEnabled by viewModel.backgroundIndexingEnabled.collectAsState()
  val latestBackgroundIndexingEnabled by rememberUpdatedState(backgroundIndexingEnabled)
  val latestIsIndexingRunning by rememberUpdatedState(isIndexingRunning)
  val latestCanReadMedia by rememberUpdatedState(canReadMedia)
  var backgroundPausedIndexing by remember { mutableStateOf(false) }
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_START -> {
            // Photos taken or deleted while the app was away must appear (and get indexed) without
            // requiring a process restart.
            if (latestCanReadMedia) {
              viewModel.refreshAssetsIfStale()
            }
          }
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
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      MediaIndexingCoordinator.isScreenVisible = false
    }
  }

  // Pause embedding inference while the grid is scrolling, and put the keyboard away while the
  // user browses photos.
  val focusManager = LocalFocusManager.current
  val gridState = rememberLazyGridState()
  LaunchedEffect(gridState) {
    snapshotFlow { gridState.isScrollInProgress }.collect {
      MediaIndexingCoordinator.isScrollInProgress = it
      if (it) focusManager.clearFocus()
    }
  }

  // Jump back to the top whenever the result set changes (new search, cleared search).
  LaunchedEffect(searchRevision) {
    runCatching { gridState.scrollToItem(0) }
  }

  val totalCount = allAssets.size + allDocuments.size
  val indexedCount =
    remember(allAssets, allDocuments, indexedIds) {
      allAssets.count { it.id in indexedIds } + allDocuments.count { it.id in indexedIds }
    }
  val unindexedCount = (totalCount - indexedCount).coerceAtLeast(0)
  val unavailableCount =
    remember(allAssets, allDocuments, indexedIds, unavailableIds) {
      allAssets.count { it.id !in indexedIds && it.id in unavailableIds } +
        allDocuments.count { it.id !in indexedIds && it.id in unavailableIds }
    }
  val pendingCount = (unindexedCount - unavailableCount).coerceAtLeast(0)
  val indexedPercent =
    if (totalCount > 0) (indexedCount * 100 / totalCount).coerceIn(0, 100) else 0
  val indexingSummary =
    if (totalCount == 0) "On-device photo and document search"
    else "$indexedPercent% indexed ($indexedCount of $totalCount)"
  // The home header carries its status on the right: the indexing summary over the accelerator.
  // Once everything is indexed that status has done its job, so it lingers for a few seconds and
  // then fades out; adding media brings it straight back.
  val completeIndex = totalCount > 0 && indexedCount >= totalCount && !isIndexingRunning
  val headerStatusSummary = if (totalCount > 0) indexingSummary else "Nothing indexed yet"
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
  // The drawer card is the home for indexing progress. It also stays for unreadable files, which
  // are otherwise invisible now that automatic runs skip them.
  val showIndexingCard =
    totalCount > 0 && (isIndexingRunning || pendingCount > 0 || unavailableCount > 0)

  val currentResults = (searchState as? SearchUiState.Results)?.matches

  // File-type filters (persisted) shared by the grids below and the viewer carousel they open
  // into.
  val selectedFilters by viewModel.mediaTypeFilters.collectAsState()
  val filterEmptyMessage = remember(selectedFilters) { selectedFilters.emptyMessage() }
  val libraryItems =
    remember(allAssets, allDocuments) {
      (allAssets.map { MediaGridItem(it) } + allDocuments.map { DocumentGridItem(it) })
        .sortedByDescending { it.dateMillis }
    }
  val visibleResults =
    remember(currentResults, selectedFilters) {
      currentResults?.filter { selectedFilters.matches(it) }
    }
  val visibleItems =
    remember(libraryItems, selectedFilters) {
      libraryItems.filter { selectedFilters.matches(it) }
    }
  // Slide-select needs the full ordered id list, not just the visible tiles: auto-scrolling moves
  // tiles off-screen and the run must keep covering them.
  val visibleResultKeys = remember(visibleResults) { visibleResults.orEmpty().map { it.id } }
  val visibleItemKeys = remember(visibleItems) { visibleItems.map { it.id } }
  val viewerAssets =
    remember(currentResults, visibleResults, visibleItems) {
      val source = if (currentResults != null) visibleResults.orEmpty() else visibleItems
      source.mapNotNull { (it as? MediaGridItem)?.asset }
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

  ModalNavigationDrawer(
    drawerState = drawerState,
    // Never steal the edge swipe while the viewer is open or tiles are being slide-selected.
    gesturesEnabled = viewerAssetId == null && !isSelectionMode,
    drawerContent = {
      ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
          Spacer(modifier = Modifier.height(8.dp))
          Column(
            modifier =
              Modifier.fillMaxWidth()
                .padding(NavigationDrawerItemDefaults.ItemPadding)
                .clip(MaterialTheme.shapes.extraLarge)
                .clickable {
                  drawerScope.launch { drawerState.close() }
                  goHome()
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
          ) {
            Text(
              text = "Media Search",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = indexingSummary,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          if (showIndexingCard) {
            Spacer(modifier = Modifier.height(4.dp))
            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
              IndexingProgressCard(
                indexedCount = indexedCount,
                totalCount = totalCount,
                unavailableCount = unavailableCount,
                isRunning = isIndexingRunning,
                hasPending = pendingCount > 0,
                onPause = viewModel::pauseIndexing,
                onResume = viewModel::resumeIndexing,
                onRetryUnavailable = viewModel::retryUnavailableAssets,
                onShowUnavailable = { showUnavailableDetails = true },
              )
            }
            Spacer(modifier = Modifier.height(12.dp))
          } else {
            Spacer(modifier = Modifier.height(16.dp))
          }
          HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
          Spacer(modifier = Modifier.height(8.dp))

          DrawerItem(Icons.Default.History, "Indexes") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            showIndexes = true
          }
          DrawerItem(Icons.Default.FolderOpen, "Media sources") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            showMediaSources = true
          }
          DrawerItem(Icons.Outlined.Memory, "AI Model") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            showAiModel = true
          }

          Spacer(modifier = Modifier.height(8.dp))
          HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
          Spacer(modifier = Modifier.height(8.dp))

          DrawerSwitchItem(
            icon = Icons.Default.Sync,
            label = "Index in background",
            supporting =
              if (backgroundIndexingEnabled) "Keeps indexing while you're away"
              else "Pauses when you leave the app",
            checked = backgroundIndexingEnabled,
            onCheckedChange = viewModel::setBackgroundIndexingEnabled,
          )

          if (hiddenIds.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            Spacer(modifier = Modifier.height(8.dp))

            DrawerItem(Icons.Default.Restore, "Index hidden files again") {
              drawerScope.launch { drawerState.close() }
              closeAllPages()
              viewModel.indexRemovedMediaAgain()
            }
          }

          Spacer(modifier = Modifier.height(16.dp))
        }
      }
    },
  ) {
    Box(modifier = Modifier.fillMaxSize()) {
      Scaffold(
      // Keep the floating search bar above the keyboard: the bottom content inset is whichever
      // is taller, the navigation bar or the IME.
      contentWindowInsets = WindowInsets.systemBars.union(WindowInsets.ime),
      topBar = {
        TopAppBar(
          navigationIcon = {
            IconButton(onClick = { drawerScope.launch { drawerState.open() } }) {
              Icon(Icons.Default.Menu, contentDescription = "Open navigation menu")
            }
          },
          title = {
            Row(modifier = Modifier.fillMaxWidth()) {
              Text(
                "Media Search",
                fontWeight = FontWeight.Bold,
                modifier = Modifier.alignByBaseline(),
              )
              Spacer(modifier = Modifier.weight(1f))
              Text(
                text = headerStatusSummary,
                modifier =
                  Modifier.alignByBaseline()
                    .padding(start = 12.dp, end = HEADER_STATUS_END_GAP)
                    .graphicsLayer { alpha = headerStatusAlpha },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
              )
            }
          },
        )
      },
    ) { padding ->
      Box(modifier = Modifier.padding(padding).fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
          if (hasPartialAccess && !hasFullAccess) {
            LimitedAccessBanner(onManage = requestAccess)
          }

          if (indexStoreFallback) {
            IndexStoreFallbackBanner()
          }

          if (canReadMedia || allDocuments.isNotEmpty()) {
            MediaTypeFilterRow(
              selected = selectedFilters,
              onToggle = viewModel::toggleMediaTypeFilter,
              modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp),
            )
          }

        when {
          !canReadMedia && allDocuments.isEmpty() -> PermissionRequestContent(onGrant = requestAccess)

          searchState is SearchUiState.Loading -> {
            Box(
              modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
              contentAlignment = Alignment.Center,
            ) {
              CircularProgressIndicator()
            }
          }

          currentResults != null -> {
            val shownResults = visibleResults.orEmpty()
            val seedAttachment = searchAttachments.firstOrNull { it.seedAssetId != null }
            Row(
              modifier =
                Modifier.fillMaxWidth()
                  .padding(horizontal = 16.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text =
                  when {
                    seedAttachment != null && searchText.isBlank() -> "Similar to"
                    seedAttachment != null -> "Similar to · \"${searchText.trim()}\""
                    searchText.isBlank() ->
                      if (shownResults.size == 1) "1 result" else "${shownResults.size} results"
                    else ->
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
              TextButton(onClick = viewModel::clearSearch) { Text("Clear") }
            }

            if (shownResults.isEmpty() && !isSearching) {
              Box(
                modifier = Modifier.fillMaxSize().padding(bottom = 80.dp),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "No matches. Try different words.",
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                )
              }
            } else {
              LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 108.dp),
                contentPadding = PaddingValues(start = 6.dp, top = 6.dp, end = 6.dp, bottom = 100.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier =
                  Modifier.fillMaxSize()
                    .gridSlideSelect(
                      gridState = gridState,
                      selectionMode = isSelectionMode,
                      selectedIds = selectedIds,
                      itemKeys = visibleResultKeys,
                      onSetSelected = viewModel::setItemsSelected,
                    ),
              ) {
                items(shownResults, key = { it.id }) { item ->
                  when (item) {
                    is MediaGridItem -> {
                      val asset = item.asset
                      MediaGridTile(
                        asset = asset,
                        photoLibraryService = viewModel.photoLibraryService,
                        isSelected = asset.id in selectedIds,
                        similarity = item.similarity,
                        onClick = {
                          if (isSelectionMode) {
                            viewModel.toggleItemSelection(asset.id)
                          } else {
                            focusManager.clearFocus()
                            viewerContentId = asset.id
                            viewerAssetId = asset.id
                          }
                        },
                        onLongClick = {
                          focusManager.clearFocus()
                          viewModel.enterSelectionMode(asset.id)
                        },
                      )
                    }
                    is DocumentGridItem -> {
                      val document = item.document
                      DocumentGridTile(
                        document = document,
                        similarity = item.similarity,
                        isSelected = document.id in selectedIds,
                        onClick = {
                          if (isSelectionMode) {
                            viewModel.toggleItemSelection(document.id)
                          } else {
                            focusManager.clearFocus()
                            viewModel.openDocument(document)
                          }
                        },
                        onLongClick = {
                          focusManager.clearFocus()
                          viewModel.enterSelectionMode(document.id)
                        },
                      )
                    }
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
            LazyVerticalGrid(
              state = gridState,
              columns = GridCells.Adaptive(minSize = 108.dp),
              contentPadding = PaddingValues(start = 6.dp, top = 6.dp, end = 6.dp, bottom = 100.dp),
              horizontalArrangement = Arrangement.spacedBy(4.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
              modifier =
                Modifier.fillMaxSize()
                  .gridSlideSelect(
                    gridState = gridState,
                    selectionMode = isSelectionMode,
                    selectedIds = selectedIds,
                    itemKeys = visibleItemKeys,
                    onSetSelected = viewModel::setItemsSelected,
                  ),
            ) {
              items(visibleItems, key = { it.id }) { item ->
                when (item) {
                  is MediaGridItem -> {
                    val asset = item.asset
                    MediaGridTile(
                      asset = asset,
                      photoLibraryService = viewModel.photoLibraryService,
                      isSelected = asset.id in selectedIds,
                      isDimmed =
                        pendingCount > 0 && asset.id !in indexedIds && asset.id !in unavailableIds,
                      onClick = {
                        if (isSelectionMode) {
                          viewModel.toggleItemSelection(asset.id)
                        } else {
                          focusManager.clearFocus()
                          viewerContentId = asset.id
                          viewerAssetId = asset.id
                        }
                      },
                      onLongClick = {
                        focusManager.clearFocus()
                        viewModel.enterSelectionMode(asset.id)
                      },
                    )
                  }
                  is DocumentGridItem -> {
                    val document = item.document
                    DocumentGridTile(
                      document = document,
                      isSelected = document.id in selectedIds,
                      isDimmed =
                        pendingCount > 0 &&
                          document.id !in indexedIds &&
                          document.id !in unavailableIds,
                      onClick = {
                        if (isSelectionMode) {
                          viewModel.toggleItemSelection(document.id)
                        } else {
                          focusManager.clearFocus()
                          viewModel.openDocument(document)
                        }
                      },
                      onLongClick = {
                        focusManager.clearFocus()
                        viewModel.enterSelectionMode(document.id)
                      },
                    )
                  }
                }
              }
            }
          }
        }
      }

      // Bottom-hovered control: the search pill floats over the grid (Edge Gallery style). It
      // slides away while selecting and rides above the keyboard. The 32 dp breathing gap above
      // the navigation bar would float it too far above the keyboard, so it shrinks to 8 dp
      // while the IME is up.
      val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
      val searchBarBottomGap by
        animateDpAsState(
          targetValue = if (keyboardVisible) 8.dp else 32.dp,
          label = "searchBarBottomGap",
        )
      AnimatedVisibility(
        visible = !isSelectionMode,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
      ) {
        Column(
          modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = searchBarBottomGap),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FloatingSearchBar(
            searchText = searchText,
            searchAttachments = searchAttachments,
            isRecording = isRecording,
            recordingElapsedMs = recordingElapsedMs,
            canReadMedia = canReadMedia || allDocuments.isNotEmpty(),
            canSearchMedia = canReadMedia,
            onSearchTextChanged = { viewModel.onSearchTextChanged(it) },
            onRemoveSearchAttachment = viewModel::removeSearchAttachment,
            onClearSearch = viewModel::clearSearch,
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
                recordAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                false
              } else {
                viewModel.startVoiceSearch()
              }
            },
            onStopVoiceSearch = viewModel::stopVoiceSearchAndSearch,
            onCancelVoiceSearch = viewModel::cancelVoiceSearch,
            onSearchNow = { viewModel.onSearchTextChanged(searchText, immediate = true) },
          )
        }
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
            if (selectedIds.size == 1) {
              val selectedAsset = allAssets.find { it.id == selectedIds.first() }
              if (selectedAsset != null) {
                { viewModel.searchSimilarImages(selectedAsset) }
              } else null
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

  // -----------------------------------------------------------------------------------------
  // Overlays
  // -----------------------------------------------------------------------------------------

  val openViewerId = viewerAssetId
  PredictiveBackOverlay(
    visible = openViewerId != null && viewerAssets.any { it.id == openViewerId },
    motion = OverlayMotion.FadeThrough,
    onDismiss = { viewerAssetId = null },
  ) {
    val contentId = viewerContentId
    if (contentId != null && viewerAssets.any { it.id == contentId }) {
      MediaViewerScreen(
        assets = viewerAssets,
        startAssetId = contentId,
        photoLibraryService = viewModel.photoLibraryService,
        onDismiss = { viewerAssetId = null },
        onFindSimilar = { asset ->
          viewerAssetId = null
          viewModel.searchSimilarImages(asset)
        },
        loadEmbedding = viewModel::fetchRecordEmbedding,
      )
    }
  }

  // If the open viewer's photo disappears from the list, let go of it (the overlay animated out).
  if (openViewerId != null && viewerAssets.none { it.id == openViewerId }) {
    LaunchedEffect(openViewerId) { viewerAssetId = null }
  }

  PredictiveBackOverlay(
    visible = isCameraActive,
    motion = OverlayMotion.FromBottom,
    onDismiss = viewModel::closeLiveCameraSearch,
  ) {
    CameraSearchScreen(viewModel)
  }

  PredictiveBackOverlay(
    visible = showIndexes,
    motion = OverlayMotion.FadeThrough,
    onDismiss = { showIndexes = false },
  ) {
    IndexesScreen(
      viewModel = viewModel,
      onDismiss = { showIndexes = false },
      onOpenDrawer = { drawerScope.launch { drawerState.open() } },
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
      onOpenDrawer = { drawerScope.launch { drawerState.open() } },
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
      onOpenDrawer = { drawerScope.launch { drawerState.open() } },
    )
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
                "${status.recordCount} searchable records are ready and this index is now " +
                  "active. Indexing continues in the background for anything it doesn't cover."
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

    if (showUnavailableDetails) {
      // Only items that are still unindexed are listed, so the list shrinks again after a
      // successful retry or after hiding one of them.
      val failures =
        remember(allAssets, allDocuments, indexedIds, unavailableIds, unavailableReasons) {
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
              .filter { it.id !in indexedIds && it.id in unavailableIds }
              .forEach { document ->
                add(
                  UnavailableItem(
                    id = document.id,
                    name = document.displayName.ifBlank { "Item ${document.id}" },
                    reason = unavailableReasons[document.id],
                    location = document.uri.toString(),
                    document = document,
                  )
                )
              }
          }
        }
      AlertDialog(
        onDismissRequest = { showUnavailableDetails = false },
        title = { Text("Couldn't be read") },
        text = {
          Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            Text(
              "These items are left out of search. Automatic indexing skips them, so they won't " +
                "start a run every time the app opens. Retry to try them again, or hide them to " +
                "drop them from this list.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (failures.isEmpty()) {
              Spacer(modifier = Modifier.height(12.dp))
              Text("Everything readable is indexed.", style = MaterialTheme.typography.bodyMedium)
            }
            for (item in failures) {
              Spacer(modifier = Modifier.height(4.dp))
              Row(
                modifier =
                  Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .clickable {
                      val asset = item.asset
                      val document = item.document
                      try {
                        when {
                          asset != null -> ShareUtils.openWith(context, asset)
                          document != null -> viewModel.openDocument(document)
                        }
                      } catch (e: Exception) {
                        Toast.makeText(context, "Could not open file", Toast.LENGTH_SHORT).show()
                      }
                    }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f)) {
                  Text(
                    item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                  )
                  Text(
                    item.reason ?: "Couldn't be read",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                  if (item.location.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    // The file's actual location, so tapping it open (or failing to) still tells
                    // the user where the unreadable item lives.
                    Text(
                      item.location,
                      style = MaterialTheme.typography.labelSmall,
                      color = MaterialTheme.colorScheme.onSurfaceVariant,
                      maxLines = 2,
                      overflow = TextOverflow.Ellipsis,
                    )
                  }
                }
                Icon(
                  imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                TextButton(onClick = { viewModel.hideIds(setOf(item.id)) }) { Text("Hide") }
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
private fun DrawerItem(
  icon: ImageVector,
  label: String,
  isDestructive: Boolean = false,
  onClick: () -> Unit,
) {
  NavigationDrawerItem(
    label = { Text(label) },
    icon = { Icon(icon, contentDescription = null) },
    selected = false,
    onClick = onClick,
    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    colors =
      if (isDestructive) {
        NavigationDrawerItemDefaults.colors(
          unselectedTextColor = MaterialTheme.colorScheme.error,
          unselectedIconColor = MaterialTheme.colorScheme.error,
        )
      } else {
        NavigationDrawerItemDefaults.colors()
      },
  )
}

/** A drawer row whose trailing switch (and the row itself) flips a boolean setting. */
@Composable
private fun DrawerSwitchItem(
  icon: ImageVector,
  label: String,
  supporting: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier =
      Modifier.fillMaxWidth()
        .padding(NavigationDrawerItemDefaults.ItemPadding)
        .clip(MaterialTheme.shapes.extraLarge)
        .clickable { onCheckedChange(!checked) }
        .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.width(12.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(text = label, style = MaterialTheme.typography.labelLarge)
      Text(
        text = supporting,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(checked = checked, onCheckedChange = onCheckedChange)
  }
}

@Composable
private fun PermissionRequestContent(onGrant: () -> Unit) {
  Column(
    modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Icon(
      imageVector = Icons.Outlined.PhotoLibrary,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(56.dp),
    )
    Spacer(modifier = Modifier.height(20.dp))
    Text(
      text = "Find your photos",
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Bold,
    )
    Spacer(modifier = Modifier.height(10.dp))
    Text(
      text =
        "Media Search indexes your photos, videos, and audio on this device so you can find " +
          "them by typing words, picking a similar photo, or pointing your camera.",
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(28.dp))
    Button(onClick = onGrant) { Text("Allow access") }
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

@Composable
private fun LimitedAccessBanner(onManage: () -> Unit) {
  Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "You're sharing selected photos only.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onManage) { Text("Manage") }
    }
  }
}

@Composable
private fun IndexingProgressCard(
  indexedCount: Int,
  totalCount: Int,
  unavailableCount: Int,
  isRunning: Boolean,
  hasPending: Boolean,
  onPause: () -> Unit,
  onResume: () -> Unit,
  onRetryUnavailable: () -> Unit,
  onShowUnavailable: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    // This card lives in the navigation drawer now, so it should read as a card rather than float
    // above other content.
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              when {
                isRunning -> "Indexing…"
                hasPending -> "Indexing paused"
                unavailableCount > 0 -> "Some items couldn't be read"
                else -> "Indexing complete"
              },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text =
              buildString {
                append("$indexedCount of $totalCount indexed")
                if (unavailableCount > 0) {
                  append(" · $unavailableCount couldn't be read (tap for details)")
                }
              },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
              if (unavailableCount > 0) Modifier.clickable(onClick = onShowUnavailable)
              else Modifier,
          )
        }
        if (isRunning) {
          IconButton(onClick = onPause) {
            Icon(Icons.Default.Pause, contentDescription = "Pause indexing")
          }
        } else if (hasPending) {
          IconButton(onClick = onResume) {
            Icon(Icons.Default.PlayArrow, contentDescription = "Resume indexing")
          }
        } else if (unavailableCount > 0) {
          // Nothing indexable is left; the only meaningful action is one explicit retry of the
          // files automatic runs skip.
          IconButton(onClick = onRetryUnavailable) {
            Icon(Icons.Default.Refresh, contentDescription = "Retry unreadable items")
          }
        }
      }
      Spacer(modifier = Modifier.height(4.dp))
      LinearProgressIndicator(
        progress = {
          if (totalCount > 0) (indexedCount.toFloat() / totalCount).coerceIn(0f, 1f) else 0f
        },
        modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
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
  Surface(tonalElevation = 3.dp) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(onClick = onCancel) {
        Icon(Icons.Default.Close, contentDescription = "Cancel selection")
      }
      Text(
        text = "$selectedCount selected",
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.weight(1f),
      )
      if (onFindSimilar != null) {
        IconButton(onClick = onFindSimilar) {
          Icon(Icons.Default.ImageSearch, contentDescription = "Find similar")
        }
      }
      IconButton(onClick = onShare, enabled = shareEnabled) {
        Icon(Icons.Default.Share, contentDescription = "Share selection")
      }
      IconButton(onClick = onRemove, enabled = selectedCount > 0) {
        Icon(Icons.Default.Delete, contentDescription = "Remove selection")
      }
    }
  }
}

/**
 * Floating search pill that hovers over the library grid.
 *
 * Spacing follows the Material 3 search bar anatomy: a 24 dp leading/search icon, a 16 dp gap to
 * the input, 24 dp trailing icons on 48 dp touch targets, and 20 dp container padding. The extra
 * height and even icon gaps keep the bar readable while it floats over the grid. As in M3
 * Expressive, the side margins widen from 12 dp to 24 dp while the field is unfocused and snap in
 * when it gains focus.
 */
@Composable
private fun FloatingSearchBar(
  searchText: String,
  searchAttachments: List<SearchAttachment>,
  isRecording: Boolean,
  recordingElapsedMs: Long,
  canReadMedia: Boolean,
  canSearchMedia: Boolean = canReadMedia,
  onSearchTextChanged: (String) -> Unit,
  onRemoveSearchAttachment: (Long) -> Unit,
  onClearSearch: () -> Unit,
  onCameraSearch: () -> Unit,
  onPickFiles: () -> Unit,
  onStartVoiceSearch: () -> Boolean,
  onStopVoiceSearch: () -> Unit,
  onCancelVoiceSearch: () -> Unit,
  onSearchNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var focused by remember { mutableStateOf(false) }
  val focusRequester = remember { FocusRequester() }
  val interactionSource = remember { MutableInteractionSource() }

  // M3 Expressive: the contained search bar sits at 16 dp margins unfocused and grows to 10 dp
  // when focused, giving it a broader, more confident presence.
  val sideMargin by
    animateDpAsState(
      targetValue = if (focused) 10.dp else 16.dp,
      label = "searchBarSideMargin",
    )

  Surface(
    shape = RoundedCornerShape(32.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shadowElevation = 6.dp,
    modifier =
      modifier
        .padding(horizontal = sideMargin)
        .fillMaxWidth()
        .clickable(
          interactionSource = interactionSource,
          indication = null,
          enabled = canReadMedia,
        ) { focusRequester.requestFocus() },
  ) {
    Column(
      modifier =
        Modifier.fillMaxWidth()
          .padding(
            top = if (searchAttachments.isNotEmpty()) 8.dp else if (isRecording) 6.dp else 0.dp,
            bottom = if (searchAttachments.isNotEmpty()) 4.dp else if (isRecording) 2.dp else 0.dp,
          )
    ) {
      if (isRecording) {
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
          color = MaterialTheme.colorScheme.error,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          // 1ch indent (20 dp = standard 16 dp + 4 dp character width) for breathing room from the rounded cap.
          modifier = Modifier.padding(start = 20.dp, top = 6.dp, end = 16.dp, bottom = 0.dp),
        )
      }
      if (searchAttachments.isNotEmpty()) {
        SearchAttachmentRow(
          attachments = searchAttachments,
          onRemove = onRemoveSearchAttachment,
          modifier = Modifier.padding(horizontal = 14.dp),
        )
      }
      Row(
        modifier =
          Modifier.fillMaxWidth().height(if (searchAttachments.isNotEmpty()) 44.dp else 56.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Spacer(modifier = Modifier.width(6.dp))
        Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
          Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(24.dp),
          )
        }
        Spacer(modifier = Modifier.width(6.dp))
        BasicTextField(
          value = searchText,
          onValueChange = onSearchTextChanged,
          modifier =
            Modifier.weight(1f)
              .focusRequester(focusRequester)
              .onFocusChanged { focused = it.isFocused },
          enabled = canReadMedia && !isRecording,
          singleLine = true,
          textStyle =
            MaterialTheme.typography.titleMedium.copy(
              color = MaterialTheme.colorScheme.onSurface,
              fontWeight = FontWeight.Normal,
            ),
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
                      searchAttachments.isNotEmpty() -> "Add words"
                      else -> "Search your library"
                    },
                  style = MaterialTheme.typography.titleMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              innerTextField()
            }
          },
        )
        Spacer(modifier = Modifier.width(4.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
          if (searchText.isNotEmpty() || isRecording) {
            SearchBarIconButton(
              icon = Icons.Default.Close,
              contentDescription = "Clear search",
              onClick = onClearSearch,
            )
          }
          SearchBarIconButton(
            icon = Icons.Default.PhotoCamera,
            contentDescription = "Search with camera",
            onClick = onCameraSearch,
            enabled = canSearchMedia && !isRecording,
            flair = true,
          )
          SearchBarIconButton(
            icon = Icons.Default.AttachFile,
            contentDescription = "Attach files to search",
            onClick = onPickFiles,
            enabled = canReadMedia && !isRecording && searchAttachments.size < MAX_SEARCH_ATTACHMENTS,
          )
          HoldToRecordButton(
            isRecording = isRecording,
            enabled = canReadMedia,
            onStart = onStartVoiceSearch,
            onStop = onStopVoiceSearch,
            onCancel = onCancelVoiceSearch,
          )
        }
        // 8 dp end inset aligns mic center (8 + 20 = 28 dp) with the search bar's 28 dp pill cap radius.
        Spacer(modifier = Modifier.width(8.dp))
      }
    }
  }
}

/** An M3 search-bar action: a 24 dp glyph in an accessible 40 dp target. */
@Composable
private fun SearchBarIconButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
  enabled: Boolean = true,
  flair: Boolean = false,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val indication = remember { ripple(bounded = false, radius = 20.dp) }
  val tint =
    if (enabled) MaterialTheme.colorScheme.onSurfaceVariant
    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
  Box(
    modifier =
      Modifier.size(40.dp)
        .clip(CircleShape)
        .clickable(
          interactionSource = interactionSource,
          indication = indication,
          enabled = enabled,
          role = Role.Button,
          onClick = onClick,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Box(modifier = Modifier.size(24.dp)) {
      Icon(
        imageVector = icon,
        contentDescription = contentDescription,
        tint = tint,
        modifier = Modifier.fillMaxSize(),
      )
      if (flair) {
        // A tiny sparkle badge marks this as the live camera action without a second button.
        Icon(
          imageVector = Icons.Default.AutoAwesome,
          contentDescription = null,
          tint = if (enabled) MaterialTheme.colorScheme.primary else tint,
          modifier =
            Modifier.align(Alignment.TopEnd)
              .offset(x = 2.dp, y = (-2).dp)
              .size(10.dp),
        )
      }
    }
  }
}

/** Horizontally scrolling attachment strip; four chips fit, then the fifth peeks in with an edge fade. */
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
  var previousCount by remember { mutableStateOf(attachments.size) }

  LaunchedEffect(attachments.size) {
    if (attachments.size > previousCount && attachments.size > MAX_VISIBLE_ATTACHMENTS) {
      snapshotFlow { scrollState.maxValue }.first { it > 0 }
      scrollState.animateScrollTo(scrollState.maxValue)
    } else if (attachments.size <= MAX_VISIBLE_ATTACHMENTS && scrollState.value > 0) {
      scrollState.animateScrollTo(0)
    }
    previousCount = attachments.size
  }

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val contentWidth = maxWidth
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

    val fadeWidth = 24.dp
    val fadeWidthPx = with(density) { fadeWidth.toPx() }
    val startFadeAlpha by
      animateFloatAsState(
        targetValue = if (scrollState.canScrollBackward) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "chipStartFade",
      )
    val endFadeAlpha by
      animateFloatAsState(
        targetValue = if (scrollState.canScrollForward) 1f else 0f,
        animationSpec = tween(durationMillis = 150),
        label = "chipEndFade",
      )

    Box(
      modifier =
        Modifier.fillMaxWidth()
          .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
          .drawWithContent {
            drawContent()
            if ((startFadeAlpha > 0f || endFadeAlpha > 0f) && size.width > 0f) {
              val startStop = (fadeWidthPx / size.width).coerceIn(0f, 0.45f)
              val endStop = (1f - fadeWidthPx / size.width).coerceIn(0.55f, 1f)
              drawRect(
                brush =
                  Brush.horizontalGradient(
                    colorStops =
                      arrayOf(
                        0f to Color.Black.copy(alpha = 1f - startFadeAlpha),
                        startStop to Color.Black,
                        endStop to Color.Black,
                        1f to Color.Black.copy(alpha = 1f - endFadeAlpha),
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
            .padding(top = 2.dp, bottom = 0.dp),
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
private val ATTACHMENT_CHIP_MIN_WIDTH = 66.dp
private val ATTACHMENT_CHIP_MAX_WIDTH = 200.dp
private const val MAX_VISIBLE_ATTACHMENTS = 4

/** Extra chip width shown past the fourth, so a fifth attachment peeks in from the edge. */
private const val ATTACHMENT_CHIP_PEEK = 0.30f

/** Leading inset, preview, label gap, remove gap, and remove target. */
private val ATTACHMENT_CHIP_BASE_WIDTH = 66.dp

/** Below this width a filename is too cramped to read, so the chip shows only its preview. */
private val ATTACHMENT_CHIP_LABEL_MIN_WIDTH = 68.dp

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
  val showLabel = targetWidth >= ATTACHMENT_CHIP_LABEL_MIN_WIDTH
  val removeInteraction = remember { MutableInteractionSource() }
  val removeIndication = remember { ripple(bounded = false, radius = 12.dp) }
  Surface(
    shape = RoundedCornerShape(50),
    color = MaterialTheme.colorScheme.secondaryContainer,
    modifier = Modifier.width(width).height(ATTACHMENT_CHIP_HEIGHT),
  ) {
    Row(
      modifier =
        Modifier.fillMaxHeight()
          // The X target is inset from the end exactly like the preview is from the start, so
          // the button no longer sits flush against the chip's rounded cap.
          .padding(start = 6.dp, end = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AttachmentPreview(attachment)
      if (showLabel) {
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = attachment.shortLabel,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          // Fills the slot so the remove button always stays flush with the chip's end.
          modifier = Modifier.weight(1f),
        )
      } else {
        Spacer(modifier = Modifier.weight(1f))
      }
      Spacer(modifier = Modifier.width(2.dp))
      Box(
        modifier =
          Modifier.size(24.dp)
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
 * Hold-to-record mic button with M3 Expressive treatment.
 *
 * Idle: transparent/borderless, onSurfaceVariant icon.
 * Recording: smooth circular container in errorContainer red with onErrorContainer icon.
 * When held, a generous circular threshold (72 dp radius from center) ensures thumb movement
 * does not accidentally cancel the recording unless the user deliberately drags away.
 */
@Composable
private fun HoldToRecordButton(
  isRecording: Boolean,
  enabled: Boolean,
  onStart: () -> Boolean,
  onStop: () -> Unit,
  onCancel: () -> Unit,
) {
  val latestOnStart by rememberUpdatedState(onStart)
  val latestOnStop by rememberUpdatedState(onStop)
  val latestOnCancel by rememberUpdatedState(onCancel)
  val haptics = LocalHapticFeedback.current

  val buttonScale by
    animateFloatAsState(
      targetValue = if (isRecording) 1.08f else 1f,
      animationSpec = tween(durationMillis = 180),
      label = "voiceButtonScale",
    )
  val contentColor by
    animateColorAsState(
      targetValue =
        when {
          !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
          isRecording -> MaterialTheme.colorScheme.onErrorContainer
          else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
      label = "voiceButtonContent",
    )
  val bgColor by
    animateColorAsState(
      targetValue = if (isRecording) MaterialTheme.colorScheme.errorContainer else Color.Transparent,
      animationSpec = tween(durationMillis = 180),
      label = "voiceButtonBg",
    )

  val density = LocalDensity.current
  // Once the user starts holding, allow a generous circular threshold around the button (72 dp radius)
  // so thumb movement does not immediately cancel, but sliding away cancels.
  val holdThresholdPx = with(density) { 72.dp.toPx() }

  Box(
    modifier =
      Modifier.size(40.dp)
        .pointerInput(enabled) {
          if (!enabled) return@pointerInput
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val center = Offset(size.width / 2f, size.height / 2f)
            if (!latestOnStart()) return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            down.consume()
            var cancelled = false
            while (true) {
              val event = awaitPointerEvent()
              val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
              if (!pointer.pressed) {
                pointer.consume()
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
          }
        },
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier =
        Modifier.size(40.dp)
          .graphicsLayer {
            scaleX = buttonScale
            scaleY = buttonScale
          }
          .clip(CircleShape)
          .background(bgColor),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = Icons.Default.Mic,
        contentDescription =
          if (isRecording) "Recording audio; release to search" else "Hold to search by audio",
        tint = contentColor,
        modifier = Modifier.size(24.dp),
      )
    }
  }
}
