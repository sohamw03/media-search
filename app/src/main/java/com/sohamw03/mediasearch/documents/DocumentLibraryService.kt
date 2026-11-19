package com.sohamw03.mediasearch.documents

import android.content.Context
import android.net.Uri
import android.util.Log
import com.sohamw03.mediasearch.common.isAllFilesGranted
import com.sohamw03.mediasearch.sources.FolderSourceService
import com.sohamw03.mediasearch.sources.SourcePreferences
import com.sohamw03.mediasearch.sources.splitFolderKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "DocumentLibraryService"

/**
 * Lists the documents in the folders the user turned on, reading them straight from the file
 * system.
 *
 * A folder tile is one directory (no recursion), matching how media folders behave: a document in a
 * subfolder belongs to that subfolder's tile. Files are read through plain file streams, so no
 * Storage Access Framework grant is involved and a folder works the moment All files access is
 * granted.
 */
class DocumentLibraryService(
  context: Context,
  private val folderSources: FolderSourceService = FolderSourceService(context),
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val appContext = context.applicationContext
  private val sourceStore = DocumentSourceStore(appContext)

  /**
   * Every supported document directly inside an enabled folder.
   *
   * [DocumentLoadResult.allSourcesReadable] is false when All files access is missing, the folder
   * allow-list has not been migrated yet, or a folder that exists could not be listed. Callers must
   * not treat any of those as "these documents were deleted".
   */
  suspend fun fetchDocuments(): DocumentLoadResult = withContext(ioDispatcher) {
    if (!isAllFilesGranted()) {
      return@withContext DocumentLoadResult(
        documents = emptyList(),
        allSourcesReadable = false,
        errors = listOf("All files access is not granted"),
      )
    }
    if (!SourcePreferences.isMigrated(appContext)) {
      return@withContext DocumentLoadResult(documents = emptyList(), allSourcesReadable = false)
    }
    readDocuments(folderSources.enabledKeys(), applyExclusions = true)
  }

  /**
   * IDs of the documents in [folderKeys], ignoring both document and folder switches.
   *
   * Turning a folder off has to delete the vectors it produced, but the normal enumeration cannot
   * see the contents of a folder that is already off, so cleanup needs this unfiltered pass.
   */
  suspend fun documentIdsInFolders(folderKeys: Set<String>): Set<String> =
    withContext(ioDispatcher) {
      if (folderKeys.isEmpty()) return@withContext emptySet()
      readDocuments(folderKeys, applyExclusions = false).documents.mapTo(HashSet()) { it.id }
    }

  /**
   * Hides [documents] (id to folder key) from the library and from future indexing runs. Their
   * vectors are deleted by the caller; this only records the exclusion.
   */
  suspend fun excludeDocuments(documents: Map<String, String>) =
    withContext(ioDispatcher) { sourceStore.excludeDocuments(documents) }

  /** Clears every document exclusion, used by the "restore removed items" action. */
  suspend fun clearExcludedDocuments() =
    withContext(ioDispatcher) { sourceStore.clearAllExcludedDocuments() }

  /** IDs of the documents the user hid from the app, for the restore action. */
  suspend fun excludedDocumentIds(): Set<String> =
    withContext(ioDispatcher) { sourceStore.loadExcludedDocuments().keys }

  private fun readDocuments(
    folderKeys: Set<String>,
    applyExclusions: Boolean,
  ): DocumentLoadResult {
    if (folderKeys.isEmpty()) {
      return DocumentLoadResult(emptyList(), allSourcesReadable = true)
    }

    val legacyRoots = sourceStore.loadLegacyIdRoots()
    val documents = LinkedHashMap<String, DocumentAsset>()
    val errors = mutableListOf<String>()
    var allReadable = true

    for (key in folderKeys.sorted()) {
      val split = splitFolderKey(key)
      if (split == null) {
        allReadable = false
        errors += "$key: not a folder"
        continue
      }
      val volumeId = split.first
      val relativePath = split.second
      val directory = folderSources.resolveFolder(key)
      if (directory == null) {
        // The volume itself is gone (an ejected card). That is a read failure, not a deletion:
        // pruning here would drop vectors for files that are still on the card.
        allReadable = false
        errors += "$key: volume unavailable"
        continue
      }
      if (!directory.exists()) {
        // The folder was deleted; its documents are genuinely gone and may be pruned.
        continue
      }
      val files = runCatching { directory.listFiles() }.getOrNull()
      if (files == null) {
        allReadable = false
        errors += "$key: could not be read"
        continue
      }
      for (file in files) {
        if (!file.isFile) continue
        // An empty file can never produce text; indexing it would only create a permanent failure.
        if (file.length() == 0L) continue
        val kind = DocumentFormats.kindOf(file.name, null) ?: continue
        val relative =
          if (relativePath.isEmpty()) file.name else "$relativePath/${file.name}"
        val id = documentIdForPath(volumeId, relative, legacyRoots)
        documents[id] =
          DocumentAsset(
            id = id,
            uri = Uri.fromFile(file),
            displayName = file.name,
            mimeType = DocumentFormats.mimeTypeFor(kind),
            sizeBytes = file.length(),
            lastModified = file.lastModified(),
            sourceUri = key,
            kind = kind,
          )
      }
    }

    val metadata = DocumentIndexMetaStore.read(appContext)
    val excluded = if (applyExclusions) sourceStore.loadExcludedDocuments().keys else emptySet()
    val result =
      documents.values
        .filterNot { it.id in excluded }
        .map { doc ->
          val meta = metadata[doc.id]
          if (meta == null) {
            doc
          } else {
            doc.copy(
              isScanned = meta.scanned,
              isTruncated = meta.truncated,
              pageCount = meta.pageCount,
            )
          }
        }
        .sortedWith(compareByDescending<DocumentAsset> { it.lastModified }.thenBy { it.displayName })

    if (errors.isNotEmpty()) {
      Log.w(TAG, "Document folders could not be read: ${errors.joinToString("; ")}")
    }
    return DocumentLoadResult(result, allReadable, errors)
  }
}
