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
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "IndexSeeder"

/**
 * Unpacks the pre-built vector index that ships inside the APK.
 *
 * The asset is a MediaPipe `SqliteVectorStore` database containing embeddings for a photo library
 * that was indexed by Edge Gallery's Smart Album on this device, so the app can search without
 * re-embedding anything. Users can still rebuild the index from scratch via the "Rebuild search
 * index" menu action.
 *
 * Seeding is skipped whenever a database already exists (so progress survives app restarts and the
 * pre-built index never overwrites a newer one).
 */
object IndexSeeder {
  /** Asset path of the pre-built index database. */
  private const val INDEX_ASSET_PATH = "prebuilt_index/media_search_vectors.db"

  /** Anything smaller than this is treated as a missing or truncated database. */
  private const val MIN_VALID_DB_BYTES = 64L * 1024

  private val mutex = Mutex()

  @Volatile private var seeded = false

  /**
   * Ensures the vector database exists on disk, copying it out of the APK assets on first run.
   *
   * @return `true` when the database is present after this call. Failures are logged and reported
   *   as `false`; the app then behaves as if no pre-built index was available and simply indexes
   *   the library itself.
   */
  suspend fun ensureSeeded(context: Context): Boolean =
    withContext(Dispatchers.IO) {
      if (seeded) return@withContext true
      mutex.withLock {
        if (seeded) return@withLock true

        val target = File(ModelProvider.databasePath(context))
        if (target.exists() && target.length() >= MIN_VALID_DB_BYTES) {
          seeded = true
          return@withLock true
        }

        try {
          val tmp = File(target.absolutePath + ".seedtmp")
          tmp.delete()
          context.assets.open(INDEX_ASSET_PATH).use { input ->
            tmp.outputStream().use { output -> input.copyTo(output, bufferSize = 1 shl 20) }
          }
          if (tmp.length() < MIN_VALID_DB_BYTES) {
            throw IllegalStateException("Seeded index is too small: ${tmp.length()} bytes")
          }
          if (target.exists()) target.delete()
          if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
          }
          seeded = true
          Log.d(TAG, "Seeded pre-built index (${target.length()} bytes) at ${target.absolutePath}")
          true
        } catch (t: Throwable) {
          Log.e(TAG, "Failed to seed the pre-built index; the app will index on its own", t)
          false
        }
      }
    }
}
