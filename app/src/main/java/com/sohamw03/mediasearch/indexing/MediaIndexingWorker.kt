package com.sohamw03.mediasearch.indexing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Process
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sohamw03.mediasearch.R
import com.sohamw03.mediasearch.common.isAllFilesGranted
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.recordBaseAssetId
import com.sohamw03.mediasearch.documents.DOCUMENT_ID_PREFIX
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentIndexMeta
import com.sohamw03.mediasearch.documents.DocumentIndexMetaStore
import com.sohamw03.mediasearch.documents.documentFileFromMetadata
import com.sohamw03.mediasearch.documents.DocumentLibraryService
import com.sohamw03.mediasearch.documents.DocumentLoadResult
import com.sohamw03.mediasearch.documents.DocumentTextExtractor
import com.sohamw03.mediasearch.embedding.EmbedPart
import com.sohamw03.mediasearch.embedding.OnDeviceEmbedder
import com.sohamw03.mediasearch.photolibrary.DefaultPhotoLibraryService
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.retrieval.ModelProvider
import com.sohamw03.mediasearch.retrieval.ParkedRecordStore
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalService
import com.sohamw03.mediasearch.sources.SourceMigration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class IndexingProgressUpdate(
  val processedCount: Int = 0,
  val totalCount: Int = 0,
  val recentIndexedIds: List<String> = emptyList(),
  val isInitializing: Boolean = false,
)

/**
 * Background [CoroutineWorker] that embeds and indexes the device photo library into the vector
 * store, running as a foreground service via [WorkManager].
 */
