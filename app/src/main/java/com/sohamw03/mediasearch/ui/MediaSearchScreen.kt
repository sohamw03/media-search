package com.sohamw03.mediasearch.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Menu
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.work.WorkManager
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.indexing.MediaIndexingCoordinator
import com.sohamw03.mediasearch.indexing.MediaIndexingWorker
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/** File-type filters shown as chips above the grids; the selection is persisted across launches. */
enum class MediaTypeFilter(val label: String, val icon: ImageVector) {
  All("All", Icons.Default.Apps),
  Photos("Photos", Icons.Default.Photo),
  Videos("Videos", Icons.Default.PlayCircle),
  Audio("Audio", Icons.Rounded.MusicNote);

  val emptyMessage: String
    get() =
      when (this) {
        All -> "Nothing here yet."
        Photos -> "No photos found."
        Videos -> "No videos found."
        Audio -> "No audio files found."
      }

  fun matches(asset: PhotoAsset): Boolean =
    when (this) {
      All -> true
      Photos -> !asset.isVideo && !asset.isAudio
      Videos -> asset.isVideo
      Audio -> asset.isAudio
    }
}

/** True when any selected filter matches; an empty selection means "All". */
private fun Set<MediaTypeFilter>.matches(asset: PhotoAsset): Boolean =
  isEmpty() || any { it.matches(asset) }

