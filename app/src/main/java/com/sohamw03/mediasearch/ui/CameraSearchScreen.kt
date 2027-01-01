package com.sohamw03.mediasearch.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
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

internal const val CAMERA_BROWSE_HOLD_MS = 3_000L
internal const val CAMERA_DISMISS_DRAG_DP = 110f
internal const val CAMERA_DISMISS_VELOCITY_PX = 1_400f
internal val CAMERA_SHEET_BG = Color(0xFF0E1015)

private val GLASS_FILL = Color(0xA6111318)
private val GRAB_HANDLE_COLOR = Color.White.copy(alpha = 0.50f)
private val CAPTURE_RING_READY = Color.White.copy(alpha = 0.94f)
private val CAPTURE_RING_DISABLED = Color.White.copy(alpha = 0.4f)
private val CAPTURE_TRACK_BG = Color.Black.copy(alpha = 0.24f)
private val CAPTURE_INNER_DISABLED = Color.White.copy(alpha = 0.45f)
private val CAPTURE_SPINNER_COLOR = Color.Black.copy(alpha = 0.7f)
private val STATUS_COLOR_SPEC = tween<Color>(180)
private val LIVE_BADGE_PULSE_SPEC =
  infiniteRepeatable<Float>(
    animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
    repeatMode = RepeatMode.Reverse,
  )
private val SHEET_SCRIM =
  Brush.verticalGradient(
    0f to Color(0x470A0C12),
    0.26f to Color.Transparent,
    0.58f to Color.Transparent,
    1f to Color(0xA80A0C12),
  )

internal fun Context.hasCameraPermission(): Boolean =
  ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
    PackageManager.PERMISSION_GRANTED

private fun Modifier.glassCircle(background: Color = GLASS_FILL): Modifier =
  clip(CircleShape).background(background)

@Composable
internal fun LiveStatusBadge(
  isPaused: Boolean,
  isPulsing: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scheme = MaterialTheme.colorScheme
  val containerColor by
    animateColorAsState(
      targetValue =
        if (isPaused) scheme.surfaceContainerHigh else scheme.primaryContainer.copy(alpha = 0.78f),
      animationSpec = STATUS_COLOR_SPEC,
      label = "liveBadgeBg",
    )
  val textColor by
    animateColorAsState(
      targetValue = if (isPaused) scheme.onSurfaceVariant else scheme.onPrimaryContainer,
      animationSpec = STATUS_COLOR_SPEC,
      label = "liveBadgeFg",
    )
  val dotColor = if (isPaused) scheme.onSurfaceVariant.copy(alpha = 0.7f) else scheme.primary
  val haloAlphaState =
    if (!isPaused && isPulsing) {
      rememberInfiniteTransition(label = "liveBadgePulse")
        .animateFloat(
          initialValue = 0.15f,
          targetValue = 0.45f,
          animationSpec = LIVE_BADGE_PULSE_SPEC,
          label = "liveBadgeHaloAlpha",
        )
    } else {
      null
    }

  Row(
    modifier =
      modifier
        .pressScale(0.95f)
        .clip(CircleShape)
        .background(containerColor)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Box(modifier = Modifier.size(10.dp), contentAlignment = Alignment.Center) {
      if (!isPaused) {
        Box(
          modifier =
            Modifier.size(10.dp)
              .graphicsLayer { alpha = haloAlphaState?.value ?: 0f }
              .background(dotColor, CircleShape),
        )
      }
      Box(modifier = Modifier.size(5.dp).background(dotColor, CircleShape))
    }
    Text(
      text = if (isPaused) "Paused" else "Live",
      style = MaterialTheme.typography.labelSmall,
      fontWeight = FontWeight.SemiBold,
      color = textColor,
    )
  }
}

