package com.sohamw03.mediasearch.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "IndexExporter"

/**
 * Writes a transferable copy of the active vector index.
 *
 * The live database is in WAL mode and may be open by search or indexing, so a plain file copy
 * would miss recent rows. SQLite's `VACUUM INTO` produces a complete, self-contained snapshot from
 * a separate connection without stopping either user of the database.
 */
object IndexExporter {
  sealed interface ExportResult {
    data class Success(val sizeBytes: Long) : ExportResult

    data class Failure(val message: String) : ExportResult
  }

  suspend fun exportToUri(context: Context, uri: Uri): ExportResult =
    withContext(Dispatchers.IO) {
      val live = File(ModelProvider.databasePath(context))
      if (!live.exists() || live.length() == 0L) {
        return@withContext ExportResult.Failure("There is no index file to export yet.")
      }

      val temp = File.createTempFile("media-search-index-export-", ".db", context.cacheDir)
      // VACUUM INTO refuses to overwrite an existing file.
      temp.delete()
      try {
        val db =
          SQLiteDatabase.openDatabase(live.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
          // A run may hold the write lock for a moment; wait rather than failing immediately.
          db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
          val escapedPath = temp.absolutePath.replace("'", "''")
          db.execSQL("VACUUM INTO '$escapedPath'")
        } finally {
          db.close()
        }

        if (!temp.exists() || temp.length() == 0L) {
          return@withContext ExportResult.Failure("Couldn't create a complete copy of the index.")
        }
        if (IndexCatalog.readDbStats(temp).recordCount <= 0) {
          return@withContext ExportResult.Failure("The active index contains no usable vectors.")
        }

        val output =
          context.contentResolver.openOutputStream(uri)
            ?: return@withContext ExportResult.Failure("Couldn't open the selected destination.")
        output.use { destination ->
          temp.inputStream().use { source ->
            source.copyTo(destination, bufferSize = 1 shl 20)
          }
        }
        val sizeBytes = temp.length()
        Log.d(TAG, "Exported index: $sizeBytes bytes")
        ExportResult.Success(sizeBytes)
      } catch (t: Throwable) {
        Log.e(TAG, "Index export failed", t)
        ExportResult.Failure("Couldn't export the index: ${t.message ?: "unknown error"}")
      } finally {
        deleteWithSidecars(temp)
      }
    }

  private fun deleteWithSidecars(db: File) {
    for (suffix in listOf("-wal", "-shm", "-journal")) {
      File(db.absolutePath + suffix).delete()
    }
    db.delete()
  }
}
