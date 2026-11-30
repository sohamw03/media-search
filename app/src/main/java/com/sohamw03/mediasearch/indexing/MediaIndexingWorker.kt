package com.sohamw03.mediasearch.indexing

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import com.sohamw03.mediasearch.MainActivity
import com.sohamw03.mediasearch.R
import com.sohamw03.mediasearch.common.isAllFilesGranted
import com.sohamw03.mediasearch.data.Accelerator
import com.sohamw03.mediasearch.data.AppPreferences
import com.sohamw03.mediasearch.data.IndexCatalog
import com.sohamw03.mediasearch.data.UnavailableAssetStore
import com.sohamw03.mediasearch.data.recordBaseAssetId
import com.sohamw03.mediasearch.documents.DOCUMENT_ID_PREFIX
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentIndexMeta
import com.sohamw03.mediasearch.documents.DocumentIndexMetaStore
import com.sohamw03.mediasearch.documents.DocumentLibraryService
import com.sohamw03.mediasearch.documents.DocumentLoadResult
import com.sohamw03.mediasearch.documents.DocumentTextExtractor
import com.sohamw03.mediasearch.documents.SkippedDocumentException
import com.sohamw03.mediasearch.documents.documentFileFromMetadata
import com.sohamw03.mediasearch.embedding.EmbedPart
import com.sohamw03.mediasearch.embedding.OnDeviceEmbedder
import com.sohamw03.mediasearch.photolibrary.DefaultPhotoLibraryService
import com.sohamw03.mediasearch.photolibrary.PhotoLibraryService
import com.sohamw03.mediasearch.retrieval.ModelProvider
import com.sohamw03.mediasearch.retrieval.ParkedRecordStore
import com.sohamw03.mediasearch.sources.SourceMigration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class IndexingProgressUpdate(
  val processedCount: Int = 0,
  val totalCount: Int = 0,
  val recentIndexedIds: List<String> = emptyList(),
  val isInitializing: Boolean = false,
)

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

  private var runReachedLibrary = false
  private val runFailedIds = linkedSetOf<String>()
  private val runFailedReasons = linkedMapOf<String, String>()
  private val runAttemptedIds = linkedSetOf<String>()
  private var runPreviouslyUnavailable: Set<String> = emptySet()
  private val runDocumentMetaUpdates = LinkedHashMap<String, DocumentIndexMeta>()
  private val runMediaFingerprintUpdates = LinkedHashMap<String, String>()
  private val runBaselineRemovals = linkedSetOf<String>()
  private var runCompleted = false
  private var runCompleteFingerprints: Map<String, String>? = null
  private var runToken = 0L
  private var activeVersionId: String? = null
  private var lastFolderLabel: String? = null
  private var lastPreviewItems: List<IndexingPreviewItem> = emptyList()

  init {
    ensureNotificationChannels()
  }

  private fun ensureNotificationChannels() {
    notificationManager.deleteNotificationChannel(LEGACY_NOTIFICATION_CHANNEL_ID)
    val channelName = applicationContext.getString(R.string.notification_channel_name)
    val channelDesc = applicationContext.getString(R.string.notification_channel_desc)
    val foregroundChannel =
      NotificationChannel(
          FOREGROUND_NOTIFICATION_CHANNEL_ID,
          channelName,
          NotificationManager.IMPORTANCE_DEFAULT,
        )
        .apply {
          description = channelDesc
          setSound(null, null)
          enableVibration(false)
        }
    notificationManager.createNotificationChannel(foregroundChannel)
  }

  private fun shouldYieldOrStop(generation: Long): Boolean =
    isStopped || MediaIndexingCoordinator.intentController.shouldStop(generation)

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

      val myGeneration = MediaIndexingCoordinator.intentController.currentGeneration()
      if (myGeneration == 0L && !AppPreferences.indexingPaused(applicationContext)) {
        MediaIndexingCoordinator.intentController.syncDesiredRunning(true)
      }

      val initialSnapshot =
        IndexingProgressSnapshot(
          phase = IndexingPhase.PREPARING,
          runGeneration = myGeneration,
          processed = 0,
          total = 0,
          failed = 0,
          isInitializing = true,
        )
      MediaIndexingCoordinator.clearLiveRunFailures()
      MediaIndexingCoordinator.publishSnapshot(initialSnapshot)

      val foregroundStarted = safeSetForeground(createForegroundInfo(initialSnapshot))
      if (!foregroundStarted && !MediaIndexingCoordinator.isScreenVisible) {
        Log.e(TAG, "Cannot promote indexing to the foreground from the background; stopping")
        MediaIndexingCoordinator.clearActiveSnapshot(myGeneration)
        return@withContext Result.failure()
      }

      val accelerator =
        Accelerator.fromLabel(inputData.getString(KEY_ACCELERATOR))
          ?: ModelProvider.getDefaultAccelerator()
      val maxInputSequenceLength =
        inputData.getInt(KEY_MAX_INPUT_SEQUENCE_LENGTH, ModelProvider.DEFAULT_MAX_INPUT_SEQUENCE_LENGTH)
      val visionTokenBudget =
        inputData.getInt(KEY_VISION_TOKEN_BUDGET, ModelProvider.DEFAULT_VISION_TOKEN_BUDGET)

      val photoService: PhotoLibraryService =
        DefaultPhotoLibraryService(applicationContext, ioDispatcher = ioDispatcher)
      val documentLibraryService =
        DocumentLibraryService(applicationContext, ioDispatcher = ioDispatcher)
      val documentTextExtractor =
        DocumentTextExtractor(applicationContext, ioDispatcher = ioDispatcher)

      MediaIndexingCoordinator.registerWorkerRun {
        val versionId = IndexCatalog.activeVersionId(applicationContext)
        activeVersionId = versionId
        var lastProcessed = 0
        var lastTotal = 0
        var workerResult: Result = Result.success()

        try {
          if (shouldYieldOrStop(myGeneration)) {
            return@registerWorkerRun Result.success()
          }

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
            workerResult = Result.failure()
            return@registerWorkerRun workerResult
          }

          val outcome =
            indexLibrary(
              myGeneration = myGeneration,
              versionId = versionId,
              photoLibraryService = photoService,
              documentLibraryService = documentLibraryService,
              documentTextExtractor = documentTextExtractor,
              embedder = embedder,
            )
          lastProcessed = outcome.processedCount
          lastTotal = outcome.totalCount
          if (outcome.needsContinuation && !shouldYieldOrStop(myGeneration)) {
            enqueue(
              context = applicationContext,
              modelPath = modelPath,
              accelerator = accelerator,
              forceRestart = false,
              maxInputSequenceLength = maxInputSequenceLength,
              visionTokenBudget = visionTokenBudget,
              trigger = TRIGGER_AUTO,
            )
          }
          workerResult
        } catch (e: CancellationException) {
          throw e
        } catch (t: Throwable) {
          Log.e(TAG, "Indexing worker encountered an error: ${t.message}", t)
          workerResult =
            when {
              shouldYieldOrStop(myGeneration) -> Result.success()
              runAttemptCount < MAX_RETRY_ATTEMPTS -> Result.retry()
              else -> Result.failure()
            }
          workerResult
        } finally {
          withContext(NonCancellable) {
            flushRunBookkeeping(versionId)
            MediaIndexingCoordinator.clearLiveRunFailures()
            publishTerminalSnapshot(myGeneration, lastProcessed, lastTotal)
          }
        }
      }
    }

  private data class LibraryOutcome(
    val processedCount: Int,
    val totalCount: Int,
    val needsContinuation: Boolean = false,
  )

  private data class DbPlanInputs(
    val indexedAssetIds: Set<String>,
    val embeddedMeta: Map<String, EmbeddedVectorMeta>,
  )

  private suspend fun indexLibrary(
    myGeneration: Long,
    versionId: String,
    photoLibraryService: PhotoLibraryService,
    documentLibraryService: DocumentLibraryService,
    documentTextExtractor: DocumentTextExtractor,
    embedder: OnDeviceEmbedder,
  ): LibraryOutcome {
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

    val everyMediaId =
      try {
        photoLibraryService.fetchEveryMediaId()
      } catch (e: Exception) {
        if (e is CancellationException) throw e
        Log.w(TAG, "Could not read every MediaStore ID for pruning: ${e.message}", e)
        mediaLibraryReadable = false
        emptyList()
      }

    if (shouldYieldOrStop(myGeneration)) {
      return LibraryOutcome(0, allAssets.size + allDocuments.size)
    }

    val mediaFingerprints = MediaFingerprintStore.read(applicationContext, versionId)
    val documentMeta = DocumentIndexMetaStore.read(applicationContext, versionId)
    val unavailableIds = UnavailableAssetStore.loadIds(applicationContext, versionId)

    val dbInputs =
      MediaIndexingCoordinator.withVectorStore(applicationContext) { service ->
        val indexedRecords = service.fetchRecordIdentifiers()
        var indexedAssetIds: Set<String> =
          indexedRecords.mapTo(HashSet()) { recordBaseAssetId(it) }

        val documentFiles =
          service
            .fetchDocumentMetadata()
            .mapNotNull { (id, metadata) ->
              documentFileFromMetadata(metadata)?.let { id to it }
            }
            .toMap()

        val missingAssetIds =
          missingRecordAssetIds(
            recordIds = indexedRecords,
            mediaIds = everyMediaId.toSet(),
            documentFiles = documentFiles,
            pruneMedia = mediaLibraryReadable && everyMediaId.isNotEmpty(),
          )
        if (missingAssetIds.isNotEmpty()) {
          val removedRecords = service.deleteRecordsForAssets(missingAssetIds)
          if (removedRecords > 0) {
            DocumentIndexMetaStore.remove(applicationContext, missingAssetIds, versionId)
            UnavailableAssetStore.remove(applicationContext, missingAssetIds, versionId)
            MediaFingerprintStore.removeAll(applicationContext, missingAssetIds, versionId)
            Log.d(
              TAG,
              "Pruned $removedRecords record(s) for ${missingAssetIds.size} file(s) deleted outside the app",
            )
          }
          indexedAssetIds = indexedAssetIds - missingAssetIds
        }

        val assetsNeedingMeta = HashSet<String>()
        for (asset in allAssets) {
          if (asset.id in indexedAssetIds && asset.id !in mediaFingerprints) {
            assetsNeedingMeta.add(asset.id)
          }
        }
        for (doc in allDocuments) {
          if (doc.id in indexedAssetIds && doc.id !in documentMeta) {
            assetsNeedingMeta.add(doc.id)
          }
        }

        val embeddedMeta =
          if (assetsNeedingMeta.isEmpty()) {
            emptyMap()
          } else {
            val representativeRecords = HashMap<String, String>(assetsNeedingMeta.size)
            for (recordId in indexedRecords) {
              val base = recordBaseAssetId(recordId)
              if (base in assetsNeedingMeta) {
                representativeRecords.putIfAbsent(base, recordId)
              }
            }
            val rawMeta = service.fetchRecordMetadata(representativeRecords.values)
            buildMap {
              for ((recordId, metaMap) in rawMeta) {
                val base = recordBaseAssetId(recordId)
                put(
                  base,
                  EmbeddedVectorMeta(
                    fingerprint = metaMap["fingerprint"],
                    docLastModified = metaMap["lastModified"]?.toLongOrNull(),
                    docSizeBytes = metaMap["sizeBytes"]?.toLongOrNull(),
                  ),
                )
              }
            }
          }

        DbPlanInputs(indexedAssetIds = indexedAssetIds, embeddedMeta = embeddedMeta)
      }

    if (shouldYieldOrStop(myGeneration)) {
      return LibraryOutcome(0, allAssets.size + allDocuments.size)
    }

    val plan =
      IndexingPlanner.plan(
        mediaCandidates = allAssets.map { MediaCandidate(it.id, it.fingerprint) },
        documentCandidates =
          allDocuments.map { DocumentCandidate(it.id, it.lastModified, it.sizeBytes) },
        indexedAssetIds = dbInputs.indexedAssetIds,
        localMediaFingerprints = mediaFingerprints,
        localDocumentBaselines =
          documentMeta.mapValues {
            DocumentBaseline(it.value.lastModified, it.value.sizeBytes, it.value.skipped)
          },
        embeddedMeta = dbInputs.embeddedMeta,
        unavailableAssetIds = unavailableIds,
      )

    if (plan.adoptedMediaFingerprints.isNotEmpty()) {
      MediaFingerprintStore.writeAll(applicationContext, plan.adoptedMediaFingerprints, versionId)
    }
    if (plan.adoptedDocumentMeta.isNotEmpty()) {
      val adoptedDocs =
        plan.adoptedDocumentMeta.mapValues { (_, baseline) ->
          DocumentIndexMeta(
            lastModified = baseline.lastModified,
            sizeBytes = baseline.sizeBytes,
          )
        }
      DocumentIndexMetaStore.writeAll(applicationContext, adoptedDocs, versionId)
    }
    if (plan.healedUnavailableIds.isNotEmpty()) {
      UnavailableAssetStore.remove(applicationContext, plan.healedUnavailableIds, versionId)
    }

    runPreviouslyUnavailable = plan.activeUnavailableIds
    runReachedLibrary = true

    val pendingItems =
      buildList<Pair<String, Boolean>> {
        for (id in plan.mediaToEmbed) add(id to false)
        for (id in plan.mediaToReplace) add(id to true)
        for (id in plan.documentsToEmbed) add(id to false)
        for (id in plan.documentsToReplace) add(id to true)
      }

    val replaceIds = (plan.mediaToReplace + plan.documentsToReplace).toSet()
    val totalCount = allAssets.size + allDocuments.size
    var processedCount = plan.initialProcessedCount
    val libraryFullyRead = mediaLibraryReadable

    val parkedFingerprints =
      if (!libraryFullyRead) {
        emptyMap()
      } else {
        val parkedIds = ParkedRecordStore.parkedAssetIds(applicationContext, versionId)
        if (parkedIds.isEmpty()) {
          emptyMap()
        } else {
          MediaFingerprintStore.read(applicationContext, versionId).filterKeys {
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
          if (asset.id in replaceIds && asset.id !in runMediaFingerprintUpdates) continue
          put(asset.id, asset.fingerprint)
        }
      }

    if (pendingItems.isEmpty()) {
      if (libraryFullyRead) {
        runCompleted = true
        runCompleteFingerprints = completeFingerprints()
      }
      Log.d(
        TAG,
        "All readable media and documents already indexed; skipping background worker " +
          "(${runPreviouslyUnavailable.size} unreadable file(s) left alone)",
      )
      val doneSnapshot =
        IndexingProgressSnapshot(
          phase = IndexingPhase.RUNNING,
          runGeneration = myGeneration,
          processed = processedCount,
          total = totalCount,
          failed = 0,
          isInitializing = false,
        )
      MediaIndexingCoordinator.publishSnapshot(doneSnapshot)
      return LibraryOutcome(processedCount, totalCount)
    }

    val recentIds = mutableListOf<String>()
    val prepSnapshot =
      IndexingProgressSnapshot(
        phase = IndexingPhase.PREPARING,
        runGeneration = myGeneration,
        processed = processedCount,
        total = totalCount,
        failed = runFailedIds.size,
        isInitializing = true,
      )
    MediaIndexingCoordinator.publishSnapshot(prepSnapshot)
    safeSetForeground(createForegroundInfo(prepSnapshot))

    embedder.initialize()

    if (shouldYieldOrStop(myGeneration)) {
      return LibraryOutcome(processedCount, totalCount)
    }

    Log.d(
      TAG,
      "Background indexing media: $processedCount already indexed or unreadable, " +
        "${pendingItems.size} remaining",
    )

    suspend fun emitProgress(snapshot: IndexingProgressSnapshot) {
      MediaIndexingCoordinator.publishSnapshot(snapshot)
      safeSetForeground(createForegroundInfo(snapshot))
    }

    fun formatFolderLabel(folderKey: String?): String? {
      if (folderKey.isNullOrBlank()) return null
      return folderKey.substringAfter(':').trimEnd('/').ifEmpty { "Internal storage" }
    }

    fun markItemActive(id: String, kind: IndexingPreviewKind, folderKey: String?) {
      lastFolderLabel = formatFolderLabel(folderKey) ?: lastFolderLabel
      lastPreviewItems =
        appendIndexingPreview(lastPreviewItems, id, kind, isActive = true, maxItems = 8)
      MediaIndexingCoordinator.publishSnapshot(
        IndexingProgressSnapshot(
          phase = IndexingPhase.RUNNING,
          runGeneration = myGeneration,
          processed = processedCount,
          total = totalCount,
          failed = runFailedIds.size,
          currentFolderLabel = lastFolderLabel,
          previewItems = lastPreviewItems,
        )
      )
    }

    suspend fun emitItemDone(id: String, kind: IndexingPreviewKind?) {
      if (kind != null) {
        lastPreviewItems =
          appendIndexingPreview(lastPreviewItems, id, kind, isActive = false, maxItems = 8)
      }
      processedCount++
      emitProgress(
        IndexingProgressSnapshot(
          phase = IndexingPhase.RUNNING,
          runGeneration = myGeneration,
          processed = processedCount,
          total = totalCount,
          failed = runFailedIds.size,
          currentFolderLabel = lastFolderLabel,
          previewItems = lastPreviewItems,
        )
      )
    }

    emitProgress(
      IndexingProgressSnapshot(
        phase = IndexingPhase.RUNNING,
        runGeneration = myGeneration,
        processed = processedCount,
        total = totalCount,
        failed = runFailedIds.size,
        isInitializing = false,
      )
    )

    val runStartedAtMs = SystemClock.elapsedRealtime()
    var needsContinuation = false
    val enabledFolderKeys = photoLibraryService.getEnabledFolderKeys()
    for ((id, replaceExisting) in pendingItems) {
      if (shouldYieldOrStop(myGeneration)) {
        Log.d(TAG, "Worker stopped or yielded; saving progress and exiting indexing loop")
        break
      }
      if (SystemClock.elapsedRealtime() - runStartedAtMs >= MAX_RUN_DURATION_MS) {
        Log.i(TAG, "Reached 4-hour chunk limit; scheduling continuation")
        needsContinuation = true
        break
      }
      while (
        MediaIndexingCoordinator.isScrollInProgress ||
          MediaIndexingCoordinator.isForegroundQueryActive
      ) {
        if (shouldYieldOrStop(myGeneration)) break
        delay(50)
      }
      if (shouldYieldOrStop(myGeneration)) break

      var itemKind: IndexingPreviewKind? = null
      try {
        runAttemptedIds.add(id)
        var indexedRecordIds = listOf(id)
        if (id.startsWith(DOCUMENT_ID_PREFIX)) {
          val document = documentById[id]
          if (document == null) {
            recordFailure(id, "No longer in the library (removed or unreadable)")
            emitItemDone(id, null)
            continue
          }
          if (document.sourceUri.isNotBlank() && document.sourceUri !in enabledFolderKeys) {
            emitItemDone(id, null)
            continue
          }
          itemKind = IndexingPreviewKind.DOCUMENT
          markItemActive(id, itemKind, document.sourceUri)
          indexedRecordIds =
            indexDocument(
              myGeneration = myGeneration,
              document = document,
              documentTextExtractor = documentTextExtractor,
              replaceExisting = replaceExisting,
              metaUpdates = runDocumentMetaUpdates,
            )
        } else {
          val asset = assetById[id]
          if (asset == null) {
            recordFailure(id, "No longer in the library (removed or excluded)")
            emitItemDone(id, null)
            continue
          }
          if (
            id in photoLibraryService.getRemovedAssetIdentifiers() ||
              (asset.folderKey != null && asset.folderKey !in enabledFolderKeys)
          ) {
            emitItemDone(id, null)
            continue
          }
          itemKind =
            when {
              asset.isAudio -> IndexingPreviewKind.AUDIO
              asset.isVideo -> IndexingPreviewKind.VIDEO
              else -> IndexingPreviewKind.PHOTO
            }
          markItemActive(id, itemKind, asset.folderKey)
          if (asset.isAudio) {
            if (!embedder.supportsAudio()) {
              recordFailure(id, "The embedding model build on this device cannot embed audio")
              emitItemDone(id, itemKind)
              continue
            }
            if (shouldYieldOrStop(myGeneration)) break
            val audio = photoLibraryService.loadAudioWindows(asset)
            if (shouldYieldOrStop(myGeneration)) break
            if (audio.windows.isEmpty()) {
              recordFailure(id, audio.failureReason ?: "No audible audio could be decoded")
              emitItemDone(id, itemKind)
              continue
            }
            indexedRecordIds =
              MediaIndexingCoordinator.withVectorStore(applicationContext) { service ->
                service.addAudioWindowRecords(
                  assetId = id,
                  windows = audio.windows,
                  metadata =
                    mapOf(
                      "displayName" to asset.displayName,
                      "locationName" to "",
                      "isVideo" to "false",
                      "isAudio" to "true",
                    ),
                  fingerprint = asset.fingerprint,
                  replaceExisting = replaceExisting,
                )
              }
            if (shouldYieldOrStop(myGeneration)) {
              runMediaFingerprintUpdates[asset.id] = asset.fingerprint
              break
            }
          } else {
            if (shouldYieldOrStop(myGeneration)) break
            val imageDataList = photoLibraryService.loadKeyframeImages(asset, targetDimension = 1024)
            if (shouldYieldOrStop(myGeneration)) break
            if (imageDataList.isEmpty()) {
              recordFailure(id, "No readable frames could be extracted")
              emitItemDone(id, itemKind)
              continue
            }
            MediaIndexingCoordinator.withVectorStore(applicationContext) { service ->
              service.addRecord(
                id = id,
                imageDataList = imageDataList,
                metadata =
                  mapOf(
                    "displayName" to asset.displayName,
                    "locationName" to "",
                    "isVideo" to asset.isVideo.toString(),
                  ),
                fingerprint = asset.fingerprint,
                replaceExisting = replaceExisting,
              )
            }
            if (shouldYieldOrStop(myGeneration)) {
              runMediaFingerprintUpdates[asset.id] = asset.fingerprint
              break
            }
          }
          runMediaFingerprintUpdates[asset.id] = asset.fingerprint
        }

        recentIds.addAll(indexedRecordIds)
        val overflow = recentIds.size - MAX_RECENT_INDEXED_IDS
        if (overflow > 0) {
          recentIds.subList(0, overflow).clear()
        }
        emitItemDone(id, itemKind)
      } catch (e: CancellationException) {
        throw e
      } catch (e: SkippedDocumentException) {
        Log.d(TAG, "Skipping $id: ${e.message}")
        if (replaceExisting) {
          MediaIndexingCoordinator.withVectorStore(applicationContext) { service ->
            service.deleteRecordsForAssets(setOf(id))
          }
        }
        documentById[id]?.let { doc ->
          val skippedMeta =
            DocumentIndexMeta(
              lastModified = doc.lastModified,
              sizeBytes = doc.sizeBytes,
              skipped = true,
            )
          runDocumentMetaUpdates[doc.id] = skippedMeta
          if (currentRunToken(applicationContext) == runToken) {
            DocumentIndexMetaStore.write(applicationContext, doc.id, skippedMeta, versionId)
          }
        }
        emitItemDone(id, itemKind)
      } catch (t: Throwable) {
        val reason = "${t.javaClass.simpleName}: ${t.message}"
        Log.w(TAG, "*** Failed to index $id: $reason", t)
        recordFailure(id, reason)
        emitItemDone(id, itemKind)
      }

      delay(
        if (MediaIndexingCoordinator.isScreenVisible) FOREGROUND_ITEM_DELAY_MS
        else BACKGROUND_ITEM_DELAY_MS
      )
    }

    if (!needsContinuation && !shouldYieldOrStop(myGeneration) && libraryFullyRead) {
      runCompleted = true
      runCompleteFingerprints = completeFingerprints()
    }
    return LibraryOutcome(processedCount, totalCount, needsContinuation)
  }

  private suspend fun indexDocument(
    myGeneration: Long,
    document: DocumentAsset,
    documentTextExtractor: DocumentTextExtractor,
    replaceExisting: Boolean,
    metaUpdates: MutableMap<String, DocumentIndexMeta>,
  ): List<String> {
    if (shouldYieldOrStop(myGeneration)) throw CancellationException("Indexing stopped")
    val extraction = documentTextExtractor.extract(document)
    if (shouldYieldOrStop(myGeneration)) throw CancellationException("Indexing stopped")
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
    val recordIds = ArrayList<String>(groups.size)
    for ((index, parts) in groups.withIndex()) {
      if (shouldYieldOrStop(myGeneration)) throw CancellationException("Indexing stopped")
      val id = "${document.id}_part_$index"
      MediaIndexingCoordinator.withVectorStore(applicationContext) { service ->
        service.addMultimodalRecord(
          id = id,
          parts = parts,
          metadata = metadata,
          replaceExisting = replaceExisting && index == 0,
        )
      }
      recordIds += id
      if (shouldYieldOrStop(myGeneration)) throw CancellationException("Indexing stopped")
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

  private fun documentRecordGroups(parts: List<EmbedPart>): List<List<EmbedPart>> {
    if (parts.isEmpty()) return emptyList()
    val groups = parts.drop(1).map { listOf(it) }.toMutableList()
    if (groups.isEmpty()) groups += listOf(parts.first()) else groups[0] = listOf(parts.first()) + groups[0]
    if (groups.size <= MAX_DOCUMENT_RECORDS) return groups
    val capped = groups.take(MAX_DOCUMENT_RECORDS - 1).toMutableList()
    capped += groups.drop(MAX_DOCUMENT_RECORDS - 1).flatten()
    return capped
  }

  private fun flushRunBookkeeping(versionId: String) {
    if (!runReachedLibrary) return
    if (currentRunToken(applicationContext) != runToken) {
      Log.d(TAG, "Skipping bookkeeping flush from a superseded indexing run")
      return
    }
    if (runBaselineRemovals.isNotEmpty()) {
      MediaFingerprintStore.removeAll(applicationContext, runBaselineRemovals, versionId)
      DocumentIndexMetaStore.remove(applicationContext, runBaselineRemovals, versionId)
    }
    if (runDocumentMetaUpdates.isNotEmpty()) {
      DocumentIndexMetaStore.writeAll(applicationContext, runDocumentMetaUpdates, versionId)
    }
    if (runCompleted) {
      runCompleteFingerprints?.let { MediaFingerprintStore.write(applicationContext, it, versionId) }
    } else if (runMediaFingerprintUpdates.isNotEmpty()) {
      MediaFingerprintStore.writeAll(applicationContext, runMediaFingerprintUpdates, versionId)
    }
    val current = UnavailableAssetStore.load(applicationContext, versionId)
    val remainingIds = (current.ids - runAttemptedIds) + runFailedIds
    val remainingReasons =
      buildMap {
        for (id in remainingIds) {
          val reason = runFailedReasons[id] ?: current.reasons[id]
          if (reason != null) put(id, reason)
        }
      }
    UnavailableAssetStore.save(applicationContext, remainingIds, remainingReasons, versionId)
  }

  private fun publishTerminalSnapshot(generation: Long, processed: Int, total: Int) {
    val controller = MediaIndexingCoordinator.intentController
    val phase =
      when {
        controller.isMaintenanceActive() -> IndexingPhase.MAINTENANCE
        AppPreferences.indexingPaused(applicationContext) || !controller.desiredRunning ->
          IndexingPhase.PAUSED
        else -> IndexingPhase.IDLE
      }
    val preservePreview = phase == IndexingPhase.PAUSED
    MediaIndexingCoordinator.publishSnapshot(
      IndexingProgressSnapshot(
        phase = phase,
        runGeneration = generation,
        processed = processed,
        total = total,
        failed = runFailedIds.size,
        isInitializing = false,
        currentFolderLabel = if (preservePreview) lastFolderLabel else null,
        previewItems =
          if (preservePreview) {
            lastPreviewItems.map { if (it.isActive) it.copy(isActive = false) else it }
          } else {
            emptyList()
          },
      )
    )
  }

  private fun recordFailure(id: String, reason: String) {
    val trimmed = reason.take(MAX_FAILURE_REASON_CHARS)
    runFailedIds.add(id)
    runFailedReasons[id] = trimmed
    runBaselineRemovals.add(id)
    if (currentRunToken(applicationContext) == runToken) {
      MediaIndexingCoordinator.recordLiveFailure(id, trimmed)
    }
  }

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

  private fun createForegroundInfo(snapshot: IndexingProgressSnapshot): ForegroundInfo {
    val title = applicationContext.getString(R.string.app_name)
    val isIndeterminate = snapshot.isInitializing || snapshot.total == 0
    val pct = if (!isIndeterminate) (snapshot.processed * 100) / snapshot.total else 0
    val contentText =
      if (snapshot.isInitializing) {
        applicationContext.getString(R.string.indexing_initializing_model)
      } else if (isIndeterminate) {
        applicationContext.getString(R.string.indexing_preparing)
      } else {
        applicationContext.getString(
          R.string.indexing_progress,
          snapshot.processed,
          snapshot.total,
          pct,
        )
      }

    val contentIntent =
      PendingIntent.getActivity(
        applicationContext,
        0,
        Intent(applicationContext, MainActivity::class.java)
          .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

    val builder =
      NotificationCompat.Builder(applicationContext, FOREGROUND_NOTIFICATION_CHANNEL_ID)
        .setContentTitle(title)
        .setContentText(contentText)
        .setContentIntent(contentIntent)
        .setSmallIcon(R.drawable.ic_notification)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setPriority(NotificationCompat.PRIORITY_DEFAULT)
        .setCategory(NotificationCompat.CATEGORY_PROGRESS)

    if (Build.VERSION.SDK_INT >= 36) {
      val shortText = if (snapshot.isInitializing || isIndeterminate) "Indexing" else "$pct%"
      val progressStyle = NotificationCompat.ProgressStyle()
      if (!isIndeterminate) {
        progressStyle.setProgress(pct)
      }
      builder
        .setStyle(progressStyle)
        .setRequestPromotedOngoing(true)
        .setShortCriticalText(shortText)
    } else {
      builder.setProgress(snapshot.total, snapshot.processed, isIndeterminate)
    }

    return ForegroundInfo(
      notificationId,
      builder.build(),
      ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
    )
  }

  companion object {
    private const val TAG = "MediaIndexingWork"
    private const val MAX_RECENT_INDEXED_IDS = 64
    private const val MAX_DOCUMENT_RECORDS = 40

    const val KEY_MODEL_PATH = "key_media_indexing_model_path"
    const val KEY_ACCELERATOR = "key_media_indexing_accelerator"
    const val KEY_MAX_INPUT_SEQUENCE_LENGTH = "key_media_indexing_max_input_sequence_length"
    const val KEY_VISION_TOKEN_BUDGET = "key_media_indexing_vision_token_budget"
    const val KEY_TRIGGER = "key_media_indexing_trigger"
    const val KEY_RUN_TOKEN = "key_media_indexing_run_token"

    const val TRIGGER_AUTO = "auto"
    const val TRIGGER_REBUILD = "rebuild"
    const val TRIGGER_RESUME = "resume"
    const val TRIGGER_FOLDERS = "folders"
    const val TRIGGER_DOCUMENTS = "documents"
    const val TRIGGER_RETRY = "retry"

    private const val FOREGROUND_ITEM_DELAY_MS = 20L
    private const val BACKGROUND_ITEM_DELAY_MS = 100L

    private const val PREFS_NAME = "media_search_indexing_prefs"
    private const val KEY_CURRENT_RUN_TOKEN = "current_run_token"
    private const val MAX_FAILURE_REASON_CHARS = 200

    fun unavailableAssetIds(context: Context): Set<String> =
      UnavailableAssetStore.loadIds(context)

    fun clearUnavailableIds(context: Context) {
      UnavailableAssetStore.clear(context)
    }

    fun forgetUnavailableIds(context: Context, ids: Set<String>) {
      UnavailableAssetStore.remove(context, ids)
    }

    fun unavailableAssetReasons(context: Context): Map<String, String> =
      UnavailableAssetStore.loadReasons(context)

    private const val MAX_RETRY_ATTEMPTS = 3
    private const val MAX_RUN_DURATION_MS = 4L * 60L * 60L * 1000L
    private const val FOREGROUND_NOTIFICATION_CHANNEL_ID = "media_indexing_progress"
    private const val LEGACY_NOTIFICATION_CHANNEL_ID = "media_indexing_foreground"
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
        add(KEY_RUN_TOKEN to if (forceRestart) bumpRunToken(context) else currentRunToken(context))
      }
      val constraints =
        Constraints.Builder()
          .setRequiresStorageNotLow(true)
          .setRequiresBatteryNotLow(trigger == TRIGGER_AUTO)
          .build()
      val workRequest =
        OneTimeWorkRequestBuilder<MediaIndexingWorker>()
          .setInputData(workDataOf(*dataPairs.toTypedArray()))
          .setConstraints(constraints)
          .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
          .addTag(UNIQUE_WORK_NAME)
          .build()

      val policy =
        if (forceRestart) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
      WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK_NAME, policy, workRequest)
    }

    fun currentRunToken(context: Context): Long =
      context
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        .getLong(KEY_CURRENT_RUN_TOKEN, 0L)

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
      }
    }
  }
}
