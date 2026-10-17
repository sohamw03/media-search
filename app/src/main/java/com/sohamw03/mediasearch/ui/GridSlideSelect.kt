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
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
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
 * Google-Photos-style drag-to-select for the media grids.
 *
 * Once selection mode is on, dragging across the grid selects the run of photos from the tile the
 * drag started on to the tile under the finger; dragging back trims the run again. Starting on an
 * already-selected photo removes the run instead. The long-press that enters selection mode can
 * flow straight into the drag without lifting the finger, and the grid auto-scrolls while the
 * finger hovers near an edge. Taps and normal scrolling are untouched while selection mode is off.
 *
 * Every frame recomputes the run as `base +/- range`, from a snapshot of the selection taken when
 * the drag began, and only applies the ids that entered or left the run since the previous frame.
 * That keeps the gesture idempotent and self-correcting, and lets it stay robust while the list
 * changes under it (indexing updates, auto-scroll). The session lives exactly as long as the
 * gesture and is dropped the moment the gesture ends or selection mode turns off, so nothing can
 * keep steering the selection after the finger lifts or the user backs out.
 *
 * @param selectionMode whether the screen is currently in selection mode
 * @param selectedIds the current selection; each drag anchors on a snapshot of it
 * @param onSetSelected batch-applies ids in one of the two states; must be idempotent
 */
@Composable
fun Modifier.gridSlideSelect(
  gridState: LazyGridState,
  selectionMode: Boolean,
  selectedIds: Set<String>,
  onSetSelected: (Collection<String>, Boolean) -> Unit,
): Modifier {
  val latestSelectionMode by rememberUpdatedState(selectionMode)
  val latestSelectedIds by rememberUpdatedState(selectedIds)
  val latestOnSetSelected by rememberUpdatedState(onSetSelected)
  val density = LocalDensity.current
  val edgeZonePx = with(density) { EdgeZone.toPx() }
  val maxStepPx = with(density) { MaxScrollStep.toPx() }

  var session by remember { mutableStateOf<SlideSelectSession?>(null) }

  // While a slide is in progress, keep the selected run in step with the finger, auto-scrolling
  // when the finger hovers near an edge (the run is re-picked as the grid moves under it).
  LaunchedEffect(session != null) {
    if (session == null) return@LaunchedEffect
    while (true) {
      val active = session ?: break
      if (!latestSelectionMode) {
        // Selection ended (back, trash, a tap on the last photo...) - stop steering for good.
        session = null
        break
      }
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
        }
      }
      applySlideRange(gridState, active, latestOnSetSelected)
      withFrameNanos {}
    }
  }

  return this.pointerInput(Unit) {
    try {
      awaitEachGesture {
        // Watch presses in the preview pass so a slide can take over before the grid's own
        // scrolling does, without disturbing taps or long-presses along the way.
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val start = gridState.itemAt(down.position) ?: return@awaitEachGesture
        val startId = start.key as? String ?: return@awaitEachGesture
        val selecting = startId !in latestSelectedIds

        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          val change = event.changes.firstOrNull { it.id == down.id } ?: break
          if (!change.pressed) {
            session?.position = change.position
            break
          }
          val active = session
          if (active == null) {
            val isDrag =
              (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            if (isDrag && latestSelectionMode) {
              session =
                SlideSelectSession(
                  selecting = selecting,
                  position = change.position,
                  anchorIndex = start.index,
                  anchorKey = start.key,
                  base = latestSelectedIds,
                )
              change.consume()
            }
          } else {
            if (!latestSelectionMode) {
              // Selection mode ended mid-drag; stop steering the selection.
              session = null
              break
            }
            active.position = change.position
            change.consume()
          }
        }

        // The gesture is over: settle the final run, then drop the session. awaitEachGesture()
        // keeps looping for the next gesture, so this cleanup must happen here, once per gesture.
        session?.let { applySlideRange(gridState, it, latestOnSetSelected) }
        session = null
      }
    } finally {
      session = null
    }
  }
}

/** One drag-to-select gesture. Lives only while the finger is down. */
private class SlideSelectSession(
  val selecting: Boolean,
  var position: Offset,
  var anchorIndex: Int,
  val anchorKey: Any,
  val base: Set<String>,
) {
  /** Ids currently force-selected (or force-cleared) by the slide, excluding [base]. */
  val applied = mutableSetOf<String>()
}

/**
 * Applies the run between the session's anchor and the photo under the finger. Only the ids that
 * entered or left the run since the previous call are touched, so calling this on every frame (and
 * once more when the gesture ends) is cheap and idempotent.
 */
private fun applySlideRange(
  gridState: LazyGridState,
  session: SlideSelectSession,
  onSetSelected: (Collection<String>, Boolean) -> Unit,
) {
  val items = gridState.layoutInfo.visibleItemsInfo
  if (items.isEmpty()) return

  // Item indices are stable within one list; refresh the anchor's index if it is visible.
  items.firstOrNull { it.key == session.anchorKey }?.let { session.anchorIndex = it.index }
  val current =
    gridState.itemAt(session.position) ?: items.minByOrNull { it.distanceSquaredTo(session.position) }
  if (current == null) return

  val first = minOf(session.anchorIndex, current.index)
  val last = maxOf(session.anchorIndex, current.index)
  val range = items.filter { it.index in first..last }.mapNotNull { it.key as? String }.toSet()
  // Only ids that actually change state are tracked; the rest of the run matches [base] already.
  val relevant = if (session.selecting) range - session.base else range.intersect(session.base)
  val entering = relevant - session.applied
  val leaving = session.applied - relevant
  if (entering.isNotEmpty()) onSetSelected(entering, session.selecting)
  if (leaving.isNotEmpty()) onSetSelected(leaving, !session.selecting)
  session.applied.clear()
  session.applied.addAll(relevant)
}

/** Visible item whose bounds contain [position], or null when the finger is in a gap. */
private fun LazyGridState.itemAt(position: Offset): LazyGridItemInfo? {
  val x = position.x
  val y = position.y
  return layoutInfo.visibleItemsInfo.firstOrNull { item ->
    x >= item.offset.x &&
      x < item.offset.x + item.size.width &&
      y >= item.offset.y &&
      y < item.offset.y + item.size.height
  }
}

private fun LazyGridItemInfo.distanceSquaredTo(position: Offset): Float {
  val dx = position.x - (offset.x + size.width / 2f)
  val dy = position.y - (offset.y + size.height / 2f)
  return dx * dx + dy * dy
}

private val EdgeZone = 72.dp
private val MaxScrollStep = 12.dp
