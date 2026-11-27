package com.sohamw03.mediasearch.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import com.sohamw03.mediasearch.documents.documentFileFromMetadata
import com.sohamw03.mediasearch.indexing.IndexingPlanner
import com.sohamw03.mediasearch.indexing.missingRecordAssetIds
import com.sohamw03.mediasearch.retrieval.ModelProvider
import com.sohamw03.mediasearch.retrieval.ParkedRecordStore
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalService
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "IndexImporter"
private const val SQLITE_DELETE_BATCH_SIZE = 900

object IndexImporter {
  private const val MIN_VALID_DB_BYTES = 64L * 1024
  private const val VECTOR_TABLE = "rag_vector_store"
  private val REQUIRED_COLUMNS = setOf("record_id", "embeddings", "metadata", "child_ids")

  data class ImportResult(
    val activeCount: Int,
    val parkedCount: Int,
    val removedMissingCount: Int,
    val versionId: String,
  )

  fun recoverInterruptedImport(context: Context): Boolean {
    val target = File(ModelProvider.databasePath(context))
    val dir = target.parentFile ?: return false
    val tmp = File(dir, "${target.name}.import")
    val backup = File(dir, "${target.name}.previous")
    deleteWithSidecars(tmp)
    if (!backup.exists()) return false

    if (!looksLikeSqliteDatabase(target)) {
      Log.w(TAG, "Restoring ${target.name} from an interrupted import")
      deleteWithSidecars(target)
      val restored =
        backup.renameTo(target) ||
          runCatching {
            backup.copyTo(target, overwrite = true)
            target.length() == backup.length()
          }.getOrDefault(false)
      if (!restored) {
        Log.e(TAG, "Could not restore the parked index at ${backup.absolutePath}")
        deleteWithSidecars(target)
        return false
      }
      for (suffix in SQLITE_SIDECAR_SUFFIXES) {
        val parked = File(dir, backup.name + suffix)
        val live = File(dir, target.name + suffix)
        live.delete()
        if (parked.exists() && !parked.renameTo(live)) parked.delete()
      }
      if (backup.exists()) deleteWithSidecars(backup)
      return true
    }

    deleteWithSidecars(backup)
    for (suffix in SQLITE_SIDECAR_SUFFIXES) {
      File(dir, backup.name + suffix).delete()
    }
    return false
  }

