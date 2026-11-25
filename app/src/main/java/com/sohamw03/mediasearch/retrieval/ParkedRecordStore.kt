package com.sohamw03.mediasearch.retrieval

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.sohamw03.mediasearch.data.recordBaseAssetId
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "ParkedRecordStore"

/** Sidecar file beside the active index; excluded from backup along with the rest of `index/`. */
private const val FILE_NAME = "parked_records.db"

private const val TABLE = "rag_vector_store"

/** Rows copied per transaction while parking or restoring. */
private const val BATCH_SIZE = 400

/**
 * Embeddings for folders that are switched off, copied row-for-row from the active store.
 *
 * The file uses the active index's `rag_vector_store` columns, but it is a separate database: the
 * worker's reconcile, `loadFromDatabase` and search never open it. Rows are moved with SQL rather
 * than rebuilt from records because MediaPipe rejects a record with no content parts.
 */
internal object ParkedRecordStore {

  /** Same columns as MediaPipe's active table, so a raw row copy needs no translation. */
  private const val CREATE_TABLE =
    """
    CREATE TABLE IF NOT EXISTS $TABLE (
      ROWID INTEGER PRIMARY KEY AUTOINCREMENT,
      text TEXT,
      embeddings BLOB,
      record_id TEXT,
      content_type INTEGER,
      parent_id TEXT,
      parent_text TEXT,
      child_ids TEXT,
      metadata TEXT
    )
    """

  /** `INSERT OR REPLACE` needs record_id to be unique; repeated Off->On->Off cycles then merge. */
  private const val CREATE_INDEX =
    "CREATE UNIQUE INDEX IF NOT EXISTS parked_record_id ON $TABLE(record_id)"

  private fun databaseFile(context: Context): File = File(context.filesDir, "index/$FILE_NAME")

  /**
   * Copies [recordIds] verbatim from [activeDatabase] into the parked store and returns how many
   * rows were copied. The caller removes them from the active index only after this succeeds.
   */
  suspend fun park(
    context: Context,
    activeDatabase: File,
    recordIds: Collection<String>,
  ): Int =
    withContext(Dispatchers.IO) {
      if (recordIds.isEmpty() || !activeDatabase.exists()) return@withContext 0
      val db = open(context)
      var copied = 0
      try {
        db.execSQL("ATTACH DATABASE ? AS active", arrayOf(activeDatabase.absolutePath))
        try {
          // Copy whatever columns the active store actually has, so a schema difference only
          // limits the copy instead of failing it.
          val columns = columnsOf(db, "active")
          if (columns.isNotEmpty()) {
            for (batch in recordIds.chunked(BATCH_SIZE)) {
              db.beginTransaction()
              try {
                val placeholders = batch.joinToString(",") { "?" }
                db.execSQL(
                  "INSERT OR REPLACE INTO main.$TABLE ($columns) " +
                    "SELECT $columns FROM active.$TABLE WHERE record_id IN ($placeholders)",
                  batch.toTypedArray(),
                )
                copied += changedRows(db)
                db.setTransactionSuccessful()
              } finally {
                db.endTransaction()
              }
            }
          }
        } finally {
          db.execSQL("DETACH DATABASE active")
        }
      } finally {
        db.close()
      }
      copied
    }

  /**
   * Copies [recordIds] verbatim back into [activeDatabase] and drops them from the parked store,
   * active insert before sidecar delete, and returns how many rows were copied.
   */
  suspend fun restore(
    context: Context,
    activeDatabase: File,
    recordIds: Collection<String>,
  ): Int =
    withContext(Dispatchers.IO) {
      if (recordIds.isEmpty() || !databaseFile(context).exists()) return@withContext 0
      activeDatabase.parentFile?.mkdirs()
      val db =
        SQLiteDatabase.openDatabase(
          activeDatabase.absolutePath,
          null,
          SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.OPEN_READWRITE,
        )
      var copied = 0
      try {
        // A store that was never opened has no table yet; the DDL is a no-op on an existing one.
        db.execSQL(CREATE_TABLE)
        db.execSQL("ATTACH DATABASE ? AS parked", arrayOf(databaseFile(context).absolutePath))
        try {
          // The active table defines the columns to write; park copied the same set into the
          // sidecar, so both sides line up even if the store schema differs from our DDL.
          val columns = columnsOf(db, "main")
          if (columns.isEmpty()) {
            throw IllegalStateException("The active vector store has no writable columns")
          }
          for (batch in recordIds.chunked(BATCH_SIZE)) {
            db.beginTransaction()
            try {
              val placeholders = batch.joinToString(",") { "?" }
              db.execSQL(
                "DELETE FROM main.$TABLE WHERE record_id IN ($placeholders)",
                batch.toTypedArray(),
              )
              db.execSQL(
                "INSERT OR REPLACE INTO main.$TABLE ($columns) " +
                  "SELECT $columns FROM parked.$TABLE WHERE record_id IN ($placeholders)",
                batch.toTypedArray(),
              )
              copied += changedRows(db)
              db.setTransactionSuccessful()
            } finally {
              db.endTransaction()
            }
          }
          val restoredIds = HashSet<String>(recordIds.size)
          for (batch in recordIds.chunked(BATCH_SIZE)) {
            val placeholders = batch.joinToString(",") { "?" }
            db.rawQuery(
                "SELECT record_id FROM main.$TABLE WHERE record_id IN ($placeholders)",
                batch.toTypedArray(),
              )
              .use { cursor ->
                while (cursor.moveToNext()) cursor.getString(0)?.let(restoredIds::add)
              }
          }
          val missing = recordIds.toSet() - restoredIds
          if (missing.isNotEmpty()) {
            throw IllegalStateException("${missing.size} parked record(s) did not reach the index")
          }
          for (batch in recordIds.chunked(BATCH_SIZE)) {
            val placeholders = batch.joinToString(",") { "?" }
            db.execSQL(
              "DELETE FROM parked.$TABLE WHERE record_id IN ($placeholders)",
              batch.toTypedArray(),
            )
          }
        } finally {
          db.execSQL("DETACH DATABASE parked")
        }
      } finally {
        db.close()
      }
      copied
    }

