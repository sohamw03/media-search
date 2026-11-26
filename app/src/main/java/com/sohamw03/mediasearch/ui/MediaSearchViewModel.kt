package com.sohamw03.mediasearch.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sohamw03.mediasearch.common.ImageUtils
import com.sohamw03.mediasearch.common.isAllFilesGranted
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.IndexCatalog
import com.sohamw03.mediasearch.data.IndexExporter
import com.sohamw03.mediasearch.data.IndexImporter
import com.sohamw03.mediasearch.data.IndexVersion
import com.sohamw03.mediasearch.data.AppPreferences
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.data.recordBaseAssetId
import com.sohamw03.mediasearch.documents.DOCUMENT_ID_PREFIX
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.documents.DocumentIndexMetaStore
import com.sohamw03.mediasearch.documents.DocumentKind
import com.sohamw03.mediasearch.documents.DocumentLibraryService
import com.sohamw03.mediasearch.documents.documentFileFromMetadata
import com.sohamw03.mediasearch.embedding.AUDIO_SAMPLE_RATE_HZ
import com.sohamw03.mediasearch.embedding.EmbedPart
import com.sohamw03.mediasearch.indexing.MediaIndexingCoordinator
import com.sohamw03.mediasearch.indexing.MediaIndexingWorker
import com.sohamw03.mediasearch.indexing.missingRecordAssetIds
import com.sohamw03.mediasearch.photolibrary.DefaultPhotoLibraryService
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.retrieval.ModelProvider
import com.sohamw03.mediasearch.retrieval.ParkedRecordStore
import com.sohamw03.mediasearch.retrieval.RetrievalKind
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalResult
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalService
import com.sohamw03.mediasearch.search.AudioClipRecorder
import com.sohamw03.mediasearch.search.MAX_ATTACHMENT_TEXT_CHARS
import com.sohamw03.mediasearch.search.MAX_RECORDING_MS
import com.sohamw03.mediasearch.search.MAX_SEARCH_ATTACHMENTS
import com.sohamw03.mediasearch.search.SearchAttachment
import com.sohamw03.mediasearch.search.SearchAttachmentKind
import com.sohamw03.mediasearch.search.SearchAttachmentLoader
import com.sohamw03.mediasearch.sources.FolderSourceService
import com.sohamw03.mediasearch.sources.FolderTile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "MediaSearchVM"
private const val SEARCH_DEBOUNCE_MS = 300L

/** Mirrors DocumentTextExtractor's byte cap, so the preview shows what indexing reads. */
private const val PREVIEW_MAX_INPUT_BYTES = 800_000L

/** Compose layout limit for one text node; longer files are cut and marked truncated. */
private const val PREVIEW_MAX_CHARS = 200_000

/** Minimum spacing between live-camera inferences; frames are dropped, never queued. */
private const val CAMERA_FRAME_MIN_INTERVAL_MS = 400L

/** Longest typed query text; attached document text is split by the multimodal embedder. */
private const val MAX_QUERY_CHARS = 256

/** Longest side of a live-camera capture saved for the attachment loader and its chip preview. */
private const val CAMERA_CAPTURE_MAX_DIMENSION = 1024

/** Common extensions used only when a document provider does not return a useful MIME type. */
private val IMAGE_EXTENSIONS =
  setOf("avif", "bmp", "gif", "heic", "heif", "jpeg", "jpg", "png", "webp")
private val VIDEO_EXTENSIONS =
  setOf("3gp", "avi", "mkv", "mov", "mp4", "mpeg", "mpg", "ts", "webm")
private val AUDIO_EXTENSIONS =
  setOf("aac", "amr", "flac", "m4a", "mp3", "ogg", "opus", "wav", "wma")

/** Minimum gap between automatic library re-reads; the bootstrap has two overlapping triggers. */
private const val MIN_ASSET_REFRESH_GAP_MS = 1_000L

/**
 * How often the main screen may re-read the whole index while the worker is running. Between full
 * syncs the screen folds in the worker's recently indexed IDs instead of scanning the store.
 */
private const val INDEX_SYNC_MIN_INTERVAL_MS = 5_000L

/** One search hit: the device asset plus its cosine similarity to the query. */
data class MatchedAssetResult(val asset: PhotoAsset, val similarity: Float? = null)

/** One item in the unified library or text-search result grid. */
sealed interface LibraryGridItem {
  val id: String
  val dateMillis: Long
  val similarity: Float?
}

data class MediaGridItem(
  val asset: PhotoAsset,
  override val similarity: Float? = null,
) : LibraryGridItem {
  override val id: String
    get() = asset.id

  override val dateMillis: Long
    get() = asset.dateTaken
}

data class DocumentGridItem(
  val document: DocumentAsset,
  override val similarity: Float? = null,
) : LibraryGridItem {
  override val id: String
    get() = document.id

  override val dateMillis: Long
    get() = document.lastModified
}

/** UI state of the search results area. */
sealed interface SearchUiState {
  /** Nothing searched yet; show the full library. */
  data object Empty : SearchUiState

  /** A search is running and no earlier results are available. */
  data object Loading : SearchUiState

  /** Search completed with [matches] (possibly empty). */
  data class Results(val matches: List<LibraryGridItem>) : SearchUiState

  /** The current query could not be embedded or retrieved; there are no valid results to show. */
  data class Error(val message: String) : SearchUiState
}

/**
 * Single view model for the standalone Media Search app: model download state, library loading,
 * background indexing, text/similar-image/live-camera search, and selection/removal.
 */
class MediaSearchViewModel(application: Application) : AndroidViewModel(application) {

  val photoLibraryService = DefaultPhotoLibraryService(application)

  /** The accelerator the embedder will run on (GPU unless the device is a known-risky Mali GPU). */
  val defaultAccelerator: Accelerator = ModelProvider.getDefaultAccelerator()

  // ---------------------------------------------------------------------------------------------
  // Model download
  // ---------------------------------------------------------------------------------------------

  val modelStatus: StateFlow<ModelStore.Status> = ModelStore.status

  fun downloadModel() {
    viewModelScope.launch {
      try {
        ModelStore.download()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Model download failed", e)
      }
    }
  }

