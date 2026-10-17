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
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "IndexImporter"

/**
 * Installs an existing vector index database into the app.
 *
 * The app does not ship a pre-built index; instead the user can pick a database file (for example
 * one exported from another install of this app) through the Index history screen. The file must
 * be a MediaPipe `SqliteVectorStore` database (`rag_vector_store` table with embeddings), and it
 * replaces whatever index is currently stored.
 */
object IndexImporter {
  /** Trigger label recorded for imports, rendered by the Index history screen. */
  const val TRIGGER_IMPORTED = "imported"

  /** Anything smaller than this is treated as a truncated or invalid database. */
  private const val MIN_VALID_DB_BYTES = 64L * 1024

  private const val VECTOR_TABLE = "rag_vector_store"

  sealed interface ImportResult {
    data class Success(val recordCount: Int) : ImportResult

    data class Failure(val message: String) : ImportResult
  }

  /**
   * Copies the database at [uri] over the app's vector store, after validating it.
   *
   * The current database is kept aside as a rollback until the new file is in place, so a failed
   * import cannot destroy the existing index. On success a history entry is recorded.
   */
  suspend fun importFromUri(context: Context, uri: Uri): ImportResult =
    withContext(Dispatchers.IO) {
      val startedAt = System.currentTimeMillis()
      val target = File(ModelProvider.databasePath(context))
      val dir = target.parentFile
      if (dir == null) {
        return@withContext ImportResult.Failure("The index directory is unavailable.")
      }
      dir.mkdirs()

      val tmp = File(dir, "${target.name}.import")
      val backup = File(dir, "${target.name}.previous")
      tmp.delete()
      backup.delete()

      try {
        val input = context.contentResolver.openInputStream(uri)
        if (input == null) {
          return@withContext ImportResult.Failure("Couldn't open the selected file.")
        }
        input.use { source ->
          tmp.outputStream().use { dest -> source.copyTo(dest, bufferSize = 1 shl 20) }
        }

        if (tmp.length() < MIN_VALID_DB_BYTES) {
          tmp.delete()
          return@withContext ImportResult.Failure("That file is too small to be an index database.")
        }
        val recordCount = countVectorRecords(tmp)
        if (recordCount == null) {
          tmp.delete()
          return@withContext ImportResult.Failure(
            "That file isn't a Media Search index (no vector data found)."
          )
        }
        if (recordCount == 0) {
          tmp.delete()
          return@withContext ImportResult.Failure("That index contains no usable vectors.")
        }

        // Swap the files, keeping the current database - and its SQLite sidecar files - as a
        // rollback until the new one is in place. The sidecars matter: SQLite locates "-wal",
        // "-shm" and "-journal" files by name next to the database, so a stale sidecar left over
        // from the old database makes the freshly imported one read as empty (or refuse to open).
        val sidecarSuffixes = listOf("-wal", "-shm", "-journal")
        if (target.exists() && !target.renameTo(backup)) {
          tmp.delete()
          return@withContext ImportResult.Failure("Couldn't replace the current index.")
        }
        val parkedSidecars = mutableListOf<Pair<File, File>>()
        for (suffix in sidecarSuffixes) {
          val from = File(dir, target.name + suffix)
          val to = File(dir, backup.name + suffix)
          to.delete()
          if (from.exists() && from.renameTo(to)) parkedSidecars.add(Pair(from, to))
        }

        var installed = tmp.renameTo(target)
        if (!installed) {
          installed = runCatching { tmp.copyTo(target, overwrite = true) }.isSuccess
          tmp.delete()
        }
        if (!installed) {
          // Put the previous database back, sidecars and all.
          target.delete()
          if (backup.exists()) backup.renameTo(target)
          for ((from, to) in parkedSidecars) if (to.exists()) to.renameTo(from)
          return@withContext ImportResult.Failure("Couldn't write the index into app storage.")
        }
        backup.delete()
        // Remove the parked sidecars once the new database is in place, and sweep any strays a
        // still-winding-down indexing worker may have recreated for the old file.
        for (suffix in sidecarSuffixes) {
          File(dir, backup.name + suffix).delete()
          File(dir, target.name + suffix).delete()
        }

        val stats = IndexHistoryStore.readDbStats(context)
        IndexHistoryStore.append(
          context,
          IndexHistoryEntry(
            id = UUID.randomUUID().toString(),
            kind = IndexHistoryKind.SEEDED,
            trigger = TRIGGER_IMPORTED,
            startedAtMillis = startedAt,
            finishedAtMillis = System.currentTimeMillis(),
            addedCount = stats.recordCount,
            skippedCount = 0,
            failedCount = 0,
            libraryCount = 0,
            completed = true,
            dbRecords = stats.recordCount,
            dbBytes = stats.fileBytes,
          ),
        )
        Log.d(TAG, "Imported index: ${stats.recordCount} records, ${stats.fileBytes} bytes")
        ImportResult.Success(recordCount = stats.recordCount)
      } catch (t: Throwable) {
        Log.e(TAG, "Index import failed", t)
        tmp.delete()
        ImportResult.Failure("Import failed: ${t.message ?: "unknown error"}")
      }
    }

  /** Returns the number of embedded records in [file], or `null` when it is not a vector database. */
  private fun countVectorRecords(file: File): Int? =
    try {
      val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
      try {
        val tableExists =
          db.rawQuery(
              "SELECT name FROM sqlite_master WHERE type='table' AND name = ?",
              arrayOf(VECTOR_TABLE),
            )
            .use { it.moveToFirst() }
        if (!tableExists) {
          null
        } else {
          db.rawQuery("SELECT count(*) FROM $VECTOR_TABLE WHERE embeddings IS NOT NULL", null)
            .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }
      } finally {
        db.close()
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Not a readable SQLite database: ${file.name}", t)
      null
    }
}
