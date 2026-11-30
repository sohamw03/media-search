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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sohamw03.mediasearch.R
import java.nio.ByteBuffer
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

private data class PreviewFrameState(
  val imageBitmap: ImageBitmap,
  val rotationDegrees: Int,
  val mirrorHorizontally: Boolean,
  val frameSeq: Long,
)

private class PreviewFramePool {
  private val buffers = arrayOfNulls<Bitmap>(2)
  private var nextIndex = 0
  private var packedBytes: ByteArray? = null

  @Synchronized
  fun copyFrom(imageProxy: ImageProxy): Bitmap {
    val width = imageProxy.width
    val height = imageProxy.height
    var bitmap = buffers[nextIndex]
    if (bitmap == null || bitmap.width != width || bitmap.height != height || bitmap.isRecycled) {
      bitmap?.recycle()
      bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      buffers[nextIndex] = bitmap
    }
    nextIndex = (nextIndex + 1) % buffers.size

    val plane = imageProxy.planes[0]
    val srcBuffer = plane.buffer
    srcBuffer.rewind()
    val rowStride = plane.rowStride
    val tightStride = width * 4
    if (rowStride == tightStride) {
      bitmap.copyPixelsFromBuffer(srcBuffer)
    } else {
      val needed = tightStride * height
      var packed = packedBytes
      if (packed == null || packed.size < needed) {
        packed = ByteArray(needed)
        packedBytes = packed
      }
      for (row in 0 until height) {
        srcBuffer.position(row * rowStride)
        srcBuffer.get(packed, row * tightStride, tightStride)
      }
      bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(packed, 0, needed))
    }
    return bitmap
  }

  @Synchronized
  fun release() {
    for (i in buffers.indices) {
      buffers[i]?.recycle()
      buffers[i] = null
    }
    packedBytes = null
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
  shouldAnalyzeFrame: () -> Boolean = { true },
  captureController: LiveCameraCaptureController? = null,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val lifecycleOwner = LocalLifecycleOwner.current
  var previewFrame by remember { mutableStateOf<PreviewFrameState?>(null) }
  var frameSeq by remember { mutableLongStateOf(0L) }
  var cameraProvider: ProcessCameraProvider? by remember { mutableStateOf(null) }
  val previewPool = remember { PreviewFramePool() }

  val currentOnBitmap by rememberUpdatedState(onBitmap)
  val currentIsPaused by rememberUpdatedState(isPaused)
  val currentSkipFramesWhilePaused by rememberUpdatedState(skipFramesWhilePaused)
  val currentShouldAnalyzeFrame by rememberUpdatedState(shouldAnalyzeFrame)
  val currentOnError by rememberUpdatedState(onError)

  val launchCamera = {
    scope.launch {
      cameraProvider =
        startCamera(
          context = context,
          lifecycleOwner = lifecycleOwner,
          onFrame = { previewBitmap, rotationDegrees, mirrorHorizontally, imageProxy ->
            if (!currentIsPaused && renderPreview) {
              val seq = ++frameSeq
              previewFrame =
                PreviewFrameState(
                  imageBitmap = previewBitmap.asImageBitmap(),
                  rotationDegrees = rotationDegrees,
                  mirrorHorizontally = mirrorHorizontally,
                  frameSeq = seq,
                )
            }
            if (currentShouldAnalyzeFrame()) {
              val upright =
                createUprightBitmap(previewBitmap, rotationDegrees, mirrorHorizontally)
              currentOnBitmap(upright, imageProxy)
            } else {
              imageProxy.close()
            }
          },
          previewPool = previewPool,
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

  val liveCameraPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionGranted ->
      if (permissionGranted) {
        launchCamera()
      }
    }

  LaunchedEffect(cameraSelector) {
    when (PackageManager.PERMISSION_GRANTED) {
      ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) -> {
        launchCamera()
      }
      else -> {
        liveCameraPermissionLauncher.launch(Manifest.permission.CAMERA)
      }
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      cameraProvider?.unbindAll()
      captureController?.bind(null, mirror = false)
      previewPool.release()
    }
  }

  if (renderPreview) {
    Row(modifier = modifier.background(Color.Black), horizontalArrangement = Arrangement.Center) {
      val frame = previewFrame
      if (frame != null) {
        Canvas(modifier = Modifier.fillMaxSize().clipToBounds()) {
          // Read frameSeq so Compose redraws when the pooled bitmap is updated in place.
          @Suppress("UNUSED_VARIABLE") val seq = frame.frameSeq
          val ib = frame.imageBitmap
          val srcW = ib.width.toFloat()
          val srcH = ib.height.toFloat()
          val rotated = frame.rotationDegrees % 180 != 0
          val orientedW = if (rotated) srcH else srcW
          val orientedH = if (rotated) srcW else srcH
          val scale = maxOf(size.width / orientedW, size.height / orientedH)
          withTransform({
            translate(left = size.width / 2f, top = size.height / 2f)
            if (frame.mirrorHorizontally) {
              scale(scaleX = -1f, scaleY = 1f, pivot = androidx.compose.ui.geometry.Offset.Zero)
            }
            if (frame.rotationDegrees != 0) {
              rotate(
                degrees = frame.rotationDegrees.toFloat(),
                pivot = androidx.compose.ui.geometry.Offset.Zero,
              )
            }
            scale(scaleX = scale, scaleY = scale, pivot = androidx.compose.ui.geometry.Offset.Zero)
            translate(left = -srcW / 2f, top = -srcH / 2f)
          }) {
            drawImage(image = ib)
          }
        }
      }
    }
  }
}

private suspend fun startCamera(
  context: Context,
  lifecycleOwner: LifecycleOwner,
  onFrame: (Bitmap, Int, Boolean, ImageProxy) -> Unit,
  previewPool: PreviewFramePool,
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
          if (shouldSkipFrame()) {
            imageProxy.close()
            return@setAnalyzer
          }
          try {
            val previewBitmap = previewPool.copyFrom(imageProxy)
            onFrame(previewBitmap, imageProxy.imageInfo.rotationDegrees, mirrorHorizontally, imageProxy)
          } catch (t: Throwable) {
            imageProxy.close()
            throw t
          }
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
  val raw = toBitmap()
  val upright = createUprightBitmap(raw, imageInfo.rotationDegrees, mirrorHorizontally)
  if (upright !== raw) raw.recycle()
  return upright
}

private fun createUprightBitmap(
  source: Bitmap,
  rotationDegrees: Int,
  mirrorHorizontally: Boolean,
): Bitmap {
  val matrix = Matrix()
  if (rotationDegrees != 0) {
    matrix.postRotate(rotationDegrees.toFloat())
  }
  if (mirrorHorizontally) {
    matrix.postScale(-1f, 1f)
  }
  if (matrix.isIdentity) {
    return source.copy(Bitmap.Config.ARGB_8888, false)
  }
  return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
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