@Composable
internal fun LiveCameraSheetContent(
  viewModel: MediaSearchViewModel,
  bindCamera: Boolean,
  isUserPaused: Boolean,
  isFeedPaused: Boolean,
  isAnalysisPaused: Boolean,
  useFrontCamera: Boolean,
  onToggleCamera: () -> Unit,
  onClose: () -> Unit,
  showGrabHandle: Boolean = true,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val cameraSelector =
    if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

  var hasCameraPermission by remember { mutableStateOf(context.hasCameraPermission()) }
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

  DisposableEffect(lifecycleOwner) {
    val observer =
      LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          val granted = context.hasCameraPermission()
          hasCameraPermission = granted
          if (granted) cameraPermanentlyDenied = false
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val captureController = remember { LiveCameraCaptureController() }
  val capturePhoto =
    remember(captureController, viewModel, context) {
      {
        captureController.capture(
          onCaptured = viewModel::searchWithCapturedPhoto,
          onFailure = {
            Toast.makeText(context, "Could not capture a photo", Toast.LENGTH_SHORT).show()
          },
        )
        Unit
      }
    }

  Box(modifier = modifier.fillMaxSize().background(CAMERA_SHEET_BG)) {
    if (hasCameraPermission) {
      if (bindCamera) {
        LiveCameraView(
          onBitmap = { bitmap, imageProxy ->
            if (!isAnalysisPaused) {
              viewModel.processCameraFrame(bitmap)
            } else if (!bitmap.isRecycled) {
              bitmap.recycle()
            }
            imageProxy.close()
          },
          cameraSelector = cameraSelector,
          preferredSize = 720,
          isPaused = isFeedPaused,
          shouldAnalyzeFrame = { !isAnalysisPaused && viewModel.canAcceptCameraFrame() },
          onError = onClose,
          captureController = captureController,
          modifier = Modifier.fillMaxSize(),
        )
      }
      Box(modifier = Modifier.fillMaxSize().background(SHEET_SCRIM))
    } else {
      CameraPermissionPrompt(
        cameraPermanentlyDenied = cameraPermanentlyDenied,
        onRequestAccess = {
          if (cameraPermanentlyDenied) {
            openAppDetailsSettings(context)
          } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
          }
        },
        modifier = Modifier.align(Alignment.Center),
      )
    }

    if (showGrabHandle) {
      Box(
        modifier =
          Modifier.align(Alignment.TopCenter)
            .padding(top = 8.dp)
            .size(width = 32.dp, height = 4.dp)
            .clip(CircleShape)
            .background(GRAB_HANDLE_COLOR),
      )
    }

    Box(
      modifier =
        Modifier.align(Alignment.TopEnd)
          .padding(4.dp)
          .size(44.dp)
          .pressScale(0.92f)
          .clip(CircleShape)
          .clickable(role = Role.Button, onClick = onClose),
      contentAlignment = Alignment.Center,
    ) {
      Box(
        modifier = Modifier.size(34.dp).glassCircle(),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.Default.Close,
          contentDescription = "Close live camera",
          tint = Color.White,
          modifier = Modifier.size(16.dp),
        )
      }
    }

    if (hasCameraPermission) {
      Row(
        modifier =
          Modifier.align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        PauseResumeButton(
          isPaused = isUserPaused,
          onClick = viewModel::toggleCameraSearchPause,
        )
        CaptureButton(
          captureController = captureController,
          onCapture = capturePhoto,
        )
        GlassCircleButton(
          icon = Icons.Default.Cameraswitch,
          contentDescription = "Switch camera",
          onClick = onToggleCamera,
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PauseResumeButton(isPaused: Boolean, onClick: () -> Unit) {
  val scheme = MaterialTheme.colorScheme
  val bgColor by
    animateColorAsState(
      targetValue = if (isPaused) scheme.primary else GLASS_FILL,
      animationSpec = STATUS_COLOR_SPEC,
      label = "pauseBtnBg",
    )
  val iconTint by
    animateColorAsState(
      targetValue = if (isPaused) scheme.onPrimary else Color.White,
      animationSpec = STATUS_COLOR_SPEC,
      label = "pauseBtnFg",
    )
  val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
  val spatialSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()

  Box(
    modifier =
      Modifier.size(52.dp)
        .pressScale(0.92f)
        .glassCircle(bgColor)
        .clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    AnimatedContent(
      targetState = isPaused,
      transitionSpec = {
        (fadeIn(effectsSpec) + scaleIn(initialScale = 0.8f, animationSpec = spatialSpec)) togetherWith
          (fadeOut(effectsSpec) + scaleOut(targetScale = 0.8f, animationSpec = spatialSpec))
      },
      label = "pauseResumeIcon",
    ) { paused ->
      Icon(
        imageVector = if (paused) Icons.Default.PlayArrow else Icons.Default.Pause,
        contentDescription = if (paused) "Resume live search" else "Pause live search",
        tint = iconTint,
        modifier = Modifier.size(if (paused) 24.dp else 22.dp),
      )
    }
  }
}

@Composable
private fun GlassCircleButton(
  icon: ImageVector,
  contentDescription: String,
  onClick: () -> Unit,
) {
  Box(
    modifier =
      Modifier.size(52.dp)
        .pressScale(0.92f)
        .glassCircle()
        .clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = Color.White,
      modifier = Modifier.size(22.dp),
    )
  }
}

@Composable
private fun CaptureButton(
  captureController: LiveCameraCaptureController,
  onCapture: () -> Unit,
) {
  val isReady = captureController.isReady
  val isCapturing = captureController.isCapturing
  val canCapture = isReady && !isCapturing
  Box(
    modifier =
      Modifier.size(76.dp)
        .pressScale(0.92f)
        .border(
          width = 3.dp,
          color = if (isReady) CAPTURE_RING_READY else CAPTURE_RING_DISABLED,
          shape = CircleShape,
        )
        .clip(CircleShape)
        .background(CAPTURE_TRACK_BG)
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
          .background(if (canCapture) Color.White else CAPTURE_INNER_DISABLED),
      contentAlignment = Alignment.Center,
    ) {
      if (isCapturing) {
        CircularProgressIndicator(
          color = CAPTURE_SPINNER_COLOR,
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
    modifier = modifier.padding(horizontal = 24.dp),
  ) {
    Text(
      text =
        if (cameraPermanentlyDenied) {
          "Camera access is off. Enable it in Settings to match live frames."
        } else {
          "Allow camera access to match live frames."
        },
      style = MaterialTheme.typography.bodyMedium,
      fontWeight = FontWeight.Medium,
      textAlign = TextAlign.Center,
      color = Color.White,
    )
    Spacer(modifier = Modifier.height(14.dp))
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.pressScale(0.96f).clip(CircleShape).clickable(onClick = onRequestAccess),
    ) {
      Text(
        text = if (cameraPermanentlyDenied) "Open settings" else "Grant access",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
      )
    }
  }
}
