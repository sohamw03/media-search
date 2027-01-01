package com.sohamw03.mediasearch.ui

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sohamw03.mediasearch.common.findActivity
import com.sohamw03.mediasearch.common.openAppDetailsSettings
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** How long the strip stays still after the user lets go before live results resume. */
private const val BROWSE_HOLD_MS = 3_000L

/**
 * Fullscreen live camera search: frames are embedded on the fly and matched against the index,
 * with the top hits shown in a carousel at the bottom.
 */
@Composable
fun CameraSearchScreen(viewModel: MediaSearchViewModel) {
  val context = LocalContext.current
  val focusManager = LocalFocusManager.current
  var useFrontCamera by rememberSaveable { mutableStateOf(false) }
  val cameraSelector =
    if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
  var hasCameraPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  var cameraPermanentlyDenied by remember { mutableStateOf(false) }
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasCameraPermission = granted
      if (granted) {
        cameraPermanentlyDenied = false
      } else {
        val activity = context.findActivity()
        cameraPermanentlyDenied =
          activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
              activity,
              Manifest.permission.CAMERA,
            )
      }
    }
  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
              PackageManager.PERMISSION_GRANTED
          hasCameraPermission = granted
          if (granted) cameraPermanentlyDenied = false
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val isPaused by viewModel.isCameraSearchPaused.collectAsState()
  val isSearching by viewModel.isCameraSearching.collectAsState()
  val indexedIds by viewModel.indexedIds.collectAsState()
  val cameraOverlaySettled = LocalOverlaySettled.current
  var viewerAssetId by rememberSaveable { mutableStateOf<String?>(null) }
  val tileBounds = remember { TileBoundsRegistry() }
  var previewOrigin by remember { mutableStateOf<TileOrigin?>(null) }

  // Latched so the viewer keeps its photo and stable pager list while open and while animating out.
  var viewerContentId by rememberSaveable { mutableStateOf<String?>(null) }
  var viewerSnapshotAssets by remember { mutableStateOf<List<PhotoAsset>>(emptyList()) }

  val carouselListState = rememberLazyListState()
  val captureController = remember { LiveCameraCaptureController() }

  // Freeze live updates once a drag actually starts, and for a short while after it settles.
  // Nothing here touches the list before touch slop, so a slow drag is never cancelled.
  var isScrollingStrip by remember { mutableStateOf(false) }
  LaunchedEffect(carouselListState) {
    snapshotFlow { carouselListState.isScrollInProgress }.collectLatest { scrolling ->
      if (scrolling) {
        isScrollingStrip = true
      } else {
        delay(BROWSE_HOLD_MS)
        isScrollingStrip = false
      }
    }
  }
  // An open viewer holds the strip too, so closing it returns to the same results.
  val stripHeld = isScrollingStrip || viewerAssetId != null

  // Collect results outside composition so inference updates do not recompose the whole camera
  // screen while the strip is held. `pendingResults` is only read by effects, so writing it does
  // not invalidate composition.
  var stripResults by remember { mutableStateOf<List<MatchedAssetResult>>(emptyList()) }
  var pendingResults by remember { mutableStateOf<List<MatchedAssetResult>>(emptyList()) }
  val latestStripHeld by rememberUpdatedState(stripHeld)
  LaunchedEffect(viewModel) {
    viewModel.cameraSearchResults.collect { latest ->
      pendingResults = latest
      if (!latestStripHeld) stripResults = latest.distinctBy { it.asset.id }
    }
  }
  LaunchedEffect(stripHeld) {
    if (!stripHeld) stripResults = pendingResults.distinctBy { it.asset.id }
  }

  val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
  val requestCameraAccess = {
    if (cameraPermanentlyDenied) {
      openAppDetailsSettings(context)
    } else {
      permissionLauncher.launch(Manifest.permission.CAMERA)
    }
  }
  val capturePhoto = {
    captureController.capture(
      onCaptured = viewModel::searchWithCapturedPhoto,
      onFailure = {
        Toast.makeText(context, "Could not capture a photo", Toast.LENGTH_SHORT).show()
      },
    )
  }
  val openResultAsset: (PhotoAsset) -> Unit = { asset ->
    focusManager.clearFocus()
    previewOrigin = tileBounds.originFor(asset.id)
    viewerSnapshotAssets = stripResults.map { it.asset }
    viewerContentId = asset.id
    viewerAssetId = asset.id
  }

  CompositionLocalProvider(LocalTileBoundsRegistry provides tileBounds) {
    Box(modifier = Modifier.fillMaxSize()) {
    if (isLandscape) {
      Row(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
          if (!hasCameraPermission) {
            IconButton(
              onClick = viewModel::closeLiveCameraSearch,
              modifier =
                Modifier.align(Alignment.TopStart)
                  .windowInsetsPadding(
                    WindowInsets.statusBars
                      .union(WindowInsets.displayCutout)
                      .only(WindowInsetsSides.Top + WindowInsetsSides.Start)
                  )
                  .padding(8.dp),
            ) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            CameraPermissionPrompt(
              cameraPermanentlyDenied = cameraPermanentlyDenied,
              onRequestAccess = requestCameraAccess,
              modifier = Modifier.align(Alignment.Center),
            )
          } else {
            val analysisPaused = isPaused || stripHeld
            Box(modifier = Modifier.fillMaxSize().background(Color.Black))
            if (cameraOverlaySettled) {
              LiveCameraView(
                onBitmap = { bitmap, imageProxy ->
                  if (!analysisPaused) {
                    viewModel.processCameraFrame(bitmap)
                  } else {
                    bitmap.recycle()
                  }
                  imageProxy.close()
                },
                cameraSelector = cameraSelector,
                preferredSize = 720,
                isPaused = isPaused || viewerAssetId != null,
                skipFramesWhilePaused = true,
                shouldAnalyzeFrame = { !analysisPaused && viewModel.canAcceptCameraFrame() },
                onError = viewModel::closeLiveCameraSearch,
                fallBackToAvailableCamera = true,
                captureController = captureController,
                modifier = Modifier.fillMaxSize(),
              )
            }

            Row(
              modifier =
                Modifier.align(Alignment.TopStart)
                  .fillMaxWidth()
                  .windowInsetsPadding(
                    WindowInsets.statusBars
                      .union(WindowInsets.displayCutout)
                      .only(WindowInsetsSides.Top + WindowInsetsSides.Start)
                  )
                  .padding(horizontal = 12.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.45f),
                modifier =
                  Modifier.size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = viewModel::closeLiveCameraSearch),
              ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                  Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White,
                  )
                }
              }
              Text(
                text =
                  if (stripResults.isNotEmpty()) {
                    "Finding similar photos…"
                  } else {
                    "Point the camera at something to find similar photos"
                  },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
              )
              Spacer(modifier = Modifier.width(72.dp))
            }

            if (isSearching) {
              LinearProgressIndicator(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
              )
            }

            Column(
              modifier =
                Modifier.align(Alignment.CenterEnd)
                  .fillMaxHeight()
                  .windowInsetsPadding(
                    WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom)
                  )
                  .padding(horizontal = 16.dp, vertical = 20.dp),
              verticalArrangement = Arrangement.SpaceBetween,
              horizontalAlignment = Alignment.CenterHorizontally,
            ) {
              CameraSwitchButton(onClick = { useFrontCamera = !useFrontCamera })
              CaptureButton(
                isReady = captureController.isReady,
                isCapturing = captureController.isCapturing,
                onCapture = { capturePhoto() },
              )
              CameraPauseButton(
                isPaused = isPaused,
                onClick = viewModel::toggleCameraSearchPause,
              )
            }
          }
        }

        Box(
          modifier =
            Modifier.fillMaxHeight()
              .background(MaterialTheme.colorScheme.surfaceContainerLow)
              .windowInsetsPadding(
                WindowInsets.systemBars
                  .union(WindowInsets.displayCutout)
                  .only(WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End)
              )
        ) {
          Box(
            modifier = Modifier.width(140.dp).fillMaxHeight(),
            contentAlignment = Alignment.Center,
          ) {
            if (stripResults.isEmpty()) {
              Text(
                text = "Similar photos will appear here",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 12.dp),
              )
            } else {
              LazyColumn(
                state = carouselListState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
              ) {
                items(stripResults, contentType = { "camera-result" }) { match ->
                  CameraSearchResultTile(
                    match = match,
                    photoLibraryService = viewModel.photoLibraryService,
                    onClick = { openResultAsset(match.asset) },
                    modifier = Modifier.trackTileBounds(match.asset.id, 12.dp),
                  )
                }
              }
            }
          }
        }
      }
    } else {
      Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        // Header
        Row(
          modifier =
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          IconButton(onClick = viewModel::closeLiveCameraSearch) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
          Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(
                imageVector = Icons.Filled.PhotoCamera,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(20.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Search with camera",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
          }
          Spacer(modifier = Modifier.width(48.dp))
        }

        if (!hasCameraPermission) {
          Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            CameraPermissionPrompt(
              cameraPermanentlyDenied = cameraPermanentlyDenied,
              onRequestAccess = requestCameraAccess,
            )
          }
        } else {
          Box(modifier = Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            // The preview keeps moving while the strip is browsed; only analysis holds still.
            val analysisPaused = isPaused || stripHeld
            if (cameraOverlaySettled) {
              LiveCameraView(
                onBitmap = { bitmap, imageProxy ->
                  if (!analysisPaused) {
                    viewModel.processCameraFrame(bitmap)
                  } else {
                    bitmap.recycle()
                  }
                  imageProxy.close()
                },
                cameraSelector = cameraSelector,
                // The embedder downsizes to 960 anyway; a 720 analysis stream cuts the per-frame
                // bitmap/TGA cost roughly in half without hurting match quality.
                preferredSize = 720,
                isPaused = isPaused || viewerAssetId != null,
                skipFramesWhilePaused = true,
                shouldAnalyzeFrame = { !analysisPaused && viewModel.canAcceptCameraFrame() },
                onError = viewModel::closeLiveCameraSearch,
                fallBackToAvailableCamera = true,
                captureController = captureController,
                modifier = Modifier.fillMaxSize(),
              )
            }

            Box(
              modifier =
                Modifier.align(Alignment.TopCenter)
                  .fillMaxWidth()
                  .padding(top = 20.dp, start = 24.dp, end = 24.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text =
                  if (stripResults.isNotEmpty()) {
                    "Finding similar photos…"
                  } else {
                    "Point the camera at something to find similar photos"
                  },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                textAlign = TextAlign.Center,
              )
            }

            if (isSearching) {
              LinearProgressIndicator(
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
              )
            }

            // Pause, shutter, and switch-camera controls.
            Row(
              modifier =
                Modifier.align(Alignment.BottomCenter)
                  .fillMaxWidth()
                  .padding(horizontal = 24.dp, vertical = 20.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              CameraPauseButton(
                isPaused = isPaused,
                onClick = viewModel::toggleCameraSearchPause,
              )

              CaptureButton(
                isReady = captureController.isReady,
                isCapturing = captureController.isCapturing,
                onCapture = { capturePhoto() },
              )

              CameraSwitchButton(onClick = { useFrontCamera = !useFrontCamera })
            }
          }
        }

        // Results strip. Its background also covers the gesture bar; the 140 dp strip sits above it,
        // so the 116 dp tiles are never clipped by the inset.
        Box(
          modifier =
            Modifier.fillMaxWidth()
              .background(MaterialTheme.colorScheme.surfaceContainerLow)
              .navigationBarsPadding()
        ) {
          Box(
            modifier = Modifier.fillMaxWidth().height(140.dp),
            contentAlignment = Alignment.Center,
          ) {
            if (stripResults.isEmpty()) {
              Text(
                text = "Similar photos will appear here",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
              )
            } else {
              LazyRow(
                state = carouselListState,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
              ) {
                // Positional items: when the strip is refreshed at the start, index 0 shows the new
                // best match instead of anchoring an old tile and pushing better matches off-screen
                // left. Each tile reloads its own bitmap when the asset at its slot changes.
                items(stripResults, contentType = { "camera-result" }) { match ->
                  CameraSearchResultTile(
                    match = match,
                    photoLibraryService = viewModel.photoLibraryService,
                    onClick = { openResultAsset(match.asset) },
                    modifier = Modifier.trackTileBounds(match.asset.id, 12.dp),
                  )
                }
              }
            }
          }
        }
      }
    }

    val viewerId = viewerAssetId
    val resultAssets =
      if (viewerSnapshotAssets.isNotEmpty()) viewerSnapshotAssets
      else stripResults.map { it.asset }
    PredictiveBackOverlay(
      visible = viewerId != null && resultAssets.any { it.id == viewerId },
      motion = OverlayMotion.FadeThrough,
      onDismiss = { viewerAssetId = null },
      dismissImmediately = true,
      blockBackgroundTouches = false,
      originBounds = previewOrigin,
    ) {
      val contentId = viewerContentId
      if (contentId != null && resultAssets.any { it.id == contentId }) {
        MediaViewerScreen(
          items = remember(resultAssets) { resultAssets.map(PreviewItem::Media) },
          startItemId = contentId,
          photoLibraryService = viewModel.photoLibraryService,
          indexedIds = indexedIds,
          onDismiss = { viewerAssetId = null },
          onCurrentItemChanged = { id -> previewOrigin = tileBounds.originFor(id) },
          onFindSimilarMedia = { asset ->
            viewerAssetId = null
            viewModel.closeLiveCameraSearch()
            viewModel.searchSimilarImages(asset)
          },
        )
      }
    }
    }
  }
}

