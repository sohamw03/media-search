package com.sohamw03.mediasearch.indexing

import com.sohamw03.mediasearch.data.recordBaseAssetId
import com.sohamw03.mediasearch.documents.DOCUMENT_ID_PREFIX
import java.io.File

/**
 * Base asset IDs in [recordIds] whose file is provably gone.
 *
 * Media is checked against [mediaIds], the complete set of IDs MediaStore knows, not the folders the
 * user currently has enabled: a folder that is switched off still exists, and its rows must survive
 * so enabling it again is instant. A document is checked by the file its stored metadata points at;
 * a record whose location cannot be resolved is kept, because an unknown location is not a deletion.
 *
 * [pruneMedia] guards against a partial MediaStore read. Documents need no such flag: their check is
 * per file, and an unavailable volume resolves to no path, which keeps the rows.
 */
internal fun missingRecordAssetIds(
  recordIds: Set<String>,
  mediaIds: Set<String>,
  documentFiles: Map<String, File>,
  pruneMedia: Boolean,
): Set<String> {
  if (recordIds.isEmpty()) return emptySet()
  val missing = HashSet<String>()
  for (recordId in recordIds) {
    val base = recordBaseAssetId(recordId)
    if (base.startsWith(DOCUMENT_ID_PREFIX)) {
      val file = documentFiles[base] ?: continue
      if (!file.exists()) missing.add(base)
    } else if (pruneMedia && base !in mediaIds) {
      missing.add(base)
    }
  }
  return missing
}
