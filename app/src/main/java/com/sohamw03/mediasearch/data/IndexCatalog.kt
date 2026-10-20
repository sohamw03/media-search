package com.sohamw03.mediasearch.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "IndexCatalog"

/** One selectable index: an imported database or the index built on this device. */
data class IndexVersion(
  val id: String,
  val label: String,
  val source: String,
  val createdAtMillis: Long,
  val updatedAtMillis: Long,
  val recordCount: Int,
  val sizeBytes: Long,
) {
  val isImported: Boolean
    get() = source == IndexCatalog.SOURCE_IMPORT
}

/** Snapshot of a vector database file on disk. */
data class IndexDbStats(
  val fileBytes: Long,
  val lastModifiedMillis: Long,
  val recordCount: Int,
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
   * Reads the catalog, creating it on first use, and refreshes the active entry's record count and
   * size from the live database so the list shows current numbers.
   */
  suspend fun read(context: Context): Snapshot =
    withContext(Dispatchers.IO) { mutex.withLock { snapshotLocked(context) } }

  private fun snapshotLocked(context: Context): Snapshot {
    var catalog = readLocked(context)
    val activeId = catalog.activeId
    if (activeId != null) {
      val active = catalog.versions.find { it.id == activeId }
      if (active != null) {
        val stats = readDbStats(liveFile(context))
        if (stats.recordCount != active.recordCount || stats.fileBytes != active.sizeBytes) {
          val refreshed =
            active.copy(
              recordCount = stats.recordCount,
              sizeBytes = stats.fileBytes,
              updatedAtMillis = maxOf(active.updatedAtMillis, stats.lastModifiedMillis),
            )
          catalog =
            catalog.copy(versions = catalog.versions.map { if (it.id == activeId) refreshed else it })
          writeLocked(context, catalog)
        }
      }
    }
    return Snapshot(
      activeId = catalog.activeId,
      versions = catalog.versions.sortedByDescending { it.updatedAtMillis },
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Mutations
  // ---------------------------------------------------------------------------------------------

  /**
   * Copies the active index out to the versions folder (with a WAL checkpoint first, so the copy
   * is a complete, self-contained database). Call with every database handle closed.
   */
  suspend fun snapshotActive(context: Context) {
    withContext(Dispatchers.IO) { mutex.withLock { snapshotActiveLocked(context, readLocked(context)) } }
  }

  private fun snapshotActiveLocked(context: Context, catalog: Catalog): Catalog {
    val id = catalog.activeId ?: return catalog
    val entry = catalog.versions.find { it.id == id } ?: return catalog
    val live = liveFile(context)
    if (!live.exists()) return catalog
    checkpoint(live)
    val dest = versionFile(context, id)
    try {
      dest.delete()
      live.copyTo(dest, overwrite = true)
    } catch (t: Throwable) {
      Log.w(TAG, "Could not snapshot the active index", t)
      return catalog
    }
    val stats = readDbStats(live)
    val updated =
      entry.copy(
        recordCount = stats.recordCount,
        sizeBytes = dest.length(),
        updatedAtMillis = System.currentTimeMillis(),
      )
    val next = catalog.copy(versions = catalog.versions.map { if (it.id == id) updated else it })
    writeLocked(context, next)
    return next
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

        catalog = snapshotActiveLocked(context, catalog)

        val live = liveFile(context)
        val tmp = File(live.parentFile, "${live.name}.activate")
        val installed =
          try {
            deleteWithSidecars(tmp)
            src.copyTo(tmp, overwrite = true)
            deleteWithSidecars(live)
            if (!tmp.renameTo(live)) {
              tmp.copyTo(live, overwrite = true)
              tmp.delete()
            }
            true
          } catch (t: Throwable) {
            Log.e(TAG, "Could not switch to the selected index", t)
            deleteWithSidecars(tmp)
            false
          }
        if (!installed) return@withLock false
        deleteSidecars(live)
        writeLocked(context, catalog.copy(activeId = id))
        true
      }
    }

  /** Records a freshly imported database as the new active index. */
  suspend fun registerImported(context: Context, recordCount: Int, sizeBytes: Long) {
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
            recordCount = recordCount,
            sizeBytes = sizeBytes,
          )
        writeLocked(
          context,
          catalog.copy(activeId = entry.id, versions = listOf(entry) + catalog.versions),
        )
      }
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
        }
        val now = System.currentTimeMillis()
        val fresh =
          IndexVersion(
            id = UUID.randomUUID().toString(),
            label = LABEL_DEVICE,
            source = SOURCE_DEVICE,
            createdAtMillis = now,
            updatedAtMillis = now,
            recordCount = 0,
            sizeBytes = 0,
          )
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
   * Reads the on-disk database stats: file size, last-modified time, and the number of stored
   * records that carry an embedding. Never throws; a locked or missing database yields zeros.
   */
  private data class DbStatsCacheKey(val path: String, val length: Long, val modified: Long)

  @Volatile private var cachedStatsKey: DbStatsCacheKey? = null
  @Volatile private var cachedStats: IndexDbStats? = null

  fun readDbStats(file: File): IndexDbStats {
    if (!file.exists()) return IndexDbStats(0L, 0L, 0)
    // count(*) over the embeddings column scans the whole table and the Indexes screen can ask
    // for it repeatedly, so reuse the last result until the file itself changes.
    val cacheKey = DbStatsCacheKey(file.absolutePath, file.length(), file.lastModified())
    cachedStats?.let { cached -> if (cachedStatsKey == cacheKey) return cached }
    var count = 0
    try {
      val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
      try {
        db.rawQuery("SELECT count(*) FROM $VECTOR_TABLE WHERE embeddings IS NOT NULL", null)
          .use { cursor ->
            if (cursor.moveToFirst()) count = cursor.getInt(0)
          }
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
        recordCount = count,
      )
    cachedStats = stats
    cachedStatsKey = cacheKey
    return stats
  }

  // ---------------------------------------------------------------------------------------------
  // JSON persistence
  // ---------------------------------------------------------------------------------------------

  /** Reads the catalog from disk, creating (and persisting) a fresh one when missing or broken. */
  private fun readLocked(context: Context): Catalog {
    val file = catalogFile(context)
    if (!file.exists()) return initLocked(context)
    return try {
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
                recordCount = item.optInt("recordCount"),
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
        recordCount = 0,
        sizeBytes = 0,
      )
    val catalog = Catalog(activeId = entry.id, versions = listOf(entry))
    writeLocked(context, catalog)
    return catalog
  }

  private fun writeLocked(context: Context, catalog: Catalog) {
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
            put("recordCount", version.recordCount)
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
      if (file.exists()) file.delete()
      if (!tmp.renameTo(file)) {
        tmp.copyTo(file, overwrite = true)
        tmp.delete()
      }
    } catch (t: Throwable) {
      Log.e(TAG, "Could not write the index catalog", t)
    }
  }
}
