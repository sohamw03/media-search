package com.sohamw03.mediasearch.indexing

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class IndexingPhase {
  IDLE,
  PREPARING,
  RUNNING,
  PAUSED,
  MAINTENANCE,
}

enum class IndexingPreviewKind {
  PHOTO,
  VIDEO,
  AUDIO,
  DOCUMENT,
}

data class IndexingPreviewItem(
  val id: String,
  val kind: IndexingPreviewKind,
  val isActive: Boolean = false,
)

data class IndexingProgressSnapshot(
  val phase: IndexingPhase,
  val runGeneration: Long,
  val processed: Int,
  val total: Int,
  val failed: Int,
  val isInitializing: Boolean = false,
  val currentFolderLabel: String? = null,
  val previewItems: List<IndexingPreviewItem> = emptyList(),
)

fun appendIndexingPreview(
  current: List<IndexingPreviewItem>,
  nextId: String,
  kind: IndexingPreviewKind,
  isActive: Boolean,
  maxItems: Int = 8,
): List<IndexingPreviewItem> {
  if (maxItems <= 0) return emptyList()
  val updated =
    current
      .asSequence()
      .filter { it.id != nextId }
      .map { if (it.isActive) it.copy(isActive = false) else it }
      .toMutableList()
  updated.add(IndexingPreviewItem(id = nextId, kind = kind, isActive = isActive))
  return if (updated.size > maxItems) updated.takeLast(maxItems) else updated
}

class IndexingIntentController(initialDesiredRunning: Boolean = false) {
  @Volatile var desiredRunning: Boolean = initialDesiredRunning
    private set

  val runGeneration = AtomicLong(0L)
  val cancelRequested = AtomicBoolean(!initialDesiredRunning)
  private val maintenanceDepth = AtomicInteger(0)

  fun currentGeneration(): Long = runGeneration.get()

  fun isMaintenanceActive(): Boolean = maintenanceDepth.get() > 0

  fun syncDesiredRunning(running: Boolean) {
    desiredRunning = running
    cancelRequested.set(!running || maintenanceDepth.get() > 0)
  }

  fun requestPause(): Long {
    desiredRunning = false
    cancelRequested.set(true)
    return runGeneration.incrementAndGet()
  }

  fun requestResume(): Long {
    desiredRunning = true
    cancelRequested.set(maintenanceDepth.get() > 0)
    return runGeneration.incrementAndGet()
  }

  fun beginMaintenance(): Long {
    maintenanceDepth.incrementAndGet()
    cancelRequested.set(true)
    return runGeneration.incrementAndGet()
  }

  fun endMaintenance() {
    val remaining =
      maintenanceDepth.updateAndGet { current ->
        if (current > 0) current - 1 else 0
      }
    if (remaining == 0) {
      cancelRequested.set(!desiredRunning)
    }
  }

  fun shouldStop(generation: Long): Boolean =
    cancelRequested.get() ||
      !desiredRunning ||
      maintenanceDepth.get() > 0 ||
      runGeneration.get() != generation
}

data class IndexingDisplayState(
  val phase: IndexingPhase,
  val processed: Int,
  val total: Int,
  val failed: Int,
  val isPreparing: Boolean = false,
  val isInitializing: Boolean = false,
  val currentFolderLabel: String? = null,
  val previewItems: List<IndexingPreviewItem> = emptyList(),
) {
  val isRunning: Boolean
    get() = phase == IndexingPhase.RUNNING || phase == IndexingPhase.PREPARING

  val isPaused: Boolean
    get() = phase == IndexingPhase.PAUSED

  val isMaintenance: Boolean
    get() = phase == IndexingPhase.MAINTENANCE

  val progressFraction: Float
    get() = if (total > 0) (processed.toFloat() / total).coerceIn(0f, 1f) else 0f

  val percent: Int
    get() = if (total > 0) ((processed * 100f) / total).toInt().coerceIn(0, 100) else 0
}

fun computeIndexingDisplayState(
  snapshot: IndexingProgressSnapshot?,
  indexedCount: Int,
  unavailableCount: Int,
  libraryTotal: Int,
  isPaused: Boolean,
  isMaintenance: Boolean = false,
): IndexingDisplayState {
  val safeTotal = libraryTotal.coerceAtLeast(0)
  val safeSettled = (indexedCount + unavailableCount).coerceIn(0, safeTotal)
  val safeUnavailable = unavailableCount.coerceIn(0, safeTotal)

  if (isMaintenance || snapshot?.phase == IndexingPhase.MAINTENANCE) {
    return IndexingDisplayState(
      phase = IndexingPhase.MAINTENANCE,
      processed = safeSettled,
      total = safeTotal,
      failed = safeUnavailable,
    )
  }

  if (isPaused) {
    return IndexingDisplayState(
      phase = IndexingPhase.PAUSED,
      processed = safeSettled,
      total = safeTotal,
      failed = safeUnavailable,
      currentFolderLabel = snapshot?.currentFolderLabel,
      previewItems = snapshot?.previewItems.orEmpty(),
    )
  }

  return when (snapshot?.phase) {
    IndexingPhase.RUNNING -> {
      val total = snapshot.total.coerceAtLeast(0)
      val processed = snapshot.processed.coerceIn(0, total)
      val failed = snapshot.failed.coerceIn(0, processed)
      IndexingDisplayState(
        phase = IndexingPhase.RUNNING,
        processed = processed,
        total = total,
        failed = failed,
        isInitializing = snapshot.isInitializing,
        currentFolderLabel = snapshot.currentFolderLabel,
        previewItems = snapshot.previewItems,
      )
    }
    IndexingPhase.PREPARING ->
      IndexingDisplayState(
        phase = IndexingPhase.PREPARING,
        processed = safeSettled,
        total = safeTotal,
        failed = safeUnavailable,
        isPreparing = true,
        isInitializing = snapshot.isInitializing,
        currentFolderLabel = snapshot.currentFolderLabel,
        previewItems = snapshot.previewItems,
      )
    IndexingPhase.PAUSED ->
      IndexingDisplayState(
        phase = IndexingPhase.PAUSED,
        processed = safeSettled,
        total = safeTotal,
        failed = safeUnavailable,
        currentFolderLabel = snapshot.currentFolderLabel,
        previewItems = snapshot.previewItems,
      )
    IndexingPhase.IDLE,
    IndexingPhase.MAINTENANCE,
    null ->
      IndexingDisplayState(
        phase = IndexingPhase.IDLE,
        processed = safeSettled,
        total = safeTotal,
        failed = safeUnavailable,
      )
  }
}
