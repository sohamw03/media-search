package com.sohamw03.mediasearch.photolibrary

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import com.sohamw03.mediasearch.embedding.AUDIO_SAMPLE_RATE_HZ
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

private const val TAG = "AudioFileExtractor"

/** How long a single dequeue call waits for the decoder before the caller pumps it again. */
private const val DEQUEUE_TIMEOUT_US = 10_000L

/**
 * Maximum number of consecutive `INFO_TRY_AGAIN_LATER` output dequeues tolerated after the
 * end-of-stream input buffer has been queued (~1 second at [DEQUEUE_TIMEOUT_US]).
 */
private const val MAX_POST_EOS_OUTPUT_TIMEOUTS = 100

/** Consecutive pumps without new samples or end-of-stream tolerated before giving up (~10s). */
private const val MAX_CONSECUTIVE_IDLE_PUMPS = 1000

/** Initial capacity of the rolling decoded sample buffer, in mono samples. */
private const val INITIAL_BUFFER_SAMPLES = 1 shl 15

/**
 * Decodes an audio file into 16 kHz mono PCM, one time window at a time.
 *
 * Unlike a single forward pass over the whole file, this reader can skip ahead: a window that
 * starts well past the decoder's position seeks forward instead of decoding - and discarding - the
 * audio between windows. That keeps sparse sampling of very long tracks (a handful of windows out
 * of an hour-long podcast) from paying to decode the entire file.
 *
 * Seeks land on the container's previous sync frame, which for frame-based audio codecs is within
 * one audio frame (~20-30 ms) of the requested time; the buffer is re-anchored at the requested
 * start, so a sampled window can begin up to one audio frame late. At eight second windows that
 * skew is irrelevant to what the window represents.
 *
 * Windows must be requested in non-decreasing start order. The class is not thread safe and
 * expects to be driven from a single IO coroutine. Callers must [close] it to release the codec
 * and extractor.
 */
