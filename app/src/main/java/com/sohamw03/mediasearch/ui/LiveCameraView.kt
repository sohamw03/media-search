package com.sohamw03.mediasearch.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraInfoUnavailableException
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sohamw03.mediasearch.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch

/**
 * Handle to the still-capture use case bound by [LiveCameraView].
 *
 * Stills are captured with [ImageCapture] instead of reusing an analysis frame: analysis frames
 * are downscaled for the embedder and may be mid-exposure, while a capture gives the same frame
 * the system camera would save. [capture] hands back a bitmap already rotated (and mirrored for
 * the front camera) to match the preview, on the main thread.
 */
@Stable
class LiveCameraCaptureController {
  private var imageCapture: ImageCapture? = null
  private var mirrorHorizontally = false
  private var bindGeneration = 0
  private val mainHandler = Handler(Looper.getMainLooper())

  /** True while a capture use case is bound and able to take a picture. */
  var isReady by mutableStateOf(false)
    private set

  /** True from the shutter tap until its bitmap, or a failure, arrives. */
  var isCapturing by mutableStateOf(false)
    private set

  internal fun bind(useCase: ImageCapture?, mirror: Boolean) {
    bindGeneration++
    imageCapture = useCase
    mirrorHorizontally = mirror
    isReady = useCase != null
    if (useCase == null) isCapturing = false
  }

  /**
   * Takes one still. Returns false when the camera is not ready or a capture is already running.
   * The callbacks run on the main thread; the caller owns the bitmap.
   */
  fun capture(onCaptured: (Bitmap) -> Unit, onFailure: () -> Unit): Boolean {
    val useCase = imageCapture
    if (useCase == null || isCapturing) return false
    isCapturing = true
    val mirror = mirrorHorizontally
    val generation = bindGeneration
    try {
      useCase.takePicture(
        Dispatchers.Default.asExecutor(),
        object : ImageCapture.OnImageCapturedCallback() {
          override fun onCaptureSuccess(image: ImageProxy) {
            val bitmap =
              try {
                image.toDisplayBitmap(mirror)
              } catch (e: Exception) {
                Log.e("LiveCameraView", "Could not decode the captured frame", e)
                null
              } finally {
                image.close()
              }
            mainHandler.post {
              // A rebound camera means this capture belongs to a lens that is no longer in use.
              if (generation != bindGeneration) return@post
              isCapturing = false
              if (bitmap != null) onCaptured(bitmap) else onFailure()
            }
          }

          override fun onError(exception: ImageCaptureException) {
            Log.e("LiveCameraView", "Still capture failed", exception)
            mainHandler.post {
              if (generation != bindGeneration) return@post
              isCapturing = false
              onFailure()
            }
          }
        },
      )
    } catch (e: Exception) {
      Log.e("LiveCameraView", "Could not start still capture", e)
      isCapturing = false
      return false
    }
    return true
  }
}

