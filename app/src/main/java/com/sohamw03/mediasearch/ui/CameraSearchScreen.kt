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
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

/**
 * Fullscreen live camera search: frames are embedded on the fly and matched against the index,
 * with the top hits shown in a carousel at the bottom.
 */
@Composable
fun CameraSearchScreen(viewModel: MediaSearchViewModel) {
  val context = LocalContext.current
  val focusManager = LocalFocusManager.current
  var cameraSelector by remember { mutableStateOf(CameraSelector.DEFAULT_BACK_CAMERA) }
  var hasCameraPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    )
  }
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasCameraPermission = granted
    }

  val isPaused by viewModel.isCameraSearchPaused.collectAsState()
  val results by viewModel.cameraSearchResults.collectAsState()
  val isSearching by viewModel.isCameraSearching.collectAsState()
  val carouselListState = rememberLazyListState()
  var viewerAssetId by remember { mutableStateOf<String?>(null) }

  // Latched so the viewer keeps its photo while it animates out.
  var viewerContentId by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(results) {
    if (results.isNotEmpty()) {
      carouselListState.scrollToItem(0)
    }
  }

  Box(modifier = Modifier.fillMaxSize()) {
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
      // Camera permission request content.
      Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          modifier = Modifier.padding(horizontal = 32.dp),
        ) {
          Text(
            text = "Grant camera access to search with your camera",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Spacer(modifier = Modifier.height(24.dp))
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            modifier =
              Modifier.clickable {
                permissionLauncher.launch(Manifest.permission.CAMERA)
              },
          ) {
            Text(
              text = "Grant access",
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onPrimary,
              modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp),
            )
          }
        }
      }
    } else {
      Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        LiveCameraView(
          onBitmap = { bitmap, imageProxy ->
            if (!isPaused) {
              viewModel.processCameraFrame(bitmap)
            }
            imageProxy.close()
          },
          cameraSelector = cameraSelector,
          preferredSize = 1080,
          isPaused = isPaused,
          onError = viewModel::closeLiveCameraSearch,
          fallBackToAvailableCamera = true,
          modifier = Modifier.fillMaxSize(),
        )

        Box(
          modifier =
            Modifier.align(Alignment.TopCenter)
              .fillMaxWidth()
              .padding(top = 20.dp, start = 24.dp, end = 24.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text =
              if (results.isNotEmpty()) {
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

        // Pause / switch camera controls.
        Row(
          modifier =
            Modifier.align(Alignment.BottomCenter)
              .fillMaxWidth()
              .padding(horizontal = 24.dp, vertical = 20.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
            shadowElevation = 4.dp,
            modifier =
              Modifier.size(56.dp).clickable { viewModel.toggleCameraSearchPause() },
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

          Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.9f),
            shadowElevation = 4.dp,
            modifier =
              Modifier.size(56.dp).clickable {
                cameraSelector =
                  if (cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                  } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                  }
              },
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
      }
    }

    // Results strip.
    Box(
      modifier =
        Modifier.fillMaxWidth()
          .height(140.dp)
          .background(MaterialTheme.colorScheme.surfaceContainerLow),
      contentAlignment = Alignment.Center,
    ) {
      if (results.isEmpty()) {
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
          items(results.distinctBy { it.asset.id }, key = { it.asset.id }) { match ->
            CameraSearchResultTile(
              match = match,
              photoLibraryService = viewModel.photoLibraryService,
              onClick = {
                focusManager.clearFocus()
                viewerContentId = match.asset.id
                viewerAssetId = match.asset.id
              },
            )
          }
        }
      }
    }
  }

    val viewerId = viewerAssetId
    val resultAssets = results.map { it.asset }.distinctBy { it.id }
    PredictiveBackOverlay(
      visible = viewerId != null && resultAssets.any { it.id == viewerId },
      motion = OverlayMotion.FadeThrough,
      onDismiss = { viewerAssetId = null },
    ) {
      val contentId = viewerContentId
      if (contentId != null && resultAssets.any { it.id == contentId }) {
        MediaViewerScreen(
          assets = resultAssets,
          startAssetId = contentId,
          photoLibraryService = viewModel.photoLibraryService,
          onDismiss = { viewerAssetId = null },
          onFindSimilar = { asset ->
            viewerAssetId = null
            viewModel.closeLiveCameraSearch()
            viewModel.searchSimilarImages(asset)
          },
        )
      }
    }
  }
}
