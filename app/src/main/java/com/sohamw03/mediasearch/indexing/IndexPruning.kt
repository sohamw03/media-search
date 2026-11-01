package com.sohamw03.mediasearch.indexing

import com.sohamw03.mediasearch.documents.DOCUMENT_ID_PREFIX

/**
 * The asset a stored vector row belongs to.
 *
 * Most rows are named after their asset directly. Indexer-made children extend the name:
 * `<assetId>_part_<n>` for video keyframes, and `<assetId>/<window>` for future windowed records.
 * A deleted file has to take every one of its rows with it, so all bookkeeping compares bases.
 */
internal fun recordBaseAssetId(recordId: String): String =
  recordId.substringBefore("/").substringBefore("_part_")

/**
 * Base asset IDs in [recordIds] whose file is no longer in the library.
 *
 * This is the reconcile step for files deleted outside the app (from Gallery, Files, or another
 * computer): their vectors otherwise stay in the store forever, so search keeps offering them and
 * the Indexes page keeps counting them.
 *
 * [pruneMedia] and [pruneDocuments] guard against a partial library read. A source that could not
 * be enumerated must never look like "all of these files were deleted", or one failed provider
 * query would wipe valid vectors.
 */
internal fun missingRecordAssetIds(
  recordIds: Set<String>,
  mediaIds: Set<String>,
  documentIds: Set<String>,
  pruneMedia: Boolean,
  pruneDocuments: Boolean,
): Set<String> {
  if (recordIds.isEmpty() || (!pruneMedia && !pruneDocuments)) return emptySet()
  val missing = HashSet<String>()
  for (recordId in recordIds) {
    val base = recordBaseAssetId(recordId)
    if (base.startsWith(DOCUMENT_ID_PREFIX)) {
      if (pruneDocuments && base !in documentIds) missing.add(base)
    } else if (pruneMedia && base !in mediaIds) {
      missing.add(base)
    }
  }
  return missing
}
