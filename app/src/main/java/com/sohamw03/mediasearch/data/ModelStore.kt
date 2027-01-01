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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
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

  /** Expected SHA-256 digest of the pinned model revision. */
  const val MODEL_SHA256 = "e7a8a2204b91e0f96e92960e84a09a89212e1633dcb7575a9bf3378b4df77f4c"

  const val HF_REPO_ORG = "litert-community"
  const val HF_REPO_NAME = "embeddinggemma-2-740m-litert-lm"

  /** HuggingFace commit this app pins the model to. */
  const val HF_COMMIT = "86b903a293f96d042bb92e1b7af333d94114458f"

  const val HF_REPO_URL = "https://huggingface.co/$HF_REPO_ORG/$HF_REPO_NAME/tree/$HF_COMMIT"

  /** Direct (resolve) URL for the model file. */
  const val DOWNLOAD_URL =
    "https://huggingface.co/$HF_REPO_ORG/$HF_REPO_NAME/resolve/$HF_COMMIT/$MODEL_FILE_NAME"

  /** HTTP 416, which a resume request past the end of the file receives. */
  private const val HTTP_RANGE_NOT_SATISFIABLE = 416

  /** Model lifecycle state observed by the UI. */
  sealed interface Status {
    /** No model file and no partial download on disk. */
    data object Missing : Status

    /**
     * Bytes left by an interrupted download, with no download running.
     *
     * This is distinct from [Downloading] so the screen can offer Resume/Delete instead of
     * showing a progress bar that never moves after a process restart.
     */
    data class Partial(val received: Long, val total: Long) : Status

    /** A download is running; [received]/[total] drive the progress UI. */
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

  private fun stampFile(): File = File(appContext.filesDir, "model_verified_sha256")

  private fun expectedStamp(file: File): String =
    "$MODEL_SHA256:${file.length()}:${file.lastModified()}"

  private fun hasValidStamp(file: File): Boolean =
    runCatching {
        val stamp = stampFile()
        stamp.exists() && stamp.readText().trim() == expectedStamp(file)
      }
      .getOrDefault(false)

  private fun writeStamp(file: File) {
    runCatching { stampFile().writeText(expectedStamp(file)) }
  }

  private fun clearStamp() {
    runCatching { stampFile().delete() }
  }

  private fun verifyFileIntegrity(file: File): Boolean {
    if (file.length() != MODEL_TOTAL_BYTES) return false
    if (hasValidStamp(file)) return true
    val actual = sha256Hex(file)
    if (actual == MODEL_SHA256) {
      writeStamp(file)
      return true
    }
    return false
  }

  internal fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(1 shl 20)
    FileInputStream(file).use { input ->
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        digest.update(buffer, 0, read)
      }
    }
    return bytesToHex(digest.digest())
  }

  internal fun bytesToHex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    val hex = "0123456789abcdef"
    for (i in bytes.indices) {
      val v = bytes[i].toInt() and 0xFF
      chars[i * 2] = hex[v ushr 4]
      chars[i * 2 + 1] = hex[v and 0x0F]
    }
    return String(chars)
  }

  /** Initializes the store; call once from [android.app.Application.onCreate]. */
  fun init(context: Context) {
    appContext = context.applicationContext
    refresh()
  }

  /** Recomputes [status] from what is on disk. */
  fun refresh() {
    if (!::appContext.isInitialized) return
    val file = modelFile()
    val partial = partialFile()
    _status.value =
      when {
        file.exists() && file.length() == MODEL_TOTAL_BYTES -> {
          if (verifyFileIntegrity(file)) {
            Status.Ready(file.absolutePath)
          } else {
            file.delete()
            clearStamp()
            Status.Error("Model file failed integrity check")
          }
        }
        file.exists() -> {
          clearStamp()
          Status.Error("Model file has unexpected size ${file.length()} bytes")
        }
        partial.length() == MODEL_TOTAL_BYTES -> {
          if (sha256Hex(partial) == MODEL_SHA256 && partial.renameTo(file)) {
            writeStamp(file)
            Status.Ready(file.absolutePath)
          } else if (partial.exists() && sha256Hex(partial) != MODEL_SHA256) {
            partial.delete()
            clearStamp()
            Status.Error("Model file failed integrity check")
          } else {
            Status.Partial(partial.length(), MODEL_TOTAL_BYTES)
          }
        }
        partial.length() > 0 && partial.length() < MODEL_TOTAL_BYTES ->
          Status.Partial(partial.length(), MODEL_TOTAL_BYTES)
        else -> {
          // Zero-byte or oversized leftovers cannot be resumed.
          if (partial.exists()) partial.delete()
          Status.Missing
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
          if (verifyFileIntegrity(target)) {
            _status.value = Status.Ready(target.absolutePath)
            return@withLock
          }
          target.delete()
          clearStamp()
        }
        // A wrong-size target makes renameTo fail at the end of the download.
        if (target.exists()) {
          target.delete()
          clearStamp()
        }

        var existing = partial.length()
        if (existing > MODEL_TOTAL_BYTES) {
          partial.delete()
          existing = 0
        }
        if (existing == MODEL_TOTAL_BYTES) {
          if (sha256Hex(partial) != MODEL_SHA256) {
            partial.delete()
            clearStamp()
            throw IllegalStateException("Downloaded model failed integrity check (SHA-256 mismatch)")
          }
          if (partial.renameTo(target)) {
            writeStamp(target)
            _status.value = Status.Ready(target.absolutePath)
            return@withLock
          }
          throw IllegalStateException("Could not move completed download into place")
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
          if (code == HTTP_RANGE_NOT_SATISFIABLE) {
            // The server has nothing at or after the requested offset. Keeping the file would make
            // every retry repeat the 416, so drop the unusable resume point.
            connection.disconnect()
            partial.delete()
            throw IllegalStateException(
              "The server rejected the saved download position; partial download removed",
            )
          }
          if (code !in intArrayOf(200, 206)) {
            throw IllegalStateException("HTTP $code from model host")
          }

          // A 200 means the server ignored our Range header: start over.
          val append = code == 206 && existing > 0
          if (code == 206) {
            // Trust but verify: a provider that resumes at a different offset would splice two
            // different parts of the file together and the size check would still pass.
            val serverStart = parseContentRangeStart(connection.getHeaderField("Content-Range"))
            val expectedStart = if (append) existing else 0L
            if (serverStart == null || serverStart != expectedStart) {
              connection.disconnect()
              partial.delete()
              throw IllegalStateException(
                "The server resumed at offset ${serverStart ?: "unknown"} instead of $expectedStart",
              )
            }
          }
          var received = if (append) existing else 0L
          if (!append && partial.exists()) {
            partial.delete()
          }

          _status.value = Status.Downloading(received = received, total = MODEL_TOTAL_BYTES)

          val streamDigest = if (!append) MessageDigest.getInstance("SHA-256") else null
          connection.inputStream.use { input ->
            try {
              FileOutputStream(partial, append).use { output ->
                val buffer = ByteArray(1 shl 20) // 1 MiB
                var lastEmit = 0L
                while (true) {
                  val read = input.read(buffer)
                  if (read < 0) break
                  output.write(buffer, 0, read)
                  streamDigest?.update(buffer, 0, read)
                  received += read
                  if (received > MODEL_TOTAL_BYTES) {
                    throw IllegalStateException(
                      "The model host sent more data than the expected $MODEL_TOTAL_BYTES bytes",
                    )
                  }
                  val now = System.currentTimeMillis()
                  if (now - lastEmit > 100 || received >= MODEL_TOTAL_BYTES) {
                    lastEmit = now
                    _status.value =
                      Status.Downloading(received = received, total = MODEL_TOTAL_BYTES)
                  }
                }
              }
            } finally {
              connection.disconnect()
            }
          }

          if (partial.length() != MODEL_TOTAL_BYTES) {
            throw IllegalStateException(
              "Download incomplete: ${partial.length()} of $MODEL_TOTAL_BYTES bytes",
            )
          }
          val actualDigest =
            if (streamDigest != null) bytesToHex(streamDigest.digest()) else sha256Hex(partial)
          if (actualDigest != MODEL_SHA256) {
            partial.delete()
            clearStamp()
            throw IllegalStateException("Downloaded model failed integrity check (SHA-256 mismatch)")
          }
          if (!partial.renameTo(target)) {
            throw IllegalStateException("Could not move completed download into place")
          }
          writeStamp(target)
          _status.value = Status.Ready(target.absolutePath)
          Log.d(TAG, "Model download complete: ${target.absolutePath}")
        } catch (t: Throwable) {
          Log.e(TAG, "Model download failed", t)
          _status.value = Status.Error(t.message ?: "Download failed")
          throw t
        }
      }
    }

  /** Parses the first byte position out of a `Content-Range: bytes 123-456/789` header. */
  private fun parseContentRangeStart(header: String?): Long? {
    val value = header?.trim() ?: return null
    if (!value.startsWith("bytes ", ignoreCase = true)) return null
    return value
      .substringAfter(' ')
      .substringBefore('-')
      .trim()
      .toLongOrNull()
  }

  /** Deletes the model and any partial download. */
  suspend fun delete() =
    withContext(Dispatchers.IO) {
      modelFile().delete()
      partialFile().delete()
      clearStamp()
      refresh()
    }
}
