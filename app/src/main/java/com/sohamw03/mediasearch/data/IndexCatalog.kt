package com.sohamw03.mediasearch.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "IndexCatalog"

/** Keeps DELETE statements below SQLite's bound-parameter limit. */
private const val SQLITE_DELETE_BATCH_SIZE = 900

/** One selectable index: an imported database or the index built on this device. */
data class IndexVersion(
  val id: String,
  val label: String,
  val source: String,
  val createdAtMillis: Long,
  val updatedAtMillis: Long,
  val itemCount: Int,
  val sizeBytes: Long,
) {
  val isImported: Boolean
    get() = source == IndexCatalog.SOURCE_IMPORT
}

/** Snapshot of a vector database file on disk. */
data class IndexDbStats(
  val fileBytes: Long,
  val lastModifiedMillis: Long,
  val itemCount: Int,
)

/**
 * Keeps track of every index the app has: the active one (serving search) plus previously used
 * ones parked in `files/index/versions/`, so the user can switch between old and new indexes and
 * carry on indexing from whichever they pick.
 *
 * The active index always lives at [ModelProvider.databasePath] so the rest of the app can keep
 * using a single fixed path; archived indexes are full database copies named after their entry.
 */
object IndexCatalog {
  const val SOURCE_IMPORT = "import"
  const val SOURCE_DEVICE = "device"

  private const val LABEL_DEVICE = "On-device index"
  private const val LABEL_IMPORTED = "Imported index"

  private const val VECTOR_TABLE = "rag_vector_store"

  private data class Catalog(val activeId: String?, val versions: List<IndexVersion>)

  /** What the UI needs: which index is active and the full list, newest changes first. */
  data class Snapshot(val activeId: String?, val versions: List<IndexVersion>)

  private val mutex = Mutex()
  private val catalogLock = Any()

  fun activeVersionId(context: Context): String =
    synchronized(catalogLock) {
      val catalog = readLocked(context)
      catalog.activeId ?: catalog.versions.firstOrNull()?.id ?: initLocked(context).activeId!!
    }

  // ---------------------------------------------------------------------------------------------
  // Paths
  // ---------------------------------------------------------------------------------------------

  private fun indexDir(context: Context): File =
    File(context.filesDir, "index").apply { mkdirs() }

  private fun catalogFile(context: Context): File = File(indexDir(context), "catalog.json")

  private fun versionsDir(context: Context): File =
    File(indexDir(context), "versions").apply { mkdirs() }

  private fun versionFile(context: Context, id: String): File = File(versionsDir(context), "$id.db")

  private fun liveFile(context: Context): File = File(ModelProvider.databasePath(context))

  // ---------------------------------------------------------------------------------------------
  // Reading
  // ---------------------------------------------------------------------------------------------

  /**
   * Reads the catalog, creating it on first use, and refreshes every entry's item count and size
   * from its database. The active entry's count comes from [activeItemCount] rather than opening
   * the live WAL database, which the native vector store holds open.
   */
  suspend fun read(context: Context, activeItemCount: Int? = null): Snapshot =
    withContext(Dispatchers.IO) { mutex.withLock { snapshotLocked(context, activeItemCount) } }

  private fun snapshotLocked(context: Context, activeItemCount: Int?): Snapshot {
    var catalog = readLocked(context)
    val activeId = catalog.activeId
    var changed = false
    val refreshed =
      catalog.versions.map { version ->
        if (version.id == activeId) {
          val stats =
            readLiveFileStats(
              live = liveFile(context),
              fallbackItemCount = version.itemCount,
              activeItemCount = activeItemCount,
            )
          if (stats.itemCount != version.itemCount || stats.fileBytes != version.sizeBytes) {
            changed = true
            version.copy(
              itemCount = stats.itemCount,
              sizeBytes = stats.fileBytes,
              updatedAtMillis = maxOf(version.updatedAtMillis, stats.lastModifiedMillis),
            )
          } else {
            version
          }
        } else {
          val stats = readDbStats(versionFile(context, version.id))
          if (stats.itemCount != version.itemCount || stats.fileBytes != version.sizeBytes) {
            changed = true
            version.copy(itemCount = stats.itemCount, sizeBytes = stats.fileBytes)
          } else {
            version
          }
        }
      }
    if (changed) {
      catalog = catalog.copy(versions = refreshed)
      writeLocked(context, catalog)
    }
    return Snapshot(
      activeId = catalog.activeId,
      versions = catalog.versions.sortedByDescending { it.updatedAtMillis },
    )
  }

