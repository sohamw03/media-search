package com.sohamw03.mediasearch.documents

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.util.Log
import android.util.Xml
import com.sohamw03.mediasearch.embedding.EmbedPart
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

private const val TAG = "DocumentTextExtractor"

/** First ten PDF pages are indexed, matching the document-size decision. */
private const val MAX_PDF_PAGES = 10
private const val MAX_DOCX_IMAGES = 10
private val DOCX_MEDIA_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

/** Largest PDF copied into the cache when the provider's descriptor is not seekable. */
private const val MAX_PDF_TEMP_BYTES = 200L * 1024L * 1024L

/** Enough bytes for the capped character count even at four bytes per character. */
private const val MAX_TEXT_INPUT_BYTES = 800_000L

/** Upper bound on text extracted from one document. */
const val MAX_DOCUMENT_TEXT_CHARS = 50_000

/**
 * Text part granularity, in characters. The embedder budgets and splits text per call against a
 * script-aware 512-token signature, so this is record granularity, not the token safety net; 720
 * keeps one embedding per page-sized passage.
 */
private const val TEXT_PART_CHARS = 720

/** Overlap between adjacent chunks, so a sentence cut at an edge stays findable in both. */
private const val TEXT_CHUNK_OVERLAP_CHARS = 110

/** A PDF page with less text than this is treated as image-only for matching purposes. */
private const val MIN_PDF_TEXT_CHARS = 20

private const val MAX_PAGE_DIMENSION = 1280f

/** Decompressed XML limit for DOCX/XLSX entries; avoids unbounded work on hostile archives. */
private const val MAX_XML_BYTES = 16L * 1024L * 1024L

private const val MAX_SHARED_STRING_CHARS = 200_000

class SkippedDocumentException(message: String) : Exception(message)

data class DocumentExtraction(
  val parts: List<EmbedPart>,
  val textChars: Int,
  val pageCount: Int?,
  val scanned: Boolean,
  val truncated: Boolean,
  val snippet: String,
)

/**
 * Extracts the text (or, for pages without a text layer, rendered page images) that is embedded
 * into one document vector.
 *
 * No OCR is performed. PDFs on API 35+ use the platform text layer per page; other pages and older
 * platforms use page images. DOCX, XLSX, TXT, Markdown, and JSON are parsed locally without third
 * party document libraries.
 */