/** Empty-state copy for the current selection. */
private fun Set<MediaTypeFilter>.emptyMessage(): String =
  when {
    isEmpty() -> MediaTypeFilter.All.emptyMessage
    size == 1 -> first().emptyMessage
    else -> "No matching media in the selected types."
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
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaSearchMainScreen(viewModel: MediaSearchViewModel) {
  val context = LocalContext.current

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

  val pickImageLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      if (uri != null) {
        viewModel.searchSimilarFromUri(uri)
      }
    }

  // -------------------------------------------------------------------------------------------
  // Observed state
  // -------------------------------------------------------------------------------------------
  val allAssets by viewModel.allAssets.collectAsState()
  val indexedIds by viewModel.indexedIds.collectAsState()
  val isLoadingAssets by viewModel.isLoadingAssets.collectAsState()
  val searchText by viewModel.searchText.collectAsState()
  val searchState by viewModel.searchState.collectAsState()
  val isSearching by viewModel.isSearching.collectAsState()
  val searchedAsset by viewModel.searchedAsset.collectAsState()
  val selectedIds by viewModel.selectedIds.collectAsState()
  val isSelectionMode by viewModel.isSelectionModeActive.collectAsState()
  val isCameraActive by viewModel.isLiveCameraSearchActive.collectAsState()
  val unavailableIds by viewModel.unavailableIds.collectAsState()
  val unavailableReasons by viewModel.unavailableReasons.collectAsState()
  val searchRevision by viewModel.searchRevision.collectAsState()
  val indexStoreFallback by viewModel.indexStoreFallback.collectAsState()
  val isIndexReady by viewModel.isIndexReady.collectAsState()

  val workManager = remember { WorkManager.getInstance(context) }
  val workInfos by
    workManager.getWorkInfosForUniqueWorkFlow(MediaIndexingWorker.UNIQUE_WORK_NAME).collectAsState(initial = emptyList())
  val isIndexingRunning = workInfos.any { !it.state.isFinished }

  var viewerAssetId by remember { mutableStateOf<String?>(null) }

  // Latched separately from viewerAssetId so the viewer keeps rendering its photo while it
  // animates out, and predictive-back peeks stay stable.
  var viewerContentId by remember { mutableStateOf<String?>(null) }

  var showReindexConfirm by remember { mutableStateOf(false) }
  var showIndexes by remember { mutableStateOf(false) }
  var showFolderManager by remember { mutableStateOf(false) }
  var showDeleteModelConfirm by remember { mutableStateOf(false) }
  var showModelInfo by remember { mutableStateOf(false) }
  var showUnavailableDetails by remember { mutableStateOf(false) }

  // The navigation drawer hosts the maintenance actions and the indexing toggle.
  val drawerState = rememberDrawerState(DrawerValue.Closed)
  val drawerScope = rememberCoroutineScope()

  // Only one page overlay is ever open, so the drawer can switch between pages freely.
  fun closeAllPages() {
    showIndexes = false
    showFolderManager = false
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
  val importIndexLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importIndexFromUri(uri)
    }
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
  BackHandler(enabled = isSelectionMode || searchText.isNotEmpty()) {
    if (isSelectionMode) {
      viewModel.exitSelectionMode()
    } else {
      viewModel.clearSearch()
    }
  }

  // -------------------------------------------------------------------------------------------
  // Bootstrap: load assets, create the retrieval service, keep the index in sync
  // -------------------------------------------------------------------------------------------
  LaunchedEffect(canReadMedia) {
    if (canReadMedia) {
      viewModel.ensureRetrievalService()
      viewModel.refreshAssets()
      viewModel.refreshUnavailableIds()
    }
  }

  // Kick off (or resume) background indexing once both the library and the existing index are
  // known. Stays quiet when everything readable is already indexed, so list changes like removals
  // don't flash the indexing card, and a file that cannot be read no longer starts a run on every
  // launch.
  LaunchedEffect(canReadMedia, isIndexReady, allAssets.size) {
    if (canReadMedia) {
      viewModel.startIndexingIfNeeded()
    }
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
    viewModel.syncIndexThrottled(force = workInfos.any { it.state.isFinished })
  }

  // Let the worker know when the screen is visible so it can throttle politely, and honor the
  // "index in background" toggle: when it's off, leaving the app pauses the run and coming back
  // resumes it.
  val lifecycleOwner = LocalLifecycleOwner.current
  val backgroundIndexingEnabled by viewModel.backgroundIndexingEnabled.collectAsState()
  val latestBackgroundIndexingEnabled by rememberUpdatedState(backgroundIndexingEnabled)
  val latestIsIndexingRunning by rememberUpdatedState(isIndexingRunning)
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

  val totalCount = allAssets.size
  val indexedCount = remember(allAssets, indexedIds) { allAssets.count { it.id in indexedIds } }
  val unindexedCount = (totalCount - indexedCount).coerceAtLeast(0)
  val unavailableCount =
    remember(allAssets, indexedIds, unavailableIds) {
      allAssets.count { it.id !in indexedIds && it.id in unavailableIds }
    }
  val pendingCount = (unindexedCount - unavailableCount).coerceAtLeast(0)
  val indexedPercent =
    if (totalCount > 0) (indexedCount * 100 / totalCount).coerceIn(0, 100) else 0
  val indexingSummary =
    if (!canReadMedia) "On-device photo search"
    else "$indexedPercent% indexed ($indexedCount of $totalCount)"
  // The home subtitle also names the embedder's accelerator; the drawer summary stays short.
  val homeIndexingSummary =
    if (canReadMedia) "$indexingSummary · ${viewModel.defaultAccelerator.label}"
    else indexingSummary
  // The drawer card is the home for indexing progress. It also stays for unreadable files, which
  // are otherwise invisible now that automatic runs skip them.
  val showIndexingCard =
    canReadMedia && totalCount > 0 &&
      (isIndexingRunning || pendingCount > 0 || unavailableCount > 0)

  val currentResults = (searchState as? SearchUiState.Results)?.matches

  // File-type filters (persisted) shared by the grids below and the viewer carousel they open
  // into.
  val selectedFilters by viewModel.mediaTypeFilters.collectAsState()
  val filterEmptyMessage = remember(selectedFilters) { selectedFilters.emptyMessage() }
  val visibleResults =
    remember(currentResults, selectedFilters) {
      currentResults?.filter { selectedFilters.matches(it.asset) }
    }
  val visibleAssets = remember(allAssets, selectedFilters) {
    allAssets.filter { selectedFilters.matches(it) }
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
          DrawerItem(Icons.Default.FileOpen, "Import index file") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            importIndexLauncher.launch(arrayOf("*/*"))
          }
          DrawerItem(Icons.Default.Upload, "Export index file") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            exportIndexLauncher.launch(exportIndexFileName)
          }
          DrawerItem(Icons.Default.Folder, "Manage folders") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            showFolderManager = true
          }

          Spacer(modifier = Modifier.height(4.dp))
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

          Spacer(modifier = Modifier.height(4.dp))
          HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
          Spacer(modifier = Modifier.height(8.dp))

          DrawerItem(Icons.Default.Refresh, "Rebuild search index", isDestructive = true) {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            showReindexConfirm = true
          }
          DrawerItem(Icons.Default.Restore, "Index removed media again") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            viewModel.indexRemovedMediaAgain()
          }
          DrawerItem(Icons.Default.Info, "Model info") {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            showModelInfo = true
          }
          DrawerItem(Icons.Default.Delete, "Delete model", isDestructive = true) {
            drawerScope.launch { drawerState.close() }
            closeAllPages()
            showDeleteModelConfirm = true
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
            Column {
              Text("Media Search", fontWeight = FontWeight.Bold)
              Text(
                text = homeIndexingSummary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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

          if (canReadMedia) {
            MediaTypeFilterRow(
              selected = selectedFilters,
              onToggle = viewModel::toggleMediaTypeFilter,
              modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 2.dp),
            )
          }

        when {
          !canReadMedia -> PermissionRequestContent(onGrant = requestAccess)

          searchState is SearchUiState.Loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              CircularProgressIndicator()
            }
          }

          currentResults != null -> {
            val shownResults = visibleResults.orEmpty()
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text =
                  if (searchedAsset != null) {
                    "Similar to \"${searchedAsset?.displayName}\""
                  } else {
                    "${shownResults.size} results for \"$searchText\""
                  },
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
              )
              if (isSearching) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(6.dp))
              }
              TextButton(onClick = viewModel::clearSearch) { Text("Clear") }
            }

            if (currentResults.isEmpty() && !isSearching) {
              Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                  text = "No matches. Try different words.",
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  textAlign = TextAlign.Center,
                )
              }
            } else if (shownResults.isEmpty() && !isSearching) {
              Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                  text = filterEmptyMessage,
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
                      onSetSelected = viewModel::setPhotosSelected,
                    ),
              ) {
                items(shownResults, key = { it.asset.id }) { match ->
                  MediaGridTile(
                    asset = match.asset,
                    photoLibraryService = viewModel.photoLibraryService,
                    isSelected = match.asset.id in selectedIds,
                    isSelectionMode = isSelectionMode,
                    similarity = match.similarity,
                    onClick = {
                      if (isSelectionMode) {
                        viewModel.togglePhotoSelection(match.asset.id)
                      } else {
                        focusManager.clearFocus()
                        viewerContentId = match.asset.id
                        viewerAssetId = match.asset.id
                      }
                    },
                    onLongClick = {
                      focusManager.clearFocus()
                      viewModel.enterSelectionMode(match.asset.id)
                    },
                  )
                }
              }
            }
          }

          isLoadingAssets && allAssets.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              CircularProgressIndicator()
            }
          }

          allAssets.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
              Text(
                text = "No photos, videos, or audio found on this device.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
              )
            }
          }

          visibleAssets.isEmpty() -> {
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
                    onSetSelected = viewModel::setPhotosSelected,
                  ),
            ) {
              items(visibleAssets, key = { it.id }) { asset ->
                MediaGridTile(
                  asset = asset,
                  photoLibraryService = viewModel.photoLibraryService,
                  isSelected = asset.id in selectedIds,
                  isSelectionMode = isSelectionMode,
                  isDimmed =
                    pendingCount > 0 && asset.id !in indexedIds && asset.id !in unavailableIds,
                  onClick = {
                    if (isSelectionMode) {
                      viewModel.togglePhotoSelection(asset.id)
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
            }
          }
        }
      }

      // Bottom-hovered control: the search pill floats over the grid (Edge Gallery style). It
      // slides away while selecting and rides above the keyboard.
      AnimatedVisibility(
        visible = !isSelectionMode,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
      ) {
        Column(
          modifier =
            Modifier.fillMaxWidth()
              .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          FloatingSearchBar(
            searchText = searchText,
            canReadMedia = canReadMedia,
            onSearchTextChanged = { viewModel.onSearchTextChanged(it) },
            onClearSearch = viewModel::clearSearch,
            onCameraSearch = {
              focusManager.clearFocus()
              viewModel.openLiveCameraSearch()
            },
            onPickImage = {
              focusManager.clearFocus()
              pickImageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
              )
            },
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
          onShare = {
            ShareUtils.shareAssets(context, allAssets.filter { it.id in selectedIds })
          },
          onRemove = viewModel::removeSelectedPhotos,
        )
      }
    }
  }

  // -----------------------------------------------------------------------------------------
  // Overlays
  // -----------------------------------------------------------------------------------------

  val viewerAssets = visibleResults?.map { it.asset } ?: visibleAssets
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
    visible = showFolderManager,
    motion = OverlayMotion.FadeThrough,
    onDismiss = { showFolderManager = false },
  ) {
    FolderManagerScreen(
      viewModel = viewModel,
      onDismiss = { showFolderManager = false },
      onOpenDrawer = { drawerScope.launch { drawerState.open() } },
    )
  }

    if (showReindexConfirm) {
      AlertDialog(
        onDismissRequest = { showReindexConfirm = false },
        title = { Text("Rebuild the search index?") },
        text = {
          Text(
            "Every photo and video will be embedded again. This can take a while on large libraries."
          )
        },
        confirmButton = {
          TextButton(
            onClick = {
              showReindexConfirm = false
              viewModel.clearAndRestartIndexing()
            }
          ) {
            Text("Rebuild")
          }
        },
        dismissButton = {
          TextButton(onClick = { showReindexConfirm = false }) { Text("Cancel") }
        },
      )
    }

    if (showDeleteModelConfirm) {
      AlertDialog(
        onDismissRequest = { showDeleteModelConfirm = false },
        title = { Text("Delete the model?") },
        text = { Text("Search will be unavailable until you download it again (462 MB).") },
        confirmButton = {
          TextButton(
            onClick = {
              showDeleteModelConfirm = false
              viewModel.deleteModel()
            }
          ) {
            Text("Delete")
          }
        },
        dismissButton = {
          TextButton(onClick = { showDeleteModelConfirm = false }) { Text("Cancel") }
        },
      )
    }

    if (showModelInfo) {
      AlertDialog(
        onDismissRequest = { showModelInfo = false },
        title = { Text("Model info") },
        text = {
          Column {
            InfoLine("Model", ModelStore.MODEL_FILE_NAME)
            InfoLine("Source", "HuggingFace · litert-community")
            InfoLine("Revision", ModelStore.HF_COMMIT.take(8))
            InfoLine("Accelerator", viewModel.defaultAccelerator.label)
            InfoLine("Embedding size", "${ModelProvider.EMBEDDING_DIMENSION} dims")
            InfoLine("Max input tokens", "${ModelProvider.DEFAULT_MAX_INPUT_SEQUENCE_LENGTH}")
            InfoLine("Vision tokens / image", "${ModelProvider.DEFAULT_VISION_TOKEN_BUDGET}")
            InfoLine("Indexed records", "$indexedCount")
          }
        },
        confirmButton = { TextButton(onClick = { showModelInfo = false }) { Text("Close") } },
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
      // successful retry.
      val failures =
        remember(allAssets, indexedIds, unavailableIds, unavailableReasons) {
          allAssets
            .filter { it.id !in indexedIds && it.id in unavailableIds }
            .map { it to unavailableReasons[it.id] }
        }
      AlertDialog(
        onDismissRequest = { showUnavailableDetails = false },
        title = { Text("Couldn't be read") },
        text = {
          Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
            Text(
              "These items are left out of search. Automatic indexing skips them, so they won't " +
                "start a run every time the app opens. Retry to try them again.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (failures.isEmpty()) {
              Spacer(modifier = Modifier.height(12.dp))
              Text("Everything readable is indexed.", style = MaterialTheme.typography.bodyMedium)
            }
            for ((asset, reason) in failures) {
              Spacer(modifier = Modifier.height(12.dp))
              Text(
                asset.displayName.ifBlank { "Item ${asset.id}" },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
              )
              Text(
                reason ?: "Couldn't be read",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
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

@Composable
private fun InfoLine(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.width(140.dp),
    )
    Text(text = value, style = MaterialTheme.typography.bodySmall)
  }
}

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
                isRunning -> "Indexing media…"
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
      IconButton(onClick = onShare, enabled = selectedCount > 0) {
        Icon(Icons.Default.Share, contentDescription = "Share selection")
      }
      IconButton(onClick = onRemove, enabled = selectedCount > 0) {
        Icon(Icons.Default.Delete, contentDescription = "Remove selection")
      }
    }
  }
}

/**
 * Floating search pill that hovers over the library grid: rounded, elevated, and inset from the
 * screen edges, with the text field blended into the surface so it reads as one floating element.
 */
@Composable
private fun FloatingSearchBar(
  searchText: String,
  canReadMedia: Boolean,
  onSearchTextChanged: (String) -> Unit,
  onClearSearch: () -> Unit,
  onCameraSearch: () -> Unit,
  onPickImage: () -> Unit,
  onSearchNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(28.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shadowElevation = 8.dp,
    modifier = modifier.fillMaxWidth(),
  ) {
    OutlinedTextField(
      value = searchText,
      onValueChange = onSearchTextChanged,
      modifier = Modifier.fillMaxWidth(),
      placeholder = { Text(if (canReadMedia) "Search photos and videos" else "No media access") },
      leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
      trailingIcon = {
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (searchText.isNotEmpty()) {
            IconButton(onClick = onClearSearch) {
              Icon(Icons.Default.Close, contentDescription = "Clear search")
            }
          }
          IconButton(onClick = onCameraSearch) {
            Icon(Icons.Default.PhotoCamera, contentDescription = "Search with camera")
          }
          IconButton(onClick = onPickImage) {
            Icon(Icons.Default.ImageSearch, contentDescription = "Search with a photo")
          }
        }
      },
      singleLine = true,
      enabled = canReadMedia,
      shape = RoundedCornerShape(28.dp),
      colors =
        OutlinedTextFieldDefaults.colors(
          focusedContainerColor = Color.Transparent,
          unfocusedContainerColor = Color.Transparent,
          disabledContainerColor = Color.Transparent,
          focusedBorderColor = Color.Transparent,
          unfocusedBorderColor = Color.Transparent,
          disabledBorderColor = Color.Transparent,
        ),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(onSearch = { onSearchNow() }),
    )
  }
}