  /**
   * Computes stats for the live database from file metadata only.
   *
   * Opening the live WAL database with `android.database.sqlite.SQLiteDatabase` while MediaPipe's
   * statically-linked `libsqlite_vector_store_jni.so` has `-shm` `mmap`ed in the same process
   * causes system `libsqlite.so` to release process-scoped POSIX `fcntl` locks and truncate `-shm`
   * on `close()`, triggering `SIGBUS (BUS_ADRERR)` in the native vector store.
   */
  private fun readLiveFileStats(
    live: File,
    fallbackItemCount: Int,
    activeItemCount: Int?,
  ): IndexDbStats {
    if (!live.exists()) {
      return IndexDbStats(
        fileBytes = 0L,
        lastModifiedMillis = 0L,
        itemCount = activeItemCount ?: 0,
      )
    }
    val wal = File(live.absolutePath + "-wal")
    val walBytes = if (wal.exists()) wal.length() else 0L
    val walModified = if (wal.exists()) wal.lastModified() else 0L
    return IndexDbStats(
      fileBytes = live.length() + walBytes,
      lastModifiedMillis = maxOf(live.lastModified(), walModified),
      itemCount = activeItemCount ?: fallbackItemCount,
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Mutations
  // ---------------------------------------------------------------------------------------------

  private data class SnapshotResult(val catalog: Catalog, val succeeded: Boolean)

  /**
   * Copies the active index out to the versions folder (with a WAL checkpoint first, so the copy
   * is a complete, self-contained database). Call with every database handle closed.
   */
  suspend fun snapshotActive(context: Context): Boolean =
    withContext(Dispatchers.IO) {
      mutex.withLock { snapshotActiveLocked(context, readLocked(context)).succeeded }
    }

  private fun snapshotActiveLocked(context: Context, catalog: Catalog): SnapshotResult {
    val id = catalog.activeId ?: return SnapshotResult(catalog, succeeded = true)
    val entry = catalog.versions.find { it.id == id } ?: return SnapshotResult(catalog, succeeded = true)
    val live = liveFile(context)
    if (!live.exists()) return SnapshotResult(catalog, succeeded = true)
    checkpoint(live)
    val dest = versionFile(context, id)
    val tmp = File(dest.parentFile, "${dest.name}.tmp")
    try {
      deleteWithSidecars(tmp)
      live.copyTo(tmp, overwrite = true)
      if (!tmp.exists() || tmp.length() != live.length()) {
        deleteWithSidecars(tmp)
        Log.w(TAG, "Active index snapshot copy was incomplete")
        return SnapshotResult(catalog, succeeded = false)
      }
      if (!tmp.renameTo(dest)) {
        tmp.copyTo(dest, overwrite = true)
        tmp.delete()
      }
    } catch (t: Throwable) {
      deleteWithSidecars(tmp)
      Log.w(TAG, "Could not snapshot the active index", t)
      return SnapshotResult(catalog, succeeded = false)
    }
    val stats = readDbStats(dest)
    val updated =
      entry.copy(
        itemCount = stats.itemCount,
        sizeBytes = dest.length(),
        updatedAtMillis = System.currentTimeMillis(),
      )
    val next = catalog.copy(versions = catalog.versions.map { if (it.id == id) updated else it })
    writeLocked(context, next)
    return SnapshotResult(next, succeeded = true)
  }

  /**
   * Makes [id] the active index: the current active index is snapshotted first, then the selected
   * version takes its place at the live path. Call with every database handle closed.
   */
  suspend fun activate(context: Context, id: String): Boolean =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        var catalog = readLocked(context)
        if (catalog.activeId == id) return@withLock true
        catalog.versions.find { it.id == id } ?: return@withLock false
        val src = versionFile(context, id)
        if (!src.exists()) return@withLock false

        val snapshotResult = snapshotActiveLocked(context, catalog)
        if (!snapshotResult.succeeded) {
          Log.e(TAG, "Aborting index switch because preserving the active index failed")
          return@withLock false
        }
        catalog = snapshotResult.catalog

        val live = liveFile(context)
        val tmp = File(live.parentFile, "${live.name}.activate")
        val installed =
          try {
            deleteWithSidecars(tmp)
            src.copyTo(tmp, overwrite = true)
            if (tmp.length() != src.length()) {
              Log.e(TAG, "The index copy is incomplete; keeping the current index")
              false
            } else {
              deleteWithSidecars(live)
              // Rename, never copy, over the live path: a partial copy looks like a valid
              // database to the startup header check and would hide the parked snapshot.
              tmp.renameTo(live)
            }
          } catch (t: Throwable) {
            Log.e(TAG, "Could not switch to the selected index", t)
            false
          }
        if (!installed) {
          deleteWithSidecars(tmp)
          // The live file may already be gone. Put the snapshot of the previous index back now,
          // rather than leaving the app to open an empty database until the next launch.
          recoverInterruptedActivation(context)
          return@withLock false
        }
        deleteSidecars(live)
        writeLocked(context, catalog.copy(activeId = id))
        true
      }
    }