class DocumentTextExtractor(
  context: Context,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val resolver: ContentResolver = context.applicationContext.contentResolver
  private val cacheDir: java.io.File = context.applicationContext.cacheDir

  suspend fun extract(document: DocumentAsset): DocumentExtraction =
    withContext(ioDispatcher) {
      when (document.kind) {
        DocumentKind.PDF -> extractPdf(document)
        DocumentKind.DOCX -> extractDocx(document)
        DocumentKind.XLSX -> extractXlsx(document)
        DocumentKind.TEXT,
        DocumentKind.MARKDOWN,
        DocumentKind.JSON -> extractPlainText(document)
      }
    }

  // ---------------------------------------------------------------------------------------------
  // PDF
  // ---------------------------------------------------------------------------------------------

  private fun extractPdf(document: DocumentAsset): DocumentExtraction {
    val opened = openPdf(document)
    try {
      val renderer = opened.renderer
      val pageLimit = minOf(renderer.pageCount, MAX_PDF_PAGES)
      if (pageLimit <= 0) throw IOException("The PDF has no pages")

      val parts = mutableListOf<EmbedPart>()
      parts += titlePart(document)
      var textChars = 0
      var imagePages = 0
      var failedPages = 0
      var truncated = renderer.pageCount > MAX_PDF_PAGES

      for (index in 0 until pageLimit) {
        // One malformed page must not make the whole document unsearchable.
        try {
          val page = renderer.openPage(index)
          try {
            val pageText =
              if (Build.VERSION.SDK_INT >= 35) {
                runCatching { page.textContents.joinToString("\n") { it.text } }.getOrNull()
              } else {
                null
              }
            val normalizedPageText = normalizeText(pageText.orEmpty())
            if (normalizedPageText.length >= MIN_PDF_TEXT_CHARS && textChars < MAX_DOCUMENT_TEXT_CHARS) {
              val remaining = MAX_DOCUMENT_TEXT_CHARS - textChars
              val take = minOf(normalizedPageText.length, remaining)
              val pageTextToIndex = normalizedPageText.take(take)
              for (chunk in chunkText(pageTextToIndex, TEXT_PART_CHARS)) {
                parts += EmbedPart.Text(chunk)
              }
              textChars += take
              if (take < normalizedPageText.length) truncated = true
              if (textChars >= MAX_DOCUMENT_TEXT_CHARS) {
                if (index < pageLimit - 1) truncated = true
                break
              }
            } else {
              parts += EmbedPart.Image(renderPdfPage(page))
              imagePages++
            }
          } finally {
            page.close()
          }
        } catch (e: Exception) {
          failedPages++
          truncated = true
          Log.w(TAG, "Could not read PDF page ${index + 1} of ${document.displayName}", e)
        }
      }

      if (textChars == 0 && imagePages == 0) {
        throw IOException(
          if (failedPages > 0) "Could not read any page of the PDF"
          else "The PDF has no readable pages"
        )
      }
      val snippet =
        if (textChars > 0) {
          parts
            .filterIsInstance<EmbedPart.Text>()
            .drop(1)
            .joinToString(" ") { it.text }
            .collapseWhitespace()
            .take(240)
        } else {
          ""
        }
      return DocumentExtraction(
        parts = parts,
        textChars = textChars,
        pageCount = renderer.pageCount,
        scanned = textChars == 0 && imagePages > 0,
        truncated = truncated,
        snippet = snippet,
      )
    } finally {
      opened.close()
    }
  }

  /**
   * Opens a [PdfRenderer] from the document's descriptor, falling back to a local copy when the
   * descriptor is not seekable (some cloud providers hand back a pipe).
   */
  private fun openPdf(document: DocumentAsset): OpenedPdf {
    val direct = runCatching { openDescriptor(document) }.getOrNull()
    if (direct != null) {
      try {
        return OpenedPdf(PdfRenderer(direct), direct, null)
      } catch (e: SecurityException) {
        runCatching { direct.close() }
        throw SkippedDocumentException("Password-protected PDF")
      } catch (t: Throwable) {
        Log.d(TAG, "Direct PDF descriptor failed for ${document.displayName}: ${t.message}")
        runCatching { direct.close() }
      }
    }

    val requiredBytes =
      (document.sizeBytes.takeIf { it > 0 } ?: (16L * 1024L * 1024L)).coerceAtMost(MAX_PDF_TEMP_BYTES)
    if (cacheDir.usableSpace < requiredBytes + 32L * 1024L * 1024L) {
      throw IOException("Not enough free storage to open the PDF")
    }
    val temp = java.io.File.createTempFile("document-", ".pdf", cacheDir)
    var descriptor: android.os.ParcelFileDescriptor? = null
    try {
      val input = openInput(document) ?: throw IOException("Could not open the PDF")
      input.use { stream ->
        temp.outputStream().use { output ->
          val buffer = ByteArray(64 * 1024)
          var total = 0L
          while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_PDF_TEMP_BYTES) {
              throw IOException("The PDF is too large to open")
            }
            output.write(buffer, 0, read)
          }
        }
      }
      descriptor =
        android.os.ParcelFileDescriptor.open(
          temp,
          android.os.ParcelFileDescriptor.MODE_READ_ONLY,
        )
      return OpenedPdf(PdfRenderer(descriptor), descriptor, temp)
    } catch (e: SecurityException) {
      runCatching { descriptor?.close() }
      temp.delete()
      throw SkippedDocumentException("Password-protected PDF")
    } catch (t: Throwable) {
      runCatching { descriptor?.close() }
      temp.delete()
      throw IOException(
        "Could not open the PDF: ${t.message ?: "unsupported file"}",
        t,
      )
    }
  }

  /** Read descriptor for a walked file or a picker attachment, whichever [document] points at. */
  private fun openDescriptor(document: DocumentAsset): android.os.ParcelFileDescriptor =
    if (document.uri.scheme == "file") {
      android.os.ParcelFileDescriptor.open(
        File(requireNotNull(document.uri.path)),
        android.os.ParcelFileDescriptor.MODE_READ_ONLY,
      )
    } else {
      resolver.openFileDescriptor(document.uri, "r")
        ?: throw IOException("Could not open the document")
    }

  /** Streams the document's bytes; walked documents are plain files, attachments can be anything. */
  private fun openInput(document: DocumentAsset): InputStream? =
    if (document.uri.scheme == "file") {
      document.uri.path?.let { FileInputStream(File(it)) }
    } else {
      resolver.openInputStream(document.uri)
    }

  private class OpenedPdf(
    val renderer: PdfRenderer,
    private val descriptor: android.os.ParcelFileDescriptor?,
    private val tempFile: java.io.File?,
  ) {
    fun close() {
      try {
        renderer.close()
      } finally {
        runCatching { descriptor?.close() }
        tempFile?.delete()
      }
    }
  }

  private fun renderPdfPage(page: PdfRenderer.Page): ByteArray {
    val longestSide = maxOf(page.width, page.height).toFloat().coerceAtLeast(1f)
    val scale = minOf(1.5f, MAX_PAGE_DIMENSION / longestSide)
    val width = (page.width * scale).toInt().coerceAtLeast(1)
    val height = (page.height * scale).toInt().coerceAtLeast(1)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
      bitmap.eraseColor(Color.WHITE)
      page.render(
        bitmap,
        null,
        Matrix().apply { setScale(scale, scale) },
        PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
      )
      val output = ByteArrayOutputStream()
      if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 86, output)) {
        throw IOException("Could not encode a PDF page")
      }
      return output.toByteArray()
    } finally {
      bitmap.recycle()
    }
  }

  // ---------------------------------------------------------------------------------------------
  // DOCX
  // ---------------------------------------------------------------------------------------------

  private fun extractDocx(document: DocumentAsset): DocumentExtraction {
    val zip =
      openZip(document)
        ?: throw IOException("Could not open the DOCX file")
    val result =
      try {
        var entry = zip.nextEntry
        var parsed: TextReadResult? = null
        while (entry != null && parsed == null) {
          if (entry.name == "word/document.xml") {
            parsed = parseDocxXml(LimitedInputStream(zip, MAX_XML_BYTES))
          }
          if (parsed == null) entry = zip.nextEntry
        }
        parsed ?: throw IOException("The DOCX file has no document body")
      } finally {
        zip.close()
      }
    val normalized = normalizeText(result.text)
    if (normalized.length >= MIN_PDF_TEXT_CHARS) {
      return textExtraction(document, result, pageCount = null)
    }
    return try {
      extractDocxImages(document)
    } catch (e: Exception) {
      if (normalized.isNotBlank()) textExtraction(document, result, pageCount = null) else throw e
    }
  }

  private fun extractDocxImages(document: DocumentAsset): DocumentExtraction {
    val zip = openZip(document) ?: throw IOException("Could not open the DOCX file")
    val imageParts = mutableListOf<EmbedPart.Image>()
    var totalMediaImages = 0
    try {
      var entry = zip.nextEntry
      while (entry != null) {
        val name = entry.name
        if (!entry.isDirectory && name.startsWith("word/media/")) {
          val ext = name.substringAfterLast('.', "").lowercase()
          if (ext in DOCX_MEDIA_EXTENSIONS) {
            totalMediaImages++
            if (imageParts.size < MAX_DOCX_IMAGES) {
              try {
                val raw = LimitedInputStream(zip, MAX_XML_BYTES).readBytes()
                decodeDocxImage(raw)?.let { imageParts += EmbedPart.Image(it) }
              } catch (e: Exception) {
                Log.w(TAG, "Skipped DOCX image $name: ${e.message}")
              }
            }
          }
        }
        entry = zip.nextEntry
      }
    } finally {
      zip.close()
    }
    if (imageParts.isEmpty()) {
      throw IOException("No readable text was found")
    }
    return DocumentExtraction(
      parts = listOf(titlePart(document)) + imageParts,
      textChars = 0,
      pageCount = null,
      scanned = true,
      truncated = totalMediaImages > MAX_DOCX_IMAGES,
      snippet = "",
    )
  }

  private fun decodeDocxImage(bytes: ByteArray): ByteArray? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val srcW = bounds.outWidth
    val srcH = bounds.outHeight
    if (srcW <= 0 || srcH <= 0) return null

    var sampleSize = 1
    val maxDim = MAX_PAGE_DIMENSION.toInt()
    while (srcW / sampleSize > maxDim * 2 || srcH / sampleSize > maxDim * 2) {
      sampleSize *= 2
    }
    val decodeOpts =
      BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.RGB_565
      }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
    try {
      val longest = maxOf(decoded.width, decoded.height).toFloat().coerceAtLeast(1f)
      val scale = minOf(1f, MAX_PAGE_DIMENSION / longest)
      val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
      val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
      val outBitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.RGB_565)
      try {
        outBitmap.eraseColor(Color.WHITE)
        val canvas = Canvas(outBitmap)
        val matrix = Matrix().apply { setScale(targetW.toFloat() / decoded.width, targetH.toFloat() / decoded.height) }
        canvas.drawBitmap(decoded, matrix, null)
        val output = ByteArrayOutputStream()
        if (!outBitmap.compress(Bitmap.CompressFormat.JPEG, 86, output)) return null
        return output.toByteArray()
      } finally {
        outBitmap.recycle()
      }
    } finally {
      decoded.recycle()
    }
  }

  private fun parseDocxXml(input: InputStream): TextReadResult {
    val accumulator = TextAccumulator(MAX_DOCUMENT_TEXT_CHARS)
    val parser = newXmlParser()
    parser.setInput(input, null)
    try {
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT && !accumulator.isFull) {
        when (event) {
          XmlPullParser.START_TAG -> {
            when (parser.name) {
              "t" -> accumulator.append(parser.nextText().orEmpty())
              "tab" -> accumulator.append("\t")
              "br" -> accumulator.append("\n")
              "p" -> accumulator.appendParagraphBreak()
              "tc" -> accumulator.append("\t")
            }
          }
        }
        if (accumulator.isFull) break
        event = parser.next()
      }
    } catch (t: Throwable) {
      if (accumulator.text.isBlank()) {
        throw IOException("Could not read the DOCX document body", t)
      }
      // A truncated XML stream ends in a parser error. Keep the text collected before the limit.
      accumulator.truncated = true
    }
    return TextReadResult(accumulator.text.toString(), accumulator.truncated || accumulator.isFull)
  }

  // ---------------------------------------------------------------------------------------------
  // XLSX
  // ---------------------------------------------------------------------------------------------

  private fun extractXlsx(document: DocumentAsset): DocumentExtraction {
    val (sharedStrings, sharedStringsTruncated) = readSharedStrings(document)
    val accumulator = TextAccumulator(MAX_DOCUMENT_TEXT_CHARS)
    val zip =
      openZip(document)
        ?: throw IOException("Could not open the XLSX file")
    try {
      var entry = zip.nextEntry
      while (entry != null && !accumulator.isFull) {
        if (entry.name.startsWith("xl/worksheets/") && entry.name.endsWith(".xml")) {
          parseWorksheetXml(LimitedInputStream(zip, MAX_XML_BYTES), sharedStrings, accumulator)
        }
        if (!accumulator.isFull) entry = zip.nextEntry
      }
    } finally {
      zip.close()
    }
    return textExtraction(
      document,
      TextReadResult(
        accumulator.text.toString(),
        accumulator.truncated || accumulator.isFull || sharedStringsTruncated,
      ),
      pageCount = null,
    )
  }

  private fun readSharedStrings(document: DocumentAsset): Pair<List<String>, Boolean> {
    val strings = mutableListOf<String>()
    val zip =
      openZip(document)
        ?: return strings to false
    var truncated = false
    try {
      var entry = zip.nextEntry
      while (entry != null) {
        if (entry.name == "xl/sharedStrings.xml") {
          truncated = parseSharedStringsXml(LimitedInputStream(zip, MAX_XML_BYTES), strings)
          break
        }
        entry = zip.nextEntry
      }
    } catch (t: Throwable) {
      Log.w(TAG, "Could not read XLSX shared strings: ${t.message}")
      truncated = strings.isNotEmpty()
    } finally {
      zip.close()
    }
    return strings to truncated
  }

  /** Returns true when the shared-string table was cut off or parsed only partially. */
  private fun parseSharedStringsXml(input: InputStream, out: MutableList<String>): Boolean {
    val parser = newXmlParser()
    parser.setInput(input, null)
    var current: StringBuilder? = null
    var totalChars = 0
    var truncated = false
    try {
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT && totalChars < MAX_SHARED_STRING_CHARS) {
        when (event) {
          XmlPullParser.START_TAG -> {
            when (parser.name) {
              "si" -> current = StringBuilder()
              "t" -> current?.append(parser.nextText().orEmpty())
            }
          }
          XmlPullParser.END_TAG -> {
            if (parser.name == "si") {
              val value = current?.toString().orEmpty()
              out += value
              totalChars += value.length
              current = null
            }
          }
        }
        event = parser.next()
      }
      // Stopping at the cap while the document has not ended means later strings are missing.
      truncated = totalChars >= MAX_SHARED_STRING_CHARS && event != XmlPullParser.END_DOCUMENT
    } catch (t: Throwable) {
      Log.w(TAG, "XLSX shared strings stopped early: ${t.message}")
      truncated = out.isNotEmpty()
    }
    return truncated
  }

  private fun parseWorksheetXml(
    input: InputStream,
    sharedStrings: List<String>,
    accumulator: TextAccumulator,
  ) {
    val parser = newXmlParser()
    parser.setInput(input, null)
    var cellType = ""
    var valueBuffer: StringBuilder? = null
    var inValue = false
    var sharedStringMissing = false
    try {
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT && !accumulator.isFull) {
        when (event) {
          XmlPullParser.START_TAG -> {
            when (parser.name) {
              "c" -> {
                cellType = parser.getAttributeValue(null, "t").orEmpty()
                valueBuffer = StringBuilder()
                inValue = false
              }
              "v",
              "t" -> if (valueBuffer != null) inValue = true
            }
          }
          XmlPullParser.TEXT -> {
            if (inValue) valueBuffer?.append(parser.text.orEmpty())
          }
          XmlPullParser.END_TAG -> {
            when (parser.name) {
              "v",
              "t" -> inValue = false
              "c" -> {
                val raw = valueBuffer?.toString().orEmpty()
                val value =
                  if (cellType == "s") {
                    raw.trim().toIntOrNull()?.let { sharedStrings.getOrNull(it) }
                  } else {
                    raw
                  }
                // A missing shared string means the table above was truncated; the cell is not
                // actually empty.
                if (cellType == "s" && raw.isNotBlank() && value == null) sharedStringMissing = true
                accumulator.appendCell(value.orEmpty())
                valueBuffer = null
                inValue = false
              }
              "row" -> accumulator.appendRowBreak()
              "sheetData" -> return
            }
          }
        }
        if (accumulator.isFull) break
        event = parser.next()
      }
      if (accumulator.isFull || sharedStringMissing) accumulator.truncated = true
    } catch (t: Throwable) {
      if (accumulator.text.isBlank()) {
        Log.w(TAG, "Could not read an XLSX worksheet: ${t.message}")
      } else {
        accumulator.truncated = true
      }
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Plain text formats
  // ---------------------------------------------------------------------------------------------

  private fun extractPlainText(document: DocumentAsset): DocumentExtraction {
    val input =
      openInput(document)
        ?: throw IOException("Could not open the text file")
    val (bytes, hitLimit) = try {
      readAtMost(input, MAX_TEXT_INPUT_BYTES)
    } finally {
      input.close()
    }
    val accumulator = TextAccumulator(MAX_DOCUMENT_TEXT_CHARS)
    accumulator.append(decodeTextBytes(bytes, hitLimit))
    if (hitLimit) accumulator.truncated = true
    return textExtraction(
      document,
      TextReadResult(accumulator.text.toString(), accumulator.truncated),
      pageCount = null,
    )
  }

  /**
   * Reads plain text with BOM detection and a Windows-1252 fallback.
   *
   * Treating everything as UTF-8 turned common UTF-16 or legacy `.txt` files into NUL-spaced
   * gibberish instead of searchable text.
   */
  private fun decodeText(bytes: ByteArray): String = decodeTextBytes(bytes, truncated = false)

  private fun readAtMost(input: InputStream, limit: Long): Pair<ByteArray, Boolean> {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    var total = 0L
    while (true) {
      val read = input.read(buffer)
      if (read < 0) return output.toByteArray() to false
      val remaining = limit - total
      if (remaining <= 0) return output.toByteArray() to true
      val take = minOf(read.toLong(), remaining).toInt()
      output.write(buffer, 0, take)
      total += take
      if (take < read) return output.toByteArray() to true
    }
  }

  // ---------------------------------------------------------------------------------------------
  // Shared helpers
  // ---------------------------------------------------------------------------------------------

  private fun textExtraction(
    document: DocumentAsset,
    result: TextReadResult,
    pageCount: Int?,
  ): DocumentExtraction {
    val text = normalizeText(result.text)
    if (text.isBlank()) {
      throw IOException("No readable text was found")
    }
    val chunks = chunkText(text, TEXT_PART_CHARS)
    val parts = buildList {
      add(titlePart(document))
      for (chunk in chunks) {
        add(EmbedPart.Text(chunk))
      }
    }
    return DocumentExtraction(
      parts = parts,
      textChars = text.length,
      pageCount = pageCount,
      scanned = false,
      truncated = result.truncated,
      snippet = text.collapseWhitespace().take(240),
    )
  }

  private fun titlePart(document: DocumentAsset): EmbedPart.Text {
    val name = document.displayName.replace('\n', ' ').replace('\r', ' ').trim()
    return EmbedPart.Text("${document.kind.label}: ${name.ifBlank { "Document" }}")
  }

  /**
   * Splits [text] into overlapping pieces of at most [maxChars].
   *
   * Chunks overlap by [TEXT_CHUNK_OVERLAP_CHARS] so a sentence cut at an edge is still matched by
   * either part. Cuts never fall between a high and a low surrogate (a lone surrogate cannot be
   * tokenized), and they prefer the last whitespace in the final tenth of the window when that
   * still leaves at least half the budget, which keeps words intact without producing tiny chunks
   * on long unbroken runs (spreadsheet cells, URLs).
   */
  private fun chunkText(text: String, maxChars: Int): List<String> {
    if (text.isBlank()) return emptyList()
    if (text.length <= maxChars) return listOf(text)
    val overlap = minOf(TEXT_CHUNK_OVERLAP_CHARS, maxChars / 2)
    val chunks = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
      var end = minOf(start + maxChars, text.length)
      if (end < text.length) {
        // Never end a chunk between a high and a low surrogate.
        if (end - start > 1 &&
          Character.isLowSurrogate(text[end]) &&
          Character.isHighSurrogate(text[end - 1])
        ) {
          end--
        }
        // Snap back to the last whitespace within the final tenth of the window.
        val snapFloor = maxOf(start + maxChars / 2, end - maxChars / 10)
        var index = end - 1
        while (index >= snapFloor) {
          if (text[index].isWhitespace()) {
            end = index
            break
          }
          index--
        }
      }
      if (end > start) chunks += text.substring(start, end)
      if (end >= text.length) break
      start = maxOf(end - overlap, start + 1)
      // Never begin a chunk with the low half of a pair whose high half ended the previous one.
      if (start < text.length &&
        Character.isLowSurrogate(text[start]) &&
        Character.isHighSurrogate(text[start - 1])
      ) {
        start++
      }
    }
    return chunks.filter { it.isNotBlank() }
  }

  private fun normalizeText(text: String): String =
    text.replace("\u0000", " ").replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').trim()

  private fun String.collapseWhitespace(): String =
    replace(Regex("\\s+"), " ").trim()

  private fun openZip(document: DocumentAsset): ZipInputStream? =
    openInput(document)?.let { ZipInputStream(BufferedInputStream(it)) }

  private fun newXmlParser(): XmlPullParser =
    Xml.newPullParser().apply {
      setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    }

  private data class TextReadResult(val text: String, val truncated: Boolean)

  /** Collects text up to the document cap and records whether anything was cut off. */
  private class TextAccumulator(private val limit: Int) {
    val text = StringBuilder()
    var truncated = false

    val isFull: Boolean
      get() = text.length >= limit

    fun append(value: String) {
      if (value.isEmpty()) return
      val remaining = limit - text.length
      if (remaining <= 0) {
        truncated = true
        return
      }
      if (value.length > remaining) {
        text.append(value, 0, remaining)
        truncated = true
      } else {
        text.append(value)
      }
    }

    fun appendParagraphBreak() {
      if (text.isNotEmpty() && text.last() != '\n') append("\n")
    }

    fun appendRowBreak() {
      if (text.isNotEmpty() && text.last() != '\n') append("\n")
    }

    fun appendCell(value: String) {
      if (value.isBlank()) return
      append(value)
      append("\t")
    }
  }
}