class AudioFileExtractor
private constructor(
  private val extractor: MediaExtractor,
  private val codec: MediaCodec,
  sourceSampleRateHz: Int,
  sourceChannelCount: Int,
) : AutoCloseable {

  /**
   * Sample rate and channel count of the decoded PCM.
   *
   * Seeded from the container's track format and refreshed from the decoder's output format, which
   * is authoritative and always arrives before the first decoded buffer.
   */
  private var sampleRateHz: Int = sourceSampleRateHz

  private var channelCount: Int = sourceChannelCount

  private val decodedSamples = MonoPcmBuffer()

  private var inputDone = false
  private var outputDone = false
  private var outputFormatResolved = false
  private var postEosOutputTimeouts = 0
  private var closed = false

  /** Set once the audio is unusable, after which every [readWindow] returns null. */
  private var failed = false

  /**
   * Returns the audio between [startTimeMs] and [endTimeMs] as 16 kHz mono PCM, or null when the
   * window holds no usable audio (past the end of the track, requested out of order, or decoding
   * failed).
   */
  suspend fun readWindow(startTimeMs: Long, endTimeMs: Long): ShortArray? {
    if (closed || failed || endTimeMs <= startTimeMs) return null

    try {
      // Resolved first so the window boundaries below are computed against the decoder's real
      // sample rate rather than the container's, which can disagree.
      resolveOutputFormat()
      if (failed) return null

      val startIndex = sampleIndexAt(startTimeMs)
      val endIndex = sampleIndexAt(endTimeMs)
      if (startIndex < decodedSamples.firstSampleIndex) {
        Log.w(
          TAG,
          "Window [${startTimeMs}ms, ${endTimeMs}ms] starts before the decoded buffer;" +
            " windows must be requested in non-decreasing order",
        )
        return null
      }

      if (startIndex > decodedSamples.endSampleIndex && !seekTo(startTimeMs)) {
        return null
      }

      var idlePumps = 0
      while (!outputDone && decodedSamples.endSampleIndex < endIndex) {
        coroutineContext.ensureActive()
        val samplesBefore = decodedSamples.endSampleIndex
        pumpOnce()
        idlePumps =
          if (decodedSamples.endSampleIndex > samplesBefore || outputDone) 0 else idlePumps + 1
        if (idlePumps >= MAX_CONSECUTIVE_IDLE_PUMPS) {
          Log.w(TAG, "Audio decoder stalled decoding [$startTimeMs, $endTimeMs); giving up on file")
          failed = true
          return null
        }
      }

      decodedSamples.dropBefore(startIndex)
      val availableEndIndex = minOf(endIndex, decodedSamples.endSampleIndex)
      if (availableEndIndex <= startIndex) return null

      val windowSamples = decodedSamples.slice(startIndex, availableEndIndex)
      return resampleLinear(windowSamples, sampleRateHz, AUDIO_SAMPLE_RATE_HZ).takeIf {
        it.isNotEmpty()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      // Decoding is best effort: a broken audio track must degrade to "no windows" rather than
      // fail the whole indexing pass.
      Log.e(TAG, "Failed to decode audio for window [$startTimeMs, $endTimeMs)", e)
      failed = true
      return null
    }
  }

  override fun close() {
    if (closed) return
    closed = true
    try {
      codec.stop()
    } catch (e: Exception) {
      Log.w(TAG, "Error stopping the audio decoder: ${e.message}")
    }
    try {
      codec.release()
    } catch (e: Exception) {
      Log.w(TAG, "Error releasing the audio decoder: ${e.message}")
    }
    try {
      extractor.release()
    } catch (e: Exception) {
      Log.w(TAG, "Error releasing the audio extractor: ${e.message}")
    }
  }

  /** Index, in decoded mono samples, of the sample playing at [timeMs]. */
  private fun sampleIndexAt(timeMs: Long): Long = timeMs.coerceAtLeast(0L) * sampleRateHz / 1000L

  /**
   * Repositions the extractor and decoder at (or just before) [timeMs], discarding the rolling
   * buffer so decoding continues from the new position.
   */
  private fun seekTo(timeMs: Long): Boolean {
    try {
      extractor.seekTo(timeMs * 1000L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    } catch (e: Exception) {
      Log.w(TAG, "Audio extractor cannot seek to ${timeMs}ms: ${e.message}")
      failed = true
      return false
    }
    try {
      codec.flush()
    } catch (e: Exception) {
      Log.e(TAG, "Audio decoder flush failed after seeking to ${timeMs}ms", e)
      failed = true
      return false
    }
    decodedSamples.reanchor(sampleIndexAt(timeMs))
    inputDone = false
    outputDone = false
    postEosOutputTimeouts = 0
    return true
  }

  /**
   * Pumps the decoder until its output format is known.
   *
   * Bounded by the arrival of the first decoded buffer, so a decoder that never reports a format
   * change simply keeps the container's values instead of decoding the whole track.
   */
  private suspend fun resolveOutputFormat() {
    while (!outputFormatResolved && !outputDone) {
      coroutineContext.ensureActive()
      pumpOnce()
    }
  }

  /** Feeds at most one input buffer to the decoder and drains at most one output buffer. */
  private fun pumpOnce() {
    if (!inputDone) {
      val inputIndex = codec.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
      if (inputIndex >= 0) {
        val inputBuffer = codec.getInputBuffer(inputIndex)
        val sampleSize = if (inputBuffer == null) -1 else extractor.readSampleData(inputBuffer, 0)
        if (sampleSize < 0) {
          codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
          inputDone = true
        } else {
          codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
          val unused = extractor.advance()
        }
      }
    }

    val bufferInfo = MediaCodec.BufferInfo()
    val outputIndex = codec.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_US)
    if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
      postEosOutputTimeouts = 0
      readOutputFormat(codec.outputFormat)
      return
    }
    if (outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
      if (inputDone) {
        postEosOutputTimeouts++
        if (postEosOutputTimeouts >= MAX_POST_EOS_OUTPUT_TIMEOUTS) {
          Log.w(
            TAG,
            "Audio decoder timed out $postEosOutputTimeouts consecutive times after input EOS" +
              " without emitting output EOS; marking output done",
          )
          outputDone = true
        }
      }
      return
    }
    if (outputIndex < 0) {
      postEosOutputTimeouts = 0
      return
    }

    postEosOutputTimeouts = 0
    val outputBuffer = codec.getOutputBuffer(outputIndex)
    if (outputBuffer != null && bufferInfo.size > 0) {
      outputFormatResolved = true
      if (!failed) {
        outputBuffer.position(bufferInfo.offset)
        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
        appendDecoded(outputBuffer)
      }
    }
    codec.releaseOutputBuffer(outputIndex, /* render= */ false)
    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
      outputDone = true
    }
  }

  private fun readOutputFormat(format: MediaFormat) {
    outputFormatResolved = true
    if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
      val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
      if (rate > 0) {
        sampleRateHz = rate
      }
    }
    if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
      val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
      if (channels > 0) {
        channelCount = channels
      }
    }
    val encoding =
      if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
        format.getInteger(MediaFormat.KEY_PCM_ENCODING)
      } else {
        AudioFormat.ENCODING_PCM_16BIT
      }
    if (encoding != AudioFormat.ENCODING_PCM_16BIT) {
      // Reading a float or 8-bit stream as 16-bit PCM would produce noise, which is worse for
      // retrieval than having no audio at all.
      Log.w(TAG, "Unsupported decoder PCM encoding $encoding; skipping audio for this file")
      failed = true
    }
  }

  private fun appendDecoded(buffer: ByteBuffer) {
    val shortBuffer = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
    val available = shortBuffer.remaining()
    if (available < channelCount) return
    val interleaved = ShortArray(available - available % channelCount)
    shortBuffer.get(interleaved)
    decodedSamples.append(downmixToMono(interleaved, channelCount))
  }

  companion object {
    /**
     * Opens the audio track of [asset], or returns null when the track cannot be opened (no
     * audio track, no usable decoder, or unreadable file).
     */
    fun createOrNull(context: Context, asset: PhotoAsset): AudioFileExtractor? =
      createOrNull(asset.id) { mediaExtractor ->
        val uri = asset.contentUri
        when {
          uri.scheme == "content" -> mediaExtractor.setDataSource(context, uri, null)
          uri.scheme == "file" ->
            mediaExtractor.setDataSource(uri.path ?: uri.schemeSpecificPart)
          asset.filePath.isNotBlank() -> mediaExtractor.setDataSource(asset.filePath)
          else -> mediaExtractor.setDataSource(context, uri, null)
        }
      }

    /**
     * Opens [file] under [label], used for containers that had to be rebuilt into a plain file in
     * the cache before the platform extractor could read them.
     */
    fun createOrNull(file: File, label: String): AudioFileExtractor? =
      createOrNull(label) { it.setDataSource(file.absolutePath) }

    private inline fun createOrNull(
      label: String,
      open: (MediaExtractor) -> Unit,
    ): AudioFileExtractor? {
      var extractor: MediaExtractor? = null
      var codec: MediaCodec? = null
      try {
        val mediaExtractor = MediaExtractor()
        open(mediaExtractor)
        extractor = mediaExtractor

        var trackIndex = -1
        var trackMime = ""
        for (i in 0 until mediaExtractor.trackCount) {
          // A track whose sample entry the platform cannot describe (for example FLAC inside a
          // fragmented MP4) throws here instead of reporting an unknown MIME type.
          val format =
            try {
              mediaExtractor.getTrackFormat(i)
            } catch (e: IllegalArgumentException) {
              Log.w(TAG, "Track $i of $label has no readable format", e)
              continue
            }
          val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
          if (mime.startsWith("audio/")) {
            trackIndex = i
            trackMime = mime
            break
          }
        }
        if (trackIndex < 0) {
          Log.i(TAG, "No audio track in $label")
          mediaExtractor.release()
          return null
        }

        val format = mediaExtractor.getTrackFormat(trackIndex)
        val sampleRate =
          if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
            format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
          } else {
            0
          }
        val channels =
          if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
            format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
          } else {
            0
          }
        if (sampleRate <= 0 || channels <= 0) {
          Log.w(TAG, "Audio track of $label declares no sample rate or channel count")
          mediaExtractor.release()
          return null
        }

        mediaExtractor.selectTrack(trackIndex)
        val decoder = MediaCodec.createDecoderByType(trackMime)
        codec = decoder
        decoder.configure(format, /* surface= */ null, /* crypto= */ null, /* flags= */ 0)
        decoder.start()
        return AudioFileExtractor(mediaExtractor, decoder, sampleRate, channels)
      } catch (e: Exception) {
        Log.w(TAG, "Failed to open the audio track of $label", e)
        try {
          codec?.release()
        } catch (releaseError: Exception) {
          Log.w(TAG, "Error releasing the audio decoder: ${releaseError.message}")
        }
        try {
          extractor?.release()
        } catch (releaseError: Exception) {
          Log.w(TAG, "Error releasing the audio extractor: ${releaseError.message}")
        }
        return null
      }
    }
  }
}

