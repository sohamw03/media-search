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
 * Matching the stock gallery: a plain swipe always scrolls, even while items are selected. Only a
 * long press starts a slide - the pressed tile becomes selected (whether it already was or not),
 * and dragging from there extends the selected run to the tile under the finger. Dragging back
 * trims the items this gesture added, so a slide never clears a selection that was already there.
 * The long press used to enter selection mode can flow straight into the drag without lifting the
 * finger, and the grid auto-scrolls while the finger hovers near an edge.
 *
 * The run is computed from the full ordered key list given to `items(...)`, not from the items that
 * happen to be on screen. That matters while auto-scrolling: tiles leave the viewport, and a
 * visible-only run would silently deselect them (including the anchor) as they scroll away.
 *
 * A new tile is accepted only after the finger is a few dp inside it. The inset keeps a finger
 * resting on a tile boundary from flipping the run back and forth, and a finger in the spacing
 * between tiles keeps the previous tile instead of finding a "nearest" one. The run is recomputed
 * only when the focused tile actually changes, so an idle frame costs nothing.
 *
 * @param selectionMode whether the screen is currently in selection mode
 * @param selectedIds the current selection; each slide anchors on a snapshot of it
 * @param itemKeys the ids of every item in the grid, in the same order as the `items(...)` call
 * @param onSetSelected batch-applies ids in one of the two states; must be idempotent
 */
@Composable
fun Modifier.gridSlideSelect(
  gridState: LazyGridState,
  selectionMode: Boolean,
  selectedIds: Set<String>,
  itemKeys: List<String>,
  onSetSelected: (Collection<String>, Boolean) -> Unit,
): Modifier {
  val latestSelectionMode by rememberUpdatedState(selectionMode)
  val latestSelectedIds by rememberUpdatedState(selectedIds)
  val latestItemKeys by rememberUpdatedState(itemKeys)
  val latestOnSetSelected by rememberUpdatedState(onSetSelected)
  // Full-span header items live in the same grid but not in [itemKeys], so grid item indices no
  // longer line up with the key list. Resolve every hit through its key instead. For a grid of
  // tiles only, this map is the identity and the behaviour is unchanged.
  val indexByKey = remember(itemKeys) { itemKeys.withIndex().associate { it.value to it.index } }
  val latestIndexByKey by rememberUpdatedState(indexByKey)
  val density = LocalDensity.current
  val edgeZonePx = with(density) { EdgeZone.toPx() }
  val maxStepPx = with(density) { MaxScrollStep.toPx() }
  val entryInsetPx = with(density) { TileEntryInset.toPx() }

  var session by remember { mutableStateOf<SlideSelectSession?>(null) }

  // While a slide is in progress, keep the selected run in step with the finger, auto-scrolling
  // when the finger has moved towards an edge (the run is re-picked as the grid moves under it).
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
      if (viewportHeight > 0f && active.dragging) {
        val position = active.position
        // Only scroll when the finger moved towards that edge after the long press. Otherwise a
        // hold on a bottom-row tile (already inside the edge zone) would scroll on any drift.
        val towardsEdge =
          (position.y < edgeZonePx && position.y < active.startPosition.y) ||
            (position.y > viewportHeight - edgeZonePx && position.y > active.startPosition.y)
        if (towardsEdge) {
          val overshoot =
            when {
              position.y < edgeZonePx -> position.y - edgeZonePx
              else -> position.y - (viewportHeight - edgeZonePx)
            }
          gridState.scrollBy(maxStepPx * (overshoot / edgeZonePx).coerceIn(-1f, 1f))
        }
      }
      applySlideRange(
        gridState,
        active,
        latestItemKeys,
        latestIndexByKey,
        entryInsetPx,
        latestOnSetSelected,
      )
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
        val startIndex = latestIndexByKey[startId] ?: return@awaitEachGesture
        // Snapshot before the long press selects anything: only ids added by this gesture are
        // trimmed when the finger drags back.
        val base = latestSelectedIds
        var longPressReached = false

        while (true) {
          val event = awaitPointerEvent(PointerEventPass.Initial)
          val change = event.changes.firstOrNull { it.id == down.id } ?: break
          if (!change.pressed) {
            session?.position = change.position
            break
          }
          val active = session
          if (active == null) {
            val moved = (change.position - down.position).getDistance()
            if (!longPressReached) {
              // Check the hold time before the movement. A still finger emits no pointer events
              // at all, so the first event after a long press is already a large move; comparing
              // distance first would misread that as an ordinary swipe and cancel the slide.
              if (change.uptimeMillis - down.uptimeMillis >=
                viewConfiguration.longPressTimeoutMillis
              ) {
                longPressReached = true
              } else if (moved > viewConfiguration.touchSlop) {
                // A normal swipe. Leave the events alone so the grid scrolls, and stop watching:
                // sliding requires a long press, never a bare drag.
                break
              }
            }
            if (longPressReached) {
              if (!latestSelectionMode) {
                // The tile's own long press is turning selection mode on; pick the slide up on
                // the next event so the anchor is already selected.
                continue
              }
              // Long press inside selection mode: the pressed tile joins the selection, and the
              // drag from here extends the run. Idempotent, so a tile that was already selected
              // is left alone.
              latestOnSetSelected(listOf(startId), true)
              session =
                SlideSelectSession(
                  position = change.position,
                  startPosition = change.position,
                  anchorIndex = startIndex,
                  anchorKey = start.key,
                  focusIndex = startIndex,
                  base = base,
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
            if (!active.dragging &&
              (change.position - active.startPosition).getDistance() > viewConfiguration.touchSlop
            ) {
              // Actual movement after the hold enables edge auto-scroll, but the selection run
              // itself advances only when a different tile is under the finger.
              active.dragging = true
            }
            change.consume()
          }
        }

        // The gesture is over: settle the final run, then drop the session. awaitEachGesture()
        // keeps looping for the next gesture, so this cleanup must happen here, once per gesture.
        session?.let {
          applySlideRange(
            gridState,
            it,
            latestItemKeys,
            latestIndexByKey,
            entryInsetPx,
            latestOnSetSelected,
          )
        }
        session = null
      }
    } finally {
      session = null
    }
  }
}

