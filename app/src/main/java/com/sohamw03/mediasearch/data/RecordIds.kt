package com.sohamw03.mediasearch.data

/**
 * The asset a stored vector row belongs to.
 *
 * Most rows are named after their asset directly. Indexer-made children extend the name:
 * `<assetId>_part_<n>` for video keyframes, and `<assetId>/<window>` for windowed audio records.
 * A deleted file has to take every one of its rows with it, so all bookkeeping compares bases.
 */
internal fun recordBaseAssetId(recordId: String): String =
  recordId.substringBefore("/").substringBefore("_part_")