class MediaIndexingWorker
@JvmOverloads
constructor(
  context: Context,
  params: WorkerParameters,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CoroutineWorker(context, params) {

  private val notificationManager =
    context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

  private val notificationId: Int = params.id.hashCode()

  // Per-run bookkeeping, used to persist the "could not index" list and edit-detection metadata
  // even when the run is interrupted (paused) or throws.
  private var runReachedLibrary = false
  private val runFailedIds = linkedSetOf<String>()
  private val runFailedReasons = linkedMapOf<String, String>()
  private val runAttemptedIds = linkedSetOf<String>()
  private var runPreviouslyUnavailable: Set<String> = emptySet()
  private val runDocumentMetaUpdates = LinkedHashMap<String, DocumentIndexMeta>()
  private val runMediaFingerprintUpdates = LinkedHashMap<String, String>()

  /**
   * Baselines (media fingerprints or document meta) to drop for items whose attempt failed. They
   * are applied even when the run is superseded, so a failed edit cannot keep looking indexed.
   */
  private val runBaselineRemovals = linkedSetOf<String>()
  private var runCompleted = false
  private var runCompleteFingerprints: Map<String, String>? = null

  /**
   * Identifies the enqueue this run belongs to. Retry/rebuild bump the persisted token; a
   * cancelled older run must not write its failure list back after that clear.
   */
  private var runToken = 0L

  init {
    ensureNotificationChannels()
  }

  private fun ensureNotificationChannels() {
    val channelName = applicationContext.getString(R.string.notification_channel_name)
    val channelDesc = applicationContext.getString(R.string.notification_channel_desc)
    val foregroundChannel =
      NotificationChannel(
          FOREGROUND_NOTIFICATION_CHANNEL_ID,
          channelName,
          NotificationManager.IMPORTANCE_LOW,
        )
        .apply { description = channelDesc }
    notificationManager.createNotificationChannel(foregroundChannel)
  }

  override suspend fun doWork(): Result =
    withContext(ioDispatcher) {
      try {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
      } catch (e: Exception) {
        Log.w(TAG, "Failed to set background thread priority", e)
      }
      val modelPath = inputData.getString(KEY_MODEL_PATH)
      if (modelPath == null) {
        Log.e(TAG, "Missing model path for MediaIndexingWorker")
        return@withContext Result.failure()
      }
      runToken = inputData.getLong(KEY_RUN_TOKEN, 0L)

      // Promote to the foreground immediately, before creating the embedder or scanning the
      // library. WorkManager starts the foreground service with startForegroundService(); on
      // Android 12+ that call is denied when it happens from the background. Doing it here keeps
      // the first promotion inside the window where the user just started indexing from the app,
      // and gives the notification something to show while the model and library load.
      val foregroundStarted =
        safeSetForeground(
          createForegroundInfo(processedCount = 0, totalCount = 0, isInitializing = true)
        )
      if (!foregroundStarted && !MediaIndexingCoordinator.isScreenVisible) {
        Log.e(TAG, "Cannot promote indexing to the foreground from the background; stopping")
        return@withContext Result.failure()
      }

      val dbPath = ModelProvider.databasePath(applicationContext)

      val accelerator =
        Accelerator.fromLabel(inputData.getString(KEY_ACCELERATOR))
          ?: ModelProvider.getDefaultAccelerator()

      val maxInputSequenceLength =
        inputData.getInt(KEY_MAX_INPUT_SEQUENCE_LENGTH, ModelProvider.DEFAULT_MAX_INPUT_SEQUENCE_LENGTH)
      val visionTokenBudget =
        inputData.getInt(KEY_VISION_TOKEN_BUDGET, ModelProvider.DEFAULT_VISION_TOKEN_BUDGET)

      val embedder =
        ModelProvider.getOrCreateEmbedder(
          modelPath = modelPath,
          accelerator = accelerator,
          context = applicationContext,
          maxInputSequenceLength = maxInputSequenceLength,
          visionTokenBudget = visionTokenBudget,
        )
      if (!embedder.isAvailable()) {
        Log.e(TAG, "Embedding model not available at path: $modelPath")
        return@withContext Result.failure()
      }

      val photoService: PhotoLibraryService =
        DefaultPhotoLibraryService(applicationContext, ioDispatcher = ioDispatcher)
      val documentLibraryService =
        DocumentLibraryService(applicationContext, ioDispatcher = ioDispatcher)
      val documentTextExtractor =
        DocumentTextExtractor(applicationContext, ioDispatcher = ioDispatcher)

      MediaIndexingCoordinator.withActiveWorker {
        if (isStopped) {
          return@withActiveWorker Result.success()
        }
        val retrievalService =
          SemanticRetrievalService(
            context = applicationContext,
            customEmbedder = embedder,
            databaseName = dbPath,
            ioDispatcher = ioDispatcher,
          )

        try {
          indexLibrary(
            photoLibraryService = photoService,
            documentLibraryService = documentLibraryService,
            documentTextExtractor = documentTextExtractor,
            semanticRetrievalService = retrievalService,
            embedder = embedder,
          )
          withContext(NonCancellable) { flushRunBookkeeping() }
          Result.success()
        } catch (e: CancellationException) {
          withContext(NonCancellable) { flushRunBookkeeping() }
          throw e
        } catch (e: Exception) {
          Log.e(TAG, "Indexing worker encountered an error: ${e.message}", e)
          withContext(NonCancellable) { flushRunBookkeeping() }
          if (isStopped) {
            Result.success()
          } else {
            Result.failure()
          }
        } finally {
          retrievalService.close()
        }
      }
    }

  private suspend fun indexLibrary(
    photoLibraryService: PhotoLibraryService,
    documentLibraryService: DocumentLibraryService,
    documentTextExtractor: DocumentTextExtractor,
    semanticRetrievalService: SemanticRetrievalService,
    embedder: OnDeviceEmbedder,
  ): Int {
    // One MediaStore pass supplies both the IDs and the metadata the loop needs, instead of a
    // fetchAsset() query per item. A missing All files grant must not prevent document indexing,
    // and the folder allow-list already limits which rows are returned, so only a complete grant
    // makes this pass safe to use as "the whole library" for pruning and fingerprint replacement.
    var mediaLibraryReadable = isAllFilesGranted()
    SourceMigration.runIfNeeded(applicationContext, ioDispatcher)
    val allAssets =
      try {
        photoLibraryService.fetchAllAssets()
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Log.w(TAG, "Could not read the media library: ${e.message}", e)
        mediaLibraryReadable = false
        emptyList()
      }
    val assetById = allAssets.associateBy { it.id }
    val documentLoad =
      try {
        documentLibraryService.fetchDocuments()
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Log.w(TAG, "Could not enumerate document sources: ${e.message}", e)
        DocumentLoadResult(
          documents = emptyList(),
          allSourcesReadable = false,
          errors = listOf(e.message ?: "could not enumerate document sources"),
        )
      }
    val allDocuments = documentLoad.documents
    val documentById = allDocuments.associateBy { it.id }
    val mediaIds = allAssets.map { it.id }
    val documentIds = allDocuments.map { it.id }
    val allIds = mediaIds + documentIds
    val everyMediaId =
      try {
        photoLibraryService.fetchEveryMediaId()
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Log.w(TAG, "Could not read every MediaStore ID for pruning: ${e.message}", e)
        mediaLibraryReadable = false
        emptyList()
      }
    val documentFiles =
      semanticRetrievalService
        .fetchDocumentMetadata()
        .mapNotNull { (id, metadata) ->
          documentFileFromMetadata(metadata)?.let { id to it }
        }
        .toMap()
    val incompleteAssetIds = semanticRetrievalService.incompleteRecordAssetIds()
    val indexedRecords = semanticRetrievalService.fetchRecordIdentifiers()
    // Windowed audio keeps one row per window; the reconcile pass still works on raw rows.
    var indexedAssetIds: Set<String> =
      indexedRecords.mapTo(HashSet()) { recordBaseAssetId(it) }
    indexedAssetIds = indexedAssetIds - incompleteAssetIds
    // Files deleted outside the app never pass through the in-app removal paths, so their vectors
    // used to stay in the store forever: search kept returning them and the Indexes page kept their
    // count. Reconcile at the start of every run, but only against sources that were actually read
    // completely; a failed enumeration must not look like a deleted library.
    val missingAssetIds =
      missingRecordAssetIds(
        recordIds = indexedRecords,
        mediaIds = everyMediaId.toSet(),
        documentFiles = documentFiles,
        // An empty media read is far more likely to be a failed MediaStore query than a user who
        // deleted every photo; leave the vectors alone and let a later readable run decide.
        pruneMedia = mediaLibraryReadable && everyMediaId.isNotEmpty(),
      )
    if (missingAssetIds.isNotEmpty()) {
      val removedRecords = semanticRetrievalService.deleteRecordsForAssets(missingAssetIds)
      if (removedRecords > 0) {
        // The rows are gone, so their edit-detection metadata and failure entries are meaningless.
        DocumentIndexMetaStore.remove(applicationContext, missingAssetIds)
        forgetUnavailableIds(applicationContext, missingAssetIds)
        Log.d(
          TAG,
          "Pruned $removedRecords record(s) for ${missingAssetIds.size} file(s) deleted outside the app",
        )
      }
      indexedAssetIds = indexedAssetIds - missingAssetIds
    }
    // ID membership alone treated an edited file as done forever. Compare the timestamp/size the
    // file had when it was embedded against what the provider reports now (documents keep it in
    // DocumentIndexMetaStore; media uses a compact TSV beside the index).
    val documentMeta = DocumentIndexMetaStore.read(applicationContext)
    // Compare against the fingerprints actually on disk. Writing a missing baseline before this
    // comparison made imported or older installations look unchanged forever.
    val mediaFingerprints = MediaFingerprintStore.read(applicationContext)

    // Files that already failed are skipped until the user explicitly retries them. Only an ID with
    // a stored baseline counts as successfully indexed: a failed edit keeps its restored old vector
    // but still has no fingerprint, so it stays on the skip list instead of retrying on every run.
    val successfullyIndexedIds =
      indexedAssetIds.filterTo(HashSet()) { it in mediaFingerprints || it in documentMeta }
    val unavailableIds = unavailableAssetIds(applicationContext)
    runPreviouslyUnavailable = unavailableIds - successfullyIndexedIds
    // A run that died between writing baselines and persisting failures can leave an item it did
    // index on the failure list. Clear those so the skipped count stops over-reporting; items
    // without both rows and a baseline keep their skip entry untouched.
    val healedIds = unavailableIds - runPreviouslyUnavailable
    if (healedIds.isNotEmpty()) {
      persistUnavailableIds(
        applicationContext,
        runPreviouslyUnavailable,
        unavailableAssetReasons(applicationContext) - healedIds,
      )
    }

    // An indexed document with no stored metadata cannot be compared to the file it was built from.
    // Treat it as changed instead of accepting its current metadata as the baseline. Skipped items
    // are excluded here because their old rows must not be deleted when there is no replacement.
    val changedDocumentIds =
      allDocuments
        .asSequence()
        .filter { document ->
          if (document.id !in indexedAssetIds) return@filter false
          if (document.id in runPreviouslyUnavailable) return@filter false
          val previous = documentMeta[document.id] ?: return@filter true
          previous.lastModified != document.lastModified || previous.sizeBytes != document.sizeBytes
        }
        .map { it.id }
        .toSet()
    val changedMediaIds =
      allAssets
        .asSequence()
        .filter { asset ->
          if (asset.id !in indexedAssetIds) return@filter false
          if (asset.id in runPreviouslyUnavailable) return@filter false
          val previous = mediaFingerprints[asset.id] ?: return@filter true
          previous != asset.fingerprint
        }
        .map { it.id }
        .toSet()
    val changedIds = changedDocumentIds + changedMediaIds
    // Keep a copy of the old rows so a failed replacement can put them back. Deleting before the
    // new embedding is produced is still required because the store may append on insert.
    val reindexSnapshots =
      if (changedIds.isNotEmpty()) {
        val snapshots = semanticRetrievalService.snapshotRecordsForAssets(changedIds)
        semanticRetrievalService.deleteRecordsForAssets(changedIds)
        Log.d(TAG, "Re-indexing ${changedIds.size} edited item(s)")
        snapshots
      } else {
        emptyMap()
      }
    val unindexedIds =
      allIds.filter {
        (!indexedAssetIds.contains(it) || it in changedIds) && it !in runPreviouslyUnavailable
      }
    val totalCount = allIds.size
    var processedCount = allIds.size - unindexedIds.size
    var addedCount = 0
    runReachedLibrary = true
    // Only a run that saw the whole media library may replace the stored media fingerprint map.
    // A permission or provider failure must not look like "these files no longer exist". Document
    // edit detection lives in DocumentIndexMetaStore and is unaffected by this map.
    val libraryFullyRead = mediaLibraryReadable
    // A switched-off folder is absent from allAssets, so the snapshot below would drop its
    // fingerprints. Carry the stored entries over for parked rows, so restoring a folder skips
    // re-embedding; failed items stay out, exactly as they would for a live asset.
    val parkedFingerprints =
      if (!libraryFullyRead) {
        emptyMap()
      } else {
        val parkedIds = ParkedRecordStore.parkedAssetIds(applicationContext)
        if (parkedIds.isEmpty()) {
          emptyMap()
        } else {
          MediaFingerprintStore.read(applicationContext).filterKeys {
            it in parkedIds && it !in runFailedIds && it !in runBaselineRemovals
          }
        }
      }
    fun completeFingerprints(): Map<String, String> =
      buildMap {
        putAll(parkedFingerprints)
        for (asset in allAssets) {
          if (asset.id in runFailedIds) continue
          if (asset.id in runPreviouslyUnavailable && asset.id !in runAttemptedIds) continue
          // A changed item whose old rows were deleted must not get its new baseline unless the
          // replacement actually succeeded; otherwise a stopped/cancelled run would mark it done
          // with no searchable vector.
          if (asset.id in changedIds && asset.id !in runMediaFingerprintUpdates) continue
          put(asset.id, asset.fingerprint)
        }
      }

    if (unindexedIds.isEmpty()) {
      if (libraryFullyRead) {
        runCompleted = true
        runCompleteFingerprints = completeFingerprints()
      }
      Log.d(
        TAG,
        "All readable media and documents already indexed; skipping background worker " +
          "(${runPreviouslyUnavailable.size} unreadable file(s) left alone)",
      )
      setProgress(
        workDataOf(
          PROGRESS_KEY_PROCESSED to processedCount,
          PROGRESS_KEY_TOTAL to totalCount,
          PROGRESS_KEY_FAILED to runFailedIds.size,
          PROGRESS_KEY_IS_INITIALIZING to false,
          PROGRESS_KEY_RECENT_IDS to emptyArray<String>(),
        )
      )
      return 0
    }

    val recentIds = mutableListOf<String>()
    setProgress(
      workDataOf(
        PROGRESS_KEY_PROCESSED to processedCount,
        PROGRESS_KEY_TOTAL to totalCount,
        PROGRESS_KEY_FAILED to runFailedIds.size,
        PROGRESS_KEY_IS_INITIALIZING to true,
        PROGRESS_KEY_RECENT_IDS to recentIds.toTypedArray(),
      )
    )
    safeSetForeground(
      createForegroundInfo(
        processedCount = processedCount,
        totalCount = totalCount,
        isInitializing = true,
      )
    )

    embedder.initialize()

    if (isStopped) {
      return 0
    }

    Log.d(
      TAG,
      "Background indexing media: $processedCount already indexed or unreadable, " +
        "${unindexedIds.size} remaining",
    )

    setProgress(
      workDataOf(
        PROGRESS_KEY_PROCESSED to processedCount,
        PROGRESS_KEY_TOTAL to totalCount,
        PROGRESS_KEY_FAILED to runFailedIds.size,
        PROGRESS_KEY_IS_INITIALIZING to false,
        PROGRESS_KEY_RECENT_IDS to recentIds.toTypedArray(),
      )
    )
    safeSetForeground(
      createForegroundInfo(
        processedCount = processedCount,
        totalCount = totalCount,
        isInitializing = false,
      )
    )

    // Progress and the notification update for every processed item.
    suspend fun publishProgress() {
      setProgress(
        workDataOf(
          PROGRESS_KEY_PROCESSED to processedCount,
          PROGRESS_KEY_TOTAL to totalCount,
          PROGRESS_KEY_FAILED to runFailedIds.size,
          PROGRESS_KEY_IS_INITIALIZING to false,
          PROGRESS_KEY_RECENT_IDS to recentIds.toTypedArray(),
        )
      )
      safeSetForeground(
        createForegroundInfo(processedCount = processedCount, totalCount = totalCount)
      )
    }

    // Metadata for every document and media item indexed in this run, written in one pass in
    // flushRunBookkeeping() so even an interrupted run preserves edit-detection metadata for items
    // it finished embedding.
    val documentMetaUpdates = runDocumentMetaUpdates

    suspend fun restoreChangedSnapshot(id: String) {
      reindexSnapshots[id]?.let { snapshot ->
        runCatching { semanticRetrievalService.restoreRecords(snapshot) }
          .onFailure { Log.w(TAG, "Could not restore the previous embedding for $id", it) }
      }
    }

    // Every early exit after the old rows were deleted goes through here, so a changed item that
    // cannot be re-embedded keeps its previous vector instead of disappearing from search.
    suspend fun failItem(id: String, reason: String?) {
      restoreChangedSnapshot(id)
      if (reason != null) recordFailure(id, reason)
      processedCount++
      publishProgress()
    }

    // Snapshot the folder allow-list once: a folder switched off mid-run must not be re-added,
    // and re-reading the preference per item would be one prefs read per asset.
    val enabledFolderKeys = photoLibraryService.getEnabledFolderKeys()
    for (id in unindexedIds) {
      if (isStopped) {
        Log.d(TAG, "Worker stopped; saving progress and exiting indexing loop")
        break
      }
      // Yield the shared embedder to a foreground query as well as to scrolling. The worker
      // releases the engine lock between items, so pausing here lets a query get in instead of
      // waiting behind the rest of a document or audio track.
      while (
        MediaIndexingCoordinator.isScrollInProgress ||
          MediaIndexingCoordinator.isForegroundQueryActive
      ) {
        if (isStopped) break
        delay(50)
      }
      if (isStopped) break

      try {
        runAttemptedIds.add(id)
        var indexedRecordIds = listOf(id)
        if (id.startsWith(DOCUMENT_ID_PREFIX)) {
          val document = documentById[id]
          if (document == null) {
            Log.d(TAG, "Skipping $id: document is no longer in the library")
            failItem(id, "No longer in the library (removed or unreadable)")
            continue
          }
          // Same race as media: the folder can be switched off after this run snapshotted it.
          if (document.sourceUri.isNotBlank() && document.sourceUri !in enabledFolderKeys) {
            failItem(id, null)
            continue
          }
          indexedRecordIds =
            indexDocument(
              document = document,
              documentTextExtractor = documentTextExtractor,
              semanticRetrievalService = semanticRetrievalService,
              metaUpdates = documentMetaUpdates,
            )
        } else {
          val asset = assetById[id]
          if (asset == null) {
            Log.d(TAG, "Skipping $id: no longer in the library (removed, excluded, or unreadable)")
            failItem(id, "No longer in the library (removed or excluded)")
            continue
          }
          // Re-check exclusions and hidden IDs before embedding so a folder switched off while this
          // worker was already running cannot have its assets inserted after the deletion pass.
          if (
            id in photoLibraryService.getRemovedAssetIdentifiers() ||
              (asset.folderKey != null && asset.folderKey !in enabledFolderKeys)
          ) {
            failItem(id, null)
            continue
          }
          if (asset.isAudio) {
            if (!embedder.supportsAudio()) {
              failItem(id, "The embedding model build on this device cannot embed audio")
              continue
            }
            val audio = photoLibraryService.loadAudioWindows(asset)
            if (audio.windows.isEmpty()) {
              failItem(id, audio.failureReason ?: "No audible audio could be decoded")
              continue
            }
            indexedRecordIds =
              semanticRetrievalService.addAudioWindowRecords(
                assetId = id,
                windows = audio.windows,
                metadata =
                  mapOf(
                    "displayName" to asset.displayName,
                    "locationName" to "",
                    "isVideo" to "false",
                    "isAudio" to "true",
                  ),
              )
          } else {
            val imageDataList = photoLibraryService.loadKeyframeImages(asset, targetDimension = 1024)
            if (imageDataList.isEmpty()) {
              failItem(id, "No readable frames could be extracted")
              continue
            }

            semanticRetrievalService.addRecord(
              id = id,
              imageDataList = imageDataList,
              metadata =
                mapOf(
                  "displayName" to asset.displayName,
                  "locationName" to "",
                  "isVideo" to asset.isVideo.toString(),
                ),
            )
          }
          runMediaFingerprintUpdates[asset.id] = asset.fingerprint
        }
        recentIds.addAll(indexedRecordIds)

        processedCount++
        addedCount++
        val overflow = recentIds.size - MAX_RECENT_INDEXED_IDS
        if (overflow > 0) {
          recentIds.subList(0, overflow).clear()
        }
        publishProgress()
      } catch (e: Exception) {
        // A failed replacement must not leave the item unsearchable: put its old rows back first.
        restoreChangedSnapshot(id)
        if (e is CancellationException) throw e
        val reason = "${e.javaClass.simpleName}: ${e.message}"
        Log.w(TAG, "*** Failed to index $id: $reason", e)
        recordFailure(id, reason)
        processedCount++
        publishProgress()
      }
      // The scroll gate above already pauses during scrolling, so the old flat 100 ms sleep on
      // top of every item only stretched each run out (and kept the device warm for longer).
      // When the app is not visible, index slowly: this is the "keeps indexing while you're away"
      // mode, where a sustained max-speed run is what makes the phone feel hot.
      delay(
        if (MediaIndexingCoordinator.isScreenVisible) FOREGROUND_ITEM_DELAY_MS
        else BACKGROUND_ITEM_DELAY_MS
      )
    }
    // The run saw the whole library snapshot, so replace the stored fingerprint map: this keeps
    // edit detection working for assets indexed by earlier versions and drops entries for files
    // that no longer exist. An interrupted run only merges what it actually indexed.
    if (libraryFullyRead) {
      runCompleted = true
      runCompleteFingerprints = completeFingerprints()
    }
    return addedCount
  }

  /**
   * Extracts one document and stores one vector per passage (page, text chunk, or page image).
   * Child IDs use the indexer's existing `_part_<n>` convention, so search keeps collapsing them
   * into a single best result per document and edit/prune operations still target the base ID.
   */
  private suspend fun indexDocument(
    document: DocumentAsset,
    documentTextExtractor: DocumentTextExtractor,
    semanticRetrievalService: SemanticRetrievalService,
    metaUpdates: MutableMap<String, DocumentIndexMeta>,
  ): List<String> {
    val extraction = documentTextExtractor.extract(document)
    if (extraction.textChars == 0 && extraction.parts.none { it is EmbedPart.Image }) {
      throw IllegalStateException("No readable content was found")
    }
    val metadata =
      buildMap {
        put("displayName", document.displayName)
        put("uri", document.uri.toString())
        put("mimeType", document.mimeType)
        put("sourceUri", document.sourceUri)
        put("lastModified", document.lastModified.toString())
        put("sizeBytes", document.sizeBytes.toString())
        put("documentKind", document.kind.name.lowercase())
        put("isDocument", "true")
        put("isVideo", "false")
        put("isAudio", "false")
        put("scanned", extraction.scanned.toString())
        put("truncated", extraction.truncated.toString())
        put("textChars", extraction.textChars.toString())
        extraction.pageCount?.let { put("pageCount", it.toString()) }
        if (extraction.snippet.isNotBlank()) put("snippet", extraction.snippet)
      }
    val groups = documentRecordGroups(extraction.parts)
    val recordIds =
      groups.mapIndexed { index, parts ->
        val id = "${document.id}_part_$index"
        semanticRetrievalService.addMultimodalRecord(id = id, parts = parts, metadata = metadata)
        id
      }
    metaUpdates[document.id] =
      DocumentIndexMeta(
        scanned = extraction.scanned,
        truncated = extraction.truncated,
        pageCount = extraction.pageCount,
        snippet = extraction.snippet,
        lastModified = document.lastModified,
        sizeBytes = document.sizeBytes,
      )
    return recordIds
  }

  /**
   * Groups extracted parts into per-passage records. The title part is folded into the first group
   * so each document keeps its name in the embedding without spending an inference on it alone.
   */
  private fun documentRecordGroups(parts: List<EmbedPart>): List<List<EmbedPart>> {
    if (parts.isEmpty()) return emptyList()
    val groups = parts.drop(1).map { listOf(it) }.toMutableList()
    if (groups.isEmpty()) groups += listOf(parts.first()) else groups[0] = listOf(parts.first()) + groups[0]
    if (groups.size <= MAX_DOCUMENT_RECORDS) return groups
    val capped = groups.take(MAX_DOCUMENT_RECORDS - 1).toMutableList()
    capped += groups.drop(MAX_DOCUMENT_RECORDS - 1).flatten()
    return capped
  }

  /**
   * Persists the ids that could not be indexed during this run, along with edit-detection metadata
   * for items that succeeded before the run finished or was cancelled.
   */
  private suspend fun flushRunBookkeeping() {
    if (!runReachedLibrary) return
    // A failed attempt loses its edit-detection baseline so the next run treats it as previously
    // unavailable instead of retrying it as an edited file forever. Removals only ever make the
    // next run skip more, so they stay valid even when this run was superseded.
    if (runBaselineRemovals.isNotEmpty()) {
      MediaFingerprintStore.removeAll(applicationContext, runBaselineRemovals)
      DocumentIndexMetaStore.remove(applicationContext, runBaselineRemovals)
    }
    // A Retry/Rebuild bumps the persisted token before enqueueing. If it no longer matches, this
    // run was superseded: its records are being wiped, so neither metadata nor the failure
    // snapshot may be written back over the new state.
    if (currentRunToken(applicationContext) != runToken) {
      Log.d(TAG, "Skipping bookkeeping flush from a superseded indexing run")
      return
    }
    if (runDocumentMetaUpdates.isNotEmpty()) {
      DocumentIndexMetaStore.writeAll(applicationContext, runDocumentMetaUpdates)
    }
    if (runCompleted) {
      runCompleteFingerprints?.let { MediaFingerprintStore.write(applicationContext, it) }
    } else if (runMediaFingerprintUpdates.isNotEmpty()) {
      // Interrupted (paused, cancelled, or failed): merge what this run indexed so the next run
      // does not mistake those items for edited files, but keep the rest of the map intact.
      MediaFingerprintStore.writeAll(applicationContext, runMediaFingerprintUpdates)
    }
    // Read the current list rather than reusing the start-of-run snapshot: a Retry clears the
    // preferences while the old worker is being cancelled, and writing the snapshot back here
    // would resurrect the skipped failures and defeat the retry. Keep anything still present,
    // remove IDs this run attempted, and refresh the reasons for anything that failed again.
    val currentUnavailable = unavailableAssetIds(applicationContext)
    val currentReasons = unavailableAssetReasons(applicationContext)
    val remainingIds = (currentUnavailable - runAttemptedIds) + runFailedIds
    val remainingReasons =
      buildMap {
        for (id in remainingIds) {
          val reason = runFailedReasons[id] ?: currentReasons[id]
          if (reason != null) put(id, reason)
        }
      }
    persistUnavailableIds(applicationContext, remainingIds, remainingReasons)
  }

  /**
   * Records that [id] could not be indexed, and why, for the post-run report, and drops its
   * edit-detection baseline: with a stale baseline the item counts as "already indexed" and is
   * re-selected as edited on every run. Without one it stays on the unavailable list instead.
   */
  private fun recordFailure(id: String, reason: String) {
    runFailedIds.add(id)
    runFailedReasons[id] = reason.take(MAX_FAILURE_REASON_CHARS)
    runBaselineRemovals.add(id)
  }

  /**
   * Requests foreground-service status, returning false when the system refuses it.
   *
   * A refusal is normal on Android 12+ when the app is in the background: WorkManager's
   * startForegroundService() call throws and is caught here. The run must not continue invisibly in
   * that case, because the process can then be frozen while WorkManager still reports it as running.
   */
  private suspend fun safeSetForeground(foregroundInfo: ForegroundInfo): Boolean =
    try {
      setForeground(foregroundInfo)
      true
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Unable to run as foreground service: ${e.message}", e)
      false
    }

  private fun createForegroundInfo(
    processedCount: Int,
    totalCount: Int,
    isIndeterminate: Boolean = false,
    isInitializing: Boolean = false,
  ): ForegroundInfo {
    val title = applicationContext.getString(R.string.app_name)
    val contentText =
      if (isInitializing) {
        applicationContext.getString(R.string.indexing_initializing_model)
      } else if (isIndeterminate || totalCount == 0) {
        applicationContext.getString(R.string.indexing_preparing)
      } else {
        val pct = (processedCount * 100) / totalCount
        applicationContext.getString(
          R.string.indexing_progress,
          processedCount,
          totalCount,
          pct,
        )
      }

    val notification =
      NotificationCompat.Builder(applicationContext, FOREGROUND_NOTIFICATION_CHANNEL_ID)
        .setContentTitle(title)
        .setContentText(contentText)
        .setSmallIcon(R.drawable.ic_notification)
        .setOngoing(true)
        .setProgress(totalCount, processedCount, isIndeterminate || isInitializing)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()

    return ForegroundInfo(
      notificationId,
      notification,
      ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )
  }

  companion object {
    private const val TAG = "MediaIndexingWork"

    /** Maximum number of recent record IDs kept in progress updates for the UI. */
    private const val MAX_RECENT_INDEXED_IDS = 64

    /** Caps rows per document; overflow parts are merged into the last record. */
    private const val MAX_DOCUMENT_RECORDS = 40

    const val KEY_MODEL_PATH = "key_media_indexing_model_path"
    const val KEY_ACCELERATOR = "key_media_indexing_accelerator"
    const val KEY_MAX_INPUT_SEQUENCE_LENGTH = "key_media_indexing_max_input_sequence_length"
    const val KEY_VISION_TOKEN_BUDGET = "key_media_indexing_vision_token_budget"
    const val KEY_TRIGGER = "key_media_indexing_trigger"
    const val KEY_RUN_TOKEN = "key_media_indexing_run_token"

    /** Trigger labels attached to enqueued runs. */
    const val TRIGGER_AUTO = "auto"
    const val TRIGGER_REBUILD = "rebuild"
    const val TRIGGER_RESUME = "resume"
    const val TRIGGER_FOLDERS = "folders"
    const val TRIGGER_DOCUMENTS = "documents"
    const val TRIGGER_RETRY = "retry"

    /** Per-item pacing while the app is visible: fast enough to finish, slow enough to stay cool. */
    private const val FOREGROUND_ITEM_DELAY_MS = 20L

    /** Per-item pacing while the app is away. Background indexing must not run at full tilt. */
    private const val BACKGROUND_ITEM_DELAY_MS = 100L

    private const val PREFS_NAME = "media_search_indexing_prefs"
    private const val KEY_UNAVAILABLE_IDS = "unavailable_asset_ids"
    private const val KEY_UNAVAILABLE_REASONS = "unavailable_asset_reasons"
    private const val KEY_CURRENT_RUN_TOKEN = "current_run_token"

    /** Longest failure reason kept per asset, so one bad message cannot bloat the prefs. */
    private const val MAX_FAILURE_REASON_CHARS = 200

    /**
     * Asset IDs that could not be indexed (missing files, decode failures). They are excluded from
     * automatic runs so a few unreadable files cannot spin up the worker forever; the user can
     * retry them explicitly.
     */
    fun unavailableAssetIds(context: Context): Set<String> =
      context
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getStringSet(KEY_UNAVAILABLE_IDS, emptySet())
        ?.toSet() ?: emptySet()

    /** Forgets the remembered failures so the next run tries those assets again. */
    fun clearUnavailableIds(context: Context) {
      context
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .remove(KEY_UNAVAILABLE_IDS)
        .remove(KEY_UNAVAILABLE_REASONS)
        .apply()
    }

    /** Drops [ids] from the failure list, e.g. after the document source that owned them was removed. */
    fun forgetUnavailableIds(context: Context, ids: Set<String>) {
      if (ids.isEmpty()) return
      val current = unavailableAssetIds(context)
      if (current.none { it in ids }) return
      val reasons = unavailableAssetReasons(context).filterKeys { it !in ids }
      persistUnavailableIds(context, current - ids, reasons)
    }

    /**
     * Why each asset in [unavailableAssetIds] failed, as reported by the run that last tried it,
     * so failures stay explainable even after the system log has rolled over.
     */
    fun unavailableAssetReasons(context: Context): Map<String, String> {
      val raw =
        context
          .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
          .getString(KEY_UNAVAILABLE_REASONS, null)
      if (raw.isNullOrEmpty()) return emptyMap()
      return try {
        val obj = JSONObject(raw)
        buildMap { for (key in obj.keys()) put(key, obj.optString(key)) }
      } catch (t: Throwable) {
        Log.w(TAG, "Could not read the unavailable-asset reasons", t)
        emptyMap()
      }
    }

    private fun persistUnavailableIds(
      context: Context,
      ids: Set<String>,
      reasons: Map<String, String>,
    ) {
      val reasonsJson =
        JSONObject().apply { for ((id, reason) in reasons) put(id, reason) }.toString()
      context
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putStringSet(KEY_UNAVAILABLE_IDS, HashSet(ids))
        .putString(KEY_UNAVAILABLE_REASONS, reasonsJson)
        .apply()
    }
    const val PROGRESS_KEY_PROCESSED = "progress_processed"
    const val PROGRESS_KEY_TOTAL = "progress_total"
    const val PROGRESS_KEY_FAILED = "progress_failed"
    const val PROGRESS_KEY_RECENT_IDS = "progress_recent_ids"
    const val PROGRESS_KEY_IS_INITIALIZING = "progress_is_initializing"

    private const val FOREGROUND_NOTIFICATION_CHANNEL_ID = "media_indexing_foreground"
    const val UNIQUE_WORK_NAME = "media_indexing_work"

    fun enqueue(
      context: Context,
      modelPath: String,
      accelerator: Accelerator = ModelProvider.getDefaultAccelerator(),
      forceRestart: Boolean = false,
      maxInputSequenceLength: Int = ModelProvider.DEFAULT_MAX_INPUT_SEQUENCE_LENGTH,
      visionTokenBudget: Int = ModelProvider.DEFAULT_VISION_TOKEN_BUDGET,
      trigger: String = TRIGGER_AUTO,
    ) {
      val dataPairs = buildList {
        add(KEY_MODEL_PATH to modelPath)
        add(KEY_ACCELERATOR to accelerator.label)
        add(KEY_MAX_INPUT_SEQUENCE_LENGTH to maxInputSequenceLength)
        add(KEY_VISION_TOKEN_BUDGET to visionTokenBudget)
        add(KEY_TRIGGER to trigger)
        // A run that replaces the unique work is a fresh start: bump the token so a cancelled
        // older worker cannot flush its failure list over the state this run is about to rebuild.
        add(KEY_RUN_TOKEN to if (forceRestart) bumpRunToken(context) else currentRunToken(context))
      }
      val workRequest =
        OneTimeWorkRequestBuilder<MediaIndexingWorker>()
          .setInputData(workDataOf(*dataPairs.toTypedArray()))
          .addTag(UNIQUE_WORK_NAME)
          .build()

      val policy =
        when {
          forceRestart -> ExistingWorkPolicy.REPLACE
          // A document/folder added while a run is active used to be discarded by KEEP: the
          // running worker had already snapshotted the library. Queue a follow-up run instead.
          trigger == TRIGGER_DOCUMENTS || trigger == TRIGGER_FOLDERS ->
            ExistingWorkPolicy.APPEND_OR_REPLACE
          else -> ExistingWorkPolicy.KEEP
        }
      WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK_NAME, policy, workRequest)
    }

    /** The token the next non-replacing enqueue should carry. */
    fun currentRunToken(context: Context): Long =
      context
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getLong(KEY_CURRENT_RUN_TOKEN, 0L)

    /** Invalidates the bookkeeping of any run that is still winding down. */
    fun bumpRunToken(context: Context): Long {
      val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      val next = prefs.getLong(KEY_CURRENT_RUN_TOKEN, 0L) + 1L
      prefs.edit().putLong(KEY_CURRENT_RUN_TOKEN, next).apply()
      return next
    }

    fun cancel(context: Context) {
      try {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
      } catch (e: IllegalStateException) {
        // WorkManager may not be initialized in certain test environments.
      }
    }
  }
}
