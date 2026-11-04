package com.sohamw03.mediasearch.photolibrary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaWindowPlannerTest {

  @Test
  fun `a short track is tiled end to end`() {
    assertEquals(listOf(0L to 2_000L), MediaWindowPlanner.planAudioWindows(2_000))
    assertEquals(
      listOf(0L to 8_000L, 8_000L to 16_000L),
      MediaWindowPlanner.planAudioWindows(16_000),
    )
  }

  @Test
  fun `windows stay inside the track when the plan overlaps`() {
    assertEquals(
      listOf(0L to 8_000L, 6_000L to 14_000L, 12_000L to 20_000L),
      MediaWindowPlanner.planAudioWindows(20_000),
    )
  }

  @Test
  fun `a five minute track is capped at sixteen windows`() {
    val durationMs = 5 * 60_000L
    val windows = MediaWindowPlanner.planAudioWindows(durationMs)

    assertEquals(MediaWindowPlanner.MAX_AUDIO_COVERAGE_WINDOWS, windows.size)
    assertEquals(0L, windows.first().first)
    assertEquals(durationMs, windows.last().second)
    assertTrue(windows.all { it.second - it.first <= MediaWindowPlanner.AUDIO_WINDOW_MS })
  }

  @Test
  fun `a long track is sampled across its full duration`() {
    val durationMs = 10 * 60_000L
    val windows = MediaWindowPlanner.planAudioWindows(durationMs)

    assertEquals(MediaWindowPlanner.keyframeCountFor(durationMs), windows.size)
    assertEquals(0L, windows.first().first)
    assertEquals(durationMs, windows.last().second)
    assertTrue(windows.zipWithNext().all { (first, second) -> first.first < second.first })
  }

  @Test
  fun `an unknown duration has no windows`() {
    assertTrue(MediaWindowPlanner.planAudioWindows(0).isEmpty())
  }
}