/** Reads at most [maxBytes] from a decompressed ZIP entry. */
internal fun decodeTextBytes(bytes: ByteArray, truncated: Boolean = false): String {
  if (bytes.size >= 3 &&
    bytes[0] == 0xEF.toByte() &&
    bytes[1] == 0xBB.toByte() &&
    bytes[2] == 0xBF.toByte()
  ) {
    return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
  }
  if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
    return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
  }
  if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
    return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
  }
  val decoder =
    Charsets.UTF_8
      .newDecoder()
      .onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT)
  return try {
    if (!truncated) {
      decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } else {
      val inBuf = ByteBuffer.wrap(bytes)
      val outBuf = java.nio.CharBuffer.allocate(bytes.size)
      val result = decoder.decode(inBuf, outBuf, false)
      if (result.isError) result.throwException()
      outBuf.flip()
      outBuf.toString()
    }
  } catch (e: CharacterCodingException) {
    String(bytes, Charset.forName("windows-1252"))
  }
}

private class LimitedInputStream(input: InputStream, private val maxBytes: Long) :
  FilterInputStream(input) {
  private var remaining = maxBytes

  override fun read(): Int {
    if (remaining <= 0) return -1
    val value = super.read()
    if (value >= 0) remaining--
    return value
  }

  override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
    if (remaining <= 0) return -1
    val count = super.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
    if (count > 0) remaining -= count
    return count
  }
}