  /**
   * Restores the live database after an index switch was interrupted.
   *
   * [activate] snapshots the current index into the versions folder before replacing the live
   * file, so that parked copy is complete. If the process died after the live file was removed,
   * this puts the snapshot back before the vector store is opened. Call at startup, before any
   * service reads the index.
   */
  fun recoverInterruptedActivation(context: Context) {
    val live = liveFile(context)
    val dir = live.parentFile ?: return
    val tmp = File(dir, "${live.name}.activate")
    val restore = File(dir, "${live.name}.restore")
    deleteWithSidecars(restore)
    if (looksLikeSqliteDatabase(live)) {
      // The live file is complete; the temp copy belongs to a switch that never finished.
      deleteWithSidecars(tmp)
      return
    }
    val catalog =
      try {
        readLocked(context)
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read the index catalog while recovering", t)
        return
      }
    val activeId = catalog.activeId ?: return
    val parked = versionFile(context, activeId)
    if (!parked.exists()) {
      deleteWithSidecars(tmp)
      return
    }
    Log.w(TAG, "Restoring the active index after an interrupted switch")
    deleteWithSidecars(live)
    deleteWithSidecars(tmp)
    try {
      // Copy to a scratch name first: if the process dies mid-copy, live stays missing and the
      // next launch simply tries again instead of opening a truncated database.
      deleteWithSidecars(restore)
      parked.copyTo(restore, overwrite = true)
      if (restore.length() != parked.length() || !restore.renameTo(live)) {
        Log.e(TAG, "Could not put the restored index in place")
        deleteWithSidecars(restore)
        return
      }
      deleteSidecars(live)
    } catch (t: Throwable) {
      Log.e(TAG, "Could not restore the active index", t)
      deleteWithSidecars(restore)
    }
  }

