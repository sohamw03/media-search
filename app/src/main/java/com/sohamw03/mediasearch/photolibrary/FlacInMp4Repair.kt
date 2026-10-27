package com.sohamw03.mediasearch.photolibrary

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.text.SubtitleParser
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

private const val TAG = "FlacInMp4Repair"

/** "fLaC" signature plus a STREAMINFO metadata block header and its 34-byte body. */
private const val MIN_FLAC_HEADER_BYTES = 42

/** Upper bound on extractor seeks, so a malformed container cannot loop the repair forever. */
private const val MAX_SEEKS = 100_000

/**
 * Rebuilds FLAC audio that is wrapped in a fragmented MP4 as a plain `.flac` file.
 *
 * Streaming apps save FLAC-in-MP4 downloads under a `.flac` name. Android's platform extractor
 * cannot describe those tracks at all (`getTrackFormat` throws), while Media3 parses them. This
 * copies Media3's track format - which already starts with the `fLaC` signature - and every sample
 * into a real FLAC stream, which the platform decoder can then read.
 *
 * Returns null when the asset is not FLAC-in-MP4 or when nothing could be read, leaving the caller
 * with the original file and its failure reason.
 */
@OptIn(UnstableApi::class)
object FlacInMp4Repair {

  /**
   * Writes a FLAC copy of [asset] to the cache and returns it, or returns null when the file is not
   * a fragmented MP4 with a FLAC track. The caller owns the returned file.
   */
  suspend fun repairToCache(context: Context, asset: PhotoAsset): File? {
    val directory = File(context.cacheDir, "audio-repair").apply { mkdirs() }
    val output = File(directory, "${asset.id}.flac")
    return try {
      if (repair(context, asset, output)) {
        Log.d(TAG, "Rebuilt ${asset.id} as FLAC (${output.length()} bytes)")
        output
      } else {
        output.delete()
        null
      }
    } catch (e: CancellationException) {
      output.delete()
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "Could not rebuild ${asset.id} as FLAC", e)
      output.delete()
      null
    }
  }

  private suspend fun repair(context: Context, asset: PhotoAsset, output: File): Boolean {
    val uri = sourceUri(asset)
    val dataSource: DataSource =
      if (uri.scheme == "content") ContentDataSource(context) else FileDataSource()
    val extractor = FragmentedMp4Extractor(SubtitleParser.Factory.UNSUPPORTED)
    val positionHolder = PositionHolder()
    var position = 0L
    var rebuilt = false
    try {
      FileOutputStream(output).use { fileStream ->
        val samples = BufferedOutputStream(fileStream, 64 * 1024)
        val flacTrack = FlacTrackOutput(samples)
        extractor.init(
          object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput =
              if (type == C.TRACK_TYPE_AUDIO) flacTrack else NoOpTrackOutput

            override fun endTracks() = Unit

            override fun seekMap(seekMap: SeekMap) = Unit
          }
        )
        var input = openInput(dataSource, uri, 0L)
        var seeks = 0
        while (true) {
          coroutineContext.ensureActive()
          when (extractor.read(input, positionHolder)) {
            Extractor.RESULT_END_OF_INPUT -> break
            Extractor.RESULT_SEEK -> {
              val next = positionHolder.position
              if (next == position || ++seeks > MAX_SEEKS) break
              position = next
              input = reopen(dataSource, uri, next)
            }
          }
        }
        samples.flush()
        rebuilt = flacTrack.isUsable
        if (!rebuilt) {
          Log.w(TAG, "Rebuild of ${asset.id} produced no FLAC: ${flacTrack.problem}")
        }
      }
    } finally {
      try {
        dataSource.close()
      } catch (e: Exception) {
        Log.w(TAG, "Error closing the audio repair source: ${e.message}")
      }
      extractor.release()
    }
    return rebuilt
  }

  private fun openInput(dataSource: DataSource, uri: Uri, position: Long): ExtractorInput {
    val remaining = dataSource.open(DataSpec(uri, position, C.LENGTH_UNSET.toLong()))
    val length =
      if (remaining == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else position + remaining
    return DefaultExtractorInput(dataSource, position, length)
  }

  private fun reopen(dataSource: DataSource, uri: Uri, position: Long): ExtractorInput {
    try {
      dataSource.close()
    } catch (e: Exception) {
      Log.w(TAG, "Error closing the audio repair source: ${e.message}")
    }
    return openInput(dataSource, uri, position)
  }

  private fun sourceUri(asset: PhotoAsset): Uri =
    when {
      asset.contentUri.scheme == "content" -> asset.contentUri
      asset.contentUri.scheme == "file" -> asset.contentUri
      asset.filePath.isNotBlank() -> Uri.fromFile(File(asset.filePath))
      else -> asset.contentUri
    }

  /** Collects the FLAC track: the format's `fLaC`-prefixed header, then every sample in order. */
  private class FlacTrackOutput(
    private val output: BufferedOutputStream,
  ) : TrackOutput {

    private val scratch = ByteArray(64 * 1024)

    private var headerWritten = false
    private var bytesWritten = 0L

    /** Why nothing usable was written, or null while the track still looks good. */
    var problem: String? = null
      private set

    val isUsable: Boolean
      get() = problem == null && headerWritten && bytesWritten > MIN_FLAC_HEADER_BYTES

    override fun format(format: Format) {
      if (headerWritten || problem != null) return
      if (format.sampleMimeType != MimeTypes.AUDIO_FLAC) {
        problem = "audio track is ${format.sampleMimeType}, not FLAC"
        return
      }
      val header = format.initializationData.firstOrNull()
      val normalized = header?.let { normalizeFlacHeader(it) }
      if (normalized == null) {
        problem = "the MP4 track carries no FLAC STREAMINFO"
        return
      }
      output.write(normalized)
      bytesWritten += normalized.size
      headerWritten = true
    }

    override fun sampleData(
      input: DataReader,
      length: Int,
      allowEndOfInput: Boolean,
      sampleDataPart: Int,
    ): Int {
      var total = 0
      while (total < length) {
        val read = input.read(scratch, 0, minOf(length - total, scratch.size))
        if (read == C.RESULT_END_OF_INPUT) {
          if (allowEndOfInput && total == 0) return C.RESULT_END_OF_INPUT
          problem = problem ?: "unexpected end of file"
          return C.RESULT_END_OF_INPUT
        }
        if (problem == null) {
          output.write(scratch, 0, read)
          bytesWritten += read
        }
        total += read
      }
      return total
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
      if (problem == null) {
        output.write(data.data, data.position, length)
        bytesWritten += length
      }
      data.skipBytes(length)
    }

    override fun sampleMetadata(
      timeUs: Long,
      flags: Int,
      size: Int,
      offset: Int,
      cryptoData: TrackOutput.CryptoData?,
    ) = Unit
  }

  /** Discards a non-audio track so a stray metadata track cannot disturb the FLAC copy. */
  private object NoOpTrackOutput : TrackOutput {
    override fun format(format: Format) = Unit

    override fun sampleData(
      input: DataReader,
      length: Int,
      allowEndOfInput: Boolean,
      sampleDataPart: Int,
    ): Int {
      val scratch = ByteArray(minOf(length, 16 * 1024))
      var total = 0
      while (total < length) {
        val read = input.read(scratch, 0, minOf(length - total, scratch.size))
        if (read == C.RESULT_END_OF_INPUT) return C.RESULT_END_OF_INPUT
        total += read
      }
      return total
    }

    override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
      data.skipBytes(length)
    }

    override fun sampleMetadata(
      timeUs: Long,
      flags: Int,
      size: Int,
      offset: Int,
      cryptoData: TrackOutput.CryptoData?,
    ) = Unit
  }

  /**
   * Returns a FLAC file header from the MP4 `dfLa` payload, or null when [header] holds neither a
   * metadata block nor a bare STREAMINFO body.
   */
  private fun normalizeFlacHeader(header: ByteArray): ByteArray? {
    if (header.size < 4 || !header.copyOfRange(0, 4).contentEquals(FLAC_SIGNATURE)) return null
    if (header.size >= 8 && isStreamInfoBlock(header, 4)) return header
    // Some muxers omit the metadata block header and store the bare 34-byte STREAMINFO body.
    if (header.size >= 38) {
      val streamInfo = header.copyOfRange(4, 38)
      return FLAC_SIGNATURE + byteArrayOf(0x80.toByte(), 0, 0, 34) + streamInfo
    }
    return null
  }

  private fun isStreamInfoBlock(bytes: ByteArray, offset: Int): Boolean =
    (bytes[offset].toInt() and 0x7f) == 0 &&
      bytes[offset + 1].toInt() == 0 &&
      bytes[offset + 2].toInt() == 0 &&
      bytes[offset + 3].toInt() == 34

  private val FLAC_SIGNATURE = byteArrayOf(0x66, 0x4C, 0x61, 0x43) // "fLaC"
}