/**
 * Averages the channels of [interleaved] into a single mono channel.
 *
 * The embedding model's frontend is mono only, and averaging (rather than dropping the extra
 * channels) keeps content that was panned to one side.
 */
internal fun downmixToMono(interleaved: ShortArray, channelCount: Int): ShortArray {
  require(channelCount > 0) { "channelCount must be positive, got $channelCount" }
  if (channelCount == 1) return interleaved
  val frameCount = interleaved.size / channelCount
  val mono = ShortArray(frameCount)
  for (frame in 0 until frameCount) {
    val base = frame * channelCount
    var sum = 0
    for (channel in 0 until channelCount) {
      sum += interleaved[base + channel]
    }
    mono[frame] = (sum / channelCount).toShort()
  }
  return mono
}

/**
 * Resamples mono [input] from [inputRateHz] to [outputRateHz] by linear interpolation.
 *
 * Audio tracks are usually 44.1 or 48 kHz, and leaving them untouched would feed the mel frontend
 * time-compressed audio.
 */
internal fun resampleLinear(input: ShortArray, inputRateHz: Int, outputRateHz: Int): ShortArray {
  require(inputRateHz > 0) { "inputRateHz must be positive, got $inputRateHz" }
  require(outputRateHz > 0) { "outputRateHz must be positive, got $outputRateHz" }
  if (input.isEmpty() || inputRateHz == outputRateHz) return input

  val outputSize = (input.size.toLong() * outputRateHz / inputRateHz).toInt()
  if (outputSize <= 0) return ShortArray(0)

  val output = ShortArray(outputSize)
  val step = inputRateHz.toDouble() / outputRateHz.toDouble()
  for (i in output.indices) {
    val sourcePosition = i * step
    val lowerIndex = sourcePosition.toInt()
    val fraction = sourcePosition - lowerIndex
    val lower = input[lowerIndex].toDouble()
    val upper = if (lowerIndex + 1 < input.size) input[lowerIndex + 1].toDouble() else lower
    output[i] =
      (lower + (upper - lower) * fraction)
        .roundToInt()
        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
        .toShort()
  }
  return output
}