  /** Records a freshly imported database as the new active index. */
  suspend fun registerImported(context: Context, itemCount: Int, sizeBytes: Long): String =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val catalog = readLocked(context)
        val now = System.currentTimeMillis()
        val entry =
          IndexVersion(
            id = UUID.randomUUID().toString(),
            label = LABEL_IMPORTED,
            source = SOURCE_IMPORT,
            createdAtMillis = now,
            updatedAtMillis = now,
            itemCount = itemCount,
            sizeBytes = sizeBytes,
          )
        IndexSidecars.deleteVersionSidecars(context, entry.id)
        IndexSidecars.ensureVersionDir(context, entry.id)
        writeLocked(
          context,
          catalog.copy(activeId = entry.id, versions = listOf(entry) + catalog.versions),
        )
        entry.id
      }
    }

  /**
   * Deletes the active index entirely and replaces it with a fresh, empty on-device index.
   *
   * The previous entry - an imported one included - is forgotten: its database file (and any
   * parked copy of it) is removed, so the next indexing run starts from a clean slate and nothing
   * keeps pointing at the deleted data. Parked versions are untouched. Call with every database
   * handle closed.
   */
  suspend fun resetActive(context: Context) {
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val catalog = readLocked(context)
        val previousId = catalog.activeId
        deleteWithSidecars(liveFile(context))
        if (previousId != null) {
          deleteWithSidecars(versionFile(context, previousId))
          IndexSidecars.deleteVersionSidecars(context, previousId)
        }
        val now = System.currentTimeMillis()
        val fresh =
          IndexVersion(
            id = UUID.randomUUID().toString(),
            label = LABEL_DEVICE,
            source = SOURCE_DEVICE,
            createdAtMillis = now,
            updatedAtMillis = now,
            itemCount = 0,
            sizeBytes = 0,
          )
        IndexSidecars.ensureVersionDir(context, fresh.id)
        writeLocked(
          context,
          Catalog(
            activeId = fresh.id,
            versions = listOf(fresh) + catalog.versions.filterNot { it.id == previousId },
          ),
        )
      }
    }
  }

  /** Deletes a parked index. The active index cannot be deleted this way. */
  suspend fun delete(context: Context, id: String): Boolean =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val catalog = readLocked(context)
        if (catalog.activeId == id) return@withLock false
        deleteWithSidecars(versionFile(context, id))
        IndexSidecars.deleteVersionSidecars(context, id)
        writeLocked(context, catalog.copy(versions = catalog.versions.filterNot { it.id == id }))
        true
      }
    }

  // ---------------------------------------------------------------------------------------------
  // Database helpers
  // ---------------------------------------------------------------------------------------------

  /**
   * Folds the write-ahead log back into the main file so a plain file copy is a complete database.
   * Never throws; a locked or missing database just skips the checkpoint.
   */
  private fun checkpoint(file: File) {
    try {
      SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor -> cursor.moveToFirst() }
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not checkpoint ${file.name}", t)
    }
  }

  private fun deleteSidecars(db: File) {
    for (suffix in listOf("-wal", "-shm", "-journal")) {
      File(db.absolutePath + suffix).delete()
    }
  }

  private fun deleteWithSidecars(db: File) {
    deleteSidecars(db)
    db.delete()
  }

  /**
   * Deletes every row that belongs to [assetIds] directly from the active index file.
   *
   * This is a fallback for when the embedding model is not downloaded, so
   * [SemanticRetrievalService] cannot open the store. It must only be called while no retrieval
   * service holds the database open and the caller holds the exclusive database lock; opening a
   * competing SQLite connection next to the native store can crash the process.
   *
   * Also refreshes the active catalog entry, because no service is open to report the new count.
   * Returns the number of rows removed.
   */
  suspend fun deleteRecordsForAssets(context: Context, assetIds: Set<String>): Int =
    withContext(Dispatchers.IO) {
      if (assetIds.isEmpty()) return@withContext 0
      val file = liveFile(context)
      if (!file.exists()) return@withContext 0
      var removed = 0
      var remainingItems = 0
      try {
        val db =
          SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        try {
          val recordIds = mutableListOf<String>()
          val rows = mutableListOf<String>()
          db.rawQuery("SELECT record_id FROM $VECTOR_TABLE WHERE embeddings IS NOT NULL", null)
            .use { cursor ->
              while (cursor.moveToNext()) {
                val recordId = cursor.getString(0) ?: continue
                recordIds.add(recordId)
                if (recordBaseAssetId(recordId) in assetIds) rows.add(recordId)
              }
            }
          if (rows.isNotEmpty()) {
            db.beginTransaction()
            try {
              for (batch in rows.chunked(SQLITE_DELETE_BATCH_SIZE)) {
                val placeholders = batch.joinToString(",") { "?" }
                db.delete(VECTOR_TABLE, "record_id IN ($placeholders)", batch.toTypedArray())
              }
              db.setTransactionSuccessful()
            } finally {
              db.endTransaction()
            }
            removed = rows.size
            remainingItems =
              recordIds
                .asSequence()
                .map { recordBaseAssetId(it) }
                .filter { it !in assetIds }
                .toHashSet()
                .size
          }
        } finally {
          db.close()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (t: Throwable) {
        Log.w(TAG, "Could not delete index records without the embedding model", t)
        return@withContext 0
      }
      if (removed > 0) {
        try {
          updateActiveItemCount(context, remainingItems, file.length())
        } catch (e: CancellationException) {
          throw e
        } catch (t: Throwable) {
          // The rows are gone either way; the next catalog refresh corrects the count.
          Log.w(TAG, "Could not update the catalog after deleting records", t)
        }
      }
      removed
    }

  /** Writes a count computed from direct database edits back to the active catalog entry. */
  private suspend fun updateActiveItemCount(context: Context, itemCount: Int, sizeBytes: Long) {
    mutex.withLock {
      val catalog = readLocked(context)
      val activeId = catalog.activeId ?: return@withLock
      val updated =
        catalog.versions.map { version ->
          if (version.id == activeId) {
            version.copy(itemCount = itemCount.coerceAtLeast(0), sizeBytes = sizeBytes)
          } else {
            version
          }
        }
      writeLocked(context, catalog.copy(versions = updated))
    }
  }

  private data class DbStatsCacheKey(val length: Long, val modified: Long)

  private val statsCacheLock = Any()
  private val statsCache = HashMap<String, Pair<DbStatsCacheKey, IndexDbStats>>()

  /**
   * Reads the on-disk database stats: file size, last-modified time, and the number of distinct
   * items that carry an embedding. Window records and keyframes fold into their asset. Never
   * throws; a locked or missing database yields zeros.
   */
  fun readDbStats(file: File): IndexDbStats {
    if (!file.exists()) return IndexDbStats(0L, 0L, 0)
    // Counting items scans the whole table and the Indexes screen can ask repeatedly, so reuse
    // the last result until the file itself changes.
    val cacheKey = DbStatsCacheKey(file.length(), file.lastModified())
    synchronized(statsCacheLock) {
      statsCache[file.absolutePath]?.let { (cachedKey, cached) ->
        if (cachedKey == cacheKey) return cached
      }
    }
    var itemCount = 0
    try {
      val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
      try {
        val items = HashSet<String>()
        db.rawQuery("SELECT record_id FROM $VECTOR_TABLE WHERE embeddings IS NOT NULL", null)
          .use { cursor ->
            while (cursor.moveToNext()) {
              val recordId = cursor.getString(0) ?: continue
              items.add(recordBaseAssetId(recordId))
            }
          }
        itemCount = items.size
      } finally {
        db.close()
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read vector database stats", t)
    }
    val stats =
      IndexDbStats(
        fileBytes = file.length(),
        lastModifiedMillis = file.lastModified(),
        itemCount = itemCount,
      )
    synchronized(statsCacheLock) { statsCache[file.absolutePath] = cacheKey to stats }
    return stats
  }

  // ---------------------------------------------------------------------------------------------
  // JSON persistence
  // ---------------------------------------------------------------------------------------------

  /** Reads the catalog from disk, creating (and persisting) a fresh one when missing or broken. */
  private fun readLocked(context: Context): Catalog = synchronized(catalogLock) {
    val file = catalogFile(context)
    if (!file.exists()) return@synchronized initLocked(context)
    return@synchronized try {
      val obj = JSONObject(file.readText())
      val activeId = obj.optString("activeId").takeIf { it.isNotEmpty() }
      val versionsArray = obj.optJSONArray("versions") ?: JSONArray()
      val versions =
        buildList {
          for (i in 0 until versionsArray.length()) {
            val item = versionsArray.optJSONObject(i) ?: continue
            val id = item.optString("id")
            if (id.isEmpty()) continue
            add(
              IndexVersion(
                id = id,
                label = item.optString("label").ifEmpty { LABEL_DEVICE },
                source = item.optString("source").ifEmpty { SOURCE_DEVICE },
                createdAtMillis = item.optLong("createdAt"),
                updatedAtMillis = item.optLong("updatedAt"),
                itemCount = item.optInt("itemCount"),
                sizeBytes = item.optLong("sizeBytes"),
              )
            )
          }
        }
      if (versions.isEmpty()) initLocked(context) else Catalog(activeId, versions)
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read the index catalog; starting over", t)
      initLocked(context)
    }
  }

  /** First-run catalog: a single "on-device" entry for the live index. */
  private fun initLocked(context: Context): Catalog {
    val now = System.currentTimeMillis()
    val entry =
      IndexVersion(
        id = UUID.randomUUID().toString(),
        label = LABEL_DEVICE,
        source = SOURCE_DEVICE,
        createdAtMillis = now,
        updatedAtMillis = now,
        itemCount = 0,
        sizeBytes = 0,
      )
    val catalog = Catalog(activeId = entry.id, versions = listOf(entry))
    IndexSidecars.ensureVersionDir(context, entry.id)
    writeLocked(context, catalog)
    return catalog
  }

  private fun writeLocked(context: Context, catalog: Catalog) = synchronized(catalogLock) {
    try {
      val file = catalogFile(context)
      file.parentFile?.mkdirs()
      val array = JSONArray()
      for (version in catalog.versions) {
        array.put(
          JSONObject().apply {
            put("id", version.id)
            put("label", version.label)
            put("source", version.source)
            put("createdAt", version.createdAtMillis)
            put("updatedAt", version.updatedAtMillis)
            put("itemCount", version.itemCount)
            put("sizeBytes", version.sizeBytes)
          }
        )
      }
      val obj = JSONObject().apply {
        put("activeId", catalog.activeId ?: "")
        put("versions", array)
      }
      val tmp = File(file.absolutePath + ".tmp")
      tmp.writeText(obj.toString())
      // renameTo replaces the existing catalog atomically on Android's filesystems. Deleting the
      // old file first left a window where a crash erased the list of parked indexes.
      if (!tmp.renameTo(file)) {
        if (file.exists()) file.delete()
        tmp.copyTo(file, overwrite = true)
        tmp.delete()
      }
    } catch (t: Throwable) {
      Log.e(TAG, "Could not write the index catalog", t)
    }
  }
}