/** Shutter button between the pause and switch-camera controls. */
@Composable
private fun CaptureButton(isReady: Boolean, isCapturing: Boolean, onCapture: () -> Unit) {
  val canCapture = isReady && !isCapturing
  Box(
    modifier =
      Modifier.size(76.dp)
        .border(
          width = 3.dp,
          color = Color.White.copy(alpha = if (isReady) 0.95f else 0.4f),
          shape = CircleShape,
        )
        .clip(CircleShape)
        .background(Color.Black.copy(alpha = 0.18f))
        .clickable(
          enabled = canCapture,
          role = Role.Button,
          onClickLabel = "Capture photo",
          onClick = onCapture,
        ),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier =
        Modifier.size(58.dp)
          .clip(CircleShape)
          .background(Color.White.copy(alpha = if (canCapture) 1f else 0.45f)),
      contentAlignment = Alignment.Center,
    ) {
      if (isCapturing) {
        CircularProgressIndicator(
          color = Color.Black.copy(alpha = 0.7f),
          strokeWidth = 2.5.dp,
          modifier = Modifier.size(24.dp),
        )
      }
    }
  }
}

@Composable
private fun CameraPermissionPrompt(
  cameraPermanentlyDenied: Boolean,
  onRequestAccess: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    horizontalAlignment = Alignment.CenterHorizontally,
    modifier = modifier.padding(horizontal = 32.dp),
  ) {
    Text(
      text =
        if (cameraPermanentlyDenied) {
          "Camera access was denied. Enable it in Settings to search with your camera"
        } else {
          "Grant camera access to search with your camera"
        },
      style = MaterialTheme.typography.headlineSmall,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
      color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(24.dp))
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.clip(CircleShape).clickable(onClick = onRequestAccess),
    ) {
      Text(
        text = if (cameraPermanentlyDenied) "Open settings" else "Grant access",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
      )
    }
  }
}

@Composable
private fun CameraPauseButton(isPaused: Boolean, onClick: () -> Unit) {
  Surface(
    shape = CircleShape,
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
    shadowElevation = 4.dp,
    modifier = Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onClick),
  ) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Icon(
        imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
        contentDescription = if (isPaused) "Resume" else "Pause",
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.size(28.dp),
      )
    }
  }
}

@Composable
private fun CameraSwitchButton(onClick: () -> Unit) {
  Surface(
    shape = CircleShape,
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
    shadowElevation = 4.dp,
    modifier = Modifier.size(56.dp).clip(CircleShape).clickable(onClick = onClick),
  ) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Icon(
        imageVector = Icons.Default.Cameraswitch,
        contentDescription = "Switch camera",
        tint = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = Modifier.size(28.dp),
      )
    }
  }
}
