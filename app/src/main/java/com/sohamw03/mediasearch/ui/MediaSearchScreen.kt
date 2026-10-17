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

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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

private fun mediaPermissionRequest(): Array<String> =
  when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
      arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        Manifest.permission.POST_NOTIFICATIONS,
      )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
      arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.POST_NOTIFICATIONS,
      )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
  }

/** Root of the app: model download gate, then the search experience. */
@Composable
fun MediaSearchApp(viewModel: MediaSearchViewModel = viewModel()) {
  val modelStatus by viewModel.modelStatus.collectAsState()
  when (val status = modelStatus) {
    is ModelStore.Status.Ready -> MediaSearchMainScreen(viewModel)
    else ->
      ModelDownloadScreen(
        status = status,
        accelerator = viewModel.defaultAccelerator,
        onDownload = viewModel::downloadModel,
      )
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

  val workManager = remember { WorkManager.getInstance(context) }
  val workInfos by
    workManager.getWorkInfosForUniqueWorkFlow(MediaIndexingWorker.UNIQUE_WORK_NAME).collectAsState(initial = emptyList())
  val isIndexingRunning = workInfos.any { !it.state.isFinished }

  var detailMatch by remember { mutableStateOf<MatchedAssetResult?>(null) }
  var fullscreenAsset by remember { mutableStateOf<PhotoAsset?>(null) }
  var vectorInfoMatch by remember { mutableStateOf<MatchedAssetResult?>(null) }
  var showReindexConfirm by remember { mutableStateOf(false) }
  var showDeleteModelConfirm by remember { mutableStateOf(false) }
  var showModelInfo by remember { mutableStateOf(false) }
  var menuExpanded by remember { mutableStateOf(false) }

  // -------------------------------------------------------------------------------------------
  // Bootstrap: load assets, create the retrieval service, keep the index in sync
  // -------------------------------------------------------------------------------------------
  LaunchedEffect(canReadMedia) {
    if (canReadMedia) {
      viewModel.ensureRetrievalService()
      viewModel.refreshAssets()
    }
  }

  // Kick off (or resume) background indexing once assets are known.
  LaunchedEffect(canReadMedia, allAssets.size) {
    if (canReadMedia && allAssets.isNotEmpty()) {
      viewModel.startIndexing()
    }
  }

  // Pick up rows written by the indexing worker.
  LaunchedEffect(workInfos) { viewModel.syncIndex() }

  // Let the worker know when the screen is visible so it can throttle politely.
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_RESUME -> MediaIndexingCoordinator.isScreenVisible = true
          Lifecycle.Event.ON_PAUSE -> MediaIndexingCoordinator.isScreenVisible = false
          else -> {}
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      MediaIndexingCoordinator.isScreenVisible = false
    }
  }

  // Pause embedding inference while the grid is scrolling.
  val gridState = rememberLazyGridState()
  LaunchedEffect(gridState) {
    snapshotFlow { gridState.isScrollInProgress }.collect {
      MediaIndexingCoordinator.isScrollInProgress = it
    }
  }

  val totalCount = allAssets.size
  val indexedCount = remember(allAssets, indexedIds) { allAssets.count { it.id in indexedIds } }
  val unindexedCount = (totalCount - indexedCount).coerceAtLeast(0)
  val showIndexingCard =
    canReadMedia && totalCount > 0 && (isIndexingRunning || unindexedCount > 0)

  val currentResults = (searchState as? SearchUiState.Results)?.matches

  Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
      topBar = {
        TopAppBar(
          title = {
            Column {
              Text("Media Search", fontWeight = FontWeight.Bold)
              Text(
                text =
                  if (canReadMedia) "$indexedCount of $totalCount indexed · ${viewModel.defaultAccelerator.label}"
                  else "On-device photo search",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          },
          actions = {
            IconButton(onClick = viewModel::openLiveCameraSearch) {
              Icon(Icons.Default.PhotoCamera, contentDescription = "Search with camera")
            }
            Box {
              IconButton(onClick = { menuExpanded = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "More options")
              }
              DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                  text = { Text("Rebuild search index") },
                  onClick = {
                    menuExpanded = false
                    showReindexConfirm = true
                  },
                )
                DropdownMenuItem(
                  text = { Text("Show removed photos again") },
                  onClick = {
                    menuExpanded = false
                    viewModel.showAllPhotosAgain()
                  },
                )
                DropdownMenuItem(
                  text = { Text("Model info") },
                  onClick = {
                    menuExpanded = false
                    showModelInfo = true
                  },
                )
                DropdownMenuItem(
                  text = { Text("Delete model") },
                  onClick = {
                    menuExpanded = false
                    showDeleteModelConfirm = true
                  },
                )
              }
            }
          },
        )
      },
      bottomBar = {
        if (isSelectionMode) {
          SelectionBottomBar(
            selectedCount = selectedIds.size,
            onCancel = viewModel::exitSelectionMode,
            onFindSimilar =
              if (selectedIds.size == 1) {
                {
                  val asset = allAssets.find { it.id == selectedIds.first() }
                  if (asset != null) {
                    viewModel.searchSimilarImages(asset)
                  }
                }
              } else null,
            onRemove = viewModel::removeSelectedPhotos,
          )
        }
      },
    ) { padding ->
      Column(modifier = Modifier.padding(padding).fillMaxSize()) {
        // Search bar
        Row(
          modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
            value = searchText,
            onValueChange = { viewModel.onSearchTextChanged(it) },
            modifier = Modifier.weight(1f),
            placeholder = { Text(if (canReadMedia) "Search photos and videos" else "No media access") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
              Row(verticalAlignment = Alignment.CenterVertically) {
                if (searchText.isNotEmpty()) {
                  IconButton(onClick = viewModel::clearSearch) {
                    Icon(Icons.Default.Close, contentDescription = "Clear search")
                  }
                }
                IconButton(onClick = viewModel::openLiveCameraSearch) {
                  Icon(Icons.Default.PhotoCamera, contentDescription = "Search with camera")
                }
                IconButton(
                  onClick = {
                    pickImageLauncher.launch(
                      PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                  }
                ) {
                  Icon(Icons.Default.ImageSearch, contentDescription = "Search with a photo")
                }
              }
            },
            singleLine = true,
            enabled = canReadMedia,
            shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions =
              KeyboardActions(
                onSearch = { viewModel.onSearchTextChanged(searchText, immediate = true) }
              ),
          )
        }

        if (hasPartialAccess && !hasFullAccess) {
          LimitedAccessBanner(onManage = requestAccess)
        }

        if (showIndexingCard) {
          IndexingProgressCard(
            indexedCount = indexedCount,
            totalCount = totalCount,
            isRunning = isIndexingRunning,
            onPause = viewModel::pauseIndexing,
            onResume = viewModel::resumeIndexing,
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
            Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text =
                  if (searchedAsset != null) {
                    "Similar to \"${searchedAsset?.displayName}\""
                  } else {
                    "${currentResults.size} results for \"$searchText\""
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
            } else {
              LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 108.dp),
                contentPadding = PaddingValues(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize(),
              ) {
                items(currentResults, key = { it.asset.id }) { match ->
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
                        detailMatch = match
                      }
                    },
                    onLongClick = { viewModel.enterSelectionMode(match.asset.id) },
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
                text = "No photos or videos found on this device.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
              )
            }
          }

          else -> {
            LazyVerticalGrid(
              state = gridState,
              columns = GridCells.Adaptive(minSize = 108.dp),
              contentPadding = PaddingValues(6.dp),
              horizontalArrangement = Arrangement.spacedBy(4.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
              modifier = Modifier.fillMaxSize(),
            ) {
              items(allAssets, key = { it.id }) { asset ->
                MediaGridTile(
                  asset = asset,
                  photoLibraryService = viewModel.photoLibraryService,
                  isSelected = asset.id in selectedIds,
                  isSelectionMode = isSelectionMode,
                  isDimmed = unindexedCount > 0 && asset.id !in indexedIds,
                  onClick = {
                    if (isSelectionMode) {
                      viewModel.togglePhotoSelection(asset.id)
                    } else {
                      detailMatch = MatchedAssetResult(asset = asset)
                    }
                  },
                  onLongClick = { viewModel.enterSelectionMode(asset.id) },
                )
              }
            }
          }
        }
      }
    }

    // -----------------------------------------------------------------------------------------
    // Overlays
    // -----------------------------------------------------------------------------------------

    fullscreenAsset?.let { asset ->
      ZoomableImageViewer(
        asset = asset,
        photoLibraryService = viewModel.photoLibraryService,
        onDismiss = { fullscreenAsset = null },
      )
    }

    if (isCameraActive) {
      CameraSearchScreen(viewModel)
    }

    detailMatch?.let { match ->
      PhotoDetailDialog(
        match = match,
        photoLibraryService = viewModel.photoLibraryService,
        onDismiss = { detailMatch = null },
        onFindSimilar = {
          detailMatch = null
          viewModel.searchSimilarImages(match.asset)
        },
        onShowVectorDetails = {
          detailMatch = null
          vectorInfoMatch = match
        },
        onOpenFullscreen = {
          detailMatch = null
          fullscreenAsset = match.asset
        },
      )
    }

    vectorInfoMatch?.let { match ->
      EmbeddingInfoDialog(
        recordId = match.asset.id,
        similarity = match.similarity,
        loadRecord = viewModel::fetchRecordEmbedding,
        onDismiss = { vectorInfoMatch = null },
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
        "Media Search indexes your photos and videos on this device so you can find them " +
          "by typing words, picking a similar photo, or pointing your camera.",
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(28.dp))
    Button(onClick = onGrant) { Text("Allow access") }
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
  isRunning: Boolean,
  onPause: () -> Unit,
  onResume: () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    tonalElevation = 2.dp,
    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
  ) {
    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = if (isRunning) "Indexing media…" else "Indexing paused",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = "$indexedCount of $totalCount indexed · search works while indexing",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(onClick = if (isRunning) onPause else onResume) {
          Icon(
            imageVector = if (isRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (isRunning) "Pause indexing" else "Resume indexing",
          )
        }
      }
      Spacer(modifier = Modifier.height(6.dp))
      LinearProgressIndicator(
        progress = {
          if (totalCount > 0) (indexedCount.toFloat() / totalCount).coerceIn(0f, 1f) else 0f
        },
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun SelectionBottomBar(
  selectedCount: Int,
  onCancel: () -> Unit,
  onFindSimilar: (() -> Unit)?,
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
        TextButton(onClick = onFindSimilar) { Text("Find similar") }
      }
      TextButton(onClick = onRemove, enabled = selectedCount > 0) { Text("Remove") }
    }
  }
}
