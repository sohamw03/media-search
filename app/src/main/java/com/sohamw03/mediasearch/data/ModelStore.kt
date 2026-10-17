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

package com.sohamw03.mediasearch.data

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "ModelStore"

/**
 * Owns the EmbeddingGemma 2 (`.litertlm`) model file: where it lives, whether it is on disk, and
 * how to fetch it from HuggingFace with a resumable download.
 *
 * Mirrors the file Edge Gallery downloads for the GPU/CPU variant of the model
 * (`litert-community/embeddinggemma-2-740m-litert-lm` @ `86b903a2`).
 */
object ModelStore {
  /** File name of the LiteRT-LM embedding model. */
  const val MODEL_FILE_NAME = "embeddinggemma-2-740m.litertlm"

  /** Exact byte size of the file, used to validate completed downloads. */
  const val MODEL_TOTAL_BYTES = 484_622_336L

  /** HuggingFace commit this app pins the model to. */
  const val HF_COMMIT = "86b903a293f96d042bb92e1b7af333d94114458f"

  /** Direct (resolve) URL for the model file. */
  const val DOWNLOAD_URL =
    "https://huggingface.co/litert-community/embeddinggemma-2-740m-litert-lm/resolve/" +
      "$HF_COMMIT/$MODEL_FILE_NAME"

  /** Model lifecycle state observed by the UI. */
  sealed interface Status {
    /** No model file and no partial download on disk. */
    data object Missing : Status

    /** A partial download exists; [received]/[total] drive the progress UI when downloading. */
    data class Downloading(val received: Long, val total: Long) : Status

    /** The model file is present and matches the expected size. */
    data class Ready(val path: String) : Status

    /** Download or verification failed. */
    data class Error(val message: String) : Status
  }

  private lateinit var appContext: Context

  private val _status = MutableStateFlow<Status>(Status.Missing)
  val status: StateFlow<Status> = _status.asStateFlow()

  private val downloadMutex = Mutex()

  /** Directory that holds the model file (external app storage when available). */
  private fun modelDir(): File {
    val base = appContext.getExternalFilesDir(null) ?: appContext.filesDir
    return File(base, "models").apply { mkdirs() }
  }

  /** The downloaded model file. */
  fun modelFile(): File = File(modelDir(), MODEL_FILE_NAME)

  private fun partialFile(): File = File(modelDir(), "$MODEL_FILE_NAME.partial")

  /** Initializes the store; call once from [android.app.Application.onCreate]. */
  fun init(context: Context) {
    appContext = context.applicationContext
    refresh()
  }

  /** Recomputes [status] from what is on disk. */
  fun refresh() {
    if (!::appContext.isInitialized) return
    val file = modelFile()
    _status.value =
      when {
        file.exists() && file.length() == MODEL_TOTAL_BYTES -> Status.Ready(file.absolutePath)
        file.exists() -> Status.Error("Model file has unexpected size ${file.length()} bytes")
        else -> {
          val partial = partialFile().length()
          if (partial > 0) {
            Status.Downloading(received = partial, total = MODEL_TOTAL_BYTES)
          } else {
            Status.Missing
          }
        }
      }
  }

  /** Returns the model path when the file is ready, else null. */
  fun modelPathOrNull(): String? = (status.value as? Status.Ready)?.path

  /**
   * Downloads the model file, resuming from the existing partial file when one is present.
   *
   * The caller should treat any thrown exception as "download failed" and may retry; state is
   * persisted on disk so retrying continues where the last attempt stopped.
   */
  suspend fun download() =
    withContext(Dispatchers.IO) {
      downloadMutex.withLock {
        val target = modelFile()
        val partial = partialFile()

        if (target.exists() && target.length() == MODEL_TOTAL_BYTES) {
          _status.value = Status.Ready(target.absolutePath)
          return@withLock
        }

        var existing = partial.length()
        if (existing > MODEL_TOTAL_BYTES) {
          partial.delete()
          existing = 0
        }
        Log.d(TAG, "Downloading model to ${target.absolutePath} (resume at $existing bytes)")

        try {
          val connection = (URL(DOWNLOAD_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
          }
          connection.connect()

          val code = connection.responseCode
          if (code !in intArrayOf(200, 206)) {
            throw IllegalStateException("HTTP $code from model host")
          }

          // A 200 means the server ignored our Range header: start over.
          val append = code == 206 && existing > 0
          var received = if (append) existing else 0L
          if (!append && partial.exists()) {
            partial.delete()
          }

          _status.value = Status.Downloading(received = received, total = MODEL_TOTAL_BYTES)

          connection.inputStream.use { input ->
            FileOutputStream(partial, append).use { output ->
              val buffer = ByteArray(1 shl 20) // 1 MiB
              var lastEmit = 0L
              while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                received += read
                val now = System.currentTimeMillis()
                if (now - lastEmit > 100 || received >= MODEL_TOTAL_BYTES) {
                  lastEmit = now
                  _status.value =
                    Status.Downloading(received = received, total = MODEL_TOTAL_BYTES)
                }
              }
            }
          }
          connection.disconnect()

          if (partial.length() != MODEL_TOTAL_BYTES) {
            throw IllegalStateException(
              "Download incomplete: ${partial.length()} of $MODEL_TOTAL_BYTES bytes",
            )
          }
          if (!partial.renameTo(target)) {
            throw IllegalStateException("Could not move completed download into place")
          }
          _status.value = Status.Ready(target.absolutePath)
          Log.d(TAG, "Model download complete: ${target.absolutePath}")
        } catch (t: Throwable) {
          Log.e(TAG, "Model download failed", t)
          _status.value = Status.Error(t.message ?: "Download failed")
          throw t
        }
      }
    }

  /** Deletes the model and any partial download. */
  suspend fun delete() =
    withContext(Dispatchers.IO) {
      modelFile().delete()
      partialFile().delete()
      refresh()
    }
}