@Composable
fun LiveCameraView(
  onBitmap: (Bitmap, ImageProxy) -> Unit,
  modifier: Modifier = Modifier,
  preferredSize: Int = 500,
  @ImageAnalysis.OutputImageFormat
  outputImageFormat: Int = ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888,
  renderPreview: Boolean = true,
  cameraSelector: CameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA,
  isPaused: Boolean = false,
  onError: (() -> Unit)? = null,
  fallBackToAvailableCamera: Boolean = false,
  skipFramesWhilePaused: Boolean = false,
  captureController: LiveCameraCaptureController? = null,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val lifecycleOwner = LocalLifecycleOwner.current
  var imageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
  var cameraProvider: ProcessCameraProvider? by remember { mutableStateOf(null) }

  val currentOnBitmap by rememberUpdatedState(onBitmap)
  val currentIsPaused by rememberUpdatedState(isPaused)
  val currentSkipFramesWhilePaused by rememberUpdatedState(skipFramesWhilePaused)
  val currentOnError by rememberUpdatedState(onError)

  val onBitmapFn: (Bitmap, ImageProxy) -> Unit = { bitmap, imageProxy ->
    if (!currentIsPaused) {
      imageBitmap = bitmap.asImageBitmap()
    }
    currentOnBitmap(bitmap, imageProxy)
  }

  val liveCameraPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
      permissionGranted ->
      if (permissionGranted) {
        scope.launch {
          cameraProvider =
            startCamera(
              context = context,
              lifecycleOwner = lifecycleOwner,
              onBitmap = onBitmapFn,
              preferredSize = preferredSize,
              outputImageFormat = outputImageFormat,
              cameraSelector = cameraSelector,
              fallBackToAvailableCamera = fallBackToAvailableCamera,
              shouldSkipFrame = { currentSkipFramesWhilePaused && currentIsPaused },
              onError = currentOnError,
              captureController = captureController,
            )
        }
      }
    }

  LaunchedEffect(cameraSelector) {
    // Check permission.
    when (PackageManager.PERMISSION_GRANTED) {
      // Already got permission. Call the lambda.
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) -> {
        cameraProvider =
          startCamera(
            context = context,
            lifecycleOwner = lifecycleOwner,
            onBitmap = onBitmapFn,
            preferredSize = preferredSize,
            outputImageFormat = outputImageFormat,
            cameraSelector = cameraSelector,
            fallBackToAvailableCamera = fallBackToAvailableCamera,
            shouldSkipFrame = { currentSkipFramesWhilePaused && currentIsPaused },
            onError = currentOnError,
            captureController = captureController,
          )
      }

      // Otherwise, ask for permission
      else -> {
        liveCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      cameraProvider?.unbindAll()
      captureController?.bind(null, mirror = false)
    }
  }

  // Camera live view.
  if (renderPreview) {
    Row(modifier = modifier.background(Color.Black), horizontalArrangement = Arrangement.Center) {
      val ib = imageBitmap
      if (ib != null) {
        Canvas(modifier = Modifier.fillMaxSize()) {
          val bitmapWidth = ib.width.toFloat()
          val bitmapHeight = ib.height.toFloat()
          val canvasWidth = size.width
          val canvasHeight = size.height

          // Calculate the scale to fill the canvas while maintaining aspect ratio
          val scale: Float =
            if (bitmapWidth / bitmapHeight > canvasWidth / canvasHeight) {
              canvasHeight / bitmapHeight
            } else {
              canvasWidth / bitmapWidth
            }

          // Calculate the source rectangle (what to draw from the bitmap)
          val srcLeft = (bitmapWidth - canvasWidth / scale) / 2
          val srcTop = (bitmapHeight - canvasHeight / scale) / 2
          val srcRight = srcLeft + canvasWidth / scale
          val srcBottom = srcTop + canvasHeight / scale
          val srcRect = Rect(srcLeft, srcTop, srcRight, srcBottom)

          // The destination rectangle is the entire canvas
          val dstRect = Rect(0f, 0f, canvasWidth, canvasHeight)

          // Draw the bitmap with the calculated source and destination rectangles
          drawImage(
            image = ib,
            srcOffset = IntOffset(srcRect.topLeft.x.toInt(), srcRect.topLeft.y.toInt()),
            srcSize = IntSize(srcRect.width.toInt(), srcRect.height.toInt()),
            dstOffset = IntOffset(dstRect.topLeft.x.toInt(), dstRect.topLeft.y.toInt()),
            dstSize = IntSize(dstRect.width.toInt(), dstRect.height.toInt()),
          )
        }
      }
    }
  }
}