  suspend fun importFromUri(
    context: Context,
    uri: Uri,
    enabledAssetIds: Set<String>?,
    allDiskMediaIds: Set<String>?,
    existingDocIds: Set<String>?,
    allFilesGranted: Boolean,
  ): ImportResult =
    withContext(Dispatchers.IO) {
      val target = File(ModelProvider.databasePath(context))
      val dir = target.parentFile ?: throw IllegalStateException("The index directory is unavailable.")
      dir.mkdirs()

      recoverInterruptedImport(context)

      val tmp = File(dir, "${target.name}.import")
      val backup = File(dir, "${target.name}.previous")
      deleteWithSidecars(tmp)

      var swapped = false
      try {
        val input =
          context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Couldn't open the selected file.")
        input.use { source ->
          tmp.outputStream().use { dest -> source.copyTo(dest, bufferSize = 1 shl 20) }
        }

        validateTempDatabase(tmp)

        if (target.exists() && !target.renameTo(backup)) {
          deleteWithSidecars(tmp)
          throw IllegalStateException("Couldn't replace the current index.")
        }
        val parkedSidecars = mutableListOf<Pair<File, File>>()
        for (suffix in SQLITE_SIDECAR_SUFFIXES) {
          val from = File(dir, target.name + suffix)
          val to = File(dir, backup.name + suffix)
          to.delete()
          if (from.exists() && from.renameTo(to)) parkedSidecars.add(from to to)
        }

        deleteSidecars(tmp)
        if (!tmp.renameTo(target)) {
          deleteWithSidecars(tmp)
          if (backup.exists()) {
            target.delete()
            backup.renameTo(target)
            for ((from, to) in parkedSidecars) if (to.exists()) to.renameTo(from)
          }
          throw IllegalStateException("Couldn't write the index into app storage.")
        }
        swapped = true
        backup.delete()
        for (suffix in SQLITE_SIDECAR_SUFFIXES) {
          File(dir, backup.name + suffix).delete()
          File(dir, target.name + suffix).delete()
        }

        val incompleteIds = SemanticRetrievalService.findIncompleteRecordAssetIdsClosed(target)
        if (incompleteIds.isNotEmpty()) {
          deleteAssetsFromDbFile(target, incompleteIds)
        }

        val snapshot = readPresentRecords(target)
        val newVersionId =
          IndexCatalog.registerImported(
            context = context,
            itemCount = snapshot.presentAssetIds.size,
            sizeBytes = target.length(),
          )

        val activeCount: Int
        val parkedCount: Int
        val removedMissingCount: Int

        if (allFilesGranted && enabledAssetIds != null) {
          val partition =
            IndexingPlanner.partitionImportedAssets(
              presentAssetIds = snapshot.presentAssetIds,
              enabledAssetIds = enabledAssetIds,
              allDiskMediaIds = allDiskMediaIds,
              existingDocIds = existingDocIds ?: emptySet(),
            )
          if (partition.missingIds.isNotEmpty()) {
            deleteAssetsFromDbFile(target, partition.missingIds)
          }
          if (partition.toParkIds.isNotEmpty()) {
            ParkedRecordStore.parkFromDbFile(
              liveDbFile = target,
              parkedDbFile = IndexSidecars.parkedDbFile(context, newVersionId),
              assetIds = partition.toParkIds,
            )
          }
          activeCount = partition.activeIds.size
          parkedCount = partition.toParkIds.size
          removedMissingCount = partition.missingIds.size
        } else {
          val missingIds =
            missingRecordAssetIds(
              recordIds = snapshot.recordIds,
              mediaIds = allDiskMediaIds ?: emptySet(),
              documentFiles = snapshot.documentFiles,
              pruneMedia = allFilesGranted && !allDiskMediaIds.isNullOrEmpty(),
            )
          if (missingIds.isNotEmpty()) {
            deleteAssetsFromDbFile(target, missingIds)
          }
          activeCount = (snapshot.presentAssetIds - missingIds).size
          parkedCount = 0
          removedMissingCount = missingIds.size
        }

        checkpointAndCloseFile(target)
        Log.d(
          TAG,
          "Imported index $newVersionId: active=$activeCount, parked=$parkedCount, removed=$removedMissingCount",
        )
        ImportResult(
          activeCount = activeCount,
          parkedCount = parkedCount,
          removedMissingCount = removedMissingCount,
          versionId = newVersionId,
        )
      } catch (e: CancellationException) {
        if (!swapped) deleteWithSidecars(tmp)
        throw e
      } catch (t: Throwable) {
        if (!swapped) deleteWithSidecars(tmp)
        Log.e(TAG, "Index import failed", t)
        throw t
      }
    }