  fun deleteModel() {
    // The app switches to the download screen; don't come back to a stale selection.
    exitSelectionMode()
    val app = getApplication<Application>()
    // Stop the run before the file disappears. Otherwise every remaining item fails the
    // isAvailable() check and is persisted as a permanently unreadable file.
    MediaIndexingWorker.bumpRunToken(app)
    viewModelScope.launch {
      MediaIndexingWorker.cancel(app)
      MediaIndexingCoordinator.withExclusiveDatabase {
        searchJob?.cancelAndJoin()
        shutdownRetrievalService()
        ModelProvider.closeEmbedders()
        ModelStore.delete()
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Photo library
  // ---------------------------------------------------------------------------------------------

  private val _allAssets = MutableStateFlow<List<PhotoAsset>>(emptyList())
  val allAssets: StateFlow<List<PhotoAsset>> = _allAssets.asStateFlow()

  private val _isLoadingAssets = MutableStateFlow(false)
  val isLoadingAssets: StateFlow<Boolean> = _isLoadingAssets.asStateFlow()

  @Volatile private var lastAssetRefreshAtMillis = 0L

  /**
   * Refreshes the library unless another trigger read it moments ago.
   *
   * Startup has two natural triggers (the bootstrap effect and the lifecycle's initial ON_START);
   * without this the whole MediaStore was enumerated twice before the first frame settled.
   */
  fun refreshAssetsIfStale() {
    if (SystemClock.elapsedRealtime() - lastAssetRefreshAtMillis < MIN_ASSET_REFRESH_GAP_MS) return
    refreshAssets()
  }

  fun refreshAssets() {
    lastAssetRefreshAtMillis = SystemClock.elapsedRealtime()
    viewModelScope.launch { reloadAssets() }
  }

  private suspend fun reloadAssets() {
    _isLoadingAssets.value = true
    try {
      _allAssets.value = photoLibraryService.fetchAllAssets()
      // fetchAllAssets() also applies the one-time folder migration. Documents can only be
      // enumerated once that has run, so a document load that was attempted first is retried
      // here instead of leaving document search empty for the session.
      if (!_isDocumentLibraryLoaded.value) reloadDocumentLibrary()
      pruneMissingRecordsIfPossible()
    } finally {
      _isLoadingAssets.value = false
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Document library
  // ---------------------------------------------------------------------------------------------

  private val documentLibraryService = DocumentLibraryService(application)

  private val _allDocuments = MutableStateFlow<List<DocumentAsset>>(emptyList())
  val allDocuments: StateFlow<List<DocumentAsset>> = _allDocuments.asStateFlow()

  private val _isLoadingDocuments = MutableStateFlow(false)
  val isLoadingDocuments: StateFlow<Boolean> = _isLoadingDocuments.asStateFlow()

  /**
   * Auto-indexing waits for this so a launch cannot treat "document folders haven't loaded yet" as
   * "there are no documents to index".
   */
  private val _isDocumentLibraryLoaded = MutableStateFlow(false)
  val isDocumentLibraryLoaded: StateFlow<Boolean> = _isDocumentLibraryLoaded.asStateFlow()

  private var documentRefreshJob: Job? = null

  /** Re-reads the documents in the enabled folders. Safe to call when the app opens. */
  fun refreshDocumentLibrary() {
    documentRefreshJob?.cancel()
    documentRefreshJob =
      viewModelScope.launch {
        reloadDocumentLibrary()
      }
  }

  private suspend fun reloadDocumentLibrary() {
    _isLoadingDocuments.value = true
    try {
      val result = documentLibraryService.fetchDocuments()
      _allDocuments.value = result.documents
      if (result.errors.isNotEmpty()) {
        Log.w(TAG, "Document folders could not be read: ${result.errors.joinToString("; ")}")
      }
      _isDocumentLibraryLoaded.value = true
      // A query that ran while the document map was still empty dropped every document hit.
      // Re-map its raw results now that the library is available.
      val query = _searchText.value.trim()
      if (_searchAttachments.value.isEmpty() &&
        query.isNotEmpty() &&
        query == lastTextQuery &&
        lastTextQueryResults.isNotEmpty() &&
        _searchState.value is SearchUiState.Results
      ) {
        updateSearchResults(lastTextQueryResults)
      }
      pruneMissingRecordsIfPossible()
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Could not load documents", e)
      _isDocumentLibraryLoaded.value = true
    } finally {
      _isLoadingDocuments.value = false
    }
  }

  /**
   * Opens a document: plain-text forms in the in-app preview, everything else in the system
   * viewer.
   */
  fun openDocument(document: DocumentAsset) {
    when (document.kind) {
      DocumentKind.TEXT,
      DocumentKind.MARKDOWN,
      DocumentKind.JSON -> openTextPreview(document)
      else -> openDocumentExternally(document)
    }
  }

  /**
   * Opens a document in whichever viewer the user picks.
   *
   * Walked documents live at real file paths, so the path is handed over as a FileProvider URI; a
   * raw `file://` URI makes the receiving app throw. Like the media viewer's Open with, a chooser
   * sheet is always shown so the user stays in control of the handler.
   */
  fun openDocumentExternally(document: DocumentAsset) {
    val mimeType =
      document.mimeType.takeUnless { it.isBlank() || it == "application/octet-stream" }
        ?: DocumentFormats.mimeTypeFor(document.kind)
    try {
      val view =
        Intent(Intent.ACTION_VIEW)
          .setDataAndType(toFileProviderUri(getApplication<Application>(), document.uri), mimeType)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
      // The application context is not an Activity, so NEW_TASK must be on the intent that is
      // actually started. createChooser copies URI grants from the target but not NEW_TASK.
      val chooser =
        Intent.createChooser(view, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      getApplication<Application>().startActivity(chooser)
    } catch (e: Exception) {
      Log.w(TAG, "No viewer for ${document.displayName}", e)
      Toast.makeText(
          getApplication(),
          "No app can open ${document.displayName}",
          Toast.LENGTH_SHORT,
        )
        .show()
    }
  }

  /** The in-app text preview, or null when it is closed. */
  private val _textPreview = MutableStateFlow<TextPreviewState?>(null)
  val textPreview: StateFlow<TextPreviewState?> = _textPreview.asStateFlow()
  private var textPreviewJob: Job? = null

  /** Closes the text preview and drops its loaded text. */
  fun dismissTextPreview() {
    textPreviewJob?.cancel()
    textPreviewJob = null
    _textPreview.value = null
  }

  private fun openTextPreview(document: DocumentAsset) {
    textPreviewJob?.cancel()
    _textPreview.value = TextPreviewState(document = document)
    textPreviewJob =
      viewModelScope.launch {
        val content =
          try {
            withContext(Dispatchers.IO) { readPreviewText(document) }
          } catch (e: CancellationException) {
            throw e
          } catch (e: Exception) {
            Log.w(TAG, "Could not preview ${document.displayName}", e)
            null
          }
        // Cancellation is cooperative: a read that just finished can resume after a newer
        // document was opened or after the preview was dismissed. Only publish while this is
        // still the document being shown, so a stale load cannot reopen the overlay.
        if (_textPreview.value?.document?.id != document.id) return@launch
        _textPreview.value =
          TextPreviewState(
            document = document,
            text = content?.text.orEmpty(),
            isLoading = false,
            failed = content == null || content.text.isBlank(),
            truncated = content?.truncated == true,
          )
      }
  }

  /**
   * Reads a text document for the preview, using the same byte cap and BOM rules as
   * [com.sohamw03.mediasearch.documents.DocumentTextExtractor].
   */
  private fun readPreviewText(document: DocumentAsset): PreviewContent? {
    val stream =
      if (document.uri.scheme == "file") {
        document.uri.path?.let { File(it).inputStream() }
      } else {
        getApplication<Application>().contentResolver.openInputStream(document.uri)
      } ?: return null
    var truncated = false
    val bytes =
      stream.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
          val read = input.read(buffer)
          if (read < 0) break
          val remaining = PREVIEW_MAX_INPUT_BYTES - total
          if (remaining <= 0) {
            truncated = true
            break
          }
          val take = minOf(read.toLong(), remaining).toInt()
          output.write(buffer, 0, take)
          total += take
          if (take < read) {
            truncated = true
            break
          }
        }
        output.toByteArray()
      }
    var text = decodePreviewText(bytes)
    if (text.length > PREVIEW_MAX_CHARS) {
      var cut = PREVIEW_MAX_CHARS
      // Never end on half of a surrogate pair; Compose cannot lay that out.
      if (Character.isLowSurrogate(text[cut])) cut--
      text = text.substring(0, cut)
      truncated = true
    }
    return PreviewContent(text, truncated)
  }

  /** UTF-8 with BOM detection and a Windows-1252 fallback, matching the indexer's reader. */
  private fun decodePreviewText(bytes: ByteArray): String {
    if (bytes.size >= 3 &&
      bytes[0] == 0xEF.toByte() &&
      bytes[1] == 0xBB.toByte() &&
      bytes[2] == 0xBF.toByte()
    ) {
      return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
      return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
      return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    }
    return try {
      Charsets.UTF_8
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
    } catch (e: CharacterCodingException) {
      String(bytes, Charset.forName("windows-1252"))
    }
  }

  private data class PreviewContent(val text: String, val truncated: Boolean)

  // ---------------------------------------------------------------------------------------------
  // Retrieval service + index state
  // ---------------------------------------------------------------------------------------------

  private var retrievalService: SemanticRetrievalService? = null
  private var serviceCreationJob: Job? = null
  private var indexedIdsCollectJob: Job? = null

  /** Asset/document IDs covered by the index, with audio-window and keyframe rows folded away. */
  private val _indexedIds = MutableStateFlow<Set<String>>(emptySet())
  val indexedIds: StateFlow<Set<String>> = _indexedIds.asStateFlow()

  /**
   * True once the active index's record IDs have been read. Auto-indexing waits for this so a
   * launch cannot mistake "the index hasn't loaded yet" for "nothing is indexed" and start a
   * pointless worker run.
   */
  private val _isIndexReady = MutableStateFlow(false)
  val isIndexReady: StateFlow<Boolean> = _isIndexReady.asStateFlow()

  /**
   * Starts (or joins) creation of the shared retrieval service.
   *
   * Creation is asynchronous (opening the vector store touches disk). Callers that need the
   * service right away use [awaitRetrievalService], which suspends until it is ready.
   */
  @Synchronized
  private fun launchServiceCreation(): Job {
    serviceCreationJob?.let { if (it.isActive) return it }
    val job =
      viewModelScope.launch {
        val app = getApplication<Application>()
        if (retrievalService != null) return@launch
        val modelPath = ModelStore.modelPathOrNull() ?: return@launch
        val service = ModelProvider.makeService(app, modelPath)
        retrievalService = service
        indexedIdsCollectJob?.cancel()
        indexedIdsCollectJob =
          viewModelScope.launch {
            service.indexedIds
              .map { records ->
                records.mapTo(HashSet(records.size)) { recordBaseAssetId(it) }
              }
              .distinctUntilChanged()
              .flowOn(Dispatchers.Default)
              .collect { _indexedIds.value = it }
          }
        MediaIndexingCoordinator.withDatabaseIfIdle { service.loadFromDatabase() }
        _isIndexReady.value = true
        _indexStoreFallback.value = service.isUsingInMemoryStore
        // Warm the embedder off the main thread so the first text search doesn't pay the model
        // load. initializeEmbedder() is safe to call repeatedly and shared with the worker.
        withContext(Dispatchers.Default) { service.initializeEmbedder() }
        // Load the embeddings into memory too, so the first query is a Kotlin scan instead of a
        // multi-second native top-K search.
        service.preloadSearchIndex()
        // The library may have finished loading before the index was ready; take the opportunity
        // now that both sides are known.
        pruneMissingRecordsIfPossible()
      }
    serviceCreationJob = job
    return job
  }

  /** Creates the shared retrieval service on first use; safe to call from UI callbacks. */
  fun ensureRetrievalService() {
    launchServiceCreation()
  }

  /** Suspends until the retrieval service is ready, or returns null when the model is missing. */
  suspend fun awaitRetrievalService(): SemanticRetrievalService? {
    retrievalService?.let {
      return it
    }
    launchServiceCreation().join()
    return retrievalService
  }

  /** Closes the shared retrieval service and clears its bookkeeping, so files can be replaced. */
  private fun shutdownRetrievalService() {
    ModelProvider.closeServices()
    serviceCreationJob?.cancel()
    serviceCreationJob = null
    retrievalService = null
    _isIndexReady.value = false
    indexedIdsCollectJob?.cancel()
    indexedIdsCollectJob = null
    // The next service has its own record set; progress IDs from the old run must not leak in.
    seenWorkerRecentIds.clear()
  }

  private suspend fun SemanticRetrievalService.readAssetIdentifiers(): Set<String> =
    fetchRecordIdentifiers().mapTo(HashSet()) { recordBaseAssetId(it) }

  /**
   * Opens a brand-new retrieval service and reads the record IDs it can see. A service whose store
   * failed to open can quietly report nothing, so when the first read comes back empty the whole
   * service is rebuilt once and read again before the empty result is taken at face value.
   */
  private suspend fun openServiceAndReadIdentifiers():
    Pair<SemanticRetrievalService?, Set<String>> {
    // Closing the shared service under a live search would pull the database handle out from
    // under the native store, so let any in-flight search finish cancelling first.
    searchJob?.cancelAndJoin()
    shutdownRetrievalService()
    ensureRetrievalService()
    var service = awaitRetrievalService()
    var identifiers = service?.readAssetIdentifiers() ?: emptySet()
    if (service != null && identifiers.isEmpty()) {
      shutdownRetrievalService()
      ensureRetrievalService()
      service = awaitRetrievalService()
      identifiers = service?.readAssetIdentifiers() ?: emptySet()
    }
    return service to identifiers
  }

  /** Re-reads indexed record IDs from the database (used while the indexing worker runs). */
  fun syncIndex() {
    val service = retrievalService ?: return
    viewModelScope.launch {
      MediaIndexingCoordinator.withDatabaseIfIdle { service.loadFromDatabase() }
    }
  }

  /**
   * Drops vector rows whose files are gone from the device.
   *
   * Files deleted outside the app (Gallery, Files, a computer) never pass through [hideIds], so
   * without this their embeddings stay in the store: search can still return them and the Indexes
   * page keeps counting them. Media is checked against every ID MediaStore knows, so rows for
   * folders that are merely switched off survive and come back instantly when the folder is on.
   * The pass runs after a complete library read and does nothing while an indexing run owns the
   * database; the worker performs the same reconciliation at the start of every run.
   */
  private fun pruneMissingRecordsIfPossible() {
    if (!_isIndexReady.value || !_isDocumentLibraryLoaded.value) return
    if (MediaIndexingCoordinator.isWorkerActive) return
    if (_indexedIds.value.isEmpty()) return
    // A failed MediaStore query returns an empty list. Treating that as "the user deleted every
    // file" would wipe the whole index, so an empty library is never a pruning signal.
    if (_allAssets.value.isEmpty()) return
    viewModelScope.launch {
      val everyMediaId =
        try {
          photoLibraryService.fetchEveryMediaId()
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Could not read MediaStore while pruning index records", e)
          null
        }
      if (everyMediaId.isNullOrEmpty()) return@launch
      val service = awaitRetrievalService() ?: return@launch
      val documentFiles =
        service
          .fetchDocumentMetadata()
          .mapNotNull { (id, metadata) ->
            documentFileFromMetadata(metadata)?.let { id to it }
          }
          .toMap()
      val missing =
        missingRecordAssetIds(
          recordIds = _indexedIds.value,
          mediaIds = everyMediaId.toHashSet(),
          documentFiles = documentFiles,
          pruneMedia = isAllFilesGranted(),
        )
      if (missing.isEmpty()) return@launch
      val removed =
        MediaIndexingCoordinator.withDatabaseIfIdle { service.deleteRecordsForAssets(missing) }
          ?: return@launch
      if (removed <= 0) return@launch
      Log.d(TAG, "Pruned $removed index record(s) for ${missing.size} deleted file(s)")
      DocumentIndexMetaStore.remove(getApplication(), missing)
      MediaIndexingWorker.forgetUnavailableIds(getApplication(), missing)
      refreshUnavailableIds()
      refreshIndexVersions()
      // A visible result list may still contain a hit for a file that was just removed.
      val current = _searchState.value
      if (current is SearchUiState.Results &&
        current.matches.any { it.id in missing || recordBaseAssetId(it.id) in missing }
      ) {
        updateSearchResults(lastTextQueryResults)
      }
    }
  }

  private var lastIndexSyncAt = 0L

  /**
   * Throttled [syncIndex]. The main screen calls this on every WorkInfo emission, which happens
   * once per indexed item; full re-reads are limited to [INDEX_SYNC_MIN_INTERVAL_MS] and callers
   * force one when the worker finishes.
   */
  fun syncIndexThrottled(force: Boolean) {
    val now = SystemClock.elapsedRealtime()
    if (!force && now - lastIndexSyncAt < INDEX_SYNC_MIN_INTERVAL_MS) return
    lastIndexSyncAt = now
    syncIndex()
    refreshUnavailableIds()
    if (force) refreshDocumentLibrary()
  }

  private val seenWorkerRecentIds = ConcurrentHashMap.newKeySet<String>()

  /**
   * Called once when the unique work transitions from running to finished.
   *
   * The worker snapshots the library when it starts, so anything added while it ran (a document
   * folder, for example) was not seen. Re-read the index and library, then start another run if
   * items are still waiting and the latest run succeeded.
   */
  fun onIndexingRunFinished(succeeded: Boolean = true) {
    seenWorkerRecentIds.clear()
    viewModelScope.launch {
      reloadAssets()
      MediaIndexingCoordinator.withDatabaseIfIdle { retrievalService?.loadFromDatabase() }
      // The union above re-adds rows this process deleted earlier, so reconcile before anything
      // asks for counts or search results.
      pruneMissingRecordsIfPossible()
      refreshUnavailableIds()
      refreshIndexVersions()
      reloadDocumentLibrary()
      if (succeeded) {
        startIndexingIfNeeded()
      }
    }
  }

  /** Folds IDs reported in the worker's progress into the index set without a full scan. */
  fun addRecentlyIndexedIds(ids: Collection<String>) {
    if (ids.isEmpty()) return
    val service = retrievalService ?: return
    // WorkManager re-reports the whole recent-ID list on every progress update. Without this
    // filter each emission would copy the entire indexed-ID set (O(N) per item).
    val freshIds = ids.filter { seenWorkerRecentIds.add(it) }
    if (freshIds.isEmpty()) return
    service.addIndexedIds(freshIds)
  }

  private val _indexStoreFallback = MutableStateFlow(false)

  /** True when the vector store failed to open and search runs on a process-local fallback. */
  val indexStoreFallback: StateFlow<Boolean> = _indexStoreFallback.asStateFlow()

  // ---------------------------------------------------------------------------------------------
  // Indexing
  // ---------------------------------------------------------------------------------------------

  private val _indexingPaused = MutableStateFlow(AppPreferences.indexingPaused(getApplication()))

  /** Whether the user paused indexing. Survives process death, so opening the app won't resume it. */
  val indexingPaused: StateFlow<Boolean> = _indexingPaused.asStateFlow()

  private fun setIndexingPaused(paused: Boolean) {
    if (_indexingPaused.value == paused) return
    _indexingPaused.value = paused
    AppPreferences.setIndexingPaused(getApplication(), paused)
  }

  fun startIndexing(
    forceRestart: Boolean = false,
    trigger: String = MediaIndexingWorker.TRIGGER_AUTO,
    resumePaused: Boolean = false,
  ) {
    // Only an explicit Resume/Retry/Rebuild clears a user pause. Other callers (import, index
    // switch, folder changes, auto-start) must not quietly undo it.
    if (_indexingPaused.value) {
      if (!resumePaused) return
      setIndexingPaused(false)
    }
    val modelPath = ModelStore.modelPathOrNull() ?: return
    MediaIndexingWorker.enqueue(
      context = getApplication<Application>(),
      modelPath = modelPath,
      accelerator = defaultAccelerator,
      forceRestart = forceRestart,
      trigger = trigger,
    )
  }

  fun pauseIndexing() {
    setIndexingPaused(true)
    MediaIndexingWorker.cancel(getApplication<Application>())
  }

  /**
   * Stops the run because the "index in background" toggle is off. Unlike [pauseIndexing] this is
   * not a user pause: coming back to the app resumes the run.
   */
  fun pauseIndexingForBackground() {
    MediaIndexingWorker.cancel(getApplication<Application>())
  }

  fun resumeIndexing() {
    setIndexingPaused(false)
    // REPLACE, not KEEP: the background-pause cancel is asynchronous, and KEEP would drop this
    // resume if the old run had not settled yet.
    startIndexing(forceRestart = true, trigger = MediaIndexingWorker.TRIGGER_RESUME)
  }

  /**
   * Whether indexing should keep running while the app is not in the foreground. On by default;
   * when off, the main screen pauses the run on ON_PAUSE and resumes it on ON_RESUME.
   */
  private val _backgroundIndexingEnabled =
    MutableStateFlow(AppPreferences.backgroundIndexingEnabled(getApplication()))

  val backgroundIndexingEnabled: StateFlow<Boolean> = _backgroundIndexingEnabled.asStateFlow()

  fun setBackgroundIndexingEnabled(enabled: Boolean) {
    if (_backgroundIndexingEnabled.value == enabled) return
    _backgroundIndexingEnabled.value = enabled
    AppPreferences.setBackgroundIndexingEnabled(getApplication(), enabled)
  }

  /**
   * Selected file-type filters for the grids, persisted so the library opens on the same view it
   * was left on. An empty set means "All".
   */
  private val _mediaTypeFilters =
    MutableStateFlow(
      MediaTypeFilter.entries
        .filter { it != MediaTypeFilter.All }
        .filter { it.name in AppPreferences.mediaTypeFilters(getApplication()) }
        .toSet()
    )

  val mediaTypeFilters: StateFlow<Set<MediaTypeFilter>> = _mediaTypeFilters.asStateFlow()

  /**
   * Tap on a filter: that type becomes the only active filter, like a radio button. "All" clears
   * the selection.
   */
  fun selectMediaTypeFilter(filter: MediaTypeFilter) {
    applyMediaTypeFilters(
      when (filter) {
        MediaTypeFilter.All -> emptySet()
        else -> setOf(filter)
      }
    )
  }

  /**
   * Long-press on a filter: add that type to the current selection. "All" is a reset rather than
   * a type, so it has no combine behaviour.
   */
  fun addMediaTypeFilter(filter: MediaTypeFilter) {
    if (filter == MediaTypeFilter.All) return
    val current = _mediaTypeFilters.value
    if (filter in current) return
    val combined = current + filter
    // Every concrete type is the same as "All"; collapse it so All stays the single source of
    // truth instead of leaving four chips lit at once.
    applyMediaTypeFilters(
      if (combined.size == MediaTypeFilter.entries.count { it != MediaTypeFilter.All }) {
        emptySet()
      } else {
        combined
      }
    )
  }

  private fun applyMediaTypeFilters(filters: Set<MediaTypeFilter>) {
    if (filters == _mediaTypeFilters.value) return
    _mediaTypeFilters.value = filters
    AppPreferences.setMediaTypeFilters(getApplication(), filters.map { it.name }.toSet())
    // Filters are applied during scoring, so an active query must run again to reach matches that
    // were previously below the unfiltered top-1000 cut.
    if (_searchText.value.isNotBlank() || _searchAttachments.value.isNotEmpty()) {
      launchSearch(immediate = true)
    }
  }

  /** Record kinds for the current chips; null means "All". */
  private fun activeRetrievalKinds(): Set<RetrievalKind>? {
    val filters = _mediaTypeFilters.value
    if (filters.isEmpty()) return null
    return filters.mapNotNull {
        when (it) {
          MediaTypeFilter.All -> null
          MediaTypeFilter.Photos -> RetrievalKind.PHOTO
          MediaTypeFilter.Videos -> RetrievalKind.VIDEO
          MediaTypeFilter.Audio -> RetrievalKind.AUDIO
          MediaTypeFilter.Documents -> RetrievalKind.DOCUMENT
        }
      }
      .toSet()
  }

  /**
   * Starts indexing only when something readable is actually waiting. Unreadable files are skipped
   * here, so a handful of broken files can no longer start a full worker run (and a model load) on
   * every launch; [retryUnavailableAssets] retries those on demand. Also waits for the index's own
   * record IDs, so "still loading" is never mistaken for "nothing indexed".
   */
  fun startIndexingIfNeeded() {
    if (_indexingPaused.value || !_isIndexReady.value || !_isDocumentLibraryLoaded.value) return
    if (!_backgroundIndexingEnabled.value && !MediaIndexingCoordinator.isScreenVisible) return
    val assets = _allAssets.value
    val documents = _allDocuments.value
    if (assets.isEmpty() && documents.isEmpty()) return
    val indexed = _indexedIds.value
    val unavailable = _unavailableIds.value
    val pending =
      assets.count { it.id !in indexed && it.id !in unavailable } +
        documents.count { it.id !in indexed && it.id !in unavailable }
    if (pending == 0) return
    startIndexing()
  }

  /** Deletes every vector record and restarts indexing from scratch. */
  fun clearAndRestartIndexing() {
    viewModelScope.launch {
      exitSelectionMode()
      val app = getApplication<Application>()
      MediaIndexingWorker.bumpRunToken(app)
      MediaIndexingWorker.cancel(app)
      MediaIndexingCoordinator.withExclusiveDatabase {
        searchJob?.cancelAndJoin()
        // Create the shared service if it was not open yet: deleting through a null service would
        // leave the old vectors in the database while the UI claimed a rebuild.
        awaitRetrievalService()?.deleteAllRecords()
        // A rebuild must not resurrect parked rows from before it.
        ParkedRecordStore.clear(app)
      }
      _indexedIds.value = emptySet()
      _hasParkedRecords.value = false
      MediaIndexingWorker.clearUnavailableIds(app)
      _unavailableIds.value = emptySet()
      _unavailableReasons.value = emptyMap()
      clearSearch()
      startIndexing(
        forceRestart = true,
        trigger = MediaIndexingWorker.TRIGGER_REBUILD,
        resumePaused = true,
      )
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Hidden media and documents
  // ---------------------------------------------------------------------------------------------

  private val _hiddenIds = MutableStateFlow<Set<String>>(emptySet())

  /**
   * Media and document IDs the user hid from the app. The drawer's restore action is only offered
   * while this is non-empty, so a library that never hid anything stays free of it.
   */
  val hiddenIds: StateFlow<Set<String>> = _hiddenIds.asStateFlow()

  /** Re-reads the persisted hidden IDs for media and documents. */
  fun refreshHiddenIds() {
    viewModelScope.launch {
      val media = photoLibraryService.getRemovedAssetIdentifiers()
      val documents = documentLibraryService.excludedDocumentIds()
      _hiddenIds.value = media + documents
    }
  }

  /** Restores removed media and documents to the app, then re-indexes them. */
  fun indexRemovedMediaAgain() {
    viewModelScope.launch {
      photoLibraryService.clearRemovedAssets()
      documentLibraryService.clearExcludedDocuments()
      _hiddenIds.value = emptySet()
      refreshAssets()
      reloadDocumentLibrary()
      startIndexing()
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Unavailable media
  // ---------------------------------------------------------------------------------------------

  private val _unavailableIds = MutableStateFlow<Set<String>>(emptySet())

  /**
   * Asset IDs the indexer tried but could not read (missing files, decode failures). They stay out
   * of the "still to index" count and are skipped by automatic runs, so a few bad files cannot
   * start a worker (and load the embedding model) on every launch. They are retried only when the
   * user asks via [retryUnavailableAssets].
   */
  val unavailableIds: StateFlow<Set<String>> = _unavailableIds.asStateFlow()

  private val _unavailableReasons = MutableStateFlow<Map<String, String>>(emptyMap())

  /** Why each ID in [unavailableIds] failed during the latest run, for display on demand. */
  val unavailableReasons: StateFlow<Map<String, String>> = _unavailableReasons.asStateFlow()

  /** Re-reads the "could not index" list written by the background worker. */
  fun refreshUnavailableIds() {
    val app = getApplication<Application>()
    _unavailableIds.value = MediaIndexingWorker.unavailableAssetIds(app)
    _unavailableReasons.value = MediaIndexingWorker.unavailableAssetReasons(app)
  }

  /**
   * Forgets the remembered failures and starts one run that tries those files again. Replacing the
   * queued work makes sure the worker reads the cleared failure list even if a run is in flight.
   */
  fun retryUnavailableAssets() {
    val app = getApplication<Application>()
    MediaIndexingWorker.clearUnavailableIds(app)
    _unavailableIds.value = emptySet()
    _unavailableReasons.value = emptyMap()
    startIndexing(
      forceRestart = true,
      trigger = MediaIndexingWorker.TRIGGER_RETRY,
      resumePaused = true,
    )
  }

  // ---------------------------------------------------------------------------------------------
  // Indexes & maintenance
  // ---------------------------------------------------------------------------------------------

  private val _indexVersions = MutableStateFlow<List<IndexVersion>>(emptyList())
  val indexVersions: StateFlow<List<IndexVersion>> = _indexVersions.asStateFlow()

  private val _activeIndexVersionId = MutableStateFlow<String?>(null)
  val activeIndexVersionId: StateFlow<String?> = _activeIndexVersionId.asStateFlow()

  /** True while a maintenance action (import / rebuild / delete data / switching) is running. */
  private val _isIndexMaintenanceRunning = MutableStateFlow(false)
  val isIndexMaintenanceRunning: StateFlow<Boolean> = _isIndexMaintenanceRunning.asStateFlow()

  /** Re-reads the index catalog (the active index plus the parked ones) with live stats. */
  fun refreshIndexVersions() {
    viewModelScope.launch {
      val activeItemCount = if (_isIndexReady.value) _indexedIds.value.size else null
      val snapshot = IndexCatalog.read(getApplication<Application>(), activeItemCount)
      _indexVersions.value = snapshot.versions
      _activeIndexVersionId.value = snapshot.activeId
    }
  }

  private val _indexImportStatus = MutableStateFlow<IndexImportStatus?>(null)

  /** Result of the most recent index import, for the UI to report; `null` when there is none. */
  val indexImportStatus: StateFlow<IndexImportStatus?> = _indexImportStatus.asStateFlow()

  /** Dismisses the import result report. */
  fun clearIndexImportStatus() {
    _indexImportStatus.value = null
  }

  private val _indexExportStatus = MutableStateFlow<IndexExportStatus?>(null)

  /** Result of the most recent index export, for the UI to report; `null` when there is none. */
  val indexExportStatus: StateFlow<IndexExportStatus?> = _indexExportStatus.asStateFlow()

  /** Dismisses the export result report. */
  fun clearIndexExportStatus() {
    _indexExportStatus.value = null
  }

  /**
   * Writes a consistent snapshot of the active index to [uri] and reports the result.
   *
   * The exporter snapshots the live database into a self-contained temp file first, so search and
   * indexing can keep using the open database while the export is written.
   */
  fun exportIndexToUri(uri: Uri) {
    if (_isIndexMaintenanceRunning.value) return
    viewModelScope.launch {
      _isIndexMaintenanceRunning.value = true
      _indexExportStatus.value = null
      val app = getApplication<Application>()
      try {
        // Close all native SqliteVectorStore handles before Android's SQLiteDatabase opens the
        // live file for VACUUM INTO, so two different SQLite instances never share the WAL -shm
        // file in the same process. The exclusive lock also holds off a worker that was enqueued
        // just before the cancellation landed.
        MediaIndexingWorker.cancel(app)
        MediaIndexingCoordinator.withExclusiveDatabase {
          searchJob?.cancelAndJoin()
          shutdownRetrievalService()
          val result = IndexExporter.exportToUri(app, uri)
          val (_, identifiers) = openServiceAndReadIdentifiers()
          _indexedIds.value = identifiers
          _indexExportStatus.value =
            when (result) {
              is IndexExporter.ExportResult.Success -> IndexExportStatus.Success(result.sizeBytes)
              is IndexExporter.ExportResult.Failure -> IndexExportStatus.Failure(result.message)
            }
        }
        startIndexingIfNeeded()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not export index", e)
        MediaIndexingCoordinator.withExclusiveDatabase {
          val (_, identifiers) = openServiceAndReadIdentifiers()
          _indexedIds.value = identifiers
        }
        _indexExportStatus.value =
          IndexExportStatus.Failure("Export failed: ${e.message ?: "unknown error"}")
      } finally {
        _isIndexMaintenanceRunning.value = false
      }
    }
  }

  /** Media IDs used to validate an imported index against the files on this device. */
  private data class DeviceLibrary(
    val mediaIds: Set<String>,
    val mediaReadable: Boolean,
  )

  /**
   * Re-reads media and documents and updates the screen state, so an imported index can be checked
   * against what is actually on the device right now. Media is checked against every ID MediaStore
   * knows, not the enabled folders: an imported index covers folders the user has not switched on
   * yet, and those records must survive.
   */
  private suspend fun readDeviceLibrary(): DeviceLibrary {
    val assets =
      try {
        photoLibraryService.fetchAllAssets()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not read the media library while checking an imported index", e)
        null
      }
    if (assets != null) {
      _allAssets.value = assets
      lastAssetRefreshAtMillis = SystemClock.elapsedRealtime()
    }
    val everyMediaId =
      try {
        photoLibraryService.fetchEveryMediaId()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not read MediaStore while checking an imported index", e)
        null
      }
    val documentLoad =
      try {
        documentLibraryService.fetchDocuments()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not read document folders while checking an imported index", e)
        null
      }
    if (documentLoad != null) {
      _allDocuments.value = documentLoad.documents
      if (documentLoad.errors.isNotEmpty()) {
        Log.w(TAG, "Document folders could not be read: ${documentLoad.errors.joinToString("; ")}")
      }
      _isDocumentLibraryLoaded.value = true
    }
    return DeviceLibrary(
      mediaIds = everyMediaId?.toHashSet() ?: emptySet(),
      // An empty read is far more likely to be a failed query than a device with no media, and a
      // revoked All files grant hides rows without an error. Both must look unreadable, not like
      // "every file was deleted"; the same guard protects the worker.
      mediaReadable = !everyMediaId.isNullOrEmpty() && isAllFilesGranted(),
    )
  }

  /**
   * Installs the file the user picked as a new index and makes it active.
   *
   * The index in use is snapshotted to the versions folder first, so it stays available on the
   * Index screen. Every database handle is closed before the files are touched, so no stale
   * SQLite sidecar state can leak from the old index into the new one; the retrieval service is
   * reopened afterwards and its own view of the imported records is what the user is told about.
   * Anything the imported index does not cover is indexed in the background.
   */
  fun importIndexFromUri(uri: Uri) {
    if (_isIndexMaintenanceRunning.value) return
    viewModelScope.launch {
      _isIndexMaintenanceRunning.value = true
      // A result dialog from an earlier attempt must not read as this one's outcome.
      _indexImportStatus.value = null
      try {
        val app = getApplication<Application>()
        exitSelectionMode()
        MediaIndexingWorker.bumpRunToken(app)
        MediaIndexingWorker.cancel(app)

        val importResult =
          MediaIndexingCoordinator.withExclusiveDatabase {
            // Close every open database handle before the files are touched.
            searchJob?.cancelAndJoin()
            shutdownRetrievalService()
            // Preserve the index currently in use before the import replaces it. If that copy
            // cannot be written, installing the new index would silently destroy the old one.
            val preserved = IndexCatalog.snapshotActive(app)
            val result =
              if (preserved) {
                IndexImporter.importFromUri(app, uri)
              } else {
                IndexImporter.ImportResult.Failure(
                  "Couldn't back up the current index, so the import was cancelled. Try again."
                )
              }

            var removedMissingCount = 0
            if (result is IndexImporter.ImportResult.Success) {
              // An imported index may have been built on another device (or before files here were
              // deleted). Read the live library first and drop every record whose file is absent,
              // before the catalog and the UI count it.
              val library = readDeviceLibrary()
              val pruned =
                IndexImporter.pruneRecordsNotInLibrary(
                  context = app,
                  mediaIds = library.mediaIds,
                  pruneMedia = library.mediaReadable,
                )
              removedMissingCount = pruned.removedAssetIds.size
              if (removedMissingCount > 0) {
                DocumentIndexMetaStore.remove(app, pruned.removedAssetIds)
                MediaIndexingWorker.forgetUnavailableIds(app, pruned.removedAssetIds)
              }
              IndexCatalog.registerImported(
                app,
                itemCount = pruned.itemCount ?: result.itemCount,
                sizeBytes = pruned.sizeBytes,
              )
            }

            // Reopen the retrieval service either way: on success it must read the imported
            // database, on failure the previous one must stay usable.
            val (service, identifiers) = openServiceAndReadIdentifiers()
            _indexedIds.value = identifiers

            when (result) {
              is IndexImporter.ImportResult.Success -> {
                clearSearch()
                refreshAssets()
                refreshIndexVersions()
                refreshUnavailableIds()
                if (service == null) {
                  _indexImportStatus.value =
                    IndexImportStatus.Failure(
                      buildString {
                        append("The index file was installed, but the embedding model isn't ")
                        append("downloaded yet. Download the model, then import again if search ")
                        append("stays empty.")
                        if (removedMissingCount > 0) {
                          append(
                            " $removedMissingCount items whose files aren't on this device were " +
                              "removed."
                          )
                        }
                      }
                    )
                } else {
                  if (identifiers.isNotEmpty()) {
                    _indexImportStatus.value =
                      IndexImportStatus.Success(identifiers.size, removedMissingCount)
                  } else if (removedMissingCount > 0) {
                    _indexImportStatus.value = IndexImportStatus.Success(0, removedMissingCount)
                  } else {
                    _indexImportStatus.value =
                      IndexImportStatus.Failure(
                        "The index file was installed, but the app could not read any records " +
                          "from it. It may have been copied incompletely - send the file again " +
                          "and import it once more."
                      )
                  }
                }
              }
              is IndexImporter.ImportResult.Failure -> {
                _indexImportStatus.value = IndexImportStatus.Failure(result.message)
              }
            }
            result
          }
        if (importResult is IndexImporter.ImportResult.Success) {
          startIndexing()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not import the index", e)
        _indexImportStatus.value =
          IndexImportStatus.Failure("Import failed: ${e.message ?: "unknown error"}")
      } finally {
        _isIndexMaintenanceRunning.value = false
      }
    }
  }

  /**
   * Switches to a parked index and continues indexing from wherever that index left off. The index
   * in use right now is snapshotted first, so nothing is lost by switching.
   */
  fun activateIndexVersion(id: String) {
    if (_isIndexMaintenanceRunning.value) return
    viewModelScope.launch {
      _isIndexMaintenanceRunning.value = true
      _indexImportStatus.value = null
      try {
        val app = getApplication<Application>()
        exitSelectionMode()
        MediaIndexingWorker.bumpRunToken(app)
        MediaIndexingWorker.cancel(app)

        val switched =
          MediaIndexingCoordinator.withExclusiveDatabase {
            searchJob?.cancelAndJoin()
            shutdownRetrievalService()
            val didSwitch = IndexCatalog.activate(app, id)
            val (_, identifiers) = openServiceAndReadIdentifiers()
            _indexedIds.value = identifiers
            didSwitch
          }

        if (switched) {
          clearSearch()
          refreshAssets()
          refreshIndexVersions()
          refreshUnavailableIds()
          startIndexing(trigger = MediaIndexingWorker.TRIGGER_RESUME)
        } else {
          _indexImportStatus.value =
            IndexImportStatus.Failure("Couldn't switch to that index. It may have been deleted.")
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not switch index", e)
        _indexImportStatus.value =
          IndexImportStatus.Failure("Could not switch index: ${e.message ?: "unknown error"}")
      } finally {
        _isIndexMaintenanceRunning.value = false
      }
    }
  }

  /** Deletes a parked index. The active index keeps its data. */
  fun deleteIndexVersion(id: String) {
    viewModelScope.launch {
      IndexCatalog.delete(getApplication<Application>(), id)
      refreshIndexVersions()
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Folder sources
  // ---------------------------------------------------------------------------------------------

  /** All files access is the single gate for the folder browser. */
  private val _allFilesGranted = MutableStateFlow(isAllFilesGranted())
  val allFilesGranted: StateFlow<Boolean> = _allFilesGranted.asStateFlow()

  private val folderSources = FolderSourceService(application)

  private val _folderTiles = MutableStateFlow<List<FolderTile>>(emptyList())
  val folderTiles: StateFlow<List<FolderTile>> = _folderTiles.asStateFlow()

  /** Staged On set. Tiles toggle it; Apply persists it. */
  private val _enabledFolderKeys = MutableStateFlow<Set<String>>(emptySet())
  val enabledFolderKeys: StateFlow<Set<String>> = _enabledFolderKeys.asStateFlow()

  /** Persisted On set, the baseline the Apply bar compares against. */
  private val _persistedFolderKeys = MutableStateFlow<Set<String>>(emptySet())
  val persistedFolderKeys: StateFlow<Set<String>> = _persistedFolderKeys.asStateFlow()

  private val _isLoadingFolders = MutableStateFlow(false)
  val isLoadingFolders: StateFlow<Boolean> = _isLoadingFolders.asStateFlow()

  private val _isRefreshingFolders = MutableStateFlow(false)
  val isRefreshingFolders: StateFlow<Boolean> = _isRefreshingFolders.asStateFlow()

  private val _isApplyingFolderChanges = MutableStateFlow(false)
  val isApplyingFolderChanges: StateFlow<Boolean> = _isApplyingFolderChanges.asStateFlow()

  /** Explains why the last folder Apply failed; null when there is no error. */
  private val _folderApplyError = MutableStateFlow<String?>(null)
  val folderApplyError: StateFlow<String?> = _folderApplyError.asStateFlow()

  /** True while embeddings of switched-off folders are parked and can be pruned from the menu. */
  private val _hasParkedRecords = MutableStateFlow(false)
  val hasParkedRecords: StateFlow<Boolean> = _hasParkedRecords.asStateFlow()

  /** Re-reads the All files grant so the home gate and this screen follow Settings. */
  fun refreshAllFilesAccess() {
    _allFilesGranted.value = isAllFilesGranted()
  }

  /** Loads every folder tile. The first visit to the sources screen calls this. */
  fun loadFolders() {
    if (_isLoadingFolders.value || _isRefreshingFolders.value) return
    viewModelScope.launch {
      _isLoadingFolders.value = true
      try {
        reloadFolderSources(resetStaged = true)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not load folders", e)
      } finally {
        _isLoadingFolders.value = false
      }
    }
  }

  /**
   * Re-walks the device for the Refresh action and on resume, keeping staged toggles.
   *
   * A tile is a real directory, so a folder that appeared while the app was away only shows up
   * after a walk.
   */
  fun refreshFolderSources() {
    if (!_allFilesGranted.value) return
    if (_isLoadingFolders.value || _isRefreshingFolders.value) return
    viewModelScope.launch {
      _isRefreshingFolders.value = true
      try {
        reloadFolderSources(resetStaged = false)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not refresh folders", e)
      } finally {
        _isRefreshingFolders.value = false
      }
    }
  }

  private suspend fun reloadFolderSources(resetStaged: Boolean) {
    val persistedBefore = _persistedFolderKeys.value
    val result = folderSources.loadTiles()
    val persisted = folderSources.enabledKeys()
    _folderTiles.value = result.tiles
    _persistedFolderKeys.value = persisted
    _allFilesGranted.value = folderSources.hasStorageAccess()
    _enabledFolderKeys.update { staged ->
      when {
        resetStaged -> persisted
        // Staging untouched since the last snapshot follows the disk; a dirty set is kept.
        staged == persistedBefore -> persisted
        else -> staged
      }
    }
    if (result.unreadableKeys.isNotEmpty()) {
      Log.w(TAG, "Folder walk could not read: ${result.unreadableKeys.joinToString("; ")}")
    }
  }

  /** Stages a tile toggle; call [applyFolderChanges] to persist it. */
  fun toggleFolderEnabled(folderKey: String) {
    _enabledFolderKeys.update { if (folderKey in it) it - folderKey else it + folderKey }
  }

  /** Stages [enabled] for several tiles in one update; call [applyFolderChanges] to persist. */
  fun setFoldersEnabled(folderKeys: Collection<String>, enabled: Boolean) {
    if (folderKeys.isEmpty()) return
    val keys = folderKeys.toSet()
    _enabledFolderKeys.update { current -> if (enabled) current + keys else current - keys }
  }

  /**
   * Applies staged folder changes: rows of folders turned off are parked, rows of folders turned
   * on are restored, and folders turned on get a media scan and a queued indexing run.
   *
   * @param onApplied invoked on the main thread once the changes are persisted.
   */
  fun applyFolderChanges(onApplied: () -> Unit = {}) {
    if (_isApplyingFolderChanges.value) return
    viewModelScope.launch {
      _isApplyingFolderChanges.value = true
      _folderApplyError.value = null
      try {
        val previous = _persistedFolderKeys.value
        val current = _enabledFolderKeys.value
        val newlyEnabled = current - previous
        val newlyDisabled = previous - current

        folderSources.setEnabledKeys(current)
        _persistedFolderKeys.value = current

        val wasWorkerActive = MediaIndexingCoordinator.isWorkerActive
        // Park/restore before the scanner and the indexing run, so a folder turned back on is
        // already searchable when Apply completes.
        val restoredParkedRows = syncFolderRecords(newlyDisabled, newlyEnabled)
        // The scanner inserts rows for media the walk saw but MediaStore does not know yet (fresh
        // files in a `.nomedia` folder). It stays asynchronous, so Apply never waits on it.
        if (newlyEnabled.isNotEmpty()) {
          folderSources.scanForMedia(newlyEnabled)
        }

        clearSearch()
        refreshAssets()
        reloadDocumentLibrary()
        refreshUnavailableIds()
        if (restoredParkedRows) {
          MediaIndexingCoordinator.withExclusiveDatabase {
            val (_, identifiers) = openServiceAndReadIdentifiers()
            _indexedIds.value = identifiers
          }
        }
        if (newlyEnabled.isNotEmpty() || (wasWorkerActive && newlyDisabled.isNotEmpty())) {
          startIndexing(trigger = MediaIndexingWorker.TRIGGER_FOLDERS)
        }
        refreshParkedStateNow()
        // Only acknowledge after everything above succeeded; doing this in `finally` hid failures.
        onApplied()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not apply folder changes", e)
        _folderApplyError.value = e.message ?: "Could not apply folder changes"
      } finally {
        _isApplyingFolderChanges.value = false
      }
    }
  }

  /**
   * Parks the rows of folders being switched off and restores the rows of folders being switched
   * on, in one exclusive pass.
   *
   * Both directions go through the native store, so the worker is stopped first; otherwise the
   * exclusive database lock would queue behind a whole indexing run.
   */
  private suspend fun syncFolderRecords(
    disabledKeys: Set<String>,
    enabledKeys: Set<String>,
  ): Boolean {
    if (disabledKeys.isEmpty() && enabledKeys.isEmpty()) return false
    var restoredAny = false
    val app = getApplication<Application>()
    MediaIndexingWorker.cancel(app)
    // A cancelled run may still be winding down; its bookkeeping must not overwrite this change.
    MediaIndexingWorker.bumpRunToken(app)
    MediaIndexingCoordinator.withExclusiveDatabase {
      searchJob?.cancelAndJoin()
      // Both reads see a folder that is already switched off, which normal enumeration skips.
      val disabledAssetIds = assetIdsInFolders(disabledKeys)
      val enabledAssetIds = assetIdsInFolders(enabledKeys)
      if (disabledAssetIds.isEmpty() && enabledAssetIds.isEmpty()) return@withExclusiveDatabase
      // awaitRetrievalService() opens the store on demand. Using the nullable field would skip the
      // change when the service had not been created yet, leaving the folder's rows searchable.
      val service = awaitRetrievalService()
      if (service == null && ModelStore.modelPathOrNull() != null) {
        throw IllegalStateException(
          "The search index could not be opened; the folder embeddings were left in place"
        )
      }
      if (service != null) service.loadFromDatabase()
      if (disabledAssetIds.isNotEmpty()) {
        if (service != null) {
          val parked = service.parkRecordsForAssets(disabledAssetIds)
          Log.d(TAG, "Parked $parked record(s) for ${disabledKeys.size} folder(s)")
        } else {
          // Without the model the native store cannot open, so nothing can be parked: delete the
          // rows directly, exactly like the old folder-removal path.
          val removed = IndexCatalog.deleteRecordsForAssets(app, disabledAssetIds)
          DocumentIndexMetaStore.remove(app, disabledAssetIds)
          MediaIndexingWorker.forgetUnavailableIds(app, disabledAssetIds)
          if (removed > 0) _indexedIds.update { it - disabledAssetIds }
          Log.d(TAG, "Removed $removed record(s) for ${disabledKeys.size} folder(s)")
        }
      }
      if (service != null && enabledAssetIds.isNotEmpty()) {
        val restored = service.restoreParkedRecords(enabledAssetIds)
        restoredAny = restored > 0
        Log.d(TAG, "Restored $restored parked record(s) for ${enabledKeys.size} folder(s)")
      }
    }
    return restoredAny
  }

  /** Media plus document IDs that live directly in [folderKeys]. */
  private suspend fun assetIdsInFolders(folderKeys: Set<String>): Set<String> {
    if (folderKeys.isEmpty()) return emptySet()
    return photoLibraryService.fetchAssetIdsInFolders(folderKeys).toSet() +
      documentLibraryService.documentIdsInFolders(folderKeys)
  }

  /** Re-reads whether any parked embeddings exist, for the sources menu. */
  fun refreshParkedState() {
    viewModelScope.launch { refreshParkedStateNow() }
  }

  private suspend fun refreshParkedStateNow() {
    _hasParkedRecords.value = ParkedRecordStore.hasRecords(getApplication<Application>())
  }

  /**
   * Deletes every parked embedding, so folders turned back on are indexed from scratch.
   *
   * @param onPruned invoked on the main thread once the parked store is empty.
   */
  fun pruneParkedEmbeddings(onPruned: () -> Unit = {}) {
    viewModelScope.launch {
      try {
        ParkedRecordStore.clear(getApplication<Application>())
        _hasParkedRecords.value = false
        onPruned()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not delete saved embeddings", e)
        _folderApplyError.value = e.message ?: "Could not delete saved embeddings"
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Search (text / similar image)
  // ---------------------------------------------------------------------------------------------

  private val _searchText = MutableStateFlow("")
  val searchText: StateFlow<String> = _searchText.asStateFlow()

  /**
   * Bumped whenever the grid's contents change (new results or a cleared search) so the screen can
   * scroll back to the top for the new result set.
   */
  private val _searchRevision = MutableStateFlow(0)
  val searchRevision: StateFlow<Int> = _searchRevision.asStateFlow()

  private val _searchState = MutableStateFlow<SearchUiState>(SearchUiState.Empty)
  val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

  private val _isSearching = MutableStateFlow(false)
  val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

  /** Files attached to the current search, shown as chips above the input. */
  private val _searchAttachments = MutableStateFlow<List<SearchAttachment>>(emptyList())
  val searchAttachments: StateFlow<List<SearchAttachment>> = _searchAttachments.asStateFlow()

  private val attachmentLoader = SearchAttachmentLoader(application)

  /**
   * Encoded parts for each attachment. Built on first use and reused while the attachment stays
   * attached, so typing never re-encodes a photo, re-decodes audio, or re-parses a document.
   */
  private val attachmentParts = ConcurrentHashMap<Long, List<EmbedPart>>()

  private val nextAttachmentId = AtomicLong(1L)

  // ---------------------------------------------------------------------------------------------
  // Hold-to-record audio search
  // ---------------------------------------------------------------------------------------------

  private val audioClipRecorder = AudioClipRecorder(application)

  private val _isRecording = MutableStateFlow(false)
  val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

  private val _recordingElapsedMs = MutableStateFlow(0L)
  val recordingElapsedMs: StateFlow<Long> = _recordingElapsedMs.asStateFlow()

  private var recordingTicker: Job? = null
  private var recordingCompletionJob: Job? = null
  private var voiceSearchGeneration = 0

  private var searchJob: Job? = null
  private val searchMutex = Mutex()
  private var searchGeneration = 0

  /** Raw hits of the last text query, kept so they can be re-mapped when documents finish loading. */
  private var lastTextQuery: String = ""
  private var lastTextQueryResults: List<SemanticRetrievalResult> = emptyList()

  /**
   * The embedder's input window is 256 tokens. A pasted paragraph used to exceed it, fail, and
   * trip the accelerator fallback; cap the embedded text at a length that is safe even for CJK.
   */
  private fun cappedQuery(query: String): String =
    if (query.length <= MAX_QUERY_CHARS) query
    else query.take(MAX_QUERY_CHARS).also { Log.d(TAG, "Query truncated to $MAX_QUERY_CHARS characters") }

  fun onSearchTextChanged(newText: String, immediate: Boolean = false) {
    exitSelectionMode()
    val normalizedQuery = newText.trim()
    val previousQuery = _searchText.value.trim()
    // Keep trailing spaces while typing so the next word still gets its separator, but never keep
    // leading ones. A submitted (immediate) query always lands in the field trimmed.
    _searchText.value = if (immediate) normalizedQuery else newText.trimStart()

    val hasAttachments = _searchAttachments.value.isNotEmpty()
    if (normalizedQuery.isEmpty() && !hasAttachments) {
      searchJob?.cancel()
      searchJob = null
      ++searchGeneration
      _isSearching.value = false
      _searchState.value = SearchUiState.Empty
      return
    }

    // Adding or removing surrounding whitespace does not change the query. Leave the running or
    // completed search alone instead of cancelling it and embedding the same text again.
    if (!immediate &&
      normalizedQuery == previousQuery &&
      (_isSearching.value || _searchState.value is SearchUiState.Results)
    ) {
      return
    }

    // Clearing the text while files are attached is a discrete change (back to the attachments
    // alone), so it skips the typing debounce.
    launchSearch(immediate = immediate || normalizedQuery.isEmpty())
  }

  /** Removes one attached file and re-runs the query with whatever is left. */
  fun removeSearchAttachment(id: Long) {
    val current = _searchAttachments.value
    val removed = current.firstOrNull { it.id == id } ?: return
    _searchAttachments.value = current.filterNot { it.id == id }
    attachmentParts.remove(id)
    deleteCachedCameraCapture(removed)
    if (_searchAttachments.value.isEmpty() && _searchText.value.isBlank()) {
      searchJob?.cancel()
      searchJob = null
      ++searchGeneration
      _isSearching.value = false
      _searchState.value = SearchUiState.Empty
    } else {
      launchSearch(immediate = true)
    }
  }

  /**
   * Starts a search from one library item ("find similar").
   *
   * This replaces any files attached earlier: it is a fresh query from the item, and keeping a
   * previous attachment would silently change what the user asked for.
   */
  fun searchSimilarImages(asset: PhotoAsset) {
    startSeedSearch(listOf(seedAttachmentFor(asset)))
  }

  /**
   * Starts "find similar" from one indexed document.
   *
   * Documents are stored as `<docId>_part_<n>` rows, while the library tracks their base ID. The
   * base ID gates the action and the first passage seeds it, so the shared search flow reads that
   * stored embedding instead of re-extracting the file. The rest of the flow — attachment chip,
   * result mapping, and the caller closing the preview — matches a photo query exactly.
   *
   * Returns false when the document has no vectors yet; a short message explains why.
   */
  fun searchSimilarDocument(document: DocumentAsset): Boolean {
    if (document.id !in _indexedIds.value) {
      Toast.makeText(getApplication(), "Not indexed yet", Toast.LENGTH_SHORT).show()
      return false
    }
    startSeedSearch(listOf(seedAttachmentFor(document)))
    return true
  }

  /**
   * Starts "find similar" from the current selection.
   *
   * Seeds are built in selection order, so truncation is predictable: the first
   * [MAX_SEARCH_ATTACHMENTS] usable items are attached. Media contributes one attachment each,
   * exactly like [searchSimilarImages]. Documents must already be indexed; an unindexed document
   * is skipped without consuming a slot so a mixed query still runs. When nothing usable remains,
   * the same "Not indexed yet" message as the single-document action is shown.
   *
   * Returns whether a search was started.
   */
  fun searchSimilarSelection(ids: Collection<String>): Boolean {
    if (ids.isEmpty()) return false
    val assets = currentAssetMap()
    val documents = currentDocumentMap()
    // Selected search hits can outlive the library list they were mapped from; keep resolving
    // them from the current results so a valid seed is never dropped.
    val results = (_searchState.value as? SearchUiState.Results)?.matches.orEmpty()
    val resultAssets = results.filterIsInstance<MediaGridItem>().associateBy { it.id }
    val resultDocuments = results.filterIsInstance<DocumentGridItem>().associateBy { it.id }

    val seeds = mutableListOf<SearchAttachment>()
    var skippedDocuments = 0
    for (id in ids) {
      val asset = assets[id] ?: resultAssets[id]?.asset
      if (asset != null) {
        seeds += seedAttachmentFor(asset)
        continue
      }
      val document = documents[id] ?: resultDocuments[id]?.document ?: continue
      if (document.id !in _indexedIds.value) {
        skippedDocuments++
        continue
      }
      seeds += seedAttachmentFor(document)
    }
    if (seeds.size > MAX_SEARCH_ATTACHMENTS) {
      seeds.subList(MAX_SEARCH_ATTACHMENTS, seeds.size).clear()
      Toast.makeText(
          getApplication(),
          "Searches use the first $MAX_SEARCH_ATTACHMENTS selected items",
          Toast.LENGTH_SHORT,
        )
        .show()
    }
    if (seeds.isEmpty()) {
      if (skippedDocuments > 0) {
        Toast.makeText(getApplication(), "Not indexed yet", Toast.LENGTH_SHORT).show()
      }
      return false
    }
    startSeedSearch(seeds)
    return true
  }

  private fun seedAttachmentFor(asset: PhotoAsset): SearchAttachment {
    val kind =
      when {
        asset.isAudio -> SearchAttachmentKind.Audio
        asset.isVideo -> SearchAttachmentKind.Video
        else -> SearchAttachmentKind.Image
      }
    return SearchAttachment(
      id = nextAttachmentId.getAndIncrement(),
      displayName =
        asset.displayName.ifBlank {
          when (kind) {
            SearchAttachmentKind.Audio -> "Audio"
            SearchAttachmentKind.Video -> "Video"
            else -> "Photo"
          }
        },
      mimeType =
        when (kind) {
          SearchAttachmentKind.Audio -> "audio/*"
          SearchAttachmentKind.Video -> "video/*"
          else -> "image/*"
        },
      kind = kind,
      sourceUri = asset.contentUri,
      seedAssetId = asset.id,
    )
  }

  private fun seedAttachmentFor(document: DocumentAsset): SearchAttachment =
    SearchAttachment(
      id = nextAttachmentId.getAndIncrement(),
      displayName = document.displayName.ifBlank { document.kind.label },
      mimeType =
        document.mimeType.takeUnless { it.isBlank() || it == "application/octet-stream" }
          ?: DocumentFormats.mimeTypeFor(document.kind),
      kind = SearchAttachmentKind.Text,
      sourceUri = document.uri,
      seedAssetId = "${document.id}_part_0",
    )

  /** Replaces the current attachments with [attachments] seeds and runs the search. */
  private fun startSeedSearch(attachments: List<SearchAttachment>) {
    if (attachments.isEmpty()) return
    exitSelectionMode()
    // A fresh item query: old text would silently change what the user selected.
    _searchText.value = ""
    _searchAttachments.value.toList().forEach {
      attachmentParts.remove(it.id)
      deleteCachedCameraCapture(it)
    }
    _searchAttachments.value = attachments
    launchSearch(immediate = true)
  }

  /**
   * Searches with a still captured from the live camera.
   *
   * The capture is bounded to the same 1024 px the attachment loader would decode and written to
   * the cache, so it previews and embeds exactly like a picked photo. The live camera closes and
   * the new query runs on the main screen.
   */
  fun searchWithCapturedPhoto(bitmap: Bitmap) {
    exitSelectionMode()
    viewModelScope.launch {
      if (_searchAttachments.value.size >= MAX_SEARCH_ATTACHMENTS) {
        bitmap.recycle()
        Toast.makeText(
            getApplication(),
            "Up to $MAX_SEARCH_ATTACHMENTS files can be attached",
            Toast.LENGTH_SHORT,
          )
          .show()
        return@launch
      }
      val attachment =
        try {
          withContext(Dispatchers.IO) {
            try {
              saveCameraCapture(bitmap)
            } finally {
              bitmap.recycle()
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.w(TAG, "Could not save the camera capture", e)
          Toast.makeText(getApplication(), "Could not capture a photo", Toast.LENGTH_SHORT).show()
          return@launch
        }
      _searchAttachments.value = _searchAttachments.value + attachment
      closeLiveCameraSearch()
      launchSearch(immediate = true)
    }
  }

  /**
   * Writes [bitmap] to the camera capture cache at [CAMERA_CAPTURE_MAX_DIMENSION] and returns the
   * attachment that points at it. The caller owns and recycles [bitmap].
   */
  private fun saveCameraCapture(bitmap: Bitmap): SearchAttachment {
    if (!cameraCaptureDir.exists() && !cameraCaptureDir.mkdirs()) {
      throw IOException("Could not create ${cameraCaptureDir.absolutePath}")
    }
    val file = File.createTempFile("camera-capture-", ".jpg", cameraCaptureDir)
    try {
      val longestSide = maxOf(bitmap.width, bitmap.height)
      val scaled =
        if (longestSide > CAMERA_CAPTURE_MAX_DIMENSION) {
          val scale = CAMERA_CAPTURE_MAX_DIMENSION.toFloat() / longestSide
          Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).roundToInt().coerceAtLeast(1),
            (bitmap.height * scale).roundToInt().coerceAtLeast(1),
            true,
          )
        } else {
          bitmap
        }
      try {
        FileOutputStream(file).use { output ->
          if (!scaled.compress(Bitmap.CompressFormat.JPEG, 92, output)) {
            throw IOException("Could not encode the camera capture")
          }
        }
      } finally {
        if (scaled !== bitmap) scaled.recycle()
      }
    } catch (e: Exception) {
      file.delete()
      throw e
    }
    return SearchAttachment(
      id = nextAttachmentId.getAndIncrement(),
      displayName = "Camera photo",
      mimeType = "image/jpeg",
      kind = SearchAttachmentKind.Image,
      sourceUri = Uri.fromFile(file),
    )
  }

  /** Camera captures live in the cache; a user-picked file must never be deleted with a chip. */
  private val cameraCaptureDir: File by lazy {
    File(getApplication<Application>().cacheDir, "camera-captures")
  }

  private fun deleteCachedCameraCapture(attachment: SearchAttachment) {
    val uri = attachment.sourceUri ?: return
    if (uri.scheme != "file") return
    val path = uri.path ?: return
    if (path.startsWith(cameraCaptureDir.absolutePath + File.separator)) {
      runCatching { File(path).delete() }
    }
  }

  /**
   * Attaches files picked through the system picker.
   *
   * Each supported file gets a chip; media files are embedded as image/audio parts and document
   * text is folded into the text query. Unsupported files are reported instead of being attached.
   */
  fun addSearchAttachments(uris: List<Uri>) {
    if (uris.isEmpty()) return
    exitSelectionMode()
    viewModelScope.launch {
      try {
        val knownUris = _searchAttachments.value.mapNotNull { it.sourceUri?.toString() }.toSet()
        val candidates = uris.distinctBy { it.toString() }.filterNot { it.toString() in knownUris }
        if (candidates.isEmpty()) {
          Toast.makeText(getApplication(), "Those files are already attached", Toast.LENGTH_SHORT)
            .show()
          return@launch
        }
        val resolved =
          withContext(Dispatchers.IO) {
            candidates.mapNotNull { uri ->
              try {
                describeAttachment(uri)
              } catch (e: Exception) {
                Log.w(TAG, "Could not inspect selected file $uri", e)
                null
              }
            }
          }
        val current = _searchAttachments.value
        val currentUris = current.mapNotNull { it.sourceUri?.toString() }.toSet()
        val notAlreadyAttached =
          resolved.filterNot { it.sourceUri?.toString()?.let(currentUris::contains) == true }
        val room = (MAX_SEARCH_ATTACHMENTS - current.size).coerceAtLeast(0)
        val accepted = notAlreadyAttached.take(room)
        val skipped = candidates.size - accepted.size
        if (resolved.isEmpty()) {
          Toast.makeText(
              getApplication(),
              "Can't search with those files. Attach a photo, video, audio, or supported document.",
              Toast.LENGTH_SHORT,
            )
            .show()
          return@launch
        }
        if (accepted.isEmpty()) {
          val message =
            if (room == 0) "Up to $MAX_SEARCH_ATTACHMENTS files can be attached"
            else "Those files are already attached"
          Toast.makeText(getApplication(), message, Toast.LENGTH_SHORT).show()
          return@launch
        }
        if (skipped > 0) {
          Toast.makeText(
              getApplication(),
              "Attached ${accepted.size}; skipped $skipped unsupported, duplicate, or excess file(s)",
              Toast.LENGTH_SHORT,
            )
            .show()
        }
        _searchAttachments.value = current + accepted
        launchSearch(immediate = true)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not attach files", e)
        Toast.makeText(getApplication(), "Could not read the selected files", Toast.LENGTH_SHORT)
          .show()
      }
    }
  }

  /** Reads the provider metadata of one picked file and classifies what it can contribute. */
  private fun describeAttachment(uri: Uri): SearchAttachment? {
    val resolver = getApplication<Application>().contentResolver
    var displayName = ""
    try {
      resolver
        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { cursor ->
          if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) displayName = cursor.getString(index).orEmpty()
          }
        }
    } catch (e: Exception) {
      Log.w(TAG, "Could not read the name of $uri", e)
    }
    if (displayName.isBlank()) {
      displayName = uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "File" }
    }
    val mimeType =
      try {
        resolver.getType(uri).orEmpty().substringBefore(';').trim().lowercase()
      } catch (e: Exception) {
        Log.w(TAG, "Could not read the MIME type of $uri", e)
        ""
      }
    val extension = displayName.substringAfterLast('.', "").lowercase()
    val kind =
      when {
        mimeType.startsWith("image/") || extension in IMAGE_EXTENSIONS ->
          SearchAttachmentKind.Image
        mimeType.startsWith("video/") || extension in VIDEO_EXTENSIONS ->
          SearchAttachmentKind.Video
        mimeType.startsWith("audio/") || extension in AUDIO_EXTENSIONS ->
          SearchAttachmentKind.Audio
        DocumentFormats.kindOf(displayName, mimeType) != null -> SearchAttachmentKind.Text
        else -> return null
      }
    return SearchAttachment(
      id = nextAttachmentId.getAndIncrement(),
      displayName = displayName,
      mimeType = mimeType,
      kind = kind,
      sourceUri = uri,
    )
  }

  /** Drops the current recording without searching. */
  fun cancelVoiceSearch() {
    finishVoiceSearch(completed = false)
  }

  /**
   * Runs the one search that matches the current field state: text only, attachments only, or the
   * two combined into one multimodal embedding.
   *
   * Attachment payloads are encoded once and cached, so typing only rebuilds the request.
   */
  private fun launchSearch(immediate: Boolean) {
    searchJob?.cancel()
    val generation = ++searchGeneration
    val query = _searchText.value.trim()
    val attachments = _searchAttachments.value
    if (_searchState.value !is SearchUiState.Results) {
      _searchState.value = SearchUiState.Loading
    }
    _isSearching.value = true

    searchJob =
      viewModelScope.launch {
        try {
          if (!immediate) {
            delay(SEARCH_DEBOUNCE_MS)
          }
          if (!isActive) return@launch
          val service = awaitRetrievalService()
          if (service == null) {
            Log.w(TAG, "Search model is unavailable")
            if (generation == searchGeneration) {
              _searchState.value =
                SearchUiState.Error("Search isn't available right now. Try again.")
            }
            return@launch
          }
          val input = buildQueryInput(query, attachments, service)
          if (generation != searchGeneration) return@launch
          // The embed + store scan is blocking, so a cancelled search can't be interrupted.
          // Serialize queries and re-check the generation inside the lock: stale queries queued
          // behind a running one bail out instead of running one after another.
          searchMutex.withLock {
            if (generation != searchGeneration) return@launch
            val textParts =
              buildList {
                if (input.typedText.isNotEmpty()) add(EmbedPart.Text(input.typedText))
                if (input.attachedText.isNotEmpty()) add(EmbedPart.Text(input.attachedText))
              }
            val kinds = activeRetrievalKinds()
            val results =
              try {
                // Tell background embedding to yield while this query needs the shared engine.
                MediaIndexingCoordinator.isForegroundQueryActive = true
                when {
                  input.storedEmbedding != null ->
                    service.retrieveByEmbedding(input.storedEmbedding, limit = 1000, kinds = kinds)
                  textParts.isEmpty() && input.mediaParts.isEmpty() -> emptyList()
                  input.mediaParts.isEmpty() && input.attachedText.isEmpty() ->
                    service.retrieveEntities(input.typedText, limit = 1000, kinds = kinds)
                  else ->
                    service.retrieveEntities(
                      parts = textParts + input.mediaParts,
                      excludeIds = emptySet(),
                      limit = 1000,
                      kinds = kinds,
                    )
                }
              } finally {
                MediaIndexingCoordinator.isForegroundQueryActive = false
              }
            if (generation != searchGeneration) return@launch
            updateSearchResults(results)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Search failed", e)
          // Never leave the previous query's matches on screen: they would look like hits for the
          // query that just failed.
          if (generation == searchGeneration) {
            _searchState.value = SearchUiState.Error("Search failed. Try again.")
          }
        } finally {
          if (generation == searchGeneration) _isSearching.value = false
        }
      }
  }

  /** One search request: text, attached media parts, or an embedding already in the index. */
  private data class QueryInput(
    val typedText: String,
    val attachedText: String,
    val mediaParts: List<EmbedPart>,
    val storedEmbedding: FloatArray? = null,
  )

  /** Uses the library's cached keyframe for photo/video; other modalities use the attachment loader. */
  private suspend fun partsForAttachment(attachment: SearchAttachment): List<EmbedPart> {
    val seedId = attachment.seedAssetId ?: return attachmentLoader.partsFor(attachment)
    // A document seed has no media asset: a typed follow-up (or a missing stored vector) re-reads
    // its text, just as a picked document does. The stored first-passage vector is still the fast
    // path for an unchanged "find similar" query.
    if (seedId.startsWith(DOCUMENT_ID_PREFIX)) return attachmentLoader.partsFor(attachment)
    val asset = currentAssetMap()[seedId] ?: photoLibraryService.fetchAsset(seedId) ?: return emptyList()
    return when (attachment.kind) {
      SearchAttachmentKind.Image,
      SearchAttachmentKind.Video,
      -> {
        val bitmap = photoLibraryService.loadBitmap(asset, targetDimension = 1024) ?: return emptyList()
        // PhotoLibraryService owns and caches this bitmap; do not recycle it after encoding.
        listOf(EmbedPart.Image(ImageUtils.encodeTga(bitmap)))
      }
      else -> attachmentLoader.partsFor(attachment)
    }
  }

  /**
   * Builds the request for [attachments], reusing each attachment's cached parts.
   *
   * Document attachments contribute text (bounded so one large PDF cannot turn a search into
   * dozens of embedding calls); image, video, and audio attachments contribute model parts.
   */
  private suspend fun buildQueryInput(
    typedQuery: String,
    attachments: List<SearchAttachment>,
    service: SemanticRetrievalService,
  ): QueryInput {
    // A single "find similar" from a library item already has a vector. Score with it directly
    // instead of decoding the file and running another inference.
    if (typedQuery.isBlank() && attachments.size == 1) {
      val seedId = attachments.first().seedAssetId
      if (seedId != null) {
        val stored = service.fetchRecord(seedId)?.embeddings
        if (stored != null && stored.isNotEmpty()) {
          return QueryInput("", "", emptyList(), storedEmbedding = stored)
        }
      }
    }

    val attachedText = StringBuilder()
    var attachedTextChars = 0
    val mediaParts = mutableListOf<EmbedPart>()
    for (attachment in attachments) {
      val parts =
        attachmentParts[attachment.id]
          ?: partsForAttachment(attachment).also { attachmentParts[attachment.id] = it }
      for (part in parts) {
        if (part !is EmbedPart.Text) {
          mediaParts += part
          continue
        }
        val remaining = MAX_ATTACHMENT_TEXT_CHARS - attachedTextChars
        if (remaining <= 0) continue
        val piece = part.text.take(remaining)
        if (piece.isBlank()) continue
        if (attachedText.isNotEmpty()) attachedText.append('\n')
        attachedText.append(piece)
        attachedTextChars += piece.length
      }
    }
    return QueryInput(
      typedText = cappedQuery(typedQuery),
      attachedText = attachedText.toString().trim(),
      mediaParts = mediaParts,
    )
  }

  /** Starts a hold-to-record audio query. Returns false when the microphone cannot be used. */
  fun startVoiceSearch(): Boolean {
    exitSelectionMode()
    if (_isRecording.value) return true
    if (recordingCompletionJob?.isActive == true) {
      Toast.makeText(getApplication(), "Finishing the previous recording", Toast.LENGTH_SHORT)
        .show()
      return false
    }
    if (_searchAttachments.value.size >= MAX_SEARCH_ATTACHMENTS) {
      Toast.makeText(
          getApplication(),
          "Remove a file before recording; up to $MAX_SEARCH_ATTACHMENTS files can be attached",
          Toast.LENGTH_SHORT,
        )
        .show()
      return false
    }
    if (!audioClipRecorder.hasPermission()) return false
    if (!audioClipRecorder.start()) {
      Toast.makeText(getApplication(), "Could not open the microphone", Toast.LENGTH_SHORT).show()
      return false
    }
    _isRecording.value = true
    _recordingElapsedMs.value = 0L
    recordingTicker?.cancel()
    recordingTicker =
      viewModelScope.launch {
        while (isActive && _isRecording.value) {
          delay(100L)
          val elapsed = audioClipRecorder.elapsedMs()
          _recordingElapsedMs.value = elapsed
          if (elapsed >= MAX_RECORDING_MS) {
            stopVoiceSearchAndSearch()
            break
          }
        }
      }
    return true
  }

  /** Ends the hold and searches with the recorded clip. */
  fun stopVoiceSearchAndSearch() {
    finishVoiceSearch(completed = true)
  }

  private fun finishVoiceSearch(completed: Boolean) {
    if (!_isRecording.value) return
    _isRecording.value = false
    recordingTicker?.cancel()
    recordingTicker = null
    _recordingElapsedMs.value = 0L
    if (!completed) {
      ++voiceSearchGeneration
      audioClipRecorder.cancel()
      return
    }
    val generation = ++voiceSearchGeneration
    recordingCompletionJob =
      viewModelScope.launch {
        try {
          val pcm = withContext(Dispatchers.IO) { audioClipRecorder.stop() }
          if (generation != voiceSearchGeneration) return@launch
          if (pcm == null) {
            Toast.makeText(getApplication(), "Hold the mic a little longer", Toast.LENGTH_SHORT)
              .show()
            return@launch
          }
          if (_searchAttachments.value.size >= MAX_SEARCH_ATTACHMENTS) {
            Toast.makeText(
                getApplication(),
                "Recording discarded; up to $MAX_SEARCH_ATTACHMENTS files can be attached",
                Toast.LENGTH_SHORT,
              )
              .show()
            return@launch
          }
          val seconds = pcm.size / AUDIO_SAMPLE_RATE_HZ
          val label = String.format(Locale.US, "Recording %d:%02d", seconds / 60, seconds % 60)
          val attachment =
            SearchAttachment(
              id = nextAttachmentId.getAndIncrement(),
              displayName = label,
              mimeType = "audio/x-wav",
              kind = SearchAttachmentKind.Audio,
              durationMs = pcm.size * 1000L / AUDIO_SAMPLE_RATE_HZ,
            )
          attachmentParts[attachment.id] = listOf(EmbedPart.Audio(pcm, AUDIO_SAMPLE_RATE_HZ))
          _searchAttachments.update { it + attachment }
          launchSearch(immediate = true)
        } finally {
          recordingCompletionJob = null
        }
      }
  }

  private var cachedAssetMapSource: List<PhotoAsset>? = null
  private var cachedAssetMap: Map<String, PhotoAsset> = emptyMap()

  /** id→asset lookup that is rebuilt only when the library list itself is replaced. */
  private fun currentAssetMap(): Map<String, PhotoAsset> {
    val source = _allAssets.value
    if (source !== cachedAssetMapSource) {
      cachedAssetMap = source.associateBy { it.id }
      cachedAssetMapSource = source
    }
    return cachedAssetMap
  }

  private var cachedDocumentMapSource: List<DocumentAsset>? = null
  private var cachedDocumentMap: Map<String, DocumentAsset> = emptyMap()

  private fun currentDocumentMap(): Map<String, DocumentAsset> {
    val source = _allDocuments.value
    if (source !== cachedDocumentMapSource) {
      cachedDocumentMap = source.associateBy { it.id }
      cachedDocumentMapSource = source
    }
    return cachedDocumentMap
  }

  /**
   * Maps retrieval hits of every kind into grid items.
   *
   * Search runs over one shared multimodal index, so a text query, an image, a document, or an
   * audio clip is scored against every record the same way. Documents are never dropped here:
   * an image query can legitimately match the text embedded from a PDF, and a document query can
   * match photos and audio. Type filters are a browsing choice applied later by the UI, not a
   * retrieval restriction.
   */
  private suspend fun updateSearchResults(results: List<SemanticRetrievalResult>) {
    val generation = searchGeneration
    val assetMap = currentAssetMap()
    val documentMap = currentDocumentMap()
    // Mapping hundreds of hits and sorting them off the main thread keeps typing smooth while
    // results land.
    val matched =
      withContext(Dispatchers.Default) {
        results
          .mapNotNull { result ->
            documentMap[result.id]?.let { document ->
              return@mapNotNull DocumentGridItem(
                document = document,
                similarity = result.similarityScore ?: 0f,
              )
            }
            if (result.id.startsWith(DOCUMENT_ID_PREFIX)) return@mapNotNull null
            val asset = assetMap[result.id] ?: photoLibraryService.fetchAsset(result.id)
            asset?.let { MediaGridItem(asset = it, similarity = result.similarityScore ?: 0f) }
          }
          .distinctBy { it.id }
          .sortedByDescending { it.similarity ?: 0f }
      }
    // clearSearch() bumps the generation without taking the search mutex; without this check a
    // mapping that was already underway could publish results after the field was cleared.
    if (generation != searchGeneration) return
    if (_searchAttachments.value.isEmpty()) {
      lastTextQuery = _searchText.value.trim()
      lastTextQueryResults = results
    }
    _searchState.value = SearchUiState.Results(matched)
    _searchRevision.update { it + 1 }
  }

  /** Re-runs the current query after [SearchUiState.Error]. */
  fun retrySearch() {
    if (_searchText.value.isBlank() && _searchAttachments.value.isEmpty()) return
    launchSearch(immediate = true)
  }

  fun clearSearch() {
    searchJob?.cancel()
    ++searchGeneration
    ++voiceSearchGeneration
    audioClipRecorder.cancel()
    _isSearching.value = false
    _searchText.value = ""
    _searchAttachments.value.forEach(::deleteCachedCameraCapture)
    _searchAttachments.value = emptyList()
    attachmentParts.clear()
    _isRecording.value = false
    recordingTicker?.cancel()
    recordingTicker = null
    _recordingElapsedMs.value = 0L
    lastTextQuery = ""
    lastTextQueryResults = emptyList()
    _searchState.value = SearchUiState.Empty
    _searchRevision.update { it + 1 }
  }

  // ---------------------------------------------------------------------------------------------
  // Live camera search
  // ---------------------------------------------------------------------------------------------

  private val _isLiveCameraSearchActive = MutableStateFlow(false)
  val isLiveCameraSearchActive: StateFlow<Boolean> = _isLiveCameraSearchActive.asStateFlow()

  private val _isCameraSearchPaused = MutableStateFlow(false)
  val isCameraSearchPaused: StateFlow<Boolean> = _isCameraSearchPaused.asStateFlow()

  private val _cameraSearchResults = MutableStateFlow<List<MatchedAssetResult>>(emptyList())
  val cameraSearchResults: StateFlow<List<MatchedAssetResult>> = _cameraSearchResults.asStateFlow()

  private val _isCameraSearching = MutableStateFlow(false)
  val isCameraSearching: StateFlow<Boolean> = _isCameraSearching.asStateFlow()

  private var cameraSearchJob: Job? = null
  private var lastCameraFrameAtMs = 0L

  fun openLiveCameraSearch() {
    exitSelectionMode()
    _isLiveCameraSearchActive.value = true
    _isCameraSearchPaused.value = false
    _cameraSearchResults.value = emptyList()
    _isCameraSearching.value = false
  }

  fun closeLiveCameraSearch() {
    cameraSearchJob?.cancel()
    _isLiveCameraSearchActive.value = false
    _isCameraSearching.value = false
    // Results are left in place so the screen keeps its content while it animates out; the next
    // open clears them.
  }

  fun toggleCameraSearchPause() {
    _isCameraSearchPaused.value = !_isCameraSearchPaused.value
  }

  fun processCameraFrame(bitmap: Bitmap) {
    if (_isCameraSearchPaused.value || !_isLiveCameraSearchActive.value) {
      return
    }
    // A typed query owns the shared engine; never make it wait behind a camera frame.
    if (MediaIndexingCoordinator.isForegroundQueryActive) return
    // Backpressure: at most one inference per interval, with no queue of stale frames.
    val now = SystemClock.elapsedRealtime()
    if (now - lastCameraFrameAtMs < CAMERA_FRAME_MIN_INTERVAL_MS) return
    // Only one in-flight frame at a time; frames that arrive meanwhile are dropped.
    if (!_isCameraSearching.compareAndSet(expect = false, update = true)) {
      return
    }
    lastCameraFrameAtMs = now
    cameraSearchJob =
      viewModelScope.launch {
        try {
          val imageData = ImageUtils.encodeTga(bitmap)
          val service = awaitRetrievalService() ?: return@launch
          val results = service.retrieveEntities(imageData, limit = 100)
          val assetMap = currentAssetMap()
          val matched =
            withContext(Dispatchers.Default) {
              results
                .mapNotNull { result ->
                  val asset = assetMap[result.id] ?: photoLibraryService.fetchAsset(result.id)
                  asset?.let {
                    MatchedAssetResult(asset = it, similarity = result.similarityScore ?: 0f)
                  }
                }
                .distinctBy { it.asset.id }
                .sortedByDescending { it.similarity ?: 0f }
            }
          _cameraSearchResults.value = matched
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Camera search inference failed", e)
        } finally {
          _isCameraSearching.value = false
        }
      }
  }

  // ---------------------------------------------------------------------------------------------
  // Selection / removal
  // ---------------------------------------------------------------------------------------------

  private val _isSelectionModeActive = MutableStateFlow(false)
  val isSelectionModeActive: StateFlow<Boolean> = _isSelectionModeActive.asStateFlow()

  private val _selectedIds = MutableStateFlow<Set<String>>(emptySet())
  val selectedIds: StateFlow<Set<String>> = _selectedIds.asStateFlow()

  /**
   * Whether [id] may join a selection.
   *
   * Every item in the grids is selectable now, media and documents alike. Search hits that are
   * missing from `_allAssets` still resolve through [photoLibraryService.fetchAsset] when opened
   * or shared, so requiring library membership would leave them silently unselectable.
   */
  private fun isSelectableItem(id: String): Boolean = id.isNotBlank()

  fun enterSelectionMode(assetId: String? = null) {
    if (assetId != null && !isSelectableItem(assetId)) return
    val alreadyActive = _isSelectionModeActive.value
    _isSelectionModeActive.value = true
    if (assetId != null) {
      if (!alreadyActive || _selectedIds.value.isEmpty()) {
        _selectedIds.value = setOf(assetId)
      } else {
        // A long press inside selection mode must add the pressed item. Slide-select also does
        // this, but relying on it alone left a hold-without-drag after a filter change unselected.
        _selectedIds.update { it + assetId }
      }
    }
  }

  fun toggleItemSelection(assetId: String) {
    if (!isSelectableItem(assetId)) return
    _selectedIds.update { if (assetId in it) it - assetId else it + assetId }
    if (_selectedIds.value.isEmpty()) {
      _isSelectionModeActive.value = false
    }
  }

  /**
   * Sets the selected state of [assetIds] in one go. Used by drag-to-select, which recomputes its
   * whole run every frame, so these calls are idempotent by design (unlike
   * [toggleItemSelection]). Only honoured while selection mode is on, so a drag that is still
   * unwinding when the user backs out cannot resurrect a selection. Deselecting the last item
   * leaves selection mode, exactly like tapping the last selected tile does.
   */
  fun setItemsSelected(assetIds: Collection<String>, selected: Boolean) {
    if (assetIds.isEmpty() || !_isSelectionModeActive.value) return
    val filtered = assetIds.filter { isSelectableItem(it) }
    if (filtered.isEmpty()) return
    _selectedIds.update { current ->
      if (selected) current + filtered else current - filtered
    }
    if (_selectedIds.value.isEmpty()) {
      _isSelectionModeActive.value = false
    }
  }

  fun exitSelectionMode() {
    _isSelectionModeActive.value = false
    _selectedIds.value = emptySet()
  }

  /** Hides the current selection; see [hideIds]. */
  fun removeSelectedItems() {
    val ids = _selectedIds.value
    if (ids.isEmpty()) return
    exitSelectionMode()
    clearSearch()
    hideIds(ids)
  }

  /**
   * Hides [ids] from this app (like Edge Gallery's "remove from album") and deletes their vector
   * records so they no longer appear in search. The device files are untouched.
   *
   * The grid is updated in one step before anything else runs, so removing a multi-selection reads
   * as a single action; the bookkeeping - the removed-ids preference and the bulk index deletion -
   * happens behind it without re-reading the library or flashing the indexing card.
   */
  fun hideIds(ids: Set<String>) {
    if (ids.isEmpty()) return
    val documents = _allDocuments.value.filter { it.id in ids }
    // Derive document IDs from the IDs themselves, not from the current document list: a result
    // can outlive a library refresh, and its vector must still be deleted when the user hides it.
    val documentIds = ids.filterTo(HashSet()) { it.startsWith(DOCUMENT_ID_PREFIX) }
    val mediaIds = ids.filterNot { it.startsWith(DOCUMENT_ID_PREFIX) }.toSet()
    _allAssets.update { assets -> assets.filterNot { it.id in ids } }
    _allDocuments.update { assets -> assets.filterNot { it.id in ids } }
    _hiddenIds.update { it + ids }
    viewModelScope.launch {
      try {
        val app = getApplication<Application>()
        // Invalidate any active run before recording exclusions. The vector deletion below then
        // wins even if the worker was in the middle of inserting one of these documents.
        MediaIndexingWorker.cancel(app)
        MediaIndexingWorker.bumpRunToken(app)
        if (mediaIds.isNotEmpty()) photoLibraryService.removeAssets(mediaIds)
        val excludedDocuments =
          documents
            .filter { it.sourceUri.isNotBlank() }
            .associate { it.id to it.sourceUri }
        documentLibraryService.excludeDocuments(excludedDocuments)
        DocumentIndexMetaStore.remove(app, documentIds)
        // A library refresh that raced this removal could have put the items back in the grid;
        // drop them again, now that the removed-ids preference is on disk.
        _allAssets.update { assets -> assets.filterNot { it.id in mediaIds } }
        _allDocuments.update { assets -> assets.filterNot { it.id in documentIds } }
        val removedIds = mediaIds + documentIds
        if (removedIds.isNotEmpty()) {
          // Hold the same lock the worker uses so a cancelled run cannot insert a row after the
          // deletion pass has swept these items.
          val removed =
            MediaIndexingCoordinator.withExclusiveDatabase {
              val service = awaitRetrievalService()
              if (service != null) {
                // Re-read the store first so rows added since the last sync are removed too.
                service.loadFromDatabase()
                service.deleteRecordsForAssets(removedIds)
              } else if (ModelStore.modelPathOrNull() == null) {
                // Removing items must not depend on the embedding model being downloaded.
                IndexCatalog.deleteRecordsForAssets(app, removedIds)
              } else {
                0
              }
            }
          if (removed > 0) {
            _indexedIds.update { it - removedIds }
          }
          MediaIndexingWorker.forgetUnavailableIds(app, removedIds)
          refreshUnavailableIds()
        }
        reloadDocumentLibrary()
        startIndexing(forceRestart = true, trigger = MediaIndexingWorker.TRIGGER_DOCUMENTS)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Failed to remove selected items", e)
      }
    }
  }

  /** Loads the stored embedding for a record (for the vector details dialog). */
  suspend fun fetchRecordEmbedding(id: String): SemanticRetrievalResult? =
    awaitRetrievalService()?.fetchRecord(id)

  override fun onCleared() {
    ++voiceSearchGeneration
    recordingCompletionJob?.cancel()
    audioClipRecorder.cancel()
    _searchAttachments.value.forEach(::deleteCachedCameraCapture)
    // MakeService always creates a new instance, so finishing the activity used to leave one open
    // database handle (and eventually a full in-memory index) behind per recreation.
    retrievalService?.let { ModelProvider.releaseService(it) }
    retrievalService = null
    super.onCleared()
  }
}

/** Outcome of an index file import, surfaced to the UI. */
sealed interface IndexImportStatus {
  /**
   * The imported database replaced the current index; [itemCount] items are searchable and
   * [removedMissingCount] entries for files that are not on this device were dropped.
   */
  data class Success(val itemCount: Int, val removedMissingCount: Int = 0) : IndexImportStatus

  /** Nothing was changed; [message] explains why. */
  data class Failure(val message: String) : IndexImportStatus
}

/** Outcome of an index file export, surfaced to the UI. */
sealed interface IndexExportStatus {
  /** The snapshot was written; [sizeBytes] is the exported file's size. */
  data class Success(val sizeBytes: Long) : IndexExportStatus

  /** No file was written; [message] explains why. */
  data class Failure(val message: String) : IndexExportStatus
}
