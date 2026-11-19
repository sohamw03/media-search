package com.sohamw03.mediasearch.documents

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "DocumentLibraryService"
private const val MAX_TREE_DEPTH = 24

/**
 * What a multi-file pick produced.
 *
 * [added] are new sources. [reIncluded] were configured before but switched off, and the pick has
 * switched them back on. [alreadyIncluded] counts sources that needed no work at all.
 */
data class DocumentAddResult(
  val added: List<DocumentSource> = emptyList(),
  val reIncluded: List<DocumentSource> = emptyList(),
  val alreadyIncluded: Int = 0,
)

/**
 * Reads document sources selected through the Storage Access Framework.
 *
 * A folder tree is walked recursively on every refresh, so files added to a selected folder are
 * picked up by the next indexing run. Individually selected files are tracked by their document URI.
 */
class DocumentLibraryService(
  context: Context,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val appContext = context.applicationContext
  private val resolver: ContentResolver = appContext.contentResolver
  private val sourceStore = DocumentSourceStore(appContext)

  suspend fun fetchSources(): List<DocumentSource> =
    withContext(ioDispatcher) { sourceStore.loadSources() }

  /** Adds a folder tree and persists the read permission for future launches. */
  suspend fun addFolder(uri: Uri): DocumentSource =
    withContext(ioDispatcher) {
      persistReadPermission(uri)
      // Re-adding a source is an explicit "include it again" action.
      sourceStore.removeExcludedSource(uri.toString())
      val existing = sourceStore.loadSources().firstOrNull { it.uri == uri.toString() }
      if (existing != null) return@withContext existing
      val source =
        DocumentSource(
          uri = uri.toString(),
          isTree = true,
          displayName = queryDisplayName(uri).ifBlank { "Documents" },
        )
      sourceStore.saveSources(sourceStore.loadSources() + source)
      source
    }

  /**
   * Adds one or more individually selected files. Unsupported formats are ignored. Re-picking an
   * existing source switches it back on, matching [addFolder]; it never creates a duplicate.
   */
  suspend fun addFiles(uris: List<Uri>): DocumentAddResult =
    withContext(ioDispatcher) {
      if (uris.isEmpty()) return@withContext DocumentAddResult()
      val current = sourceStore.loadSources().toMutableList()
      val added = mutableListOf<DocumentSource>()
      val reIncluded = mutableListOf<DocumentSource>()
      var alreadyIncluded = 0
      var lastFailure: Throwable? = null
      for (uri in uris.distinctBy { it.toString() }) {
        try {
          val existing = current.firstOrNull { it.uri == uri.toString() }
          if (existing != null) {
            persistReadPermission(uri)
            // Re-adding a source is an explicit "include it again" action.
            if (sourceStore.loadExcludedSources().contains(existing.uri)) {
              sourceStore.removeExcludedSource(existing.uri)
              reIncluded += existing
            } else {
              alreadyIncluded++
            }
            continue
          }
          val metadata = queryOpenableMetadata(uri)
          val kind = DocumentFormats.kindOf(metadata.displayName, metadata.mimeType)
          if (kind == null) continue
          // An empty file can never produce text; adding it would only create a permanent failure.
          if (metadata.hasSize && metadata.sizeBytes == 0L) continue
          persistReadPermission(uri)
          val source =
            DocumentSource(
              uri = uri.toString(),
              isTree = false,
              displayName = metadata.displayName.ifBlank { "Document" },
            )
          current += source
          added += source
          sourceStore.removeExcludedSource(source.uri)
        } catch (t: Throwable) {
          lastFailure = t
          Log.w(TAG, "Could not add document $uri: ${t.message}")
        }
      }
      if (added.isNotEmpty()) sourceStore.saveSources(current)
      // Distinguish "you picked formats the app does not support" from "the provider refused
      // access"; both used to surface as the same unsupported-file message.
      val failure = lastFailure
      if (added.isEmpty() && reIncluded.isEmpty() && alreadyIncluded == 0) {
        if (failure != null) {
          throw IOException(failure.message ?: "Could not read the selected documents", failure)
        }
        return@withContext DocumentAddResult()
      }
      DocumentAddResult(
        added = added,
        reIncluded = reIncluded,
        alreadyIncluded = alreadyIncluded,
      )
    }

  /**
   * Hides [documents] (id to source URI) from the library and from future indexing runs. Their
   * vectors are deleted by the caller; this only records the exclusion.
   */
  suspend fun excludeDocuments(documents: Map<String, String>) =
    withContext(ioDispatcher) {
      sourceStore.excludeDocuments(documents)
    }

  /** Clears every document exclusion, used by the "restore removed items" action. */
  suspend fun clearExcludedDocuments() =
    withContext(ioDispatcher) {
      sourceStore.clearAllExcludedDocuments()
    }

  /** IDs of the documents the user hid from the app, for the restore action. */
  suspend fun excludedDocumentIds(): Set<String> =
    withContext(ioDispatcher) { sourceStore.loadExcludedDocuments().keys }

  /**
   * Source URIs the user switched off in the documents tab. They stay in [fetchSources] so they can
   * be switched back on, but [fetchDocuments] skips their contents.
   */
  fun excludedSourceUris(): Set<String> = sourceStore.loadExcludedSources()

  fun setExcludedSourceUris(uris: Set<String>) = sourceStore.saveExcludedSources(uris)

  suspend fun removeSource(uri: String) =
    withContext(ioDispatcher) {
      sourceStore.saveSources(sourceStore.loadSources().filterNot { it.uri == uri })
      // An exclusion for a source that no longer exists would reappear if the same folder were
      // selected again.
      sourceStore.removeExcludedSource(uri)
      // Excluded documents are no longer enumerable, so clearing by source is the only way to
      // forget them when the folder they came from is removed.
      sourceStore.clearExcludedForSource(uri)
      try {
        resolver.releasePersistableUriPermission(
          Uri.parse(uri),
          Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
      } catch (t: Throwable) {
        // The provider may not support persistable permissions. Removing the source from our list
        // is still enough to stop indexing it.
        Log.d(TAG, "No persisted read permission to release for $uri")
      }
    }

  /**
   * Lists every supported document under the configured sources. [DocumentLoadResult.allSourcesReadable]
   * is false when at least one source could not be queried, so callers can avoid treating a
   * temporarily unavailable provider as an empty folder.
   */
  suspend fun fetchDocuments(): DocumentLoadResult =
    withContext(ioDispatcher) { readDocuments(sourceStore.loadSources(), applyExclusions = true) }

  /**
   * Lists documents under [sourceUris] even when a source is currently switched off.
   *
   * Removing a source has to delete the records it created while it was included, but
   * [fetchDocuments] cannot see the contents of an excluded source. This pass deliberately ignores
   * both source and individual-document exclusions so nothing can hide from the cleanup.
   */
  suspend fun fetchDocumentsInSources(sourceUris: Set<String>): DocumentLoadResult =
    withContext(ioDispatcher) {
      if (sourceUris.isEmpty()) {
        return@withContext DocumentLoadResult(emptyList(), allSourcesReadable = true)
      }
      val sources = sourceStore.loadSources().filter { it.uri in sourceUris }
      readDocuments(sources, applyExclusions = false)
    }

  private fun readDocuments(
    sources: List<DocumentSource>,
    applyExclusions: Boolean,
  ): DocumentLoadResult {
    if (sources.isEmpty()) {
      return DocumentLoadResult(emptyList(), allSourcesReadable = true)
    }

    val documents = LinkedHashMap<String, DocumentAsset>()
    val errors = mutableListOf<String>()
    var allReadable = true

    for (source in sources) {
      try {
        val sourceUri = Uri.parse(source.uri)
        if (source.isTree) {
          val rootId = DocumentsContract.getTreeDocumentId(sourceUri)
          collectTree(sourceUri, rootId, source, documents, visited = HashSet())
        } else {
          buildFileDocument(sourceUri, source)?.let { doc ->
            documents[doc.uri.toString()] = doc
          }
        }
      } catch (t: Throwable) {
        allReadable = false
        // A source whose persisted grant is gone looks exactly like an empty folder when the
        // provider answers with a null cursor. Say what the user has to do about it.
        errors +=
          if (!hasReadGrant(Uri.parse(source.uri))) {
            "${source.displayName}: access expired, select the folder again"
          } else {
            "${source.displayName}: ${t.message ?: "could not be opened"}"
          }
        Log.w(TAG, "Could not read document source ${source.uri}: ${t.message}")
      }
    }

    val metadata = DocumentIndexMetaStore.read(appContext)
    val excluded = if (applyExclusions) sourceStore.loadExcludedDocuments().keys else emptySet()
    val excludedSources = if (applyExclusions) sourceStore.loadExcludedSources() else emptySet()
    val result =
      documents.values
        .filterNot { it.id in excluded || it.sourceUri in excludedSources }
        .map { doc ->
          val meta = metadata[doc.id]
          if (meta == null) doc
          else
            doc.copy(
              isScanned = meta.scanned,
              isTruncated = meta.truncated,
              pageCount = meta.pageCount,
            )
        }
        .sortedWith(compareByDescending<DocumentAsset> { it.lastModified }.thenBy { it.displayName })

    return DocumentLoadResult(result, allReadable, errors)
  }

  private fun collectTree(
    treeUri: Uri,
    documentId: String,
    source: DocumentSource,
    out: MutableMap<String, DocumentAsset>,
    visited: MutableSet<String>,
    depth: Int = 0,
  ) {
    if (depth > MAX_TREE_DEPTH || !visited.add(documentId)) return
    val childrenUri =
      DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        ?: throw IOException("Could not list the selected folder")
    val projection =
      arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
      )
    val cursor =
      resolver.query(childrenUri, projection, null, null, null)
        // A null cursor used to be treated as an empty folder, so a broken or revoked source
        // silently contributed no documents while the run still counted as complete.
        ?: throw IOException("The document provider did not return a folder listing")
    cursor.use {
      val idColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
      val nameColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
      val mimeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
      val sizeColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
      val modifiedColumn = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
      if (idColumn < 0) {
        throw IOException("The document provider did not return document IDs")
      }
      while (cursor.moveToNext()) {
        val childId = cursor.getString(idColumn) ?: continue
        val displayName = if (nameColumn >= 0) cursor.getString(nameColumn) ?: "" else ""
        val mimeType = if (mimeColumn >= 0) cursor.getString(mimeColumn) else null
        if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
          collectTree(treeUri, childId, source, out, visited, depth + 1)
          continue
        }
        val kind = DocumentFormats.kindOf(displayName, mimeType) ?: continue
        val sizeBytes =
          if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) cursor.getLong(sizeColumn) else null
        // An empty file can never produce text; indexing it would only become a permanent failure.
        if (sizeBytes == 0L) continue
        val documentUri =
          DocumentsContract.buildDocumentUriUsingTree(treeUri, childId) ?: continue
        val document =
          DocumentAsset(
            id = documentIdFor(documentUri),
            uri = documentUri,
            displayName = displayName.ifBlank { documentUri.lastPathSegment ?: "Document" },
            mimeType =
              mimeType
                ?.takeUnless { it.isBlank() || it == "application/octet-stream" }
                ?: DocumentFormats.mimeTypeFor(kind),
            sizeBytes = sizeBytes ?: 0L,
            lastModified =
              if (modifiedColumn >= 0 && !cursor.isNull(modifiedColumn)) cursor.getLong(modifiedColumn)
              else 0L,
            sourceUri = source.uri,
            sourceIsTree = true,
            kind = kind,
          )
        out[document.uri.toString()] = document
      }
    }
  }

  private fun buildFileDocument(uri: Uri, source: DocumentSource): DocumentAsset? {
    val metadata = queryOpenableMetadata(uri)
    val kind = DocumentFormats.kindOf(metadata.displayName, metadata.mimeType) ?: return null
    return DocumentAsset(
      id = documentIdFor(uri),
      uri = uri,
      displayName = metadata.displayName.ifBlank { uri.lastPathSegment ?: "Document" },
      mimeType =
        metadata.mimeType
          ?.takeUnless { it.isBlank() || it == "application/octet-stream" }
          ?: DocumentFormats.mimeTypeFor(kind),
      sizeBytes = metadata.sizeBytes,
      lastModified = queryLastModified(uri),
      sourceUri = source.uri,
      sourceIsTree = false,
      kind = kind,
    )
  }

  private data class OpenableMetadata(
    val displayName: String,
    val sizeBytes: Long,
    /** False when the provider reported no size, so a missing SIZE is not read as an empty file. */
    val hasSize: Boolean,
    val mimeType: String?,
  )

  private fun queryOpenableMetadata(uri: Uri): OpenableMetadata {
    var displayName = uri.lastPathSegment ?: ""
    var sizeBytes = 0L
    var hasSize = false
    resolver
      .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
      ?.use { cursor ->
        if (cursor.moveToFirst()) {
          val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
          if (nameColumn >= 0 && !cursor.isNull(nameColumn)) {
            displayName = cursor.getString(nameColumn) ?: displayName
          }
          if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) {
            sizeBytes = cursor.getLong(sizeColumn)
            hasSize = true
          }
        }
      }
    return OpenableMetadata(
      displayName = displayName,
      sizeBytes = sizeBytes,
      hasSize = hasSize,
      mimeType = resolver.getType(uri),
    )
  }

  private fun queryLastModified(uri: Uri): Long =
    try {
      resolver
        .query(
          uri,
          arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
          null,
          null,
          null,
        )
        ?.use { cursor ->
          if (cursor.moveToFirst()) {
            val column = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            if (column >= 0 && !cursor.isNull(column)) cursor.getLong(column) else 0L
          } else {
            0L
          }
        } ?: 0L
    } catch (t: Throwable) {
      0L
    }

  private fun queryDisplayName(uri: Uri): String =
    try {
      val queryUri =
        if (DocumentsContract.isTreeUri(uri)) {
          val rootId = DocumentsContract.getTreeDocumentId(uri)
          DocumentsContract.buildDocumentUriUsingTree(uri, rootId) ?: uri
        } else {
          uri
        }
      resolver
        .query(queryUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
          if (cursor.moveToFirst()) {
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0) cursor.getString(column).orEmpty() else ""
          } else {
            ""
          }
        }.orEmpty()
    } catch (t: Throwable) {
      ""
    }

  /** Whether the app still holds a persisted read grant for [uri]. */
  private fun hasReadGrant(uri: Uri): Boolean =
    try {
      resolver.persistedUriPermissions.any { it.isReadPermission && it.uri == uri }
    } catch (t: Throwable) {
      Log.d(TAG, "Could not read persisted URI permissions: ${t.message}")
      false
    }

  private fun persistReadPermission(uri: Uri) {
    try {
      resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (t: Throwable) {
      // Some providers grant only a session permission. Indexing still works in this process; the
      // source will simply fail to enumerate after a restart until it is selected again, and
      // fetchDocuments now reports that instead of treating it as an empty folder.
      Log.d(TAG, "Could not persist read permission for $uri: ${t.message}")
    }
  }
}
