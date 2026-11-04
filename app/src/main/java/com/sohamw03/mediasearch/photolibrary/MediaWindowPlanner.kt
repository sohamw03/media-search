package com.sohamw03.mediasearch.photolibrary

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Pure sampling plans for the keyframes and audio windows sent to the embedding model. */
internal object MediaWindowPlanner {
  /** Duration (minutes) at which a video's keyframe count curve reaches half of its headroom. */
  private const val KEYFRAME_COUNT_HALF_SATURATION_MINUTES = 12.0
  /** Fewest keyframes sampled from a video with a known duration. */
  private const val MIN_VIDEO_KEYFRAMES = 3
  /** Most keyframes sampled from any single video. */
  private const val MAX_VIDEO_KEYFRAMES = 14

  /**
   * Length of one audio window handed to the embedder. The model consumes roughly 25 tokens per
   * second of 16 kHz mono audio inside a 256 token signature, so an eight second window (~208
   * tokens including its markers) is the longest window that reliably fits a single embedding call.
   */
  const val AUDIO_WINDOW_MS = 8_000L

  /** Audio up to this length uses the covering plan instead of the sparser sampled one. */
  const val AUDIO_FULL_COVERAGE_MAX_MS = 5 * 60_000L

  /**
   * Most windows embedded from a track in the covering plan. Shorter tracks whose full-coverage
   * count fits are tiled end to end; longer ones up to [AUDIO_FULL_COVERAGE_MAX_MS] spread this
   * many windows evenly instead, roughly halving the model calls of a typical song.
   */
  const val MAX_AUDIO_COVERAGE_WINDOWS = 16

  /** RMS (16-bit scale) below which a window counts as silence and is dropped. */
  private const val AUDIO_SILENCE_RMS = 100.0

  /**
   * Returns how many keyframes to sample from a video of [durationMs]: a smooth saturating curve
   * that yields [MIN_VIDEO_KEYFRAMES] for very short clips, about 5 for a 2-minute video, and
   * approaches [MAX_VIDEO_KEYFRAMES] for very long ones.
   */
  fun keyframeCountFor(durationMs: Long): Int {
    val minutes = durationMs / 60_000.0
    val target =
      MIN_VIDEO_KEYFRAMES +
        (MAX_VIDEO_KEYFRAMES - MIN_VIDEO_KEYFRAMES) * minutes /
          (minutes + KEYFRAME_COUNT_HALF_SATURATION_MINUTES)
    return target.roundToInt().coerceIn(MIN_VIDEO_KEYFRAMES, MAX_VIDEO_KEYFRAMES)
  }

  /**
   * Timestamp (µs) of the keyframe at [index] out of [count] for a video of [durationMs].
   *
   * The first frame is pinned to the very start and the last to half a second before the end,
   * matching the original sampling. The frames in between are spread across evenly spaced
   * quantiles of the arcsine distribution, whose U-shaped density clusters them toward both ends
   * of the video (title cards, outros) instead of bridging the middle uniformly. The quantiles
   * are additionally squeezed toward the ends by the square root of the distance from the middle,
   * which compounds the edge bias so the second frame lands within the opening seconds and the
   * frames keep crowding the head and tail.
   */
  fun keyframeTimeUs(index: Int, count: Int, durationMs: Long): Long {
    val durationUs = durationMs * 1000L
    return when (index) {
      0 -> 0L
      count - 1 -> maxOf(0L, durationUs - 500_000L)
      else -> {
        val u = index.toDouble() / (count - 1)
        val centered = 2.0 * u - 1.0
        val squeezed = 0.5 + 0.5 * sign(centered) * sqrt(abs(centered))
        val sine = sin(PI * squeezed / 2.0)
        (durationUs * sine * sine).toLong()
      }
    }
  }

  /**
   * Times of the windows to embed from an audio file of [durationMs]: short tracks are covered end
   * to end, tracks up to [AUDIO_FULL_COVERAGE_MAX_MS] use at most [MAX_AUDIO_COVERAGE_WINDOWS]
   * windows spread evenly, and longer ones use a duration-scaled handful from the same saturating
   * count curve as video keyframes. Windows past the real end of a file that turns out shorter
   * than planned decode to nothing and are skipped, and the spread makes the decoder seek past
   * the stretches between windows instead of decoding them.
   */
  fun planAudioWindows(durationMs: Long): List<Pair<Long, Long>> {
    if (durationMs <= 0) return emptyList()
    val windowCount =
      if (durationMs <= AUDIO_FULL_COVERAGE_MAX_MS) {
        // Integer ceiling division: the window count that would tile the track.
        val coveringCount = ((durationMs + AUDIO_WINDOW_MS - 1) / AUDIO_WINDOW_MS).toInt()
        minOf(coveringCount, MAX_AUDIO_COVERAGE_WINDOWS)
      } else {
        keyframeCountFor(durationMs)
      }
    return spreadAudioWindows(durationMs, windowCount)
  }

  /**
   * [windowCount] windows of up to [AUDIO_WINDOW_MS] spread evenly from the start of the file to
   * its end. Counts large enough to cover the whole track tile it; smaller counts sample it, and
   * runs of adjacent windows may overlap slightly when the count nearly covers the track.
   */
  private fun spreadAudioWindows(durationMs: Long, windowCount: Int): List<Pair<Long, Long>> {
    val count = maxOf(1, windowCount)
    if (count == 1) {
      return listOf(0L to minOf(durationMs, AUDIO_WINDOW_MS))
    }
    val spanMs = (durationMs - AUDIO_WINDOW_MS).coerceAtLeast(0L)
    return (0 until count).map { index ->
      val startMs = spanMs * index / (count - 1)
      startMs to minOf(startMs + AUDIO_WINDOW_MS, durationMs)
    }
  }

  /** Whether [samples] are effectively silent (below [AUDIO_SILENCE_RMS] on the 16-bit scale). */
  fun isSilentAudio(samples: ShortArray): Boolean {
    if (samples.isEmpty()) return true
    var sumOfSquares = 0.0
    for (sample in samples) {
      sumOfSquares += sample.toDouble() * sample
    }
    return sqrt(sumOfSquares / samples.size) < AUDIO_SILENCE_RMS
  }
}
