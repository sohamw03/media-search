package com.sohamw03.mediasearch.indexing

import java.util.concurrent.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ExclusiveResourceGate<T>(
  private val openResource: suspend () -> T,
  private val closeResource: suspend (T) -> Unit,
) {
  private val stateLock = Any()
  private val openMutex = Mutex()
  private val exclusiveMutex = Mutex()

  private var activeSharedCount = 0
  private var exclusivePendingOrActive = false
  private var sharedCanEnterSignal: CompletableDeferred<Unit>? = null
  private var allSharedDrainedSignal: CompletableDeferred<Unit>? = null
  private var resource: T? = null

  private val _isExclusiveActive = MutableStateFlow(false)
  val isExclusiveActive: StateFlow<Boolean> = _isExclusiveActive.asStateFlow()

  val isOpen: Boolean
    get() = synchronized(stateLock) { resource != null }

  suspend fun <R> withShared(block: suspend (T) -> R): R {
    while (true) {
      val waitSignal =
        synchronized(stateLock) {
          if (!exclusivePendingOrActive) {
            activeSharedCount++
            null
          } else {
            sharedCanEnterSignal ?: CompletableDeferred<Unit>().also { sharedCanEnterSignal = it }
          }
        }
      if (waitSignal == null) break
      waitSignal.await()
    }
    try {
      val current = ensureOpen()
      return block(current)
    } finally {
      val drainedSignal =
        synchronized(stateLock) {
          activeSharedCount--
          if (activeSharedCount == 0) {
            allSharedDrainedSignal.also { allSharedDrainedSignal = null }
          } else {
            null
          }
        }
      drainedSignal?.complete(Unit)
    }
  }

  suspend fun <R> withExclusiveClosed(
    onBeforeClose: suspend () -> Unit = {},
    block: suspend () -> R,
  ): R {
    return exclusiveMutex.withLock {
      _isExclusiveActive.value = true
      var enterSignal: CompletableDeferred<Unit>? = null
      try {
        onBeforeClose()
        enterSignal =
          synchronized(stateLock) {
            exclusivePendingOrActive = true
            sharedCanEnterSignal ?: CompletableDeferred<Unit>().also { sharedCanEnterSignal = it }
          }
        awaitSharedDrained()
        closeResourceLocked()
        block()
      } finally {
        if (enterSignal != null) {
          synchronized(stateLock) {
            exclusivePendingOrActive = false
            sharedCanEnterSignal = null
          }
          enterSignal.complete(Unit)
        }
        _isExclusiveActive.value = false
      }
    }
  }

  suspend fun closeIfOpen() {
    exclusiveMutex.withLock {
      val shouldWait = synchronized(stateLock) { resource != null || activeSharedCount > 0 }
      if (!shouldWait) return@withLock
      val enterSignal =
        synchronized(stateLock) {
          exclusivePendingOrActive = true
          sharedCanEnterSignal ?: CompletableDeferred<Unit>().also { sharedCanEnterSignal = it }
        }
      try {
        awaitSharedDrained()
        closeResourceLocked()
      } finally {
        synchronized(stateLock) {
          exclusivePendingOrActive = false
          sharedCanEnterSignal = null
        }
        enterSignal.complete(Unit)
      }
    }
  }

  private suspend fun ensureOpen(): T {
    synchronized(stateLock) { resource }?.let { return it }
    return openMutex.withLock {
      synchronized(stateLock) { resource }?.let { return@withLock it }
      val opened = openResource()
      synchronized(stateLock) { resource = opened }
      opened
    }
  }

  private suspend fun awaitSharedDrained() {
    while (true) {
      val signal =
        synchronized(stateLock) {
          if (activeSharedCount == 0) {
            null
          } else {
            allSharedDrainedSignal
              ?: CompletableDeferred<Unit>().also { allSharedDrainedSignal = it }
          }
        } ?: return
      signal.await()
    }
  }

  private suspend fun closeResourceLocked() {
    val toClose = synchronized(stateLock) { resource.also { resource = null } } ?: return
    withContext(NonCancellable) {
      try {
        closeResource(toClose)
      } catch (e: CancellationException) {
        throw e
      }
    }
  }
}
