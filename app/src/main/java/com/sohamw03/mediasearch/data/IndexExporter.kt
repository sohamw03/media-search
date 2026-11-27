package com.sohamw03.mediasearch.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "IndexExporter"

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
      temp.delete()
      try {
        val db =
          SQLiteDatabase.openDatabase(live.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
          db.rawQuery("PRAGMA busy_timeout = 5000", null).use { it.moveToFirst() }
          db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
          val escapedPath = temp.absolutePath.replace("'", "''")
          db.execSQL("VACUUM INTO '$escapedPath'")
        } finally {
          db.close()
        }

        if (!temp.exists() || temp.length() == 0L) {
          return@withContext ExportResult.Failure("Couldn't create a complete copy of the index.")
        }
        if (IndexCatalog.readDbStats(temp).itemCount <= 0) {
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
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        Log.e(TAG, "Index export failed", t)
        ExportResult.Failure("Couldn't export the index: ${t.message ?: "unknown error"}")
      } finally {
        deleteWithSidecars(temp)
      }
    }

  private fun deleteWithSidecars(db: File) {
    for (suffix in SQLITE_SIDECAR_SUFFIXES) {
      File(db.absolutePath + suffix).delete()
    }
    db.delete()
  }
}
