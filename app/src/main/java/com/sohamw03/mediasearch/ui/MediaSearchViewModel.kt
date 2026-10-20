package com.sohamw03.mediasearch.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sohamw03.mediasearch.common.ImageUtils
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.IndexCatalog
import com.sohamw03.mediasearch.data.IndexExporter
import com.sohamw03.mediasearch.data.IndexImporter
import com.sohamw03.mediasearch.data.IndexVersion
import com.sohamw03.mediasearch.data.AppPreferences
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.indexing.MediaIndexingWorker
import com.sohamw03.mediasearch.photolibrary.DefaultPhotoLibraryService
import com.sohamw03.mediasearch.photolibrary.MediaBucket
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.retrieval.ModelProvider
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalResult
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "MediaSearchVM"
private const val SEARCH_DEBOUNCE_MS = 150L

/**
 * How often the main screen may re-read the whole index while the worker is running. Between full
 * syncs the screen folds in the worker's recently indexed IDs instead of scanning the store.
 */
private const val INDEX_SYNC_MIN_INTERVAL_MS = 5_000L

/** One search hit: the device asset plus its cosine similarity to the query. */
data class MatchedAssetResult(val asset: PhotoAsset, val similarity: Float? = null)

/** UI state of the search results area. */
sealed interface SearchUiState {
  /** Nothing searched yet; show the full library. */
  data object Empty : SearchUiState

  /** A search is running and no earlier results are available. */
  data object Loading : SearchUiState

