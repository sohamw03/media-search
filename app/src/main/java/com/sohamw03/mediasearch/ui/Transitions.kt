package com.sohamw03.mediasearch.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isOutOfBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** How fullscreen overlays slide in and out. */
enum class OverlayMotion {
  /** Android's standard forward navigation: the page slides in from the trailing edge. */
  FromEnd,
  /** Sheets and camera-style tools: the page rises up from the bottom edge. */
  FromBottom,
  /** Detail pages and dialogs: subtle scale + fade in place (Material 3 fade-through). */
  FadeThrough,
}

/**
 * Fullscreen page that replaces [background] while open instead of layering over it.
 *
 * The page slides in over the background; once it is fully in, the background leaves composition
 * so only one page is live (no hidden content, no touch pass-through). Dismissing re-composes the
 * background immediately and slides the page out, then drops it. The system's predictive-back
 * gesture follows the finger just like [PredictiveBackOverlay].
 */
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
  val scope = rememberCoroutineScope()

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
      PredictiveBackHandler(enabled = visible) { events ->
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

      // Stationary barrier only while the library is still behind the page (enter/exit). Once the
      // page is fully open there is nothing to fall through to, and a permanent all-consuming
      // pointer layer made the camera strip hard to drag with anything but a fast flick.
      Box(
        modifier =
          Modifier.fillMaxSize().then(
            if (backgroundVisible) {
              Modifier.pointerInput(Unit) {
                awaitEachGesture {
                  while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Final)
                    event.changes.forEach { it.consume() }
                  }
                }
              }
            } else {
              Modifier
            }
          )
      ) {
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
            }
        ) {
          content()
        }
      }
    }
  }
}

/**
 * Fullscreen overlay that animates in when [visible] becomes true, animates out when it becomes
 * false, and follows the system's predictive-back gesture finger-for-finger while open. Letting
 * go either commits the dismissal — finishing the exit animation and then calling [onDismiss], so
 * the content stays composed all the way out — or springs back into place.
 *
 * A stationary fullscreen pointer-input barrier blocks hit-testing from reaching any sibling
 * composable behind the overlay while it is rendered.
 */
/** True while an overlay is fading out a non-interactive dismissal preview. */
val LocalOverlayDismissing = staticCompositionLocalOf { false }

@Composable
fun PredictiveBackOverlay(
  visible: Boolean,
  motion: OverlayMotion,
  onDismiss: () -> Unit,
  dismissImmediately: Boolean = false,
  // Fullscreen viewers own every touch through their pager/controls. A permanent all-consuming
  // pointer layer above them makes slow drags unreliable, so callers that fill the screen can
  // opt out of the barrier.
  blockBackgroundTouches: Boolean = true,
  content: @Composable () -> Unit,
) {
  var rendered by remember { mutableStateOf(false) }
  var dismissing by remember { mutableStateOf(false) }
  val progress = remember { Animatable(1f) }
  val dismissAlpha = remember { Animatable(1f) }
  val scope = rememberCoroutineScope()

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
        // Swap the interactive content for a static preview and fade that preview out. The page
        // underneath is usable at once: the preview has no pointer input and the barrier is gone.
        dismissing = true
        dismissAlpha.animateTo(0f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
        rendered = false
        dismissing = false
      } else {
        progress.animateTo(1f, tween(durationMillis = ExitMillis, easing = FastOutSlowInEasing))
        rendered = false
      }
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

    // Absorb taps on blank areas so they cannot reach the grid behind a page, but leave drags
    // alone. Consuming every event (moves included) made slow scrolling require a fast flick.
    val barrier =
      if (visible && blockBackgroundTouches) {
        Modifier.pointerInput(Unit) { detectTapGestures { } }
      } else {
        Modifier
      }

    Box(modifier = Modifier.fillMaxSize().then(barrier)) {
      CompositionLocalProvider(LocalOverlayDismissing provides dismissing) {
        Box(
          modifier =
            Modifier.fillMaxSize().graphicsLayer {
              val exitAlpha = if (dismissImmediately) dismissAlpha.value else 1f
              when (motion) {
                OverlayMotion.FromEnd -> {
                  translationX = progress.value * size.width
                  alpha = (1f - 0.25f * progress.value) * exitAlpha
                }
                OverlayMotion.FromBottom -> {
                  translationY = progress.value * size.height
                  alpha = (1f - 0.35f * progress.value) * exitAlpha
                }
                OverlayMotion.FadeThrough -> {
                  alpha = (1f - progress.value) * exitAlpha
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
  }
}

/**
 * [MutableInteractionSource] that emits [PressInteraction.Press] immediately on touch-down via
 * [eagerPress] instead of waiting for Compose's 100 ms scrollable-container tap delay, while
 * ignoring the duplicate delayed press emissions from `clickable` / `combinedClickable`.
 */
@Stable
class EagerInteractionSource : MutableInteractionSource {
  override val interactions =
    MutableSharedFlow<Interaction>(
      extraBufferCapacity = 16,
      onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

  private var activePress: PressInteraction.Press? = null

  override suspend fun emit(interaction: Interaction) {
    if (interaction is PressInteraction) return
    interactions.emit(interaction)
  }

  override fun tryEmit(interaction: Interaction): Boolean {
    if (interaction is PressInteraction) return true
    return interactions.tryEmit(interaction)
  }

  internal fun startPress(press: PressInteraction.Press) {
    activePress?.let { previous -> interactions.tryEmit(PressInteraction.Cancel(previous)) }
    activePress = press
    interactions.tryEmit(press)
  }

  internal fun releasePress() {
    val current = activePress ?: return
    activePress = null
    interactions.tryEmit(PressInteraction.Release(current))
  }

  internal fun cancelPress() {
    val current = activePress ?: return
    activePress = null
    interactions.tryEmit(PressInteraction.Cancel(current))
  }
}

@Composable
fun rememberEagerInteractionSource(): EagerInteractionSource = remember { EagerInteractionSource() }

/**
 * Emits press feedback on the first touch-down frame (`0 ms` delay) and cancels cleanly if the
 * gesture turns into a scroll or drag.
 */
fun Modifier.eagerPress(
  interactionSource: EagerInteractionSource,
  enabled: Boolean = true,
): Modifier =
  if (!enabled) {
    this
  } else {
    this.pointerInput(interactionSource) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val press = PressInteraction.Press(down.position)
        interactionSource.startPress(press)
        var ended = false
        try {
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) {
              interactionSource.cancelPress()
              ended = true
              break
            }
            if (!change.pressed) {
              interactionSource.releasePress()
              ended = true
              break
            }
            if (
              change.isOutOfBounds(size, extendedTouchPadding) ||
                (change.isConsumed && change.positionChange() != androidx.compose.ui.geometry.Offset.Zero)
            ) {
              interactionSource.cancelPress()
              ended = true
              break
            }
          }
        } finally {
          if (!ended) {
            interactionSource.cancelPress()
          }
        }
      }
    }
  }

private const val EnterMillis = 340
private const val ExitMillis = 260
private const val CommitMillis = 180
private const val SettleMillis = 280
