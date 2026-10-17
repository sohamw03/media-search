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

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** How fullscreen overlays slide in and out. */
enum class OverlayMotion {
  /** Android's standard forward navigation: the page slides in from the trailing edge. */
  FromEnd,
  /** Sheets and camera-style surfaces: rise from the bottom. */
  FromBottom,
  /** Detail content: settles in with a fade and scale while the layer below stays put. */
  FadeThrough,
}

/**
 * Fullscreen overlay with Android 14+ predictive back.
 *
 * While the user drags the back gesture the overlay follows the finger (the "peek"), and letting
 * go either commits the dismissal — finishing the exit animation and then calling [onDismiss], so
 * the content stays composed all the way out — or springs back into place.
 */
@Composable
fun PredictiveBackOverlay(
  visible: Boolean,
  motion: OverlayMotion,
  onDismiss: () -> Unit,
  content: @Composable () -> Unit,
) {
  var rendered by remember { mutableStateOf(false) }
  val progress = remember { Animatable(1f) }
  val scope = rememberCoroutineScope()

  LaunchedEffect(visible) {
    if (visible) {
      rendered = true
      progress.animateTo(0f, tween(durationMillis = EnterMillis, easing = FastOutSlowInEasing))
    } else if (rendered) {
      progress.animateTo(1f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
      rendered = false
    }
  }

  if (rendered) {
    PredictiveBackHandler(enabled = visible) { events ->
      try {
        events.collect { event -> progress.snapTo(event.progress.coerceIn(0f, 1f)) }
        // Gesture completed: finish the exit here, then let the caller drop the overlay.
        progress.animateTo(1f, tween(durationMillis = CommitMillis, easing = FastOutSlowInEasing))
        onDismiss()
      } catch (cancelled: CancellationException) {
        // Gesture cancelled: settle back to the fully open position. This runs in a scope that
        // outlives the cancelled handler coroutine.
        scope.launch {
          progress.animateTo(0f, tween(durationMillis = SettleMillis, easing = FastOutSlowInEasing))
        }
        throw cancelled
      }
    }

    Box(
      modifier =
        Modifier.fillMaxSize().graphicsLayer {
          when (motion) {
            OverlayMotion.FromEnd -> {
              translationX = progress.value * size.width
              alpha = 1f - 0.25f * progress.value
            }
            OverlayMotion.FromBottom -> {
              translationY = progress.value * size.height
              alpha = 1f - 0.35f * progress.value
            }
            OverlayMotion.FadeThrough -> {
              alpha = 1f - progress.value
              scaleX = 1f - 0.06f * progress.value
              scaleY = 1f - 0.06f * progress.value
            }
          }
        },
    ) {
      content()
    }
  }
}

private const val EnterMillis = 340
private const val ExitMillis = 260
private const val CommitMillis = 180
private const val SettleMillis = 280
