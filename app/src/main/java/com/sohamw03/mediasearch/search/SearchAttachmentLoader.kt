package com.sohamw03.mediasearch.search

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.sohamw03.mediasearch.common.ImageUtils
import com.sohamw03.mediasearch.documents.DocumentAsset
import com.sohamw03.mediasearch.documents.DocumentFormats
import com.sohamw03.mediasearch.documents.DocumentTextExtractor
import com.sohamw03.mediasearch.documents.documentIdFor
import com.sohamw03.mediasearch.embedding.EmbedPart
import com.sohamw03.mediasearch.photolibrary.AudioFileExtractor
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "SearchAttachmentLoader"

/** Longest side, in pixels, of the image encoded for the embedder. */
private const val QUERY_IMAGE_MAX_DIMENSION = 1024

/** One audio window matches the 8 s windows used when indexing audio. */
private const val QUERY_AUDIO_WINDOW_MS = 8_000L

/** Back-to-back audio windows per attached file; longer files keep their start, middle, and end. */
private const val QUERY_AUDIO_WINDOWS = 3

/** Text parts taken from one attached document; each part is already model-window sized. */
private const val QUERY_DOCUMENT_PARTS = 3

/** Largest file copied to the cache for decoding, to keep one pick from filling internal storage. */
private const val MAX_ATTACHMENT_BYTES = 128L * 1024L * 1024L

/**
 * Turns attached files into the [EmbedPart]s the embedder consumes.
 *
 * Everything here is one-shot per attachment: the view model caches the result, so a document is
 * parsed once and an image is encoded once even while the user keeps typing.
 */
