package com.sohamw03.mediasearch.photolibrary

import android.provider.MediaStore

internal const val COLUMN_BUCKET_ID = "bucket_id"

/** MediaStore media types the library reads: images, videos, and audio. */
internal val MEDIA_TYPE_ARGS =
  arrayOf(
    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString(),
  )

/**
 * Selection matching exactly the media types in [MEDIA_TYPE_ARGS].
 *
 * The parentheses matter: callers append `AND ...` clauses, and SQLite binds `AND` tighter than
 * `OR`. Without them a bucket filter applied only to audio, so excluding an audio folder also
 * matched every image and video in the library.
 */
internal val MEDIA_TYPE_SELECTION =
  "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?" +
    " OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?" +
    " OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?)"

/**
 * Selection and bind arguments for the media in [bucketIds].
 *
 * The media-type group stays parenthesized ahead of the bucket filter, so the filter applies to
 * every included media type instead of only the last one.
 */
internal fun bucketMediaQuery(bucketIds: Collection<String>): Pair<String, Array<String>> {
  require(bucketIds.isNotEmpty()) { "At least one bucket is required." }
  val placeholders = bucketIds.joinToString(",") { "?" }
  return "$MEDIA_TYPE_SELECTION AND $COLUMN_BUCKET_ID IN ($placeholders)" to
    MEDIA_TYPE_ARGS + bucketIds
}
