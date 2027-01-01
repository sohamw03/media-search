package com.sohamw03.mediasearch.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.widget.Toast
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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.sohamw03.mediasearch.R
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TAG = "LiveCameraView"
private val CAMERA_EXECUTOR = Dispatchers.Default.asExecutor()
private val CAMERA_PREVIEW_FADE_SPEC = tween<Float>(durationMillis = 180)
private val CAPTURE_RESOLUTION_SELECTOR =
  ResolutionSelector.Builder()
    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
    .setResolutionStrategy(
      ResolutionStrategy(
        Size(1440, 1080),
        ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
      )
    )
    .build()

@Stable
class LiveCameraCaptureController {
  private var imageCapture: ImageCapture? = null
  private var mirrorHorizontally = false
  private var bindGeneration = 0
  private val mainHandler = Handler(Looper.getMainLooper())

  var isReady by mutableStateOf(false)
    private set

  var isCapturing by mutableStateOf(false)
    private set

  internal fun bind(useCase: ImageCapture?, mirror: Boolean) {
    bindGeneration++
    imageCapture = useCase
    mirrorHorizontally = mirror
    isReady = useCase != null
    if (useCase == null) isCapturing = false
  }

  fun capture(onCaptured: (Bitmap) -> Unit, onFailure: () -> Unit): Boolean {
    val useCase = imageCapture
    if (useCase == null || isCapturing) return false
    isCapturing = true
    val mirror = mirrorHorizontally
    val generation = bindGeneration
    try {
      useCase.takePicture(
        CAMERA_EXECUTOR,
        object : ImageCapture.OnImageCapturedCallback() {
          override fun onCaptureSuccess(image: ImageProxy) {
            val bitmap =
              try {
                image.toDisplayBitmap(mirror)
              } catch (e: Exception) {
                Log.e(TAG, "Could not decode the captured frame", e)
                null
              } finally {
                image.close()
              }
            mainHandler.post {
              if (generation != bindGeneration) {
                if (bitmap != null && !bitmap.isRecycled) bitmap.recycle()
                return@post
              }
              isCapturing = false
              if (bitmap != null && !bitmap.isRecycled) onCaptured(bitmap) else onFailure()
            }
          }

          override fun onError(exception: ImageCaptureException) {
            Log.e(TAG, "Still capture failed", exception)
            mainHandler.post {
              if (generation != bindGeneration) return@post
              isCapturing = false
              onFailure()
            }
          }
        },
      )
    } catch (e: Exception) {
      Log.e(TAG, "Could not start still capture", e)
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
  private val buffers = arrayOfNulls<Bitmap>(3)
  private var nextIndex = 0
  private var packedBytes: ByteArray? = null
  @Volatile private var released = false

  @Synchronized
  fun copyFrom(imageProxy: ImageProxy): Bitmap? {
    if (released) return null
    val width = imageProxy.width
    val height = imageProxy.height
    if (width <= 0 || height <= 0) return null
    var bitmap = buffers[nextIndex]
    if (bitmap == null || bitmap.width != width || bitmap.height != height || bitmap.isRecycled) {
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
    released = true
    buffers.fill(null)
    packedBytes = null
  }
}

@Composable
fun LiveCameraView(
  onBitmap: (Bitmap, ImageProxy) -> Unit,
  modifier: Modifier = Modifier,
  preferredSize: Int = 500,
  cameraSelector: CameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA,
  isPaused: Boolean = false,
  onError: (() -> Unit)? = null,
  shouldAnalyzeFrame: () -> Boolean = { true },
  captureController: LiveCameraCaptureController? = null,
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  val previewFrameState = remember { mutableStateOf<PreviewFrameState?>(null) }
  val hasPreviewFrame by remember { derivedStateOf { previewFrameState.value != null } }
  val frameSeq = remember { AtomicLong(0L) }
  val disposed = remember { AtomicBoolean(false) }
  val mainHandler = remember { Handler(Looper.getMainLooper()) }
  val cameraProviderRef = remember { arrayOfNulls<ProcessCameraProvider>(1) }
  val previewPool = remember { PreviewFramePool() }

  val currentOnBitmap by rememberUpdatedState(onBitmap)
  val currentIsPaused by rememberUpdatedState(isPaused)
  val currentShouldAnalyzeFrame by rememberUpdatedState(shouldAnalyzeFrame)
  val currentOnError by rememberUpdatedState(onError)

  LaunchedEffect(cameraSelector, lifecycleOwner) {
    if (!context.hasCameraPermission()) return@LaunchedEffect
    startCamera(
      context = context,
      lifecycleOwner = lifecycleOwner,
      onProviderReady = { provider -> cameraProviderRef[0] = provider },
      isDisposed = { disposed.get() },
      onFrame = { previewBitmap, rotationDegrees, mirrorHorizontally, imageProxy ->
        if (disposed.get()) {
          imageProxy.close()
          return@startCamera
        }
        if (!currentIsPaused) {
          val nextFrame =
            PreviewFrameState(
              imageBitmap = previewBitmap.asImageBitmap(),
              rotationDegrees = rotationDegrees,
              mirrorHorizontally = mirrorHorizontally,
              frameSeq = frameSeq.incrementAndGet(),
            )
          mainHandler.post {
            if (!disposed.get()) previewFrameState.value = nextFrame
          }
        }
        if (!disposed.get() && currentShouldAnalyzeFrame() && !previewBitmap.isRecycled) {
          val upright =
            createUprightBitmap(previewBitmap, rotationDegrees, mirrorHorizontally)
          currentOnBitmap(upright, imageProxy)
        } else {
          imageProxy.close()
        }
      },
      previewPool = previewPool,
      preferredSize = preferredSize,
      cameraSelector = cameraSelector,
      shouldSkipFrame = { disposed.get() || currentIsPaused },
      onError = { currentOnError?.invoke() },
      captureController = captureController,
    )
  }

  DisposableEffect(Unit) {
    onDispose {
      disposed.set(true)
      mainHandler.removeCallbacksAndMessages(null)
      runCatching { cameraProviderRef[0]?.unbindAll() }
      cameraProviderRef[0] = null
      captureController?.bind(null, mirror = false)
      previewPool.release()
    }
  }

  val frameAlphaState =
    animateFloatAsState(
      targetValue = if (hasPreviewFrame) 1f else 0f,
      animationSpec = CAMERA_PREVIEW_FADE_SPEC,
      label = "cameraPreviewFade",
    )
  Box(modifier = modifier.background(CAMERA_SHEET_BG)) {
    if (hasPreviewFrame) {
      Canvas(
        modifier =
          Modifier.fillMaxSize().clipToBounds().graphicsLayer { alpha = frameAlphaState.value },
      ) {
        val frame = previewFrameState.value ?: return@Canvas
        val ib = frame.imageBitmap
        val srcW = ib.width.toFloat()
        val srcH = ib.height.toFloat()
        if (srcW <= 0f || srcH <= 0f) return@Canvas
        val rotated = frame.rotationDegrees % 180 != 0
        val orientedW = if (rotated) srcH else srcW
        val orientedH = if (rotated) srcW else srcH
        val scale = maxOf(size.width / orientedW, size.height / orientedH)
        withTransform({
          translate(left = size.width / 2f, top = size.height / 2f)
          if (frame.mirrorHorizontally) {
            scale(scaleX = -1f, scaleY = 1f, pivot = Offset.Zero)
          }
          if (frame.rotationDegrees != 0) {
            rotate(degrees = frame.rotationDegrees.toFloat(), pivot = Offset.Zero)
          }
          scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
          translate(left = -srcW / 2f, top = -srcH / 2f)
        }) {
          drawImage(image = ib)
        }
      }
    }
  }
}

private suspend fun startCamera(
  context: Context,
  lifecycleOwner: LifecycleOwner,
  onProviderReady: (ProcessCameraProvider) -> Unit,
  isDisposed: () -> Boolean,
  onFrame: (Bitmap, Int, Boolean, ImageProxy) -> Unit,
  previewPool: PreviewFramePool,
  preferredSize: Int,
  cameraSelector: CameraSelector,
  shouldSkipFrame: () -> Boolean,
  onError: () -> Unit,
  captureController: LiveCameraCaptureController?,
) {
  val cameraProvider = ProcessCameraProvider.awaitInstance(context)
  onProviderReady(cameraProvider)
  currentCoroutineContext().ensureActive()
  if (isDisposed()) return

  val effectiveCameraSelector = resolveAvailableCameraSelector(cameraProvider, cameraSelector)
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
      .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
      .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
      .build()
      .also {
        it.setAnalyzer(CAMERA_EXECUTOR) { imageProxy ->
          if (shouldSkipFrame()) {
            imageProxy.close()
            return@setAnalyzer
          }
          try {
            val previewBitmap = previewPool.copyFrom(imageProxy)
            if (previewBitmap == null) {
              imageProxy.close()
              return@setAnalyzer
            }
            onFrame(previewBitmap, imageProxy.imageInfo.rotationDegrees, mirrorHorizontally, imageProxy)
          } catch (t: Throwable) {
            imageProxy.close()
            throw t
          }
        }
      }

  val imageCapture =
    ImageCapture.Builder()
      .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
      .setResolutionSelector(CAPTURE_RESOLUTION_SELECTOR)
      .build()

  try {
    currentCoroutineContext().ensureActive()
    if (isDisposed()) return
    cameraProvider.unbindAll()
    cameraProvider.bindToLifecycle(
      lifecycleOwner,
      effectiveCameraSelector,
      imageAnalysis,
      imageCapture,
    )
    if (!isDisposed()) {
      captureController?.bind(imageCapture, mirror = mirrorHorizontally)
    } else {
      cameraProvider.unbindAll()
    }
  } catch (e: CancellationException) {
    throw e
  } catch (exc: Exception) {
    Log.e(TAG, "Failed to start camera", exc)
    if (!isDisposed()) {
      Toast.makeText(context, R.string.camera_init_failed, Toast.LENGTH_LONG).show()
      onError()
    }
  }
}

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
  if (rotationDegrees == 0 && !mirrorHorizontally) {
    return source.copy(Bitmap.Config.ARGB_8888, false)
  }
  val matrix =
    Matrix().apply {
      if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
      if (mirrorHorizontally) postScale(-1f, 1f)
    }
  return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun resolveAvailableCameraSelector(
  cameraProvider: ProcessCameraProvider,
  cameraSelector: CameraSelector,
): CameraSelector {
  fun hasCamera(selector: CameraSelector): Boolean =
    try {
      cameraProvider.hasCamera(selector)
    } catch (_: CameraInfoUnavailableException) {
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
