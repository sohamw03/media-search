package com.sohamw03.mediasearch.documents

import android.net.Uri
import android.os.Build
import java.security.MessageDigest

/** The document formats accepted by the on-device document index. */
enum class DocumentKind(val label: String) {
  PDF("PDF"),
  DOCX("DOCX"),
  XLSX("XLSX"),
  TEXT("TXT"),
  MARKDOWN("Markdown"),
  JSON("JSON"),
}

/**
 * One indexable document.
 *
 * [uri] points at the file: a `file://` URI for a document found by the folder walk, a `content://`
 * URI for a document attached to a search query. [sourceUri] carries the owning folder key
 * (`<volumeId>:<relativePath>`) for walked documents.
 */
data class DocumentAsset(
  val id: String,
  val uri: Uri,
  val displayName: String,
  val mimeType: String,
  val sizeBytes: Long = 0L,
  val lastModified: Long = 0L,
  val sourceUri: String = "",
  val kind: DocumentKind,
  val isScanned: Boolean = false,
  val isTruncated: Boolean = false,
  val pageCount: Int? = null,
) {
  val subtitle: String
    get() =
      when {
        // Below API 35 the platform exposes no PDF text layer at all, so an "image" PDF is not
        // necessarily scanned - do not label every PDF on Android 12-14 as scanned.
        kind == DocumentKind.PDF && isScanned ->
          if (Build.VERSION.SDK_INT >= 35) "Scanned PDF" else "Image-indexed PDF"
        isTruncated -> "${kind.label} · partial"
        else -> kind.label
      }
}

/** Result of enumerating every configured document folder. */
data class DocumentLoadResult(
  val documents: List<DocumentAsset>,
  val allSourcesReadable: Boolean,
  val errors: List<String> = emptyList(),
)

/** Format lookup shared by the indexer and the extractor. */
object DocumentFormats {
  private val extensionKinds =
    mapOf(
      "pdf" to DocumentKind.PDF,
      "docx" to DocumentKind.DOCX,
      "xlsx" to DocumentKind.XLSX,
      "txt" to DocumentKind.TEXT,
      "md" to DocumentKind.MARKDOWN,
      "markdown" to DocumentKind.MARKDOWN,
      "json" to DocumentKind.JSON,
    )

  private val mimeKinds =
    mapOf(
      "application/pdf" to DocumentKind.PDF,
      "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to
        DocumentKind.DOCX,
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to
        DocumentKind.XLSX,
      "text/plain" to DocumentKind.TEXT,
      "text/markdown" to DocumentKind.MARKDOWN,
      "text/x-markdown" to DocumentKind.MARKDOWN,
      "application/json" to DocumentKind.JSON,
      "text/json" to DocumentKind.JSON,
      "application/octet-stream" to null,
    )

  fun kindOf(displayName: String, mimeType: String?): DocumentKind? {
    val extension = displayName.substringAfterLast('.', "").lowercase()
    extensionKinds[extension]?.let {
      return it
    }
    // A few providers return a display name without an extension. Fall back to the MIME type
    // only in that case, so a misleading generic MIME type cannot hide a supported extension.
    val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase()
    return normalizedMime?.let { mimeKinds[it] }
  }

  fun mimeTypeFor(kind: DocumentKind): String =
    when (kind) {
      DocumentKind.PDF -> "application/pdf"
      DocumentKind.DOCX ->
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
      DocumentKind.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
      DocumentKind.TEXT -> "text/plain"
      DocumentKind.MARKDOWN -> "text/markdown"
      DocumentKind.JSON -> "application/json"
    }
}

/** Stable vector-store ID for a document URI. */
fun documentIdFor(uri: Uri): String {
  val digest = MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray())
  val hex = "0123456789abcdef"
  val hash =
    buildString(digest.size * 2) {
      for (byte in digest) {
        val value = byte.toInt() and 0xFF
        append(hex[value ushr 4])
        append(hex[value and 0x0F])
      }
    }
  return DOCUMENT_ID_PREFIX + hash.take(32)
}

const val DOCUMENT_ID_PREFIX = "doc:"

/** Authority of the external storage document provider, the form legacy document IDs hashed. */
private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

/**
 * Stable document ID for a file found by the folder walk.
 *
 * The ID is the same SHA-256 of a Storage Access Framework document URI that earlier versions
 * hashed, rebuilt from the volume and the relative path. [legacyRoots] are the document-id roots of
 * trees that used to index documents with a `/tree/` URI; a file below one of them reproduces its
 * exact old ID, so its existing vectors survive the move to path-based enumeration. Files outside
 * every legacy root get the plain `/document/` URI form, which is what an individually picked file
 * used to hash.
 */
fun documentIdForPath(
  volumeId: String,
  relativePath: String,
  legacyRoots: Collection<String> = emptyList(),
): String {
  val documentId = "$volumeId:${relativePath.trim('/')}"
  val root =
    legacyRoots
      .filter { it.startsWith("$volumeId:") }
      .filter { legacyRootCovers(it.substringAfter(':').trim('/'), relativePath.trim('/')) }
      .maxByOrNull { it.length }
  return documentIdFor(buildExternalStorageDocumentUri(root, documentId))
}

/** True when [relativePath] is [root] itself or a file below it; the volume root covers all. */
private fun legacyRootCovers(root: String, relativePath: String): Boolean =
  root.isEmpty() || relativePath == root || relativePath.startsWith("$root/")

/**
 * Builds the URI the way [android.provider.DocumentsContract] does, so `toString()` is
 * byte-identical to what the old SAF enumeration hashed. The path segments must be appended
 * through [Uri.Builder] rather than concatenated, because a hand-built string would encode `:` and
 * `/` differently and silently produce new IDs.
 */
private fun buildExternalStorageDocumentUri(treeDocumentId: String?, documentId: String): Uri =
  Uri.Builder()
    .scheme("content")
    .authority(EXTERNAL_STORAGE_AUTHORITY)
    .apply {
      if (treeDocumentId != null) {
        appendPath("tree")
        appendPath(treeDocumentId)
      }
      appendPath("document")
      appendPath(documentId)
    }
    .build()
