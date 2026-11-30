package com.sohamw03.mediasearch.indexing

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.sohamw03.mediasearch.retrieval.ModelProvider
import com.sohamw03.mediasearch.retrieval.SemanticRetrievalService
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

object MediaIndexingCoordinator {
  @Volatile var isScrollInProgress: Boolean = false
  @Volatile var isScreenVisible: Boolean = false
  @Volatile var isForegroundQueryActive: Boolean = false

  val intentController = IndexingIntentController()

  private val _progressSnapshot = MutableStateFlow<IndexingProgressSnapshot?>(null)
  val progressSnapshot: StateFlow<IndexingProgressSnapshot?> = _progressSnapshot.asStateFlow()

  private val activeWorkerCount = AtomicInteger(0)
  private val workerLock = Any()
  private var workerIdleSignal: CompletableDeferred<Unit>? = null

  val isWorkerActive: Boolean
    get() = activeWorkerCount.get() > 0

  @Volatile private var gateContext: Context? = null
  private val mirrorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  @Volatile private var mirrorJob: Job? = null

  private val _indexedIds = MutableStateFlow<Set<String>>(emptySet())
  val indexedIds: StateFlow<Set<String>> = _indexedIds.asStateFlow()

  private val _isIndexLoaded = MutableStateFlow(false)
  val isIndexLoaded: StateFlow<Boolean> = _isIndexLoaded.asStateFlow()

  private val _isIndexCorrupt = MutableStateFlow(false)
  val isIndexCorrupt: StateFlow<Boolean> = _isIndexCorrupt.asStateFlow()

  private val _isMemoryIndexCapped = MutableStateFlow(false)
  val isMemoryIndexCapped: StateFlow<Boolean> = _isMemoryIndexCapped.asStateFlow()

  private val liveRunFailures = ConcurrentHashMap<String, String>()

  fun recordLiveFailure(id: String, reason: String) {
    liveRunFailures[id] = reason
  }

  fun clearLiveRunFailures() {
    liveRunFailures.clear()
  }

  fun liveRunFailuresSnapshot(): Map<String, String> =
    if (liveRunFailures.isEmpty()) emptyMap() else HashMap(liveRunFailures)

  private val vectorStoreGate =
    ExclusiveResourceGate<SemanticRetrievalService>(
      openResource = {
        val ctx = checkNotNull(gateContext) { "Vector store gate requires an application context" }
        withContext(Dispatchers.IO) {
          ensureRecordIdIndex(ctx)
          val service = ModelProvider.createRetrievalService(ctx)
          startMirroring(service)
          service
        }
      },
      closeResource = { service ->
        stopMirroring()
        service.close()
      },
    )

  private fun startMirroring(service: SemanticRetrievalService) {
    mirrorJob?.cancel()
    _indexedIds.value = service.indexedIds.value
    _isIndexLoaded.value = service.isIndexLoaded.value
    _isIndexCorrupt.value = service.isIndexCorrupt.value
    _isMemoryIndexCapped.value = service.isMemoryIndexCapped.value
    mirrorJob =
      mirrorScope.launch {
        launch { service.indexedIds.collect { _indexedIds.value = it } }
        launch { service.isIndexLoaded.collect { _isIndexLoaded.value = it } }
        launch { service.isIndexCorrupt.collect { _isIndexCorrupt.value = it } }
        launch { service.isMemoryIndexCapped.collect { _isMemoryIndexCapped.value = it } }
      }
  }

  private fun stopMirroring() {
    mirrorJob?.cancel()
    mirrorJob = null
    _isIndexLoaded.value = false
    _isIndexCorrupt.value = false
    _isMemoryIndexCapped.value = false
  }

  val isMaintenanceActive: StateFlow<Boolean> = vectorStoreGate.isExclusiveActive

  fun publishSnapshot(snapshot: IndexingProgressSnapshot) {
    _progressSnapshot.value = snapshot
  }

  fun clearActiveSnapshot(expectedGeneration: Long? = null) {
    if (expectedGeneration == null || _progressSnapshot.value?.runGeneration == expectedGeneration) {
      _progressSnapshot.value = null
    }
  }

  suspend fun <R> registerWorkerRun(block: suspend () -> R): R {
    activeWorkerCount.incrementAndGet()
    try {
      return block()
    } finally {
      val idleSignal =
        synchronized(workerLock) {
          if (activeWorkerCount.decrementAndGet() == 0) {
            workerIdleSignal.also { workerIdleSignal = null }
          } else {
            null
          }
        }
      idleSignal?.complete(Unit)
    }
  }

  suspend fun awaitWorkerIdle(timeoutMs: Long = 30_000L) {
    val completed =
      withTimeoutOrNull(timeoutMs) {
        while (true) {
          val signal =
            synchronized(workerLock) {
              if (activeWorkerCount.get() == 0) {
                null
              } else {
                workerIdleSignal ?: CompletableDeferred<Unit>().also { workerIdleSignal = it }
              }
            } ?: return@withTimeoutOrNull true
          signal.await()
        }
      }
    if (completed != true) {
      throw IllegalStateException("Timed out waiting for indexing to pause")
    }
  }

  suspend fun <R> withVectorStore(
    context: Context,
    block: suspend (SemanticRetrievalService) -> R,
  ): R {
    gateContext = context.applicationContext
    return vectorStoreGate.withShared(block)
  }

  suspend fun <R> withExclusiveRawSqlite(
    context: Context,
    block: suspend () -> R,
  ): R {
    gateContext = context.applicationContext
    intentController.beginMaintenance()
    try {
      return vectorStoreGate.withExclusiveClosed(
        onBeforeClose = { awaitWorkerIdle() },
        block = block,
      )
    } finally {
      intentController.endMaintenance()
    }
  }

  suspend fun closeVectorStore() {
    vectorStoreGate.closeIfOpen()
  }

  private fun ensureRecordIdIndex(context: Context) {
    val dbFile = File(ModelProvider.databasePath(context))
    if (!dbFile.exists()) return
    runCatching {
      SQLiteDatabase.openDatabase(
          dbFile.absolutePath,
          null,
          SQLiteDatabase.OPEN_READWRITE,
        )
        .use { db ->
          db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_rag_vector_store_record_id ON rag_vector_store(record_id)"
          )
        }
    }
  }
}
