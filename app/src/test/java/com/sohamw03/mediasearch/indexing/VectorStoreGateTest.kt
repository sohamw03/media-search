package com.sohamw03.mediasearch.indexing

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VectorStoreGateTest {

  @Test
  fun `withExclusiveClosed waits for all in-flight withShared callers before closing`() = runTest {
    val openCount = AtomicInteger(0)
    val closeCount = AtomicInteger(0)
    val gate =
      ExclusiveResourceGate(
        openResource = { "res-${openCount.incrementAndGet()}" },
        closeResource = { closeCount.incrementAndGet() },
      )

    val shared1Entered = CompletableDeferred<Unit>()
    val shared2Entered = CompletableDeferred<Unit>()
    val releaseShared = CompletableDeferred<Unit>()
    val exclusiveFinished = CompletableDeferred<Unit>()

    val j1 =
      launch {
        gate.withShared {
          shared1Entered.complete(Unit)
          releaseShared.await()
        }
      }
    val j2 =
      launch {
        gate.withShared {
          shared2Entered.complete(Unit)
          releaseShared.await()
        }
      }

    shared1Entered.await()
    shared2Entered.await()

    val exclusiveJob =
      launch {
        gate.withExclusiveClosed {
          assertEquals(1, closeCount.get())
        }
        exclusiveFinished.complete(Unit)
      }

    runCurrent()
    assertTrue(gate.isExclusiveActive.value)
    assertEquals(0, closeCount.get())
    assertFalse(exclusiveFinished.isCompleted)

    releaseShared.complete(Unit)
    advanceUntilIdle()

    j1.join()
    j2.join()
    exclusiveJob.join()
    assertEquals(1, closeCount.get())
    assertFalse(gate.isExclusiveActive.value)
    assertFalse(gate.isOpen)
  }

  @Test
  fun `new withShared callers block during withExclusiveClosed and reopen fresh resource after`() =
    runTest {
      val openCount = AtomicInteger(0)
      val closeCount = AtomicInteger(0)
      val gate =
        ExclusiveResourceGate(
          openResource = { "res-${openCount.incrementAndGet()}" },
          closeResource = { closeCount.incrementAndGet() },
        )

      assertEquals("res-1", gate.withShared { it })

      val exclusiveEntered = CompletableDeferred<Unit>()
      val releaseExclusive = CompletableDeferred<Unit>()
      var observedAfterExclusive: String? = null

      val exclusiveJob =
        launch {
          gate.withExclusiveClosed {
            exclusiveEntered.complete(Unit)
            releaseExclusive.await()
          }
        }
      exclusiveEntered.await()

      val blockedShared =
        launch {
          observedAfterExclusive = gate.withShared { it }
        }

      runCurrent()
      assertEquals(1, openCount.get())
      assertEquals(1, closeCount.get())
      assertEquals(null, observedAfterExclusive)

      releaseExclusive.complete(Unit)
      advanceUntilIdle()

      exclusiveJob.join()
      blockedShared.join()
      assertEquals(2, openCount.get())
      assertEquals("res-2", observedAfterExclusive)
    }

  @Test
  fun `concurrent stress test never overlaps exclusive close or block with active shared callers`() =
    runTest {
      withContext(Dispatchers.Default) {
        val openCount = AtomicInteger(0)
        val closeCount = AtomicInteger(0)
        val activeShared = AtomicInteger(0)
        val activeExclusive = AtomicInteger(0)
        val overlapDetected = AtomicBoolean(false)

        val gate =
          ExclusiveResourceGate(
            openResource = { "res-${openCount.incrementAndGet()}" },
            closeResource = {
              if (activeShared.get() != 0) overlapDetected.set(true)
              closeCount.incrementAndGet()
            },
          )

        coroutineScope {
          repeat(16) {
            launch {
              repeat(40) {
                gate.withShared {
                  activeShared.incrementAndGet()
                  if (activeExclusive.get() != 0) overlapDetected.set(true)
                  delay(1)
                  if (activeExclusive.get() != 0) overlapDetected.set(true)
                  activeShared.decrementAndGet()
                }
              }
            }
          }

          repeat(4) {
            launch {
              repeat(12) {
                gate.withExclusiveClosed {
                  activeExclusive.incrementAndGet()
                  if (activeShared.get() != 0) overlapDetected.set(true)
                  delay(2)
                  if (activeShared.get() != 0) overlapDetected.set(true)
                  activeExclusive.decrementAndGet()
                }
              }
            }
          }
        }

        assertFalse("Exclusive and shared execution overlapped", overlapDetected.get())
        assertTrue(openCount.get() > 0)
        assertTrue(closeCount.get() > 0)
        assertEquals(0, activeShared.get())
        assertEquals(0, activeExclusive.get())
      }
    }

  @Test
  fun `withExclusiveClosed does not deadlock when onBeforeClose waits for worker using withShared`() =
    runTest {
      val gate =
        ExclusiveResourceGate(
          openResource = { "res" },
          closeResource = {},
        )
      val workerEntered = CompletableDeferred<Unit>()
      val workerCanProceed = CompletableDeferred<Unit>()
      val workerDone = CompletableDeferred<Unit>()

      val workerJob =
        launch {
          workerEntered.complete(Unit)
          workerCanProceed.await()
          assertEquals("res", gate.withShared { it })
          workerDone.complete(Unit)
        }

      workerEntered.await()
      val exclusiveJob =
        launch {
          gate.withExclusiveClosed(
            onBeforeClose = {
              workerCanProceed.complete(Unit)
              workerDone.await()
            },
          ) {
            "exclusive-done"
          }
        }

      advanceUntilIdle()
      workerJob.join()
      exclusiveJob.join()
      assertTrue(workerDone.isCompleted)
      assertFalse(gate.isExclusiveActive.value)
    }
}
