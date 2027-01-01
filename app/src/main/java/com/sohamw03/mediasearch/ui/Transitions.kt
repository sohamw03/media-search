package com.sohamw03.mediasearch.ui

import android.graphics.Bitmap
import android.graphics.Path as AndroidPath
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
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

@Stable
class OverlayRevealState(
  val progress: State<Float>,
  val hasFlyingImage: State<Boolean>,
  val isFlyingActive: State<Boolean>,
  val hideChrome: State<Boolean>,
  val settledOpen: State<Boolean>,
)

val LocalTileBoundsRegistry = staticCompositionLocalOf<TileBoundsRegistry?> { null }

val LocalOverlayDismissing = staticCompositionLocalOf { false }

val LocalOverlayRevealProgress = staticCompositionLocalOf<State<Float>?> { null }

val LocalOverlayRevealState = staticCompositionLocalOf<OverlayRevealState?> { null }

@Composable
fun Modifier.trackTileBounds(id: String, cornerRadius: Dp): Modifier {
  val registry = LocalTileBoundsRegistry.current ?: return this
  val cornerPx = with(LocalDensity.current) { cornerRadius.toPx() }
  DisposableEffect(registry, id) { onDispose { registry.remove(id) } }
  return onGloballyPositioned { registry.update(id, it, cornerPx) }
}

private fun Modifier.overlayMotionLayer(
  motion: OverlayMotion,
  progress: Animatable<Float, *>,
): Modifier = graphicsLayer {
  val p = progress.value.coerceIn(0f, 1f)
  when (motion) {
    OverlayMotion.FromEnd -> {
      translationX = p * size.width
      alpha = 1f - 0.25f * p
    }
    OverlayMotion.FromBottom -> {
      translationY = p * size.height
      alpha = 1f - 0.35f * p
    }
    OverlayMotion.FadeThrough -> {
      alpha = 1f - p
      scaleX = 1f - 0.06f * p
      scaleY = 1f - 0.06f * p
    }
  }
}

@Composable
private fun OverlayPredictiveBackHandler(
  enabled: Boolean,
  progress: Animatable<Float, *>,
  useSpringCommit: () -> Boolean,
  onBackStart: () -> Unit,
  onBackCancel: () -> Unit,
  onDismiss: () -> Unit,
) {
  val scope = rememberCoroutineScope()
  val isEnabled by rememberUpdatedState(enabled)
  PredictiveBackHandler(enabled = enabled) { events ->
    var started = false
    try {
      events.collect { event ->
        if (!started) {
          started = true
          onBackStart()
        }
        progress.snapTo(event.progress.coerceIn(0f, 1f))
      }
      if (useSpringCommit()) {
        progress.animateTo(1f, RevealCloseSpring)
      } else {
        progress.animateTo(1f, tween(durationMillis = CommitMillis, easing = FastOutSlowInEasing))
      }
      onDismiss()
    } catch (cancelled: CancellationException) {
      if (started) {
        onBackCancel()
        if (isEnabled) {
          scope.launch { progress.animateTo(0f, RevealOpenSpring) }
        }
      }
      throw cancelled
    }
  }
}

