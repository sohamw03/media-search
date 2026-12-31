package com.sohamw03.mediasearch.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

enum class OverlayMotion {
  FromEnd,
  FromBottom,
  FadeThrough,
}

data class TileOrigin(val rect: Rect, val cornerRadiusPx: Float)

@Stable
class TileBoundsRegistry {
  private val entries = HashMap<String, Pair<LayoutCoordinates, Float>>()

  fun update(id: String, coordinates: LayoutCoordinates, cornerRadiusPx: Float) {
    entries[id] = coordinates to cornerRadiusPx
  }

  fun remove(id: String) {
    entries.remove(id)
  }

  fun originFor(id: String): TileOrigin? {
    val (coords, radius) = entries[id] ?: return null
    if (!coords.isAttached) return null
    val rect = coords.boundsInRoot()
    if (rect.width <= 0f || rect.height <= 0f) return null
    return TileOrigin(rect, radius)
  }
}

val LocalTileBoundsRegistry = staticCompositionLocalOf<TileBoundsRegistry?> { null }

val LocalOverlayDismissing = staticCompositionLocalOf { false }

@Composable
fun Modifier.trackTileBounds(id: String, cornerRadius: Dp): Modifier {
  val registry = LocalTileBoundsRegistry.current ?: return this
  val cornerPx = with(LocalDensity.current) { cornerRadius.toPx() }
  DisposableEffect(registry, id) { onDispose { registry.remove(id) } }
  return onGloballyPositioned { registry.update(id, it, cornerPx) }
}

private data class LerpRoundRectShape(
  val left: Float,
  val top: Float,
  val right: Float,
  val bottom: Float,
  val radius: Float,
) : Shape {
  override fun createOutline(
    size: Size,
    layoutDirection: LayoutDirection,
    density: Density,
  ): Outline = Outline.Rounded(RoundRect(left, top, right, bottom, CornerRadius(radius, radius)))
}

private fun Modifier.overlayMotionLayer(
  motion: OverlayMotion,
  progress: Animatable<Float, *>,
  exitAlpha: () -> Float = { 1f },
): Modifier = graphicsLayer {
  val p = progress.value
  val fade = exitAlpha()
  when (motion) {
    OverlayMotion.FromEnd -> {
      translationX = p * size.width
      alpha = (1f - 0.25f * p) * fade
    }
    OverlayMotion.FromBottom -> {
      translationY = p * size.height
      alpha = (1f - 0.35f * p) * fade
    }
    OverlayMotion.FadeThrough -> {
      alpha = (1f - p) * fade
      scaleX = 1f - 0.06f * p
      scaleY = 1f - 0.06f * p
    }
  }
}

@Composable
private fun OverlayPredictiveBackHandler(
  enabled: Boolean,
  progress: Animatable<Float, *>,
  onDismiss: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  PredictiveBackHandler(enabled = enabled) { events ->
    try {
      events.collect { event -> progress.snapTo(event.progress.coerceIn(0f, 1f)) }
      progress.animateTo(1f, tween(durationMillis = CommitMillis, easing = FastOutSlowInEasing))
      onDismiss()
    } catch (cancelled: CancellationException) {
      scope.launch {
        progress.animateTo(0f, tween(durationMillis = SettleMillis, easing = FastOutSlowInEasing))
      }
      throw cancelled
    }
  }
}