/** Asynchronously initializes and starts the camera for image capture and analysis. */
private suspend fun startCamera(
  context: Context,
  lifecycleOwner: LifecycleOwner,
  onBitmap: (Bitmap, ImageProxy) -> Unit,
  preferredSize: Int,
  @ImageAnalysis.OutputImageFormat outputImageFormat: Int,
  cameraSelector: CameraSelector,
  fallBackToAvailableCamera: Boolean,
  shouldSkipFrame: () -> Boolean,
  onError: (() -> Unit)? = null,
  captureController: LiveCameraCaptureController? = null,
): ProcessCameraProvider {
  val cameraProvider = ProcessCameraProvider.awaitInstance(context)

  val effectiveCameraSelector =
    if (fallBackToAvailableCamera) {
      resolveAvailableCameraSelector(cameraProvider, cameraSelector)
    } else {
      cameraSelector
    }
  val mirrorHorizontally = effectiveCameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA

  // Re-binding invalidates the previous capture use case; the shutter must not fire into it.
  captureController?.bind(null, mirror = false)

  val resolutionSelector =
    ResolutionSelector.Builder()
      .setResolutionStrategy(
        ResolutionStrategy(
          Size(preferredSize, preferredSize),
          ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
        )
      )
      .build()
  val imageAnalysis =
    ImageAnalysis.Builder()
      .setResolutionSelector(resolutionSelector)
      .setOutputImageFormat(outputImageFormat)
      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
      .build()
      .also {
        it.setAnalyzer(Dispatchers.Default.asExecutor()) { imageProxy ->
          // When paused (e.g. during model inference), avoid any bitmap decoding or CPU overhead.
          if (shouldSkipFrame()) {
            imageProxy.close()
            return@setAnalyzer
          }

          var bitmap = imageProxy.toDisplayBitmap(mirrorHorizontally)
          //  The caller is responsible of calling `.close` on imageProxy to mark that the
          //  processing of the current frame is done.
          onBitmap(bitmap, imageProxy)
        }
      }

  // Stills are bounded well above the 1024 px search size but far below the sensor's full
  // resolution, so decoding a capture stays cheap. 4:3 is the usual still-photo shape.
  val captureResolutionSelector =
    ResolutionSelector.Builder()
      .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
      .setResolutionStrategy(
        ResolutionStrategy(
          Size(1440, 1080),
          ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
        )
      )
      .build()
  val imageCapture =
    ImageCapture.Builder()
      .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
      .setResolutionSelector(captureResolutionSelector)
      .build()

  try {
    cameraProvider.unbindAll()
    cameraProvider.bindToLifecycle(
      lifecycleOwner,
      effectiveCameraSelector,
      imageAnalysis,
      imageCapture,
    )
    captureController?.bind(imageCapture, mirror = mirrorHorizontally)
  } catch (exc: Exception) {
    Log.e("LiveCameraView", "Failed to start camera", exc)
    Toast.makeText(context, R.string.camera_init_failed, Toast.LENGTH_LONG).show()
    onError?.invoke()
  }
  return cameraProvider
}

/**
 * Applies [ImageProxy.imageInfo] rotation and front-camera mirroring to a frame, so previews and
 * captured stills both show the same upright, un-flipped image.
 */
private fun ImageProxy.toDisplayBitmap(mirrorHorizontally: Boolean): Bitmap {
  var bitmap = toBitmap()
  val matrix = Matrix()
  val rotation = imageInfo.rotationDegrees
  if (rotation != 0) {
    matrix.postRotate(rotation.toFloat())
  }
  if (mirrorHorizontally) {
    matrix.postScale(-1f, 1f)
  }
  if (!matrix.isIdentity) {
    val transformed =
      Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (transformed !== bitmap) {
      bitmap.recycle()
      bitmap = transformed
    }
  }
  return bitmap
}

/**
 * Returns [cameraSelector] if the device has that camera, otherwise the front or back camera,
 * whichever is available. Falls back to [cameraSelector] if neither is available.
 */
private fun resolveAvailableCameraSelector(
  cameraProvider: ProcessCameraProvider,
  cameraSelector: CameraSelector,
): CameraSelector {
  fun hasCamera(selector: CameraSelector): Boolean =
    try {
      cameraProvider.hasCamera(selector)
    } catch (e: CameraInfoUnavailableException) {
      false
    }
  return when {
    hasCamera(cameraSelector) -> cameraSelector
    cameraSelector != CameraSelector.DEFAULT_FRONT_CAMERA &&
      hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
    cameraSelector != CameraSelector.DEFAULT_BACK_CAMERA &&
      hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
    else -> cameraSelector
  }
}