  suspend fun activeRecordIdsFor(
    context: Context,
    activeDatabase: File,
    assetIds: Set<String>,
    topLevelOnly: Boolean = false,
  ): List<String> =
    withContext(Dispatchers.IO) {
      if (assetIds.isEmpty() || !activeDatabase.exists()) return@withContext emptyList()
      val db = open(context)
      val ids = mutableListOf<String>()
      try {
        db.execSQL("ATTACH DATABASE ? AS active", arrayOf(activeDatabase.absolutePath))
        try {
          val query =
            if (topLevelOnly) "SELECT record_id FROM active.$TABLE WHERE parent_id IS NULL"
            else "SELECT record_id FROM active.$TABLE"
          db.rawQuery(query, null).use { cursor ->
            while (cursor.moveToNext()) {
              val recordId = cursor.getString(0) ?: continue
              if (recordBaseAssetId(recordId) in assetIds) ids += recordId
            }
          }
        } finally {
          db.execSQL("DETACH DATABASE active")
        }
      } finally {
        db.close()
      }
      ids
    }

  /** Raw record IDs parked for the given base asset IDs, ready to be restored. */
  suspend fun recordIdsFor(context: Context, assetIds: Set<String>): List<String> =
    withContext(Dispatchers.IO) {
      if (assetIds.isEmpty() || !databaseFile(context).exists()) return@withContext emptyList()
      val db = open(context)
      val ids = mutableListOf<String>()
      try {
        db.rawQuery("SELECT record_id FROM $TABLE", null).use { cursor ->
          while (cursor.moveToNext()) {
            val recordId = cursor.getString(0) ?: continue
            if (recordBaseAssetId(recordId) in assetIds) ids += recordId
          }
        }
      } finally {
        db.close()
      }
      ids
    }

  /** Deletes every parked row by removing the file, so the space is reclaimed too. */
  suspend fun clear(context: Context): Unit =
    withContext(Dispatchers.IO) {
      val file = databaseFile(context)
      if (!file.exists()) return@withContext
      var allDeleted = true
      for (suffix in listOf("", "-wal", "-shm", "-journal")) {
        val part = File(file.absolutePath + suffix)
        if (part.exists() && !part.delete()) allDeleted = false
      }
      if (!allDeleted) Log.w(TAG, "Could not delete every part of the parked record store")
    }

  /**
   * Whether any rows are parked. A corrupt sidecar reports true so the prune action stays
   * available to remove it.
   */
  suspend fun hasRecords(context: Context): Boolean =
    withContext(Dispatchers.IO) {
      if (!databaseFile(context).exists()) return@withContext false
      try {
        val db = open(context)
        try {
          db.rawQuery("SELECT 1 FROM $TABLE LIMIT 1", null).use { it.moveToFirst() }
        } finally {
          db.close()
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read the parked record store", t)
        true
      }
    }

  /** Base asset IDs of every parked row; empty when nothing has been parked. */
  suspend fun parkedAssetIds(context: Context): Set<String> =
    withContext(Dispatchers.IO) {
      if (!databaseFile(context).exists()) return@withContext emptySet()
      try {
        val db = open(context)
        try {
          val ids = mutableSetOf<String>()
          db.rawQuery("SELECT record_id FROM $TABLE", null).use { cursor ->
            while (cursor.moveToNext()) {
              cursor.getString(0)?.let { ids += recordBaseAssetId(it) }
            }
          }
          ids
        } finally {
          db.close()
        }
      } catch (t: Throwable) {
        // A broken sidecar must not fail an indexing run; the prune action can still remove it.
        Log.w(TAG, "Could not read parked asset IDs", t)
        emptySet()
      }
    }

  private fun open(context: Context): SQLiteDatabase {
    val file = databaseFile(context)
    file.parentFile?.mkdirs()
    val db =
      SQLiteDatabase.openDatabase(
        file.absolutePath,
        null,
        SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.OPEN_READWRITE,
      )
    db.execSQL(CREATE_TABLE)
    db.execSQL(CREATE_INDEX)
    return db
  }

  /** Rows affected by the statement just executed, for an accurate park/restore count. */
  private fun changedRows(db: SQLiteDatabase): Int =
    db.rawQuery("SELECT changes()", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

  /**
   * Quoted data columns of the store table in [schema], without the auto-assigned rowid; empty
   * when the table does not exist yet.
   */
  private fun columnsOf(db: SQLiteDatabase, schema: String): String {
    val columns = mutableListOf<String>()
    db.rawQuery("PRAGMA $schema.table_info($TABLE)", null).use { cursor ->
      val nameIndex = cursor.getColumnIndex("name")
      val pkIndex = cursor.getColumnIndex("pk")
      if (nameIndex < 0) return ""
      while (cursor.moveToNext()) {
        if (pkIndex >= 0 && cursor.getInt(pkIndex) == 1) continue
        val name = cursor.getString(nameIndex)
        if (!name.isNullOrBlank()) columns += "\"$name\""
      }
    }
    return columns.joinToString(", ")
  }
}
