package com.sohamw03.mediasearch.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "IndexImporter"

/**
 * Installs an existing vector index database into the app.
 *
 * The app does not ship a pre-built index; instead the user can pick a database file (for example
 * one exported from another install of this app) through the Indexes screen. The file must be a
 * MediaPipe `SqliteVectorStore` database (`rag_vector_store` table with embeddings), and it
 * becomes the app's active index.
 */
object IndexImporter {
  /** Anything smaller than this is treated as a truncated or invalid database. */
  private const val MIN_VALID_DB_BYTES = 64L * 1024

  private const val VECTOR_TABLE = "rag_vector_store"

  sealed interface ImportResult {
    data class Success(val recordCount: Int, val sizeBytes: Long) : ImportResult

    data class Failure(val message: String) : ImportResult
  }

  /**
   * Finishes or undoes an import that was interrupted by process death.
   *
   * Import parks the current database at `<name>.previous` while the selected file is installed.
   * If the process died in that window the live path is missing (or holds a partial copy) and the
   * parked file is the only complete index. This must run before anything opens the vector store;
   * otherwise the next import would sweep the parked file and the user's index would be gone.
   *
   * @return true when a database was restored from the parked copy.
   */
  fun recoverInterruptedImport(context: Context): Boolean {
    val target = File(ModelProvider.databasePath(context))
    val dir = target.parentFile ?: return false
    val tmp = File(dir, "${target.name}.import")
    val backup = File(dir, "${target.name}.previous")
    // A partially copied import is never usable.
    deleteWithSidecars(tmp)
    if (!backup.exists()) return false

    if (!looksLikeSqliteDatabase(target)) {
      Log.w(TAG, "Restoring ${target.name} from an interrupted import")
      deleteWithSidecars(target)
      val restored =
        backup.renameTo(target) ||
          runCatching {
            backup.copyTo(target, overwrite = true)
            // A short copy still starts with the SQLite header, so compare the full length.
            target.length() == backup.length()
          }.getOrDefault(false)
      if (!restored) {
        Log.e(TAG, "Could not restore the parked index at ${backup.absolutePath}")
        // Never leave a half-written live file next to the only good copy: the next launch
        // would treat it as intact and delete the parked database.
        deleteWithSidecars(target)
        return false
      }
      // The parked WAL/journal belongs to the restored database.
      for (suffix in SQLITE_SIDECAR_SUFFIXES) {
        val parked = File(dir, backup.name + suffix)
        val live = File(dir, target.name + suffix)
        live.delete()
        if (parked.exists() && !parked.renameTo(live)) parked.delete()
      }
      if (backup.exists()) deleteWithSidecars(backup)
      return true
    }

    // The live database is intact, so the parked rollback is stale.
    deleteWithSidecars(backup)
    for (suffix in SQLITE_SIDECAR_SUFFIXES) {
      File(dir, backup.name + suffix).delete()
    }
    return false
  }

  /**
   * Copies the database at [uri] over the app's vector store, after validating it.
   *
   * The current database is kept aside as a rollback until the new file is in place, so a failed
   * import cannot destroy the existing index.
   */
  suspend fun importFromUri(context: Context, uri: Uri): ImportResult =
    withContext(Dispatchers.IO) {
      val target = File(ModelProvider.databasePath(context))
      val dir = target.parentFile
      if (dir == null) {
        return@withContext ImportResult.Failure("The index directory is unavailable.")
      }
      dir.mkdirs()

      // Settle any earlier interrupted import before looking at the scratch files, so a stale
      // `.previous` is either restored or removed deliberately rather than swept.
      recoverInterruptedImport(context)

      val tmp = File(dir, "${target.name}.import")
      val backup = File(dir, "${target.name}.previous")
      // Sweep the scratch file and its sidecars from previous attempts.
      deleteWithSidecars(tmp)

      try {
        val input = context.contentResolver.openInputStream(uri)
        if (input == null) {
          return@withContext ImportResult.Failure("Couldn't open the selected file.")
        }
        input.use { source ->
          tmp.outputStream().use { dest -> source.copyTo(dest, bufferSize = 1 shl 20) }
        }

        if (tmp.length() < MIN_VALID_DB_BYTES) {
          deleteWithSidecars(tmp)
          return@withContext ImportResult.Failure("That file is too small to be an index database.")
        }
        val recordCount = countVectorRecords(tmp)
        if (recordCount == null) {
          deleteWithSidecars(tmp)
          return@withContext ImportResult.Failure(
            "That file isn't a Media Search index (no vector data found)."
          )
        }
        if (recordCount == 0) {
          deleteWithSidecars(tmp)
          return@withContext ImportResult.Failure("That index contains no usable vectors.")
        }

        // Swap the files, keeping the current database - and its SQLite sidecar files - as a
        // rollback until the new one is in place. The sidecars matter: SQLite locates "-wal",
        // "-shm" and "-journal" files by name next to the database, so a stale sidecar left over
        // from the old database makes the freshly imported one read as empty (or refuse to open).
        val sidecarSuffixes = listOf("-wal", "-shm", "-journal")
        if (target.exists() && !target.renameTo(backup)) {
          deleteWithSidecars(tmp)
          return@withContext ImportResult.Failure("Couldn't replace the current index.")
        }
        val parkedSidecars = mutableListOf<Pair<File, File>>()
        for (suffix in sidecarSuffixes) {
          val from = File(dir, target.name + suffix)
          val to = File(dir, backup.name + suffix)
          to.delete()
          if (from.exists() && from.renameTo(to)) parkedSidecars.add(Pair(from, to))
        }

        deleteSidecars(tmp)
        // Rename rather than copy over the live file: a copy interrupted by process death would
        // leave a truncated database whose SQLite header still looks valid, and startup recovery
        // would then discard the parked rollback.
        val installed = tmp.renameTo(target)
        if (!installed) {
          deleteWithSidecars(tmp)
          // Put the previous database back, sidecars and all.
          if (backup.exists()) {
            target.delete()
            backup.renameTo(target)
            for ((from, to) in parkedSidecars) if (to.exists()) to.renameTo(from)
          }
          return@withContext ImportResult.Failure("Couldn't write the index into app storage.")
        }
        backup.delete()
        // Remove the parked sidecars once the new database is in place, and sweep any strays a
        // still-winding-down indexing worker may have recreated for the old file.
        for (suffix in sidecarSuffixes) {
          File(dir, backup.name + suffix).delete()
          File(dir, target.name + suffix).delete()
        }

        val stats = IndexCatalog.readDbStats(target)
        Log.d(TAG, "Imported index: ${stats.recordCount} records, ${stats.fileBytes} bytes")
        ImportResult.Success(recordCount = stats.recordCount, sizeBytes = stats.fileBytes)
      } catch (t: Throwable) {
        Log.e(TAG, "Index import failed", t)
        deleteWithSidecars(tmp)
        ImportResult.Failure("Import failed: ${t.message ?: "unknown error"}")
      }
    }

  /** Deletes a scratch database and any SQLite sidecar files it may have created. */
  private fun deleteWithSidecars(db: File) {
    deleteSidecars(db)
    db.delete()
  }

  private fun deleteSidecars(db: File) {
    for (suffix in listOf("-wal", "-shm", "-journal")) {
      File(db.absolutePath + suffix).delete()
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
