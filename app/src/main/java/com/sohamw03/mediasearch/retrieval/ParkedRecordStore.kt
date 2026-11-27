package com.sohamw03.mediasearch.retrieval

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import android.util.Log
import com.sohamw03.mediasearch.data.IndexCatalog
import com.sohamw03.mediasearch.data.IndexSidecars
import com.sohamw03.mediasearch.data.recordBaseAssetId
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "ParkedRecordStore"
private const val TABLE = "rag_vector_store"
private const val BATCH_SIZE = 400

internal object ParkedRecordStore {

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

  private const val CREATE_INDEX =
    "CREATE UNIQUE INDEX IF NOT EXISTS parked_record_id ON $TABLE(record_id)"

  suspend fun park(
    context: Context,
    activeDatabase: File,
    recordIds: Collection<String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Int =
    withContext(Dispatchers.IO) {
      if (recordIds.isEmpty() || !activeDatabase.exists()) return@withContext 0
      val parkedFile = IndexSidecars.parkedDbFile(context, versionId)
      val sourceDb =
        SQLiteDatabase.openDatabase(
          activeDatabase.absolutePath,
          null,
          SQLiteDatabase.OPEN_READONLY,
        )
      val destDb = openFile(parkedFile)
      try {
        copyRecords(sourceDb, destDb, recordIds.distinct())
      } finally {
        checkpointAndClose(destDb)
        sourceDb.close()
      }
    }

  suspend fun parkFromDbFile(
    liveDbFile: File,
    parkedDbFile: File,
    assetIds: Set<String>,
  ): Int =
    withContext(Dispatchers.IO) {
      if (assetIds.isEmpty() || !liveDbFile.exists()) return@withContext 0
      val liveDb =
        SQLiteDatabase.openDatabase(
          liveDbFile.absolutePath,
          null,
          SQLiteDatabase.OPEN_READWRITE,
        )
      val parkedDb = openFile(parkedDbFile)
      try {
        val matchingRecordIds = mutableListOf<String>()
        liveDb.rawQuery("SELECT record_id FROM $TABLE", null).use { cursor ->
          while (cursor.moveToNext()) {
            val recordId = cursor.getString(0) ?: continue
            if (recordBaseAssetId(recordId) in assetIds) matchingRecordIds += recordId
          }
        }
        if (matchingRecordIds.isEmpty()) return@withContext 0
        val copied = copyRecords(liveDb, parkedDb, matchingRecordIds)
        deleteInBatches(liveDb, matchingRecordIds)
        copied
      } finally {
        checkpointAndClose(parkedDb)
        checkpointAndClose(liveDb)
      }
    }

  suspend fun restore(
    context: Context,
    activeDatabase: File,
    recordIds: Collection<String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Int =
    withContext(Dispatchers.IO) {
      val parkedFile = IndexSidecars.parkedDbFile(context, versionId)
      if (recordIds.isEmpty() || !parkedFile.exists()) return@withContext 0
      val uniqueIds = recordIds.distinct()
      activeDatabase.parentFile?.mkdirs()
      val activeDb =
        SQLiteDatabase.openDatabase(
          activeDatabase.absolutePath,
          null,
          SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.OPEN_READWRITE,
        )
      val parkedDb = openFile(parkedFile)
      try {
        activeDb.execSQL(CREATE_TABLE)
        deleteInBatches(activeDb, uniqueIds)
        val copied = copyRecords(parkedDb, activeDb, uniqueIds)
        val restoredIds = HashSet<String>(uniqueIds.size)
        for (batch in uniqueIds.chunked(BATCH_SIZE)) {
          val placeholders = batch.joinToString(",") { "?" }
          activeDb
            .rawQuery(
              "SELECT record_id FROM $TABLE WHERE record_id IN ($placeholders)",
              batch.toTypedArray(),
            )
            .use { cursor ->
              while (cursor.moveToNext()) cursor.getString(0)?.let(restoredIds::add)
            }
        }
        val missing = uniqueIds.toSet() - restoredIds
        if (missing.isNotEmpty()) {
          throw IllegalStateException("${missing.size} parked record(s) did not reach the index")
        }
        deleteInBatches(parkedDb, uniqueIds)
        copied
      } finally {
        checkpointAndClose(parkedDb)
        checkpointAndClose(activeDb)
      }
    }

  suspend fun activeRecordIdsFor(
    context: Context,
    activeDatabase: File,
    assetIds: Set<String>,
    topLevelOnly: Boolean = false,
  ): List<String> =
    withContext(Dispatchers.IO) {
      if (assetIds.isEmpty() || !activeDatabase.exists()) return@withContext emptyList()
      val db =
        SQLiteDatabase.openDatabase(
          activeDatabase.absolutePath,
          null,
          SQLiteDatabase.OPEN_READONLY,
        )
      val ids = mutableListOf<String>()
      try {
        val query =
          if (topLevelOnly) "SELECT record_id FROM $TABLE WHERE parent_id IS NULL"
          else "SELECT record_id FROM $TABLE"
        db.rawQuery(query, null).use { cursor ->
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

  suspend fun recordIdsFor(
    context: Context,
    assetIds: Set<String>,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): List<String> =
    withContext(Dispatchers.IO) {
      val parkedFile = IndexSidecars.parkedDbFile(context, versionId)
      if (assetIds.isEmpty() || !parkedFile.exists()) return@withContext emptyList()
      val db = openFile(parkedFile)
      val ids = mutableListOf<String>()
      try {
        db.rawQuery("SELECT record_id FROM $TABLE", null).use { cursor ->
          while (cursor.moveToNext()) {
            val recordId = cursor.getString(0) ?: continue
            if (recordBaseAssetId(recordId) in assetIds) ids += recordId
          }
        }
      } finally {
        checkpointAndClose(db)
      }
      ids
    }

  suspend fun clear(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Unit =
    withContext(Dispatchers.IO) {
      val file = IndexSidecars.parkedDbFile(context, versionId)
      if (!file.exists()) return@withContext
      var allDeleted = true
      for (suffix in listOf("", "-wal", "-shm", "-journal")) {
        val part = File(file.absolutePath + suffix)
        if (part.exists() && !part.delete()) allDeleted = false
      }
      if (!allDeleted) Log.w(TAG, "Could not delete every part of the parked record store")
    }

  suspend fun hasRecords(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Boolean =
    withContext(Dispatchers.IO) {
      val parkedFile = IndexSidecars.parkedDbFile(context, versionId)
      if (!parkedFile.exists()) return@withContext false
      try {
        val db = openFile(parkedFile)
        try {
          db.rawQuery("SELECT 1 FROM $TABLE LIMIT 1", null).use { it.moveToFirst() }
        } finally {
          checkpointAndClose(db)
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read the parked record store", t)
        true
      }
    }

  suspend fun parkedAssetIds(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Set<String> =
    withContext(Dispatchers.IO) {
      val parkedFile = IndexSidecars.parkedDbFile(context, versionId)
      if (!parkedFile.exists()) return@withContext emptySet()
      try {
        val db = openFile(parkedFile)
        try {
          val ids = mutableSetOf<String>()
          db.rawQuery("SELECT record_id FROM $TABLE", null).use { cursor ->
            while (cursor.moveToNext()) {
              cursor.getString(0)?.let { ids += recordBaseAssetId(it) }
            }
          }
          ids
        } finally {
          checkpointAndClose(db)
        }
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read parked asset IDs", t)
        emptySet()
      }
    }

  suspend fun parkedAssetCount(
    context: Context,
    versionId: String = IndexCatalog.activeVersionId(context),
  ): Int = parkedAssetIds(context, versionId).size

  private fun openFile(file: File): SQLiteDatabase {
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

  private fun copyRecords(
    sourceDb: SQLiteDatabase,
    destDb: SQLiteDatabase,
    recordIds: List<String>,
  ): Int {
    val sourceCols = columnsOf(sourceDb)
    val destCols = columnsOf(destDb).toSet()
    val commonCols = sourceCols.filter { it in destCols }
    if (commonCols.isEmpty()) return 0

    val quotedCols = commonCols.joinToString(", ") { "\"$it\"" }
    val valuePlaceholders = commonCols.joinToString(", ") { "?" }
    val stmt =
      destDb.compileStatement(
        "INSERT OR REPLACE INTO $TABLE ($quotedCols) VALUES ($valuePlaceholders)"
      )
    var copied = 0
    try {
      for (batch in recordIds.chunked(BATCH_SIZE)) {
        val inPlaceholders = batch.joinToString(",") { "?" }
        destDb.beginTransaction()
        try {
          sourceDb
            .rawQuery(
              "SELECT $quotedCols FROM $TABLE WHERE record_id IN ($inPlaceholders)",
              batch.toTypedArray(),
            )
            .use { cursor ->
              while (cursor.moveToNext()) {
                bindRow(stmt, cursor, commonCols.size)
                stmt.executeInsert()
                copied++
              }
            }
          destDb.setTransactionSuccessful()
        } finally {
          destDb.endTransaction()
        }
      }
    } finally {
      stmt.close()
    }
    return copied
  }

  private fun bindRow(stmt: SQLiteStatement, cursor: Cursor, columnCount: Int) {
    stmt.clearBindings()
    for (i in 0 until columnCount) {
      val bindIdx = i + 1
      when (cursor.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> stmt.bindNull(bindIdx)
        Cursor.FIELD_TYPE_INTEGER -> stmt.bindLong(bindIdx, cursor.getLong(i))
        Cursor.FIELD_TYPE_FLOAT -> stmt.bindDouble(bindIdx, cursor.getDouble(i))
        Cursor.FIELD_TYPE_STRING -> stmt.bindString(bindIdx, cursor.getString(i))
        Cursor.FIELD_TYPE_BLOB -> stmt.bindBlob(bindIdx, cursor.getBlob(i))
        else -> stmt.bindNull(bindIdx)
      }
    }
  }

  private fun deleteInBatches(db: SQLiteDatabase, recordIds: List<String>) {
    if (recordIds.isEmpty()) return
    for (batch in recordIds.chunked(BATCH_SIZE)) {
      db.beginTransaction()
      try {
        val placeholders = batch.joinToString(",") { "?" }
        db.delete(TABLE, "record_id IN ($placeholders)", batch.toTypedArray())
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
    }
  }

  private fun checkpointAndClose(db: SQLiteDatabase) {
    try {
      if (!db.isReadOnly) {
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
      }
    } catch (_: Throwable) {} finally {
      db.close()
    }
  }

  private fun columnsOf(db: SQLiteDatabase): List<String> {
    val columns = mutableListOf<String>()
    db.rawQuery("PRAGMA table_info($TABLE)", null).use { cursor ->
      val nameIndex = cursor.getColumnIndex("name")
      val pkIndex = cursor.getColumnIndex("pk")
      if (nameIndex < 0) return emptyList()
      while (cursor.moveToNext()) {
        if (pkIndex >= 0 && cursor.getInt(pkIndex) == 1) continue
        val name = cursor.getString(nameIndex)
        if (!name.isNullOrBlank()) columns += name
      }
    }
    return columns
  }
}
