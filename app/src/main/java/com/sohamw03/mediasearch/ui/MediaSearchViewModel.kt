/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.sohamw03.mediasearch.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sohamw03.mediasearch.common.ImageUtils
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.IndexSeeder
import com.sohamw03.mediasearch.data.ModelStore
import com.sohamw03.mediasearch.indexing.MediaIndexingWorker
import com.sohamw03.mediasearch.photolibrary.DefaultPhotoLibraryService
import com.sohamw03.mediasearch.photolibrary.PhotoAsset
import com.sohamw03.mediasearch.retrieval.ModelProvider
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalResult
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private const val TAG = "MediaSearchVM"
private const val SEARCH_DEBOUNCE_MS = 300L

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

  private val _indexedIds = MutableStateFlow<Set<String>>(emptySet())
  val indexedIds: StateFlow<Set<String>> = _indexedIds.asStateFlow()

  /**
   * Starts (or joins) creation of the shared retrieval service.
   *
   * Creation is asynchronous because the first call also unpacks the pre-built index that ships in
   * the APK. Callers that need the service right away use [awaitRetrievalService], which suspends
   * until it is ready.
   */
  @Synchronized
  private fun launchServiceCreation(): Job {
    serviceCreationJob?.let { if (it.isActive) return it }
    val job =
      viewModelScope.launch {
        val app = getApplication<Application>()
        IndexSeeder.ensureSeeded(app)
        if (retrievalService != null) return@launch
        val modelPath = ModelStore.modelPathOrNull() ?: return@launch
        val service = ModelProvider.makeService(app, modelPath)
        retrievalService = service
        launch { service.indexedIds.collect { _indexedIds.value = it } }
        service.loadFromDatabase()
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

  /** Re-reads indexed record IDs from the database (used while the indexing worker runs). */
  fun syncIndex() {
    val service = retrievalService ?: return
    viewModelScope.launch { service.loadFromDatabase() }
  }

  // ---------------------------------------------------------------------------------------------
  // Indexing
  // ---------------------------------------------------------------------------------------------

  fun startIndexing(forceRestart: Boolean = false) {
    val modelPath = ModelStore.modelPathOrNull() ?: return
    MediaIndexingWorker.enqueue(
      context = getApplication<Application>(),
      modelPath = modelPath,
      accelerator = defaultAccelerator,
      forceRestart = forceRestart,
    )
  }

  fun pauseIndexing() {
    MediaIndexingWorker.cancel(getApplication<Application>())
  }

  fun resumeIndexing() {
    startIndexing()
  }

  /** Deletes every vector record and restarts indexing from scratch. */
  fun clearAndRestartIndexing() {
    viewModelScope.launch {
      exitSelectionMode()
      retrievalService?.deleteAllRecords()
      _indexedIds.value = emptySet()
      clearSearch()
      startIndexing(forceRestart = true)
    }
  }

  /** Brings back photos the user previously removed from the app, then re-indexes them. */
  fun showAllPhotosAgain() {
    viewModelScope.launch {
      photoLibraryService.clearRemovedAssets()
      refreshAssets()
      startIndexing()
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Search (text / similar image)
  // ---------------------------------------------------------------------------------------------

  private val _searchText = MutableStateFlow("")
  val searchText: StateFlow<String> = _searchText.asStateFlow()

  private val _searchState = MutableStateFlow<SearchUiState>(SearchUiState.Empty)
  val searchState: StateFlow<SearchUiState> = _searchState.asStateFlow()

  private val _isSearching = MutableStateFlow(false)
  val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

  /** The asset the current results are "similar to", when searching by image. */
  private val _searchedAsset = MutableStateFlow<PhotoAsset?>(null)
  val searchedAsset: StateFlow<PhotoAsset?> = _searchedAsset.asStateFlow()

  private var searchJob: Job? = null

  fun onSearchTextChanged(newText: String, immediate: Boolean = false) {
    exitSelectionMode()
    _searchText.value = newText
    searchJob?.cancel()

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
          val results = service.retrieveEntities(newText.trim(), limit = 1000)
          updateSearchResults(results)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Text search failed", e)
          if (_searchState.value !is SearchUiState.Results) {
            _searchState.value = SearchUiState.Results(emptyList())
          }
        } finally {
          _isSearching.value = false
        }
      }
  }

  fun searchSimilarImages(asset: PhotoAsset) {
    exitSelectionMode()
    _searchText.value = ""
    _searchedAsset.value = asset
    searchJob?.cancel()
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
          updateSearchResults(results)
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Similar-image search failed", e)
          if (_searchState.value !is SearchUiState.Results) {
            _searchState.value = SearchUiState.Results(emptyList())
          }
        } finally {
          _isSearching.value = false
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

  private suspend fun updateSearchResults(results: List<SemanticRetrievalResult>) {
    val assetMap = _allAssets.value.associateBy { it.id }
    val matched =
      results
        .mapNotNull { result ->
          val asset = assetMap[result.id] ?: photoLibraryService.fetchAsset(result.id)
          asset?.let { MatchedAssetResult(asset = it, similarity = result.similarityScore ?: 0f) }
        }
        .distinctBy { it.asset.id }
        .sortedByDescending { it.similarity ?: 0f }
    _searchState.value = SearchUiState.Results(matched)
  }

  fun clearSearch() {
    searchJob?.cancel()
    _isSearching.value = false
    _searchText.value = ""
    _searchedAsset.value = null
    _searchState.value = SearchUiState.Empty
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
    _isCameraSearchPaused.value = false
    _cameraSearchResults.value = emptyList()
    _isCameraSearching.value = false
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
          val assetMap = _allAssets.value.associateBy { it.id }
          val matched =
            results
              .mapNotNull { result ->
                val asset = assetMap[result.id] ?: photoLibraryService.fetchAsset(result.id)
                asset?.let {
                  MatchedAssetResult(asset = it, similarity = result.similarityScore ?: 0f)
                }
              }
              .distinctBy { it.asset.id }
              .sortedByDescending { it.similarity ?: 0f }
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
    _isSelectionModeActive.value = true
    if (assetId != null) {
      _selectedIds.value = setOf(assetId)
    }
  }

  fun togglePhotoSelection(assetId: String) {
    _selectedIds.update { if (assetId in it) it - assetId else it + assetId }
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
   */
  fun removeSelectedPhotos() {
    val ids = _selectedIds.value
    if (ids.isEmpty()) return
    viewModelScope.launch {
      try {
        photoLibraryService.removeAssets(ids)
        val service = retrievalService
        if (service != null) {
          for (id in ids) {
            service.deleteRecord(id)
          }
        }
        exitSelectionMode()
        clearSearch()
        refreshAssets()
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