@Composable
fun ReplacingPage(
  visible: Boolean,
  motion: OverlayMotion,
  onDismiss: () -> Unit,
  background: @Composable () -> Unit,
  content: @Composable () -> Unit,
) {
  var pageRendered by remember { mutableStateOf(false) }
  var backgroundVisible by remember { mutableStateOf(true) }
  val progress = remember { Animatable(1f) }

  LaunchedEffect(visible) {
    if (visible) {
      pageRendered = true
      progress.animateTo(0f, tween(durationMillis = EnterMillis, easing = FastOutSlowInEasing))
      backgroundVisible = false
    } else if (pageRendered) {
      backgroundVisible = true
      progress.animateTo(1f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
      pageRendered = false
    } else {
      backgroundVisible = true
    }
  }

  Box(modifier = Modifier.fillMaxSize()) {
    if (backgroundVisible) {
      background()
    }
    if (pageRendered) {
      OverlayPredictiveBackHandler(visible, progress, onDismiss)

      val barrier =
        if (backgroundVisible) {
          Modifier.pointerInput(Unit) {
            awaitEachGesture {
              while (true) {
                awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
              }
            }
          }
        } else {
          Modifier
        }
      Box(modifier = Modifier.fillMaxSize().then(barrier)) {
        Box(modifier = Modifier.fillMaxSize().overlayMotionLayer(motion, progress)) {
          content()
        }
      }
    }
  }
}

@Composable
fun PredictiveBackOverlay(
  visible: Boolean,
  motion: OverlayMotion,
  onDismiss: () -> Unit,
  dismissImmediately: Boolean = false,
  blockBackgroundTouches: Boolean = true,
  originBounds: TileOrigin? = null,
  content: @Composable () -> Unit,
) {
  var rendered by remember { mutableStateOf(false) }
  var dismissing by remember { mutableStateOf(false) }
  val progress = remember { Animatable(1f) }
  val dismissAlpha = remember { Animatable(1f) }
  val revealOrigin = if (motion == OverlayMotion.FadeThrough) originBounds else null

  LaunchedEffect(visible) {
    if (visible) {
      if (!rendered) {
        progress.snapTo(1f)
        rendered = true
        withFrameNanos { }
      }
      dismissing = false
      dismissAlpha.snapTo(1f)
      progress.animateTo(0f, tween(durationMillis = EnterMillis, easing = FastOutSlowInEasing))
    } else if (rendered) {
      if (dismissImmediately) {
        dismissing = true
        withFrameNanos { }
        if (revealOrigin != null) {
          progress.animateTo(1f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
        } else {
          dismissAlpha.animateTo(0f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
        }
        rendered = false
        dismissing = false
      } else {
        progress.animateTo(1f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
        rendered = false
      }
    }
  }

  if (rendered) {
    OverlayPredictiveBackHandler(visible, progress, onDismiss)

    val barrier =
      if (visible && blockBackgroundTouches) {
        Modifier.pointerInput(Unit) { detectTapGestures { } }
      } else {
        Modifier
      }

    val layerModifier =
      if (revealOrigin != null) {
        Modifier.fillMaxSize()
          .graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            val t = 1f - p
            val exitAlpha = if (dismissImmediately) dismissAlpha.value else 1f
            alpha = (1f - p * p * p).coerceIn(0f, 1f) * exitAlpha
            if (p > 0.001f && size.width > 0f && size.height > 0f) {
              val r = revealOrigin.rect
              shape =
                LerpRoundRectShape(
                  left = lerp(r.left, 0f, t),
                  top = lerp(r.top, 0f, t),
                  right = lerp(r.right, size.width, t),
                  bottom = lerp(r.bottom, size.height, t),
                  radius = lerp(revealOrigin.cornerRadiusPx, 0f, t),
                )
              clip = true
            } else {
              clip = false
            }
          }
          .graphicsLayer {
            val p = progress.value.coerceIn(0f, 1f)
            if (p > 0.001f && size.width > 0f && size.height > 0f) {
              val r = revealOrigin.rect
              val startScale =
                maxOf(r.width / size.width, r.height / size.height).coerceIn(0.28f, 1f)
              val s = lerp(startScale, 1f, 1f - p * 0.45f)
              transformOrigin = TransformOrigin.Center
              scaleX = s
              scaleY = s
              translationX = (r.center.x - size.width * 0.5f) * p * 0.35f
              translationY = (r.center.y - size.height * 0.5f) * p * 0.35f
            }
          }
      } else {
        Modifier.fillMaxSize().overlayMotionLayer(motion, progress) {
          if (dismissImmediately) dismissAlpha.value else 1f
        }
      }

    Box(modifier = Modifier.fillMaxSize().then(barrier)) {
      CompositionLocalProvider(LocalOverlayDismissing provides dismissing) {
        Box(modifier = layerModifier) { content() }
      }
    }
  }
}

private const val EnterMillis = 340
private const val ExitMillis = 260
private const val CommitMillis = 180
private const val SettleMillis = 280
