package com.sohamw03.mediasearch.sources

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import com.sohamw03.mediasearch.common.isAllFilesGranted
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.documents.DocumentSourceStore
import com.sohamw03.mediasearch.documents.LegacyDocumentSource
import com.sohamw03.mediasearch.photolibrary.MEDIA_SELECTION
import com.sohamw03.mediasearch.photolibrary.MEDIA_SELECTION_ARGS
import com.sohamw03.mediasearch.retrieval.ModelProvider
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray

private const val TAG = "SourceMigration"

/** Deepest folder level walked inside a legacy SAF tree while collecting document folders. */
private const val MAX_TREE_DEPTH = 24

/**
 * One-time move from the split media/document source model to the folder allow-list.
 *
 * Old state: `excluded_bucket_ids` (folders switched off), `removed_bucket_ids` (folders hidden
 * from the list), `manual_media_sources` (SAF trees whose media was let past the `Android/` filter),
 * `document_sources` (SAF trees and individually picked files), and `excluded_document_sources`.
 * New state: one set of folder keys. Every folder the user could see before comes out On, so
 * nothing they had indexed disappears; the old keys stay on disk for one release and are then
 * ignored.
 */
internal object SourceMigration {
  /** Serializes the UI and the worker, which can both reach the first launch at once. */
  private val lock = Mutex()

  /**
   * Applies the migration when All files access is granted and the schema is still old.
   *
   * Returns true when it ran. A missing grant leaves the schema alone so the migration runs after
   * the user grants access instead of being skipped forever.
   */
  suspend fun runIfNeeded(
    context: Context,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  ): Boolean =
    lock.withLock {
      withContext(ioDispatcher) {
        val appContext = context.applicationContext
        if (SourcePreferences.isMigrated(appContext)) return@withContext false
        if (!isAllFilesGranted()) return@withContext false

        val store = DocumentSourceStore(appContext)
        val legacyPrefs =
          appContext.getSharedPreferences(SourcePreferences.PREFS_NAME, Context.MODE_PRIVATE)
        val hasLegacyState =
          legacyPrefs.contains(KEY_EXCLUDED_BUCKETS) ||
            legacyPrefs.contains(KEY_REMOVED_BUCKETS) ||
            legacyPrefs.contains(KEY_MANUAL_SOURCES) ||
            store.loadLegacySources().isNotEmpty() ||
            File(ModelProvider.databasePath(appContext)).exists()
        if (!hasLegacyState) {
          SourcePreferences.writeSchemaVersion(appContext, SourcePreferences.SCHEMA_VERSION)
          Log.d(TAG, "Fresh install detected; keeping all folders Off")
          return@withContext true
        }
        val excludedBuckets = legacyPrefs.getStringSet(KEY_EXCLUDED_BUCKETS, emptySet()).orEmpty()
        val removedBuckets = legacyPrefs.getStringSet(KEY_REMOVED_BUCKETS, emptySet()).orEmpty()

        val enabled = linkedSetOf<String>()
        // A failed MediaStore read would silently migrate with every folder Off, so the migration
        // is retried on the next launch instead of recording an empty allow-list.
        val fromBuckets =
          enabledFromBuckets(appContext, excludedBuckets, removedBuckets)
            ?: return@withContext false
        enabled += fromBuckets
        enabled += enabledFromManualRoots(appContext)
        val legacyRoots = linkedSetOf<String>()
        enabled += enabledFromLegacyDocuments(appContext, store.loadLegacySources(), legacyRoots)

        val existing = SourcePreferences.enabledKeys(appContext)
        val merged = existing + expandToTiles(appContext, enabled)
        SourcePreferences.writeEnabledKeys(appContext, merged)
        if (legacyRoots.isNotEmpty()) {
          store.saveLegacyIdRoots(store.loadLegacyIdRoots() + legacyRoots)
        }
        // Path-based document IDs are only consistent once the roots above are stored, so document
        // exclusions recorded under the old hashes would point at rows that no longer exist.
        store.clearAllExcludedDocuments()
        SourcePreferences.writeSchemaVersion(appContext, SourcePreferences.SCHEMA_VERSION)
        Log.d(
          TAG,
          "Migrated sources: ${merged.size} folder(s) on, ${legacyRoots.size} legacy ID root(s)",
        )

        // WhatsApp media under Android/media was made visible by an explicit scan in the old
        // model. Ask for one now so the unfiltered MediaStore query sees those rows; it is
        // asynchronous.
        FolderSourceService(appContext).scanForMedia(merged)
        true
      }
    }