  private fun validateTempDatabase(file: File) {
    if (file.length() < MIN_VALID_DB_BYTES) {
      throw IllegalStateException("That file is too small to be an index database.")
    }
    if (!looksLikeSqliteDatabase(file)) {
      throw IllegalStateException("That file isn't a valid SQLite database.")
    }
    val db =
      try {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
      } catch (t: Throwable) {
        throw IllegalStateException("That file isn't a readable SQLite database.", t)
      }
    try {
      val quickCheckOk =
        db.rawQuery("PRAGMA quick_check", null).use { cursor ->
          cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
        }
      if (!quickCheckOk) {
        throw IllegalStateException("That index database failed integrity verification.")
      }
      val tableExists =
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name = ?",
            arrayOf(VECTOR_TABLE),
          )
          .use { it.moveToFirst() }
      if (!tableExists) {
        throw IllegalStateException("That file isn't a Media Search index (no vector data found).")
      }
      val columns = HashSet<String>()
      db.rawQuery("PRAGMA table_info($VECTOR_TABLE)", null).use { cursor ->
        val nameCol = cursor.getColumnIndex("name")
        while (cursor.moveToNext()) {
          if (nameCol >= 0) {
            cursor.getString(nameCol)?.let(columns::add)
          }
        }
      }
      if (!columns.containsAll(REQUIRED_COLUMNS)) {
        throw IllegalStateException("That file isn't a compatible Media Search index.")
      }
      val rowCount =
        db.rawQuery("SELECT count(*) FROM $VECTOR_TABLE WHERE embeddings IS NOT NULL", null)
          .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
      if (rowCount <= 0) {
        throw IllegalStateException("That index contains no usable vectors.")
      }
    } finally {
      db.close()
    }
  }

  private data class PresentRecordsSnapshot(
    val recordIds: Set<String>,
    val presentAssetIds: Set<String>,
    val documentFiles: Map<String, File>,
  )

  private fun readPresentRecords(dbFile: File): PresentRecordsSnapshot {
    val recordIds = LinkedHashSet<String>()
    val presentAssetIds = LinkedHashSet<String>()
    val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
    try {
      db.rawQuery("SELECT record_id FROM $VECTOR_TABLE WHERE embeddings IS NOT NULL", null)
        .use { cursor ->
          while (cursor.moveToNext()) {
            val id = cursor.getString(0) ?: continue
            recordIds += id
            presentAssetIds += recordBaseAssetId(id)
          }
        }
      val documentFiles = documentFilesByBase(db)
      return PresentRecordsSnapshot(
        recordIds = recordIds,
        presentAssetIds = presentAssetIds,
        documentFiles = documentFiles,
      )
    } finally {
      db.close()
    }
  }

  private fun deleteAssetsFromDbFile(dbFile: File, assetIds: Set<String>) {
    if (assetIds.isEmpty() || !dbFile.exists()) return
    val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
    try {
      val matchingRows = mutableListOf<String>()
      db.rawQuery("SELECT record_id FROM $VECTOR_TABLE", null).use { cursor ->
        while (cursor.moveToNext()) {
          val recordId = cursor.getString(0) ?: continue
          if (recordBaseAssetId(recordId) in assetIds) {
            matchingRows += recordId
          }
        }
      }
      if (matchingRows.isNotEmpty()) {
        db.beginTransaction()
        try {
          for (batch in matchingRows.chunked(SQLITE_DELETE_BATCH_SIZE)) {
            val placeholders = batch.joinToString(",") { "?" }
            db.delete(VECTOR_TABLE, "record_id IN ($placeholders)", batch.toTypedArray())
          }
          db.setTransactionSuccessful()
        } finally {
          db.endTransaction()
        }
      }
      db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
    } finally {
      db.close()
    }
  }

  private fun checkpointAndCloseFile(dbFile: File) {
    if (!dbFile.exists()) return
    val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
    try {
      db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
    } finally {
      db.close()
    }
  }

  private fun documentFilesByBase(db: SQLiteDatabase): Map<String, File> {
    val files = HashMap<String, File>()
    db.rawQuery(
        "SELECT record_id, metadata FROM $VECTOR_TABLE " +
          "WHERE metadata IS NOT NULL AND record_id LIKE 'doc:%'",
        null,
      )
      .use { cursor ->
        while (cursor.moveToNext()) {
          val id = cursor.getString(0) ?: continue
          val file = documentFileFromMetadata(cursor.getString(1)) ?: continue
          files.putIfAbsent(recordBaseAssetId(id), file)
        }
      }
    return files
  }

  private fun deleteWithSidecars(db: File) {
    deleteSidecars(db)
    db.delete()
  }

  private fun deleteSidecars(db: File) {
    for (suffix in SQLITE_SIDECAR_SUFFIXES) {
      File(db.absolutePath + suffix).delete()
    }
  }
}
