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
import android.util.Log
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "IndexHistoryStore"

/** How an index history entry came to be. */
enum class IndexHistoryKind {
  /** An index database installed from a file (previously: shipped inside the APK). */
  SEEDED,

  /** A background indexing run that embedded new media. */
  RUN,
}

/** One recorded indexing event, shown on the Index history screen. */
data class IndexHistoryEntry(
  val id: String,
  val kind: IndexHistoryKind,
  val trigger: String,
  val startedAtMillis: Long,
  val finishedAtMillis: Long,
  val addedCount: Int,
  val skippedCount: Int,
  val failedCount: Int,
  val libraryCount: Int,
  val completed: Boolean,
  val dbRecords: Int,
  val dbBytes: Long,
)

/** Snapshot of the on-disk vector database. */
data class IndexDbStats(
  val fileBytes: Long,
  val lastModifiedMillis: Long,
  val recordCount: Int,
)

/**
 * Persists a small log of indexing events (seedings and background runs) as JSON inside the app's
 * index directory so the Index history screen can show how the vector store was built up over time.
 */
object IndexHistoryStore {
  private const val MAX_ENTRIES = 60

  private val mutex = Mutex()

  private fun historyFile(context: Context): File =
    File(context.filesDir, "index/index_history.json")

  /** Reads all entries, newest first. Corrupt or missing files read as an empty history. */
  suspend fun read(context: Context): List<IndexHistoryEntry> =
    withContext(Dispatchers.IO) {
      mutex.withLock { readLocked(context) }
    }

  /** Prepends [entry] to the history, trimming the log to the newest [MAX_ENTRIES] events. */
  suspend fun append(context: Context, entry: IndexHistoryEntry) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val existing = readLocked(context)
        writeLocked(context, (listOf(entry) + existing).take(MAX_ENTRIES))
      }
    }

  /** Deletes the whole log. */
  suspend fun clear(context: Context) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val file = historyFile(context)
        if (file.exists()) file.delete()
      }
    }

  private fun readLocked(context: Context): List<IndexHistoryEntry> {
    val file = historyFile(context)
    if (!file.exists()) return emptyList()
    return try {
      val array = JSONArray(file.readText())
      buildList {
        for (i in 0 until array.length()) {
          val obj = array.optJSONObject(i) ?: continue
          add(entryFromJson(obj))
        }
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read index history; starting fresh", t)
      emptyList()
    }
  }

  private fun writeLocked(context: Context, entries: List<IndexHistoryEntry>) {
    try {
      val file = historyFile(context)
      file.parentFile?.mkdirs()
      val array = JSONArray()
      for (entry in entries) {
        array.put(entryToJson(entry))
      }
      val tmp = File(file.absolutePath + ".tmp")
      tmp.writeText(array.toString())
      if (file.exists()) file.delete()
      if (!tmp.renameTo(file)) {
        tmp.copyTo(file, overwrite = true)
        tmp.delete()
      }
    } catch (t: Throwable) {
      Log.e(TAG, "Could not write index history", t)
    }
  }

  private fun entryToJson(entry: IndexHistoryEntry): JSONObject =
    JSONObject().apply {
      put("id", entry.id)
      put("kind", entry.kind.name)
      put("trigger", entry.trigger)
      put("startedAt", entry.startedAtMillis)
      put("finishedAt", entry.finishedAtMillis)
      put("added", entry.addedCount)
      put("skipped", entry.skippedCount)
      put("failed", entry.failedCount)
      put("library", entry.libraryCount)
      put("completed", entry.completed)
      put("dbRecords", entry.dbRecords)
      put("dbBytes", entry.dbBytes)
    }

  private fun entryFromJson(obj: JSONObject): IndexHistoryEntry =
    IndexHistoryEntry(
      id = obj.optString("id"),
      kind =
        runCatching { IndexHistoryKind.valueOf(obj.optString("kind")) }
          .getOrDefault(IndexHistoryKind.RUN),
      trigger = obj.optString("trigger"),
      startedAtMillis = obj.optLong("startedAt"),
      finishedAtMillis = obj.optLong("finishedAt"),
      addedCount = obj.optInt("added"),
      skippedCount = obj.optInt("skipped"),
      failedCount = obj.optInt("failed"),
      libraryCount = obj.optInt("library"),
      completed = obj.optBoolean("completed", true),
      dbRecords = obj.optInt("dbRecords"),
      dbBytes = obj.optLong("dbBytes"),
    )

  /**
   * Reads the on-disk database stats: file size, last-modified time, and the number of stored
   * records that carry an embedding. Never throws; a locked or missing database yields zeros.
   */
  suspend fun readDbStats(context: Context): IndexDbStats =
    withContext(Dispatchers.IO) {
      val file = File(ModelProvider.databasePath(context))
      if (!file.exists()) return@withContext IndexDbStats(0L, 0L, 0)
      var count = 0
      try {
        val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
          db.rawQuery("SELECT count(*) FROM rag_vector_store WHERE embeddings IS NOT NULL", null)
            .use { cursor ->
              if (cursor.moveToFirst()) count = cursor.getInt(0)
            }
        } finally {
          db.close()
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read vector database stats", t)
      }
      IndexDbStats(fileBytes = file.length(), lastModifiedMillis = file.lastModified(), recordCount = count)
    }
}
