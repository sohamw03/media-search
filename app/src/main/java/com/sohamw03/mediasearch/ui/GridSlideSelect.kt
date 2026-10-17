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

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * Google-Photos-style slide selection for the media grids.
 *
 * Once selection mode is on, dragging a finger across the grid extends the selection along the
 * trail instead of scrolling it. The direction follows the tile the drag started on: starting on
 * an unselected photo selects everything it passes over, starting on a selected one deselects.
 * The same works straight out of the long-press that enters selection mode — without lifting the
 * finger, just slide. Near the top or bottom edge the grid auto-scrolls so long slides can reach
 * tiles that are off-screen. Plain taps and scrolls are untouched when selection mode is off.
 *
 * @param selectionMode whether the screen is currently in selection mode
 * @param selectedIds the current selection, used to pick the drag direction
 * @param onSetSelected idempotent callback that sets one photo's selected state
 */
@Composable
fun Modifier.gridSlideSelect(
  gridState: LazyGridState,
  selectionMode: Boolean,
  selectedIds: Set<String>,
  onSetSelected: (String, Boolean) -> Unit,
): Modifier {
  val latestSelectionMode by rememberUpdatedState(selectionMode)
  val latestSelectedIds by rememberUpdatedState(selectedIds)
  val latestOnSetSelected by rememberUpdatedState(onSetSelected)
  val density = LocalDensity.current
  val edgeZonePx = with(density) { EdgeZone.toPx() }
  val maxStepPx = with(density) { MaxScrollStep.toPx() }

  var session by remember { mutableStateOf<SlideSelectSession?>(null) }

  // While a slide is in progress, keep the tile under the finger in step with the selection and
  // auto-scroll when the finger hovers near an edge (re-picking the tile as the grid moves).
  LaunchedEffect(session != null) {
    if (session == null) return@LaunchedEffect
    while (true) {
      val active = session ?: break
      gridState.setSelectionAt(active.position, active.selecting, latestOnSetSelected)
      val viewportHeight = gridState.layoutInfo.viewportSize.height.toFloat()
      if (viewportHeight > 0f) {
        val overshoot =
          when {
            active.position.y < edgeZonePx -> active.position.y - edgeZonePx
            active.position.y > viewportHeight - edgeZonePx ->
              active.position.y - (viewportHeight - edgeZonePx)
            else -> 0f
          }
        if (overshoot != 0f) {
          gridState.scrollBy(maxStepPx * (overshoot / edgeZonePx).coerceIn(-1f, 1f))
          gridState.setSelectionAt(active.position, active.selecting, latestOnSetSelected)
        }
      }
      withFrameNanos {}
    }
  }

  return this.pointerInput(Unit) {
    try {
      awaitEachGesture {
        // Watch every press in the preview pass so a slide can take over before the grid's own
        // scrolling starts, without disturbing taps or long-presses along the way.
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val startId = gridState.itemKeyAt(down.position) as? String ?: return@awaitEachGesture
        val selecting = startId !in latestSelectedIds

        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          val change = event.changes.firstOrNull { it.id == down.id } ?: break
          if (!change.pressed) break
          val active = session
          if (active == null) {
            val isDrag = (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            if (isDrag && latestSelectionMode) {
              session = SlideSelectSession(position = change.position, selecting = selecting)
              change.consume()
            }
          } else {
            session = active.copy(position = change.position)
            change.consume()
          }
        }
      }
    } finally {
      session = null
    }
  }
}

private data class SlideSelectSession(val position: Offset, val selecting: Boolean)

/** Key (asset id) of the grid item whose bounds contain [position], or null in the gaps. */
private fun LazyGridState.itemKeyAt(position: Offset): Any? {
  val x = position.x
  val y = position.y
  return layoutInfo.visibleItemsInfo
    .firstOrNull { item ->
      x >= item.offset.x &&
        x < item.offset.x + item.size.width &&
        y >= item.offset.y &&
        y < item.offset.y + item.size.height
    }
    ?.key
}

private fun LazyGridState.setSelectionAt(
  position: Offset,
  selecting: Boolean,
  onSetSelected: (String, Boolean) -> Unit,
) {
  val id = itemKeyAt(position) as? String ?: return
  onSetSelected(id, selecting)
}

private val EdgeZone = 72.dp
private val MaxScrollStep = 12.dp