/**
 * Growable buffer of decoded mono samples that remembers the absolute index of its first sample.
 *
 * Absolute indices let [AudioFileExtractor] address a window by its position in the whole track
 * while only holding the samples between the current window and the decoder's position.
 */
private class MonoPcmBuffer {
  private var data = ShortArray(INITIAL_BUFFER_SAMPLES)
  private var size = 0

  /** Absolute index, within the track, of the first sample still buffered. */
  var firstSampleIndex: Long = 0L
    private set

  /** Absolute index one past the last buffered sample. */
  val endSampleIndex: Long
    get() = firstSampleIndex + size

  fun append(samples: ShortArray) {
    if (samples.isEmpty()) return
    if (size + samples.size > data.size) {
      var newCapacity = maxOf(data.size, 1)
      while (newCapacity < size + samples.size) {
        newCapacity *= 2
      }
      data = data.copyOf(newCapacity)
    }
    samples.copyInto(data, size)
    size += samples.size
  }

  /** Discards every sample before absolute index [sampleIndex]. */
  fun dropBefore(sampleIndex: Long) {
    val dropCount = (sampleIndex - firstSampleIndex).coerceIn(0L, size.toLong()).toInt()
    if (dropCount == 0) return
    data.copyInto(data, 0, dropCount, size)
    size -= dropCount
    firstSampleIndex += dropCount
  }

  /** Empties the buffer and restarts its absolute indexing at [newFirstSampleIndex]. */
  fun reanchor(newFirstSampleIndex: Long) {
    size = 0
    firstSampleIndex = newFirstSampleIndex
  }

  /** Returns the buffered samples in the absolute index range [fromIndex], [toIndex]). */
  fun slice(fromIndex: Long, toIndex: Long): ShortArray {
    val from = (fromIndex - firstSampleIndex).coerceIn(0L, size.toLong()).toInt()
    val to = (toIndex - firstSampleIndex).coerceIn(from.toLong(), size.toLong()).toInt()
    return data.copyOfRange(from, to)
  }
}
