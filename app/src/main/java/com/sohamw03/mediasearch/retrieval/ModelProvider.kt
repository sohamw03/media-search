/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.sohamw03.mediasearch.retrieval

import android.content.Context
import android.util.Log
import com.sohamw03.mediasearch.common.DeviceUtils
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.embedding.OnDeviceEmbedder
import com.sohamw03.mediasearch.embedding.UniversalOnDeviceEmbedder
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages retrieval, resolution and lifecycle of the local EmbeddingGemma 2 embedder and the
 * [SemanticRetrievalService] instances that use it.
 *
 * Standalone simplification of Edge Gallery's `GemmaEmbeddingModelStore`: the model path is a plain
 * file path supplied by [com.sohamw03.mediasearch.data.ModelStore], and there is no model allowlist
 * or legacy database migration.
 */
object ModelProvider {
  private const val TAG = "ModelProvider"

  /** Embedding dimension produced by the shipped model. */
  const val EMBEDDING_DIMENSION = 768

  /** Default max input sequence length for the embedding model. */
  const val DEFAULT_MAX_INPUT_SEQUENCE_LENGTH = 256

  /** Default vision token budget per image for the embedding model. */
  const val DEFAULT_VISION_TOKEN_BUDGET = 70

  /** Name of the vector store database (used as file name under the index directory). */
  const val DATABASE_NAME = "media_search_vectors.db"

  /** Cache of embedders keyed by model path and inference configuration. */
  private val embedderCache = ConcurrentHashMap<String, OnDeviceEmbedder>()

  /** Cache of active [SemanticRetrievalService] instances keyed by model path. */
  private val serviceCache = ConcurrentHashMap<String, MutableSet<SemanticRetrievalService>>()

  /**
   * Returns the default accelerator: [Accelerator.CPU] on Exynos chips or Mali GPUs (where long
   * vision compute kernels stall EGL RenderThread fences), and [Accelerator.GPU] otherwise.
   */
  fun getDefaultAccelerator(isOldMali: Boolean = DeviceUtils.isOldMaliGpu()): Accelerator =
    if (isOldMali) Accelerator.CPU else Accelerator.GPU

  /** Absolute path of the vector store database inside the app's internal storage. */
  fun databasePath(context: Context): String {
    val dir = File(context.filesDir, "index").apply { mkdirs() }
    return File(dir, DATABASE_NAME).absolutePath
  }

  /** Returns a shared [OnDeviceEmbedder] for the given [modelPath] and configuration. */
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

  /**
   * Creates a [SemanticRetrievalService] backed by the shared embedder for [modelPath], storing
   * vectors in the app index directory (or [databaseName] when an absolute path is given).
   */
  fun makeService(
    context: Context,
    modelPath: String,
    databaseName: String = databasePath(context),
  ): SemanticRetrievalService {
    val resolvedDbPath = if (File(databaseName).isAbsolute) databaseName else databasePath(context)
    val embedder =
      getOrCreateEmbedder(modelPath = modelPath, accelerator = getDefaultAccelerator(), context = context)
    val service =
      SemanticRetrievalService(
        databaseName = resolvedDbPath,
        context = context,
        customEmbedder = embedder,
      )
    serviceCache.computeIfAbsent(modelPath) { ConcurrentHashMap.newKeySet() }.add(service)
    return service
  }

  /** Closes and clears all active [SemanticRetrievalService] instances. */
  fun closeServices(modelPath: String? = null) {
    val keys = if (modelPath == null) serviceCache.keys.toList() else listOf(modelPath)
    for (key in keys) {
      serviceCache.remove(key)?.forEach { service ->
        try {
          service.close()
        } catch (e: Exception) {
          Log.w(TAG, "Error closing SemanticRetrievalService: ${e.message}")
        }
      }
    }
  }

  /**
   * Closes one service and drops it from the cache.
   *
   * Used by a ViewModel being cleared: [closeServices] is global and would also close a service a
   * running worker or another screen still needs.
   */
  fun releaseService(service: SemanticRetrievalService) {
    for ((key, services) in serviceCache) {
      if (services.remove(service) && services.isEmpty()) {
        serviceCache.remove(key, services)
      }
    }
    try {
      service.close()
    } catch (e: Exception) {
      Log.w(TAG, "Error closing SemanticRetrievalService: ${e.message}")
    }
  }

  /** Closes and clears all cached services and embedders. */
  fun clear() {
    closeServices()
    for (embedder in embedderCache.values) {
      try {
        embedder.close()
      } catch (e: Exception) {
        Log.w(TAG, "Error closing embedder: ${e.message}")
      }
    }
    embedderCache.clear()
  }
}