  /**
   * Turns a recursive legacy source into the tiles it actually covers.
   *
   * Old SAF media roots and document trees were recursive (a WhatsApp root indexed every subfolder),
   * while a tile is one directory. A key that is not itself a tile is replaced by the tiles beneath
   * it; a key with no tiles below it is kept, so a folder that only gains files later (or whose walk
   * failed) still stays On.
   */
  private suspend fun expandToTiles(context: Context, keys: Set<String>): Set<String> {
    if (keys.isEmpty()) return keys
    val tiles = FolderSourceService(context).scan().tiles
    if (tiles.isEmpty()) return keys
    val tileKeys = tiles.mapTo(HashSet()) { it.key }
    val expanded = linkedSetOf<String>()
    for (key in keys) {
      if (key in tileKeys) {
        expanded += key
        continue
      }
      val descendants = tileKeys.filter { it.startsWith("$key/") }
      if (descendants.isEmpty()) expanded += key else expanded += descendants
    }
    return expanded
  }

  /**
   * Every bucket with media that was neither switched off nor removed from the old list, or null
   * when MediaStore could not be read.
   */
  private fun enabledFromBuckets(
    context: Context,
    excludedBuckets: Set<String>,
    removedBuckets: Set<String>,
  ): Set<String>? {
    val enabled = linkedSetOf<String>()
    val projection =
      arrayOf(
        COLUMN_BUCKET,
        MediaStore.MediaColumns.RELATIVE_PATH,
        MediaStore.MediaColumns.VOLUME_NAME,
      )
    try {
      context.contentResolver
        .query(
          MediaStore.Files.getContentUri("external"),
          projection,
          MEDIA_SELECTION,
          MEDIA_SELECTION_ARGS,
          null,
        )
        ?.use { cursor ->
          val bucketCol = cursor.getColumnIndex(COLUMN_BUCKET)
          val pathCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
          val volumeCol = cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
          if (bucketCol < 0) return@use
          while (cursor.moveToNext()) {
            if (cursor.isNull(bucketCol)) continue
            val bucketId = cursor.getString(bucketCol) ?: continue
            if (bucketId in excludedBuckets || bucketId in removedBuckets) continue
            val relative =
              if (pathCol >= 0 && !cursor.isNull(pathCol)) cursor.getString(pathCol) else null
            val volume =
              if (volumeCol >= 0 && !cursor.isNull(volumeCol)) cursor.getString(volumeCol) else null
            val key = mediaStoreFolderKey(volume, relative) ?: continue
            if (isSkippedFolderKey(key)) continue
            // The old bucket list never showed anything under Android/ (the library filtered it
            // out), so those rows are not part of what the user had indexed. Other apps' media
            // directories stay Off until they are turned on explicitly.
            if (splitFolderKey(key)?.second?.startsWith("Android/") == true) continue
            enabled += key
          }
        }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read the old MediaStore buckets; migration will retry", t)
      return null
    }
    return enabled
  }