/** One drag-to-select gesture. Lives only while the finger is down. */
private class SlideSelectSession(
  var position: Offset,
  val startPosition: Offset,
  var anchorIndex: Int,
  val anchorKey: Any,
  var focusIndex: Int,
  val base: Set<String>,
) {
  /** True once the finger has actually moved after the long press (enables auto-scroll). */
  var dragging = false

  /** Ids selected by this slide, excluding [base]. */
  val applied = mutableSetOf<String>()

  /** The focus and anchor the current [applied] set was built for. */
  var appliedFocusIndex = -1
  var appliedAnchorIndex = -1
}

/**
 * Applies the run between the session's anchor and the tile under the finger. Only the ids that
 * entered or left the run since the previous call are touched, so calling this on every frame (and
 * once more when the gesture ends) is cheap and idempotent. The run only ever adds: items that were
 * already selected when the finger went down are never cleared by a slide.
 */
private fun applySlideRange(
  gridState: LazyGridState,
  session: SlideSelectSession,
  itemKeys: List<String>,
  indexByKey: Map<String, Int>,
  entryInsetPx: Float,
  onSetSelected: (Collection<String>, Boolean) -> Unit,
) {
  if (itemKeys.isEmpty()) return

  // Item keys are stable, but their positions shift if the list changes under the gesture.
  if (itemKeys.getOrNull(session.anchorIndex) != session.anchorKey) {
    val movedAnchor = itemKeys.indexOfFirst { it == session.anchorKey }
    if (movedAnchor < 0) return
    session.anchorIndex = movedAnchor
  }

  val focus =
    resolveFocusIndex(gridState, session.position, session.focusIndex, entryInsetPx, indexByKey)
      ?: return
  session.focusIndex = focus
  if (focus == session.appliedFocusIndex && session.anchorIndex == session.appliedAnchorIndex) {
    return
  }

  val anchor = session.anchorIndex.coerceIn(0, itemKeys.lastIndex)
  val current = focus.coerceIn(0, itemKeys.lastIndex)
  val first = minOf(anchor, current)
  val last = maxOf(anchor, current)
  // Ids that already matched [base] need no work; only the ones this slide changes are tracked.
  val relevant = HashSet<String>(last - first + 1)
  for (index in first..last) {
    val key = itemKeys[index]
    if (key !in session.base) relevant.add(key)
  }
  val entering = relevant - session.applied
  val leaving = session.applied - relevant
  if (entering.isNotEmpty()) onSetSelected(entering, true)
  if (leaving.isNotEmpty()) onSetSelected(leaving, false)
  session.applied.clear()
  session.applied.addAll(relevant)
  session.appliedFocusIndex = focus
  session.appliedAnchorIndex = session.anchorIndex
}

/**
 * Index of the tile the run should reach for [position].
 *
 * A tile different from [previousIndex] is accepted only once the finger is [entryInsetPx] inside
 * it; before that the previous tile is kept. A finger in the spacing between tiles also keeps the
 * previous tile. Above or below the rows (the grid's content padding, or a full-span header) it
 * clamps to the first or last visible row so edge auto-scroll cannot freeze the run while no tile
 * is under the finger.
 */
private fun resolveFocusIndex(
  gridState: LazyGridState,
  position: Offset,
  previousIndex: Int,
  entryInsetPx: Float,
  indexByKey: Map<String, Int>,
): Int? {
  val items = gridState.layoutInfo.visibleItemsInfo
  if (items.isEmpty()) return null

  val hit = gridState.itemAt(position)
  if (hit != null) {
    val hitIndex = indexByKey[hit.key as? String] ?: return previousIndex.takeIf { it >= 0 }
    if (hitIndex == previousIndex || previousIndex < 0) return hitIndex
    val insetX = minOf(entryInsetPx, hit.size.width / 3f)
    val insetY = minOf(entryInsetPx, hit.size.height / 3f)
    val inside =
      position.x >= hit.offset.x + insetX &&
        position.x < hit.offset.x + hit.size.width - insetX &&
        position.y >= hit.offset.y + insetY &&
        position.y < hit.offset.y + hit.size.height - insetY
    return if (inside) hitIndex else previousIndex
  }

  // Headers share the grid but not the key list; clamp to the first and last *tile* instead of
  // the first and last grid item.
  var firstTile: Pair<LazyGridItemInfo, Int>? = null
  var lastTile: Pair<LazyGridItemInfo, Int>? = null
  for (item in items) {
    val index = indexByKey[item.key as? String] ?: continue
    if (firstTile == null) firstTile = item to index
    lastTile = item to index
  }
  val first = firstTile ?: return previousIndex.takeIf { it >= 0 }
  if (position.y < first.first.offset.y) return first.second
  val last = lastTile ?: return previousIndex.takeIf { it >= 0 }
  if (position.y >= last.first.offset.y + last.first.size.height) return last.second
  // Side padding or the gap between rows: keep the tile the finger was last inside.
  return previousIndex.takeIf { it >= 0 }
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

private val EdgeZone = 72.dp
private val MaxScrollStep = 12.dp

/** How far the finger must be inside a new tile before the run follows it. */
private val TileEntryInset = 4.dp