@Composable
private fun FlyingImageOverlay(
  imageBitmap: ImageBitmap,
  origin: TileOrigin,
  progress: Animatable<Float, *>,
  isFlyingActive: State<Boolean>,
  topInsetPx: Float,
  bottomInsetPx: Float,
) {
  val clipPath = remember { Path() }
  Spacer(
    modifier =
      Modifier.fillMaxSize().drawBehind {
        if (!isFlyingActive.value) return@drawBehind
        val screenW = size.width
        val screenH = size.height
        val bmpW = imageBitmap.width.toFloat()
        val bmpH = imageBitmap.height.toFloat()
        if (screenW <= 0f || screenH <= 0f || bmpW <= 0f || bmpH <= 0f) return@drawBehind

        val p = progress.value.coerceIn(0f, 1f)
        val t = 1f - p

        val vpTop = topInsetPx
        val vpBottom = (screenH - bottomInsetPx).coerceAtLeast(vpTop + 1f)
        val vpW = screenW
        val vpH = vpBottom - vpTop
        val vpCenterX = vpW * 0.5f
        val vpCenterY = vpTop + vpH * 0.5f

        val fitScale = minOf(vpW / bmpW, vpH / bmpH)
        val fitW = bmpW * fitScale
        val fitH = bmpH * fitScale
        val targetLeft = vpCenterX - fitW * 0.5f
        val targetTop = vpCenterY - fitH * 0.5f
        val targetRight = vpCenterX + fitW * 0.5f
        val targetBottom = vpCenterY + fitH * 0.5f

        val originRect = origin.rect
        val cropScale = maxOf(originRect.width / bmpW, originRect.height / bmpH)

        val boxLeft = lerp(originRect.left, targetLeft, t)
        val boxTop = lerp(originRect.top, targetTop, t)
        val boxRight = lerp(originRect.right, targetRight, t)
        val boxBottom = lerp(originRect.bottom, targetBottom, t)
        val boxCorner = lerp(origin.cornerRadiusPx, 0f, t)

        val scale = lerp(cropScale, fitScale, t)
        val imgLeft = (boxLeft + boxRight) * 0.5f - bmpW * scale * 0.5f
        val imgTop = (boxTop + boxBottom) * 0.5f - bmpH * scale * 0.5f

        withTransform({
          if (boxCorner > 0.5f) {
            val androidPath = clipPath.asAndroidPath()
            androidPath.rewind()
            androidPath.addRoundRect(
              boxLeft,
              boxTop,
              boxRight,
              boxBottom,
              boxCorner,
              boxCorner,
              AndroidPath.Direction.CW,
            )
            clipPath(clipPath)
          } else {
            clipRect(boxLeft, boxTop, boxRight, boxBottom)
          }
          translate(left = imgLeft, top = imgTop)
          scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
        }) {
          drawImage(image = imageBitmap)
        }
      },
  )
}

