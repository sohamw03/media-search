package com.sohamw03.mediasearch.search

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.sohamw03.mediasearch.embedding.AUDIO_SAMPLE_RATE_HZ
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "AudioClipRecorder"

/** Longest clip kept from one hold; one 10 s clip nearly fills the model's audio budget. */
const val MAX_RECORDING_MS = 10_000L

/** Holds shorter than this are treated as an accidental tap, not a query. */
private const val MIN_RECORDING_MS = 700L

private const val READ_BUFFER_SAMPLES = 2_048

/**
 * Records a short 16 kHz mono clip while the mic button is held.
 *
 * The [AudioRecord] is owned by a dedicated thread because its reads block; [stop] joins that
 * thread before handing the samples over, so the caller never observes a buffer still being
 * written. A new hold cancels the previous clip rather than mixing the two.
 */
class AudioClipRecorder(private val context: Context) {

  private val lock = Any()
  private var audioRecord: AudioRecord? = null
  private var worker: Thread? = null
  private var buffer = ShortArray(0)

  @Volatile private var sampleCount = 0

  @Volatile private var running = false

  @Volatile private var cancelled = false

  @Volatile private var startedAtMs = 0L

  /** True when the app may open the microphone. */
  fun hasPermission(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
      PackageManager.PERMISSION_GRANTED

  /** Opens the microphone and starts capturing. Returns false when capture cannot start. */
  @SuppressLint("MissingPermission")
  fun start(): Boolean {
    if (!hasPermission()) return false
    // A cancelled clip may still be releasing its AudioRecord; let it finish before reusing the
    // fields, otherwise its capture loop would write into the new clip's buffer.
    synchronized(lock) { worker }?.join(1_500L)
    synchronized(lock) {
      if (running) return false
      val minBufferBytes =
        AudioRecord.getMinBufferSize(
          AUDIO_SAMPLE_RATE_HZ,
          AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT,
        )
      if (minBufferBytes <= 0) {
        Log.w(TAG, "Microphone does not support 16 kHz mono capture")
        return false
      }
      val record =
        try {
          AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(
              AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            )
            .setBufferSizeInBytes(maxOf(minBufferBytes, AUDIO_SAMPLE_RATE_HZ * 2))
            .build()
        } catch (t: Throwable) {
          Log.w(TAG, "Could not open the microphone", t)
          return false
        }
      if (record.state != AudioRecord.STATE_INITIALIZED) {
        Log.w(TAG, "Microphone did not initialize")
        record.release()
        return false
      }
      buffer =
        ShortArray((AUDIO_SAMPLE_RATE_HZ.toLong() * MAX_RECORDING_MS / 1000L).toInt())
      sampleCount = 0
      cancelled = false
      startedAtMs = SystemClock.elapsedRealtime()
      try {
        record.startRecording()
      } catch (t: Throwable) {
        Log.w(TAG, "Could not start recording", t)
        record.release()
        return false
      }
      if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
        Log.w(TAG, "Microphone refused to start")
        record.release()
        return false
      }
      audioRecord = record
      running = true
      worker = thread(name = "audio-clip-recorder") { captureLoop(record) }
      return true
    }
  }

  private fun captureLoop(record: AudioRecord) {
    val target = synchronized(lock) { buffer }
    val chunk = ShortArray(READ_BUFFER_SAMPLES)
    try {
      while (running) {
        val read = record.read(chunk, 0, chunk.size)
        if (read > 0) {
          val offset = sampleCount
          val take = minOf(read, target.size - offset)
          if (take > 0) {
            chunk.copyInto(target, offset, 0, take)
            sampleCount = offset + take
          }
        }
        if (sampleCount >= target.size) break
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Recording stopped unexpectedly", t)
    } finally {
      try {
        record.stop()
      } catch (t: Throwable) {
        // Already stopped or released.
      }
      try {
        record.release()
      } catch (t: Throwable) {
        // Ignored
      }
      synchronized(lock) {
        if (audioRecord === record) audioRecord = null
        running = false
      }
    }
  }

  /** Milliseconds elapsed in the current hold, capped at [MAX_RECORDING_MS]. */
  fun elapsedMs(): Long {
    if (startedAtMs == 0L) return 0L
    return (SystemClock.elapsedRealtime() - startedAtMs).coerceIn(0L, MAX_RECORDING_MS)
  }

  /**
   * Ends the hold and returns the captured clip, or null when it was cancelled or shorter than
   * [MIN_RECORDING_MS].
   */
  suspend fun stop(): ShortArray? =
    withContext(Dispatchers.IO) {
      val finishedWorker = synchronized(lock) {
        running = false
        worker
      }
      finishedWorker?.join(1_500L)
      synchronized(lock) { if (worker === finishedWorker) worker = null }
      val count = sampleCount
      val discarded = cancelled
      startedAtMs = 0L
      if (discarded || count < AUDIO_SAMPLE_RATE_HZ * MIN_RECORDING_MS / 1000L) return@withContext null
      buffer.copyOf(count)
    }

  /** Drops the current clip; the capture thread releases the microphone on its own. */
  fun cancel() {
    cancelled = true
    synchronized(lock) { running = false }
  }
}