  /** Folders added by hand through SAF: their stored relative path is already the new key. */
  private fun enabledFromManualRoots(context: Context): Set<String> {
    val raw =
      context
        .getSharedPreferences(SourcePreferences.PREFS_NAME, Context.MODE_PRIVATE)
        .getString(KEY_MANUAL_SOURCES, null)
        ?: return emptySet()
    return try {
      val array = JSONArray(raw)
      buildSet {
        for (index in 0 until array.length()) {
          val item = array.optJSONObject(index) ?: continue
          val relativePath = item.optString("relativePath").trim('/')
          if (relativePath.isBlank()) continue
          val key = folderKey(PRIMARY_VOLUME_ID, relativePath)
          if (!isSkippedFolderKey(key)) add(key)
        }
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read the old manual media sources: ${t.message}", t)
      emptySet()
    }
  }

  /**
   * Folder keys holding a document from an old SAF source, and the tree roots whose `/tree/` URIs
   * produced the current document IDs.
   */
  private fun enabledFromLegacyDocuments(
    context: Context,
    sources: List<LegacyDocumentSource>,
    legacyRoots: MutableSet<String>,
  ): Set<String> {
    if (sources.isEmpty()) return emptySet()
    val enabled = linkedSetOf<String>()
    for (source in sources) {
      try {
        val uri = Uri.parse(source.uri)
        if (source.isTree) {
          val rootId = DocumentsContract.getTreeDocumentId(uri)
          if (!rootId.startsWith("$PRIMARY_VOLUME_ID:")) {
            // Non-primary trees cannot be mapped to a storage volume path; their files are skipped
            // rather than enabled under a wrong key.
            Log.w(TAG, "Skipping non-primary legacy document tree ${source.displayName}")
            continue
          }
          legacyRoots += rootId
          collectDocumentFolders(context, uri, rootId, enabled, HashSet(), 0)
        } else {
          val documentId = DocumentsContract.getDocumentId(uri)
          addParentFolder(documentId, enabled)
        }
      } catch (t: Throwable) {
        // A tree whose persisted grant expired cannot be walked. Its folders will be missing from
        // the On set, so the user has to turn them on again; nothing is deleted from the device.
        Log.w(TAG, "Could not read legacy document source ${source.displayName}: ${t.message}")
      }
    }
    return enabled
  }

  private fun collectDocumentFolders(
    context: Context,
    treeUri: Uri,
    documentId: String,
    out: MutableSet<String>,
    visited: MutableSet<String>,
    depth: Int,
  ) {
    if (depth > MAX_TREE_DEPTH || !visited.add(documentId)) return
    val childrenUri =
      DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId) ?: return
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
      )
    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
      val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
      val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      val mimeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
      if (idColumn < 0) return
      while (cursor.moveToNext()) {
        val childId = cursor.getString(idColumn) ?: continue
        val name = if (nameColumn >= 0) cursor.getString(nameColumn).orEmpty() else ""
        val mimeType = if (mimeColumn >= 0) cursor.getString(mimeColumn) else null
        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
          collectDocumentFolders(context, treeUri, childId, out, visited, depth + 1)
          continue
        }
        if (DocumentFormats.kindOf(name, mimeType) == null) continue
        addParentFolder(childId, out)
      }
    }
  }

  /** Enables the folder that directly holds the document named by [documentId]. */
  private fun addParentFolder(documentId: String, out: MutableSet<String>) {
    if (documentId.isBlank()) return
    val volumeId = documentId.substringBefore(':')
    val relative = documentId.substringAfter(':')
    if (relative.isBlank()) return
    val parent = relative.substringBeforeLast('/', "")
    val key = folderKey(volumeId, parent)
    if (!isSkippedFolderKey(key)) out += key
  }

  private const val KEY_EXCLUDED_BUCKETS = "excluded_bucket_ids"
  private const val KEY_REMOVED_BUCKETS = "removed_bucket_ids"
  private const val KEY_MANUAL_SOURCES = "manual_media_sources"

  /** MediaStore's bucket column, read as a string so no deprecated constant is involved. */
  private const val COLUMN_BUCKET = "bucket_id"
}
