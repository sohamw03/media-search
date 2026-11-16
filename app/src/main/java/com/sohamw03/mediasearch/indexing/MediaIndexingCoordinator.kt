package com.sohamw03.mediasearch.indexing

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Coordinates indexing throughput with user interaction state and serializes active worker
 * database ownership against index maintenance operations.
 */
object MediaIndexingCoordinator {
  /** Indicates whether the gallery or search results grid is actively scrolling. */
  @Volatile var isScrollInProgress: Boolean = false

  /** Indicates whether the main screen is currently in the foreground. */
  @Volatile var isScreenVisible: Boolean = false

  /**
   * True while a foreground search is waiting on the shared embedder. Background embedding pauses
   * on this so a typed query does not queue behind an entire document or audio track.
   */
  @Volatile var isForegroundQueryActive: Boolean = false

  private val databaseMutex = Mutex()

  /** True while a [MediaIndexingWorker] holds an open retrieval service / vector database handle. */
  @Volatile var isWorkerActive: Boolean = false
    private set

  /**
   * Serializes the active worker's database handle lifetime so index maintenance can wait until
   * a cancelled worker has finished closing its vector store.
   */
  suspend fun <T> withActiveWorker(block: suspend () -> T): T =
    databaseMutex.withLock {
      isWorkerActive = true
      try {
        block()
      } finally {
        isWorkerActive = false
      }
    }

  /**
   * Holds the same database lock as [withActiveWorker] for the duration of an index maintenance
   * operation (import, switch, export, delete, model removal). A worker that starts while the lock
   * is held blocks here and then sees its cancellation before opening the database.
   */
  suspend fun <T> withExclusiveDatabase(block: suspend () -> T): T =
    databaseMutex.withLock { block() }

  /**
   * Runs [block] only when no worker or maintenance pass owns the database, and never queues
   * behind one. Used for opportunistic maintenance (for example dropping vectors of files deleted
   * outside the app): a background indexing run of several minutes must not make the caller wait,
   * and the worker performs the same reconciliation itself when it runs.
   *
   * Returns null when the database was busy.
   */
  suspend fun <T> withDatabaseIfIdle(block: suspend () -> T): T? =
    if (databaseMutex.tryLock()) {
      try {
        block()
      } finally {
        databaseMutex.unlock()
      }
    } else {
      null
    }
}
