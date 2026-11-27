package com.sohamw03.mediasearch.retrieval

import android.content.Context
import android.util.Log
import com.sohamw03.mediasearch.common.DeviceUtils
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.embedding.OnDeviceEmbedder
import com.sohamw03.mediasearch.embedding.UniversalOnDeviceEmbedder
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object ModelProvider {
  private const val TAG = "ModelProvider"

  const val EMBEDDING_DIMENSION = 768
  const val DEFAULT_MAX_INPUT_SEQUENCE_LENGTH = 512
  const val DEFAULT_VISION_TOKEN_BUDGET = 70
  const val DATABASE_NAME = "media_search_vectors.db"

  private val embedderCache = ConcurrentHashMap<String, OnDeviceEmbedder>()

  fun getDefaultAccelerator(isOldMali: Boolean = DeviceUtils.isOldMaliGpu()): Accelerator =
    if (isOldMali) Accelerator.CPU else Accelerator.GPU

  fun databasePath(context: Context): String {
    val dir = File(context.filesDir, "index").apply { mkdirs() }
    return File(dir, DATABASE_NAME).absolutePath
  }

  fun getOrCreateEmbedder(
    modelPath: String,
    accelerator: Accelerator = getDefaultAccelerator(),
    context: Context? = null,
    maxInputSequenceLength: Int? = DEFAULT_MAX_INPUT_SEQUENCE_LENGTH,
    visionTokenBudget: Int? = DEFAULT_VISION_TOKEN_BUDGET,
  ): OnDeviceEmbedder {
    val cacheKey = "$modelPath:${accelerator.label}:$maxInputSequenceLength:$visionTokenBudget"
    return embedderCache.computeIfAbsent(cacheKey) {
      UniversalOnDeviceEmbedder(
        modelPath = modelPath,
        accelerator = accelerator,
        context = context,
        maxInputSequenceLength = maxInputSequenceLength,
        visionTokenBudget = visionTokenBudget,
      )
    }
  }

  internal fun createRetrievalService(
    context: Context,
    modelPath: String? = ModelStore.modelPathOrNull(),
    databaseName: String = databasePath(context),
  ): SemanticRetrievalService {
    val appContext = context.applicationContext
    val resolvedDbPath = if (File(databaseName).isAbsolute) databaseName else databasePath(appContext)
    val embedder =
      modelPath?.let {
        getOrCreateEmbedder(
          modelPath = it,
          accelerator = getDefaultAccelerator(),
          context = appContext,
        )
      }
    return SemanticRetrievalService(
      databaseName = resolvedDbPath,
      context = appContext,
      customEmbedder = embedder,
    )
  }

  fun closeEmbedders(modelPath: String? = null) {
    val keys =
      if (modelPath == null) {
        embedderCache.keys.toList()
      } else {
        embedderCache.keys.filter { it.startsWith("$modelPath:") }
      }
    for (key in keys) {
      embedderCache.remove(key)?.let { embedder ->
        try {
          embedder.close()
        } catch (e: Exception) {
          Log.w(TAG, "Error closing embedder: ${e.message}")
        }
      }
    }
  }

  fun clear() {
    closeEmbedders()
  }
}
