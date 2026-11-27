package com.sohamw03.mediasearch.indexing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexingStateTest {

  @Test
  fun `lifecycle transitions through IDLE, PREPARING, RUNNING, PAUSED, RUNNING, IDLE`() {
    val idle =
      computeIndexingDisplayState(
        snapshot = null,
        indexedCount = 0,
        unavailableCount = 0,
        libraryTotal = 100,
        isPaused = false,
      )
    assertEquals(IndexingPhase.IDLE, idle.phase)
    assertFalse(idle.isRunning)
    assertFalse(idle.isPaused)

    val preparing =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.PREPARING,
            runGeneration = 1L,
            processed = 0,
            total = 100,
            failed = 0,
            isInitializing = true,
          ),
        indexedCount = 0,
        unavailableCount = 0,
        libraryTotal = 100,
        isPaused = false,
      )
    assertEquals(IndexingPhase.PREPARING, preparing.phase)
    assertTrue(preparing.isRunning)
    assertTrue(preparing.isPreparing)
    assertTrue(preparing.isInitializing)

    val running =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.RUNNING,
            runGeneration = 1L,
            processed = 42,
            total = 100,
            failed = 2,
          ),
        indexedCount = 40,
        unavailableCount = 2,
        libraryTotal = 100,
        isPaused = false,
      )
    assertEquals(IndexingPhase.RUNNING, running.phase)
    assertTrue(running.isRunning)
    assertEquals(42, running.processed)
    assertEquals(100, running.total)
    assertEquals(2, running.failed)

    val paused =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.RUNNING,
            runGeneration = 1L,
            processed = 42,
            total = 100,
            failed = 2,
          ),
        indexedCount = 40,
        unavailableCount = 2,
        libraryTotal = 100,
        isPaused = true,
      )
    assertEquals(IndexingPhase.PAUSED, paused.phase)
    assertTrue(paused.isPaused)
    assertFalse(paused.isRunning)
    assertEquals(42, paused.processed)

    val resumed =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.RUNNING,
            runGeneration = 2L,
            processed = 75,
            total = 100,
            failed = 2,
          ),
        indexedCount = 73,
        unavailableCount = 2,
        libraryTotal = 100,
        isPaused = false,
      )
    assertEquals(IndexingPhase.RUNNING, resumed.phase)
    assertEquals(75, resumed.processed)

    val done =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.IDLE,
            runGeneration = 2L,
            processed = 100,
            total = 100,
            failed = 2,
          ),
        indexedCount = 98,
        unavailableCount = 2,
        libraryTotal = 100,
        isPaused = false,
      )
    assertEquals(IndexingPhase.IDLE, done.phase)
    assertFalse(done.isRunning)
    assertEquals(100, done.processed)
  }

  @Test
  fun `mid-run pause at 80 keeps display at 80 and never snaps back to 3050`() {
    val staleSnapshot =
      IndexingProgressSnapshot(
        phase = IndexingPhase.RUNNING,
        runGeneration = 1L,
        processed = 3050,
        total = 3050,
        failed = 0,
      )

    val paused =
      computeIndexingDisplayState(
        snapshot = staleSnapshot,
        indexedCount = 80,
        unavailableCount = 0,
        libraryTotal = 3050,
        isPaused = true,
      )

    assertEquals(IndexingPhase.PAUSED, paused.phase)
    assertEquals(80, paused.processed)
    assertEquals(3050, paused.total)
  }

  @Test
  fun `resume after pause starts from live 80 and new run never leaks stale counts`() {
    val preparingResume =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.PREPARING,
            runGeneration = 2L,
            processed = 0,
            total = 3050,
            failed = 0,
          ),
        indexedCount = 80,
        unavailableCount = 0,
        libraryTotal = 3050,
        isPaused = false,
      )
    assertEquals(IndexingPhase.PREPARING, preparingResume.phase)
    assertEquals(80, preparingResume.processed)

    val runningResume =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.RUNNING,
            runGeneration = 2L,
            processed = 80,
            total = 3050,
            failed = 0,
          ),
        indexedCount = 80,
        unavailableCount = 0,
        libraryTotal = 3050,
        isPaused = false,
      )
    assertEquals(IndexingPhase.RUNNING, runningResume.phase)
    assertEquals(80, runningResume.processed)

    val freshRun =
      computeIndexingDisplayState(
        snapshot =
          IndexingProgressSnapshot(
            phase = IndexingPhase.RUNNING,
            runGeneration = 3L,
            processed = 0,
            total = 120,
            failed = 0,
          ),
        indexedCount = 0,
        unavailableCount = 0,
        libraryTotal = 120,
        isPaused = false,
      )
    assertEquals(0, freshRun.processed)
    assertEquals(120, freshRun.total)
  }

  @Test
  fun `rapid play pause sequence coalesces to latest intent and invalidates older generations`() {
    val controller = IndexingIntentController(initialDesiredRunning = false)

    val genPlay1 = controller.requestResume()
    assertTrue(controller.desiredRunning)
    assertFalse(controller.shouldStop(genPlay1))

    val genPause1 = controller.requestPause()
    assertFalse(controller.desiredRunning)
    assertTrue(controller.shouldStop(genPlay1))
    assertTrue(controller.shouldStop(genPause1))

    val genPlay2 = controller.requestResume()
    assertTrue(controller.desiredRunning)
    assertTrue(controller.shouldStop(genPlay1))
    assertTrue(controller.shouldStop(genPause1))
    assertFalse(controller.shouldStop(genPlay2))

    val genPause2 = controller.requestPause()
    assertFalse(controller.desiredRunning)
    assertTrue(controller.shouldStop(genPlay2))
    assertTrue(controller.shouldStop(genPause2))
    assertEquals(genPause2, controller.currentGeneration())
  }

  @Test
  fun `appendIndexingPreview caps at 8 items, tracks active state, and deduplicates existing ids`() {
    var list = emptyList<IndexingPreviewItem>()
    for (i in 1..10) {
      val kind = IndexingPreviewKind.entries[(i - 1) % IndexingPreviewKind.entries.size]
      list = appendIndexingPreview(list, "id_$i", kind, isActive = true)
    }

    assertEquals(8, list.size)
    assertEquals((3..10).map { "id_$it" }, list.map { it.id })
    assertTrue(list.dropLast(1).none { it.isActive })
    assertTrue(list.last().isActive)

    val settled = appendIndexingPreview(list, "id_10", IndexingPreviewKind.VIDEO, isActive = false)
    assertEquals(8, settled.size)
    assertEquals(1, settled.count { it.id == "id_10" })
    assertFalse(settled.last().isActive)
  }

  @Test
  fun `computeIndexingDisplayState preserves preview metadata in RUNNING and PAUSED and clears in IDLE and MAINTENANCE`() {
    val previews =
      listOf(
        IndexingPreviewItem("1", IndexingPreviewKind.PHOTO, isActive = false),
        IndexingPreviewItem("2", IndexingPreviewKind.VIDEO, isActive = true),
      )
    val runningSnapshot =
      IndexingProgressSnapshot(
        phase = IndexingPhase.RUNNING,
        runGeneration = 1L,
        processed = 10,
        total = 50,
        failed = 0,
        currentFolderLabel = "DCIM/Camera",
        previewItems = previews,
      )

    val running =
      computeIndexingDisplayState(
        snapshot = runningSnapshot,
        indexedCount = 10,
        unavailableCount = 0,
        libraryTotal = 50,
        isPaused = false,
      )
    assertEquals("DCIM/Camera", running.currentFolderLabel)
    assertEquals(previews, running.previewItems)

    val paused =
      computeIndexingDisplayState(
        snapshot = runningSnapshot.copy(previewItems = previews.map { it.copy(isActive = false) }),
        indexedCount = 10,
        unavailableCount = 0,
        libraryTotal = 50,
        isPaused = true,
      )
    assertEquals(IndexingPhase.PAUSED, paused.phase)
    assertEquals("DCIM/Camera", paused.currentFolderLabel)
    assertEquals(2, paused.previewItems.size)
    assertTrue(paused.previewItems.none { it.isActive })

    val idle =
      computeIndexingDisplayState(
        snapshot = runningSnapshot.copy(phase = IndexingPhase.IDLE),
        indexedCount = 50,
        unavailableCount = 0,
        libraryTotal = 50,
        isPaused = false,
      )
    assertEquals(IndexingPhase.IDLE, idle.phase)
    assertEquals(null, idle.currentFolderLabel)
    assertTrue(idle.previewItems.isEmpty())

    val maintenance =
      computeIndexingDisplayState(
        snapshot = runningSnapshot,
        indexedCount = 10,
        unavailableCount = 0,
        libraryTotal = 50,
        isPaused = false,
        isMaintenance = true,
      )
    assertEquals(IndexingPhase.MAINTENANCE, maintenance.phase)
    assertEquals(null, maintenance.currentFolderLabel)
    assertTrue(maintenance.previewItems.isEmpty())
  }
}
