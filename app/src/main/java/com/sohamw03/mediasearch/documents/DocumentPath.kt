package com.sohamw03.mediasearch.documents

import android.net.Uri
import android.os.Environment
import com.sohamw03.mediasearch.sources.splitFolderKey
import java.io.File
import org.json.JSONObject

private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

/**
 * The file a stored document row points at, or null when its location cannot be resolved.
 *
 * Rows written by the folder walk carry a `file://` URI. Rows written before the folder model (and
 * every exported index) carry the SAF document URI, whose path is `<volumeId>:<relativePath>`. An
 * ejected volume or a foreign provider resolves to null, so callers keep those rows instead of
 * treating an unknown location as a deletion.
 */
internal fun documentFileFromMetadata(metadata: String?): File? {
  if (metadata.isNullOrBlank()) return null
  val json = runCatching { JSONObject(metadata) }.getOrNull() ?: return null
  val raw = json.optString("uri").ifBlank { json.optString("sourceUri") }
  if (raw.isBlank()) return null
  return documentFileFromUri(raw)
}

internal fun documentFileFromUri(raw: String): File? {
  val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return null
  return when (uri.scheme) {
    "file" -> {
      val path = uri.path?.takeIf { it.isNotBlank() } ?: return null
      val root = storageRootForPath(path) ?: return null
      if (!root.exists()) return null
      File(path)
    }
    "content" -> {
      if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return null
      val segment = uri.lastPathSegment ?: return null
      val decoder = if (segment.contains('%')) Uri.decode(segment) else segment
      val (volumeId, relativePath) = splitFolderKey(decoder) ?: return null
      if (relativePath.isBlank()) return null
      val root = storageRoot(volumeId) ?: return null
      File(root, relativePath)
    }
    else -> null
  }
}

/** Volume root that contains an absolute file path, or null when the path is not external storage. */
private fun storageRootForPath(path: String): File? {
  val segments = path.split('/').filter { it.isNotEmpty() }
  return when {
    segments.size < 3 || segments[0] != "storage" -> null
    segments[1] == "emulated" && segments.size >= 4 -> File("/storage/emulated/${segments[2]}")
    segments[1] == "self" && segments.size >= 4 -> File("/storage/self/primary")
    else -> File("/storage/${segments[1]}")
  }
}

@Suppress("DEPRECATION")
private fun storageRoot(volumeId: String): File? {
  val root =
    if (volumeId.equals("primary", ignoreCase = true)) Environment.getExternalStorageDirectory()
    else File("/storage/$volumeId")
  return root.takeIf { it.exists() }
}