class SearchAttachmentLoader(
  context: Context,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val appContext = context.applicationContext
  private val resolver = appContext.contentResolver
  private val documentExtractor = DocumentTextExtractor(appContext, ioDispatcher)

  /** Reads [attachment] and returns its parts, or an empty list when the file cannot be used. */
  suspend fun partsFor(attachment: SearchAttachment): List<EmbedPart> =
    withContext(ioDispatcher) {
      try {
        when (attachment.kind) {
          SearchAttachmentKind.Image -> imageParts(attachment)
          SearchAttachmentKind.Video -> videoParts(attachment)
          SearchAttachmentKind.Audio -> audioParts(attachment)
          SearchAttachmentKind.Text -> documentParts(attachment)
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not read ${attachment.displayName}", e)
        emptyList()
      }
    }

  private suspend fun imageParts(attachment: SearchAttachment): List<EmbedPart> {
    val uri = attachment.sourceUri ?: return emptyList()
    val bitmap = decodeImage(uri) ?: return emptyList()
    return try {
      listOf(EmbedPart.Image(ImageUtils.encodeTga(bitmap, QUERY_IMAGE_MAX_DIMENSION)))
    } finally {
      bitmap.recycle()
    }
  }

  private suspend fun videoParts(attachment: SearchAttachment): List<EmbedPart> {
    val uri = attachment.sourceUri ?: return emptyList()
    val frame = decodeVideoFrame(uri) ?: return emptyList()
    return try {
      listOf(EmbedPart.Image(ImageUtils.encodeTga(frame, QUERY_IMAGE_MAX_DIMENSION)))
    } finally {
      frame.recycle()
    }
  }

  private suspend fun audioParts(attachment: SearchAttachment): List<EmbedPart> {
    val uri = attachment.sourceUri ?: return emptyList()
    val file = copyToCache(uri, extensionOf(attachment.displayName)) ?: return emptyList()
    try {
      val extractor =
        AudioFileExtractor.createOrNull(file, attachment.displayName.ifBlank { "attachment" })
          ?: return emptyList()
      try {
        val durationMs = durationOf(file)
        val windows = planWindows(durationMs)
        return windows.mapNotNull { (startMs, endMs) ->
          extractor.readWindow(startMs, endMs)?.takeIf { it.isNotEmpty() }?.let {
            EmbedPart.Audio(it)
          }
        }
      } finally {
        extractor.close()
      }
    } finally {
      file.delete()
    }
  }

  private suspend fun documentParts(attachment: SearchAttachment): List<EmbedPart> {
    val uri = attachment.sourceUri ?: return emptyList()
    val kind = DocumentFormats.kindOf(attachment.displayName, attachment.mimeType) ?: return emptyList()
    val document =
      DocumentAsset(
        id = documentIdFor(uri),
        uri = uri,
        displayName = attachment.displayName.ifBlank { "Document" },
        mimeType = attachment.mimeType,
        kind = kind,
      )
    val extraction = documentExtractor.extract(document)
    val text = extraction.parts.filterIsInstance<EmbedPart.Text>().take(QUERY_DOCUMENT_PARTS)
    if (text.isNotEmpty()) return text
    // An image-only PDF still says something: its first rendered page is the query.
    return extraction.parts.filterIsInstance<EmbedPart.Image>().take(1)
  }

  /** Decodes a bounded, orientation-correct copy of [uri]; the caller owns (and recycles) it. */
  fun decodeImage(uri: Uri): Bitmap? {
    return try {
      val source = ImageDecoder.createSource(resolver, uri)
      ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val longestSide = maxOf(info.size.width, info.size.height)
        if (longestSide > QUERY_IMAGE_MAX_DIMENSION) {
          val scale = QUERY_IMAGE_MAX_DIMENSION.toFloat() / longestSide
          decoder.setTargetSize(
            maxOf(1, (info.size.width * scale).toInt()),
            maxOf(1, (info.size.height * scale).toInt()),
          )
        }
        // The embedder reads pixels through a software buffer, so hardware bitmaps are not safe.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
      }
    } catch (e: Exception) {
      Log.w(TAG, "Could not decode image $uri", e)
      null
    }
  }

  private fun decodeVideoFrame(uri: Uri): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(appContext, uri)
      retriever.getScaledFrameAtTime(
        0L,
        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
        QUERY_IMAGE_MAX_DIMENSION,
        QUERY_IMAGE_MAX_DIMENSION,
      )
    } catch (e: Exception) {
      Log.w(TAG, "Could not read a frame from $uri", e)
      null
    } finally {
      try {
        retriever.release()
      } catch (e: Exception) {
        // Ignored
      }
    }
  }

  private fun copyToCache(uri: Uri, extension: String): File? {
    val file = File.createTempFile("search-attachment-", ".$extension", appContext.cacheDir)
    return try {
      val copied =
        resolver.openInputStream(uri)?.use { input ->
          file.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
              val read = input.read(buffer)
              if (read < 0) break
              total += read
              if (total > MAX_ATTACHMENT_BYTES) throw IllegalStateException("File is too large")
              output.write(buffer, 0, read)
            }
            total
          }
        } ?: 0L
      if (copied > 0) {
        file
      } else {
        file.delete()
        null
      }
    } catch (e: Exception) {
      Log.w(TAG, "Could not copy $uri to the cache", e)
      file.delete()
      null
    }
  }

  private fun durationOf(file: File): Long {
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(file.absolutePath)
      retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (e: Exception) {
      0L
    } finally {
      try {
        retriever.release()
      } catch (e: Exception) {
        // Ignored
      }
    }
  }

  /**
   * Start/end times of the windows read from a query clip.
   *
   * Short clips are read end to end; longer ones sample the start, middle, and end so a long
   * recording is not represented by its first eight seconds alone.
   */
  private fun planWindows(durationMs: Long): List<Pair<Long, Long>> {
    if (durationMs <= 0L) return listOf(0L to QUERY_AUDIO_WINDOW_MS)
    if (durationMs <= QUERY_AUDIO_WINDOW_MS) return listOf(0L to durationMs)
    val windowMs = minOf(QUERY_AUDIO_WINDOW_MS, durationMs)
    val lastStart = durationMs - windowMs
    val starts =
      (0 until QUERY_AUDIO_WINDOWS).map { index ->
        if (QUERY_AUDIO_WINDOWS == 1) 0L else lastStart * index / (QUERY_AUDIO_WINDOWS - 1)
      }
    return starts.distinct().map { it to minOf(it + windowMs, durationMs) }
  }

  private fun extensionOf(displayName: String): String {
    val extension = displayName.substringAfterLast('.', "").lowercase()
    return if (extension.length in 1..5 && extension.all { it.isLetterOrDigit() }) extension else "bin"
  }
}

/** Tiny media previews for attachment chips, decoded away from the main thread. */
object SearchAttachmentPreviews {
  /** Enough pixels for a 22 dp chip square on a high-density screen without holding a full image. */
  private const val PREVIEW_MAX_DIMENSION = 96

  suspend fun load(context: Context, attachment: SearchAttachment): Bitmap? =
    withContext(Dispatchers.IO) {
      val uri = attachment.sourceUri ?: return@withContext null
      try {
        when (attachment.kind) {
          SearchAttachmentKind.Image -> decodeStill(context, uri)
          SearchAttachmentKind.Video -> decodeFrame(context, uri)
          else -> null
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Could not preview ${attachment.displayName}", e)
        null
      }
    }

  private fun decodeStill(context: Context, uri: Uri): Bitmap? {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
      val longestSide = maxOf(info.size.width, info.size.height)
      if (longestSide > PREVIEW_MAX_DIMENSION) {
        val scale = PREVIEW_MAX_DIMENSION.toFloat() / longestSide
        decoder.setTargetSize(
          (info.size.width * scale).toInt().coerceAtLeast(1),
          (info.size.height * scale).toInt().coerceAtLeast(1),
        )
      }
      decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
  }

  private fun decodeFrame(context: Context, uri: Uri): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(context, uri)
      retriever.getScaledFrameAtTime(
        0L,
        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
        PREVIEW_MAX_DIMENSION,
        PREVIEW_MAX_DIMENSION,
      )
    } finally {
      try {
        retriever.release()
      } catch (e: Exception) {
        // Ignored
      }
    }
  }
}
