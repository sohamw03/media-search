package com.sohamw03.mediasearch.photolibrary

import android.provider.MediaStore

/** MediaStore media types the library reads: images, videos, and audio. */
private val MEDIA_TYPE_ARGS =
  arrayOf(
    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString(),
  )

/** The media-type half of the selection; its three placeholders match [MEDIA_TYPE_ARGS]. */
private const val MEDIA_TYPE_FILTER =
  "(${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?" +
    " OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?" +
    " OR ${MediaStore.Files.FileColumns.MEDIA_TYPE} = ?)"

/** Rows whose MIME type is usable even though the scanner left `media_type` as NONE. */
private const val MIME_TYPE_FILTER =
  "(${MediaStore.MediaColumns.MIME_TYPE} LIKE 'image/%'" +
    " OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE 'video/%'" +
    " OR ${MediaStore.MediaColumns.MIME_TYPE} LIKE 'audio/%')"

private const val NON_SVG_FILTER =
  "((${MediaStore.MediaColumns.MIME_TYPE} IS NULL OR ${MediaStore.MediaColumns.MIME_TYPE} != 'image/svg+xml')" +
    " AND (${MediaStore.MediaColumns.DISPLAY_NAME} IS NULL OR ${MediaStore.MediaColumns.DISPLAY_NAME} NOT LIKE '%.svg'))"

/**
 * Selection for every media row the folder browser may read.
 *
 * The folder filter is applied in Kotlin against `relative_path` instead of in SQL: the enabled set
 * can hold hundreds of folders, and one placeholder per folder would approach SQLite's bind limit.
 * The MIME branch admits rows under a `.nomedia` marker, where the scanner forces `media_type` to
 * NONE while `mime_type` stays correct.
 */
internal const val MEDIA_SELECTION = "(($MEDIA_TYPE_FILTER OR $MIME_TYPE_FILTER) AND $NON_SVG_FILTER)"

/** Bind arguments matching [MEDIA_SELECTION]. */
internal val MEDIA_SELECTION_ARGS: Array<String> = MEDIA_TYPE_ARGS