  /** Search completed with [matches] (possibly empty). */
  data class Results(val matches: List<MatchedAssetResult>) : SearchUiState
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
    viewModelScope.launch { ModelStore.delete() }
  }

  // ---------------------------------------------------------------------------------------------
  // Photo library
  // ---------------------------------------------------------------------------------------------

  private val _allAssets = MutableStateFlow<List<PhotoAsset>>(emptyList())
  val allAssets: StateFlow<List<PhotoAsset>> = _allAssets.asStateFlow()

  private val _isLoadingAssets = MutableStateFlow(false)
  val isLoadingAssets: StateFlow<Boolean> = _isLoadingAssets.asStateFlow()

  fun refreshAssets() {
    viewModelScope.launch {
      _isLoadingAssets.value = true
      try {
        _allAssets.value = photoLibraryService.fetchAllAssets()
      } finally {
        _isLoadingAssets.value = false
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Retrieval service + index state
  // ---------------------------------------------------------------------------------------------

  private var retrievalService: SemanticRetrievalService? = null
  private var serviceCreationJob: Job? = null
  private var indexedIdsCollectJob: Job? = null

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
          viewModelScope.launch { service.indexedIds.collect { _indexedIds.value = it } }
        service.loadFromDatabase()
        _isIndexReady.value = true
        _indexStoreFallback.value = service.isUsingInMemoryStore
        // Warm the embedder off the main thread so the first text search doesn't pay the model
        // load. initializeEmbedder() is safe to call repeatedly and shared with the worker.
        withContext(Dispatchers.Default) { service.initializeEmbedder() }
        // Load the embeddings into memory too, so the first query is a Kotlin scan instead of a
        // multi-second native top-K search.
        service.preloadSearchIndex()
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
  }

  /**
   * Opens a brand-new retrieval service and reads the record IDs it can see. A service whose store
   * failed to open can quietly report nothing, so when the first read comes back empty the whole
   * service is rebuilt once and read again before the empty result is taken at face value.
   */
  private suspend fun openServiceAndReadIdentifiers():
    Pair<SemanticRetrievalService?, Set<String>> {
    shutdownRetrievalService()
    ensureRetrievalService()
    var service = awaitRetrievalService()
    var identifiers = service?.fetchRecordIdentifiers() ?: emptySet()
    if (service != null && identifiers.isEmpty()) {
      shutdownRetrievalService()
      ensureRetrievalService()
      service = awaitRetrievalService()
      identifiers = service?.fetchRecordIdentifiers() ?: emptySet()
    }
    return service to identifiers
  }

  /** Re-reads indexed record IDs from the database (used while the indexing worker runs). */
  fun syncIndex() {
    val service = retrievalService ?: return
    viewModelScope.launch { service.loadFromDatabase() }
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
  }

  /** Folds IDs reported in the worker's progress into the index set without a full scan. */
  fun addRecentlyIndexedIds(ids: Collection<String>) {
    if (ids.isEmpty()) return
    retrievalService?.addIndexedIds(ids)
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
    startIndexing(trigger = MediaIndexingWorker.TRIGGER_RESUME)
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

  fun toggleMediaTypeFilter(filter: MediaTypeFilter) {
    val current = _mediaTypeFilters.value
    val next =
      when (filter) {
        MediaTypeFilter.All -> emptySet()
        else -> {
          val toggled = if (filter in current) current - filter else current + filter
          // Selecting every concrete type is the same as "All"; collapse it so the All chip stays
          // the single source of truth instead of leaving four chips all lit.
          if (toggled.size == MediaTypeFilter.entries.count { it != MediaTypeFilter.All }) emptySet()
          else toggled
        }
      }
    if (next == current) return
    _mediaTypeFilters.value = next
    AppPreferences.setMediaTypeFilters(getApplication(), next.map { it.name }.toSet())
  }

  /**
   * Starts indexing only when something readable is actually waiting. Unreadable files are skipped
   * here, so a handful of broken files can no longer start a full worker run (and a model load) on
   * every launch; [retryUnavailableAssets] retries those on demand. Also waits for the index's own
   * record IDs, so "still loading" is never mistaken for "nothing indexed".
   */
  fun startIndexingIfNeeded() {
    if (_indexingPaused.value || !_isIndexReady.value) return
    val assets = _allAssets.value
    if (assets.isEmpty()) return
    val indexed = _indexedIds.value
    val unavailable = _unavailableIds.value
    val pending = assets.count { it.id !in indexed && it.id !in unavailable }
    if (pending == 0) return
    startIndexing()
  }

  /** Deletes every vector record and restarts indexing from scratch. */
  fun clearAndRestartIndexing() {
    viewModelScope.launch {
      exitSelectionMode()
      val app = getApplication<Application>()
      retrievalService?.deleteAllRecords()
      _indexedIds.value = emptySet()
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

  /** Brings back the media the user previously removed from the app, then re-indexes it. */
  fun indexRemovedMediaAgain() {
    viewModelScope.launch {
      photoLibraryService.clearRemovedAssets()
      refreshAssets()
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
      val snapshot = IndexCatalog.read(getApplication<Application>())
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
      try {
        val result = IndexExporter.exportToUri(getApplication(), uri)
        _indexExportStatus.value =
          when (result) {
            is IndexExporter.ExportResult.Success -> IndexExportStatus.Success(result.sizeBytes)
            is IndexExporter.ExportResult.Failure -> IndexExportStatus.Failure(result.message)
          }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not export index", e)
        _indexExportStatus.value =
          IndexExportStatus.Failure("Export failed: ${e.message ?: "unknown error"}")
      } finally {
        _isIndexMaintenanceRunning.value = false
      }
    }
  }

  /**
   * Installs the file the user picked as a new index and makes it active.
   *
   * The index in use is snapshotted to the versions folder first, so it stays available on the
   * Indexes screen. Every database handle is closed before the files are touched, so no stale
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
        MediaIndexingWorker.cancel(app)

        // Close every open database handle before the files are touched.
        shutdownRetrievalService()
        // Preserve the index currently in use before the import replaces it.
        IndexCatalog.snapshotActive(app)

        val result = IndexImporter.importFromUri(app, uri)

        if (result is IndexImporter.ImportResult.Success) {
          IndexCatalog.registerImported(app, result.recordCount, result.sizeBytes)
        }

        // Reopen the retrieval service either way: on success it must read the imported database,
        // on failure the previous one must stay usable.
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
                  "The index file was installed, but the embedding model isn't downloaded yet. " +
                    "Download the model, then import again if search stays empty."
                )
            } else if (identifiers.isNotEmpty()) {
              startIndexing()
              _indexImportStatus.value = IndexImportStatus.Success(identifiers.size)
            } else {
              _indexImportStatus.value =
                IndexImportStatus.Failure(
                  "The index file was installed, but the app could not read any records from " +
                    "it. It may have been copied incompletely - send the file again and import " +
                    "it once more."
                )
            }
          }
          is IndexImporter.ImportResult.Failure -> {
            _indexImportStatus.value = IndexImportStatus.Failure(result.message)
          }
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
        MediaIndexingWorker.cancel(app)
        shutdownRetrievalService()

        val switched = IndexCatalog.activate(app, id)
        val (_, identifiers) = openServiceAndReadIdentifiers()
        _indexedIds.value = identifiers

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

  /**
   * Deletes the active index entirely - data file included - and replaces it with a fresh empty
   * on-device index, so no stale label or record count survives the deletion.
   */
  fun deleteIndexData() {
    if (_isIndexMaintenanceRunning.value) return
    viewModelScope.launch {
      _isIndexMaintenanceRunning.value = true
      try {
        val app = getApplication<Application>()
        exitSelectionMode()
        MediaIndexingWorker.cancel(app)
        // Close every open database handle before the files are touched, then reset the catalog
        // entry alongside the files.
        shutdownRetrievalService()
        IndexCatalog.resetActive(app)
        val (_, identifiers) = openServiceAndReadIdentifiers()
        _indexedIds.value = identifiers
        clearSearch()
        refreshIndexVersions()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not delete index data", e)
      } finally {
        _isIndexMaintenanceRunning.value = false
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Folders (MediaStore buckets)
  // ---------------------------------------------------------------------------------------------

  private val _buckets = MutableStateFlow<List<MediaBucket>>(emptyList())
  val buckets: StateFlow<List<MediaBucket>> = _buckets.asStateFlow()

  private val _excludedBucketIds = MutableStateFlow<Set<String>>(emptySet())
  val excludedBucketIds: StateFlow<Set<String>> = _excludedBucketIds.asStateFlow()

  private val _isLoadingBuckets = MutableStateFlow(false)
  val isLoadingBuckets: StateFlow<Boolean> = _isLoadingBuckets.asStateFlow()

  private val _isApplyingFolderChanges = MutableStateFlow(false)
  val isApplyingFolderChanges: StateFlow<Boolean> = _isApplyingFolderChanges.asStateFlow()

  /** Loads the device's media folders and the current exclusion set. */
  fun loadFolders() {
    viewModelScope.launch {
      _isLoadingBuckets.value = true
      try {
        _buckets.value = photoLibraryService.fetchBuckets()
        _excludedBucketIds.value = photoLibraryService.getExcludedBucketIds()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not load media folders", e)
      } finally {
        _isLoadingBuckets.value = false
      }
    }
  }

  /** Stages a folder exclusion toggle; call [applyFolderChanges] to persist it. */
  fun toggleBucketExcluded(bucketId: String) {
    _excludedBucketIds.update { if (bucketId in it) it - bucketId else it + bucketId }
  }

  /** Stages an "all folders at once" toggle; call [applyFolderChanges] to persist it. */
  fun setAllBucketsExcluded(excluded: Boolean) {
    _excludedBucketIds.value = if (excluded) _buckets.value.map { it.id }.toSet() else emptySet()
  }

  /**
   * Applies staged folder changes: newly excluded folders have their vector records deleted (so
   * they disappear from search immediately), newly included folders are queued for indexing.
   *
   * @param onApplied invoked on the main thread once the changes are persisted.
   */
  fun applyFolderChanges(onApplied: () -> Unit = {}) {
    if (_isApplyingFolderChanges.value) return
    viewModelScope.launch {
      _isApplyingFolderChanges.value = true
      try {
        val previous = photoLibraryService.getExcludedBucketIds()
        val current = _excludedBucketIds.value
        val newlyExcluded = current - previous
        val newlyIncluded = previous - current

        photoLibraryService.setExcludedBucketIds(current)

        val service = retrievalService
        if (service != null && newlyExcluded.isNotEmpty()) {
          // Re-read the store first so records written by an indexing run that raced this change
          // are not missed, then drop everything the folders own in one bulk pass.
          service.loadFromDatabase()
          val assetIds = photoLibraryService.fetchAssetIdsInBuckets(newlyExcluded).toSet()
          val removed = service.deleteRecordsForAssets(assetIds)
          Log.d(TAG, "Removed $removed record(s) for ${newlyExcluded.size} excluded folder(s)")
        }

        if (newlyIncluded.isNotEmpty()) {
          startIndexing(trigger = MediaIndexingWorker.TRIGGER_FOLDERS)
        }

        clearSearch()
        refreshAssets()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not apply folder changes", e)
      } finally {
        _isApplyingFolderChanges.value = false
        onApplied()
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

  /** The asset the current results are "similar to", when searching by image. */
  private val _searchedAsset = MutableStateFlow<PhotoAsset?>(null)
  val searchedAsset: StateFlow<PhotoAsset?> = _searchedAsset.asStateFlow()

  private var searchJob: Job? = null
  private val searchMutex = Mutex()
  private var searchGeneration = 0

  fun onSearchTextChanged(newText: String, immediate: Boolean = false) {
    exitSelectionMode()
    _searchText.value = newText
    searchJob?.cancel()
    val generation = ++searchGeneration

    if (newText.isBlank()) {
      _isSearching.value = false
      _searchedAsset.value = null
      _searchState.value = SearchUiState.Empty
      return
    }

    _searchedAsset.value = null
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
          val service = awaitRetrievalService() ?: return@launch
          // The embed + store scan is blocking, so a cancelled search can't be interrupted.
          // Serialize queries and re-check the generation inside the lock: stale queries queued
          // behind a running one bail out instead of running one after another.
          searchMutex.withLock {
            if (generation != searchGeneration) return@launch
            val results = service.retrieveEntities(newText.trim(), limit = 1000)
            if (generation != searchGeneration) return@launch
            updateSearchResults(results)
          }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Text search failed", e)
          if (_searchState.value !is SearchUiState.Results) {
            _searchState.value = SearchUiState.Results(emptyList())
          }
        } finally {
          if (generation == searchGeneration) _isSearching.value = false
        }
      }
  }

  fun searchSimilarImages(asset: PhotoAsset) {
    exitSelectionMode()
    _searchText.value = ""
    _searchedAsset.value = asset
    searchJob?.cancel()
    val generation = ++searchGeneration
    if (_searchState.value !is SearchUiState.Results) {
      _searchState.value = SearchUiState.Loading
    }
    _isSearching.value = true

    searchJob =
      viewModelScope.launch {
        try {
          val bitmap = photoLibraryService.loadBitmap(asset, targetDimension = 1024)
          if (bitmap == null) {
            _searchState.value = SearchUiState.Results(emptyList())
            return@launch
          }
          val imageData = ImageUtils.encodeTga(bitmap)
          val service = awaitRetrievalService() ?: return@launch
          val results = service.retrieveEntities(imageData, seedId = asset.id, limit = 1000)
          if (generation != searchGeneration) return@launch
          updateSearchResults(results)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Similar-image search failed", e)
          if (_searchState.value !is SearchUiState.Results) {
            _searchState.value = SearchUiState.Results(emptyList())
          }
        } finally {
          if (generation == searchGeneration) _isSearching.value = false
        }
      }
  }

  /** Searches using an image picked from the system photo picker. */
  fun searchSimilarFromUri(uri: Uri) {
    viewModelScope.launch {
      try {
        val asset = photoLibraryService.createAssetFromUri(uri)
        searchSimilarImages(asset)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Could not load picked image", e)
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

  private suspend fun updateSearchResults(results: List<SemanticRetrievalResult>) {
    val assetMap = currentAssetMap()
    // Mapping hundreds of hits and sorting them off the main thread keeps typing smooth while
    // results land.
    val matched =
      withContext(Dispatchers.Default) {
        results
          .mapNotNull { result ->
            val asset = assetMap[result.id] ?: photoLibraryService.fetchAsset(result.id)
            asset?.let { MatchedAssetResult(asset = it, similarity = result.similarityScore ?: 0f) }
          }
          .distinctBy { it.asset.id }
          .sortedByDescending { it.similarity ?: 0f }
      }
    _searchState.value = SearchUiState.Results(matched)
    _searchRevision.update { it + 1 }
  }

  fun clearSearch() {
    searchJob?.cancel()
    _isSearching.value = false
    _searchText.value = ""
    _searchedAsset.value = null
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
    // Only one in-flight frame at a time; frames that arrive meanwhile are dropped.
    if (!_isCameraSearching.compareAndSet(expect = false, update = true)) {
      return
    }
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

  fun enterSelectionMode(assetId: String? = null) {
    val alreadyActive = _isSelectionModeActive.value
    _isSelectionModeActive.value = true
    // Only seed the selection on the first entry; long-pressing again inside selection mode must
    // not throw away what is already picked (it just starts a new drag anchored on that photo).
    if (assetId != null && (!alreadyActive || _selectedIds.value.isEmpty())) {
      _selectedIds.value = setOf(assetId)
    }
  }

  fun togglePhotoSelection(assetId: String) {
    _selectedIds.update { if (assetId in it) it - assetId else it + assetId }
    if (_selectedIds.value.isEmpty()) {
      _isSelectionModeActive.value = false
    }
  }

  /**
   * Sets the selected state of [assetIds] in one go. Used by drag-to-select, which recomputes its
   * whole run every frame, so these calls are idempotent by design (unlike
   * [togglePhotoSelection]). Only honoured while selection mode is on, so a drag that is still
   * unwinding when the user backs out cannot resurrect a selection. Deselecting the last photo
   * leaves selection mode, exactly like tapping the last selected tile does.
   */
  fun setPhotosSelected(assetIds: Collection<String>, selected: Boolean) {
    if (assetIds.isEmpty() || !_isSelectionModeActive.value) return
    _selectedIds.update { current ->
      if (selected) current + assetIds else current - assetIds
    }
    if (_selectedIds.value.isEmpty()) {
      _isSelectionModeActive.value = false
    }
  }

  fun exitSelectionMode() {
    _isSelectionModeActive.value = false
    _selectedIds.value = emptySet()
  }

  /**
   * Hides [ids] from this app (like Edge Gallery's "remove from album") and deletes their vector
   * records so they no longer appear in search. The device files are untouched.
   *
   * The grid is updated in one step before anything else runs, so removing a multi-selection reads
   * as a single action; the bookkeeping - the removed-ids preference and the bulk index deletion -
   * happens behind it without re-reading the library or flashing the indexing card.
   */
  fun removeSelectedPhotos() {
    val ids = _selectedIds.value
    if (ids.isEmpty()) return
    _allAssets.update { assets -> assets.filterNot { it.id in ids } }
    exitSelectionMode()
    clearSearch()
    viewModelScope.launch {
      try {
        photoLibraryService.removeAssets(ids)
        // A library refresh that raced this removal could have put the items back in the grid;
        // drop them again, now that the removed-ids preference is on disk.
        _allAssets.update { assets -> assets.filterNot { it.id in ids } }
        retrievalService?.let { service ->
          // Re-read the store first so rows added since the last sync are removed too.
          service.loadFromDatabase()
          service.deleteRecordsForAssets(ids)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Failed to remove photos", e)
      }
    }
  }

  /** Loads the stored embedding for a record (for the vector details dialog). */
  suspend fun fetchRecordEmbedding(id: String): SemanticRetrievalResult? =
    awaitRetrievalService()?.fetchRecord(id)
}

/** Outcome of an index file import, surfaced to the UI. */
sealed interface IndexImportStatus {
  /** The imported database replaced the current index; [recordCount] records are searchable. */
  data class Success(val recordCount: Int) : IndexImportStatus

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