@Composable
fun PredictiveBackOverlay(
  visible: Boolean,
  motion: OverlayMotion,
  onDismiss: () -> Unit,
  dismissImmediately: Boolean = false,
  blockBackgroundTouches: Boolean = true,
  originBounds: TileOrigin? = null,
  flyingImageKey: String? = null,
  resolveFlyingBitmap: (() -> Bitmap?)? = null,
  loadFlyingBitmap: (suspend () -> Bitmap?)? = null,
  content: @Composable () -> Unit,
) {
  var rendered by remember { mutableStateOf(false) }
  var dismissing by remember { mutableStateOf(false) }
  var exiting by remember { mutableStateOf(false) }
  var backGestureActive by remember { mutableStateOf(false) }
  var lastExitedKey by remember { mutableStateOf<String?>(null) }
  val progress = remember { Animatable(1f) }

  val revealOrigin = if (motion == OverlayMotion.FadeThrough) originBounds else null
  val useBackdrop = motion == OverlayMotion.FadeThrough && (revealOrigin != null || dismissImmediately)
  val latestRevealOrigin = rememberUpdatedState(revealOrigin)
  val latestResolveBitmap = rememberUpdatedState(resolveFlyingBitmap)
  val latestLoadBitmap = rememberUpdatedState(loadFlyingBitmap)

  var activeBitmap by remember(flyingImageKey) {
    mutableStateOf(if (visible || rendered) resolveFlyingBitmap?.invoke() else null)
  }

  LaunchedEffect(flyingImageKey, rendered) {
    if (!rendered || flyingImageKey == null) return@LaunchedEffect
    val cached = latestResolveBitmap.value?.invoke()
    if (cached != null) {
      activeBitmap = cached
    } else {
      latestLoadBitmap.value?.invoke()?.let { activeBitmap = it }
    }
  }

  LaunchedEffect(visible) {
    if (visible) {
      activeBitmap = latestResolveBitmap.value?.invoke() ?: activeBitmap
      if (!rendered) {
        progress.snapTo(1f)
        rendered = true
        withFrameNanos { }
      } else if (exiting && flyingImageKey != lastExitedKey) {
        progress.snapTo(1f)
        withFrameNanos { }
      }
      dismissing = false
      exiting = false
      backGestureActive = false
      val canFly = latestRevealOrigin.value != null && activeBitmap?.takeUnless { it.isRecycled } != null
      if (canFly) {
        progress.animateTo(0f, RevealOpenSpring)
      } else {
        progress.animateTo(0f, tween(durationMillis = EnterMillis, easing = FastOutSlowInEasing))
      }
    } else if (rendered) {
      if (progress.value >= 0.999f) {
        rendered = false
        dismissing = false
        exiting = false
        backGestureActive = false
        activeBitmap = null
        return@LaunchedEffect
      }
      latestResolveBitmap.value?.invoke()?.let { activeBitmap = it }
      lastExitedKey = flyingImageKey
      exiting = true
      if (dismissImmediately) {
        dismissing = true
        withFrameNanos { }
      }
      val canFly = latestRevealOrigin.value != null && activeBitmap?.takeUnless { it.isRecycled } != null
      if (canFly) {
        progress.animateTo(1f, RevealCloseSpring)
      } else {
        progress.animateTo(1f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
      }
      rendered = false
      dismissing = false
      exiting = false
      backGestureActive = false
      activeBitmap = null
    }
  }

  if (rendered) {
    val usableBitmap = activeBitmap?.takeUnless { it.isRecycled }
    val imageBitmap = remember(usableBitmap) { usableBitmap?.asImageBitmap() }
    val hasFlyingImage = revealOrigin != null && imageBitmap != null
    val hasFlyingImageState = rememberUpdatedState(hasFlyingImage)

    val isFlyingActive =
      remember {
        derivedStateOf {
          hasFlyingImageState.value &&
            (progress.value > 0.001f || exiting || dismissing || backGestureActive)
        }
      }
    val hideChrome =
      remember {
        derivedStateOf { exiting || dismissing || backGestureActive }
      }
    val settledOpen =
      remember {
        derivedStateOf { !exiting && !dismissing && !backGestureActive && progress.value <= 0.001f }
      }
    val revealState =
      remember(useBackdrop) {
        if (useBackdrop) {
          OverlayRevealState(
            progress = progress.asState(),
            hasFlyingImage = hasFlyingImageState,
            isFlyingActive = isFlyingActive,
            hideChrome = hideChrome,
            settledOpen = settledOpen,
          )
        } else {
          null
        }
      }

    OverlayPredictiveBackHandler(
      enabled = visible,
      progress = progress,
      useSpringCommit = {
        latestRevealOrigin.value != null && activeBitmap?.takeUnless { it.isRecycled } != null
      },
      onBackStart = {
        latestResolveBitmap.value?.invoke()?.let { activeBitmap = it }
        backGestureActive = true
      },
      onBackCancel = { backGestureActive = false },
      onDismiss = onDismiss,
    )

    val barrier =
      if (visible && blockBackgroundTouches) {
        Modifier.pointerInput(Unit) { detectTapGestures { } }
      } else {
        Modifier
      }

    val contentModifier =
      if (hasFlyingImage) {
        Modifier.fillMaxSize()
      } else {
        Modifier.fillMaxSize().overlayMotionLayer(motion, progress)
      }

    val density = LocalDensity.current
    val safeDrawing = WindowInsets.safeDrawing
    val topInsetPx = if (hasFlyingImage) safeDrawing.getTop(density).toFloat() else 0f
    val bottomInsetPx = if (hasFlyingImage) safeDrawing.getBottom(density).toFloat() else 0f

    Box(modifier = Modifier.fillMaxSize().then(barrier)) {
      if (useBackdrop) {
        Box(
          modifier =
            Modifier.fillMaxSize()
              .graphicsLayer {
                val t = 1f - progress.value.coerceIn(0f, 1f)
                alpha = (t * t).coerceIn(0f, 1f)
              }
              .background(Color.Black),
        )
      }
      if (hasFlyingImage && revealOrigin != null && imageBitmap != null) {
        FlyingImageOverlay(
          imageBitmap = imageBitmap,
          origin = revealOrigin,
          progress = progress,
          isFlyingActive = isFlyingActive,
          topInsetPx = topInsetPx,
          bottomInsetPx = bottomInsetPx,
        )
      }
      val revealProgress = if (useBackdrop) progress.asState() else null
      CompositionLocalProvider(
        LocalOverlayDismissing provides dismissing,
        LocalOverlayRevealProgress provides revealProgress,
        LocalOverlayRevealState provides revealState,
      ) {
        Box(modifier = contentModifier) { content() }
      }
    }
  }
}

private val RevealOpenSpring =
  spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = 420f,
    visibilityThreshold = 0.0005f,
  )
private val RevealCloseSpring =
  spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = 850f,
    visibilityThreshold = 0.002f,
  )
private const val EnterMillis = 340
private const val ExitMillis = 220
private const val CommitMillis = 160
