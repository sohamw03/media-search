package com.sohamw03.mediasearch.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollIndicatorState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * A 2 dp overlay cue for long pages: one rounded thumb, no track.
 *
 * It fades in only while the content is moving and fades out again shortly after it stops, so it
 * never competes with the page. Purely visual: no hit target, not draggable, and no gesture
 * handling, which keeps it clear of the system back gesture.
 *
 * Apply it *before* the scroll modifier (or the size-setting modifier) so it measures the viewport
 * rather than the scrollable content, e.g. `Modifier.fillMaxSize().minusculeScrollbar(state)
 * .verticalScroll(state)`.
 */
@Composable
fun Modifier.minusculeScrollbar(state: ScrollState): Modifier =
  minusculeScrollbar(indicator = state.scrollIndicatorState, scrolling = state.isScrollInProgress)

/** Grid overload: [LazyGridState] reports the same indicator state, with an estimated content size. */
@Composable
fun Modifier.minusculeScrollbar(state: LazyGridState): Modifier =
  minusculeScrollbar(indicator = state.scrollIndicatorState, scrolling = state.isScrollInProgress)

/** List overload: [LazyListState] reports the same indicator state, with an estimated content size. */
@Composable
fun Modifier.minusculeScrollbar(state: LazyListState): Modifier =
  minusculeScrollbar(indicator = state.scrollIndicatorState, scrolling = state.isScrollInProgress)

@Composable
private fun Modifier.minusculeScrollbar(
  indicator: ScrollIndicatorState?,
  scrolling: Boolean,
): Modifier {
  val alpha by animateFloatAsState(
    targetValue = if (scrolling) 1f else 0f,
    animationSpec =
      if (scrolling) {
        tween(durationMillis = 120)
      } else {
        tween(durationMillis = 400, delayMillis = 500)
      },
    label = "minusculeScrollbarAlpha",
  )
  if (indicator == null || alpha <= 0.01f) return this

  val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f * alpha)

  return drawWithContent {
    drawContent()

    val content = indicator.contentSize
    val viewport = indicator.viewportSize
    // Lazy layouts report Int.MAX_VALUE until they have measured their content.
    if (viewport <= 0 || content == Int.MAX_VALUE || content <= viewport) return@drawWithContent

    val barWidth = 2.dp.toPx()
    val edgeInset = 3.dp.toPx()
    val verticalInset = 8.dp.toPx()
    val track = size.height - verticalInset * 2
    if (track <= 0f) return@drawWithContent

    val thumbHeight = (track * viewport / content).coerceIn(40.dp.toPx().coerceAtMost(track), track)
    val fraction = (indicator.scrollOffset.toFloat() / (content - viewport)).coerceIn(0f, 1f)
    val x = if (layoutDirection == LayoutDirection.Rtl) edgeInset else size.width - edgeInset - barWidth

    drawRoundRect(
      color = color,
      topLeft = Offset(x, verticalInset + (track - thumbHeight) * fraction),
      size = Size(barWidth, thumbHeight),
      cornerRadius = CornerRadius(barWidth / 2f),
    )
  }
}
